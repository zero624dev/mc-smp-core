package com.zero624.smpcore.enchant;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.farming.CustomFarmingHandler;
import com.zero624.smpcore.item.SpecialItems;
import com.zero624.smpcore.util.SoundHelper;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Map;
import java.util.Random;

public final class CustomEnchantHandler {
    private static final ThreadLocal<Boolean> RECURSING_AREA = ThreadLocal.withInitial(() -> false);
    private static final Random RANDOM = new Random();

    private static final Map<Block, Item> SMELT_MAP = Map.of(
            Blocks.IRON_ORE, Items.IRON_INGOT,
            Blocks.DEEPSLATE_IRON_ORE, Items.IRON_INGOT,
            Blocks.GOLD_ORE, Items.GOLD_INGOT,
            Blocks.DEEPSLATE_GOLD_ORE, Items.GOLD_INGOT,
            Blocks.COPPER_ORE, Items.COPPER_INGOT,
            Blocks.DEEPSLATE_COPPER_ORE, Items.COPPER_INGOT
    );

    private static final Map<Block, Item> RAW_BLOCK_SMELT_MAP = Map.of(
            Blocks.RAW_IRON_BLOCK, Items.IRON_BLOCK,
            Blocks.RAW_GOLD_BLOCK, Items.GOLD_BLOCK,
            Blocks.RAW_COPPER_BLOCK, Items.COPPER_BLOCK.weathering().unaffected()
    );

    private CustomEnchantHandler() {}

    public static void register() {
        // Redirect vanilla Enchanting Table right-click directly to /enhance EnchantShopGui
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (!level.isClientSide()
                    && SmpCoreMod.getConfig() != null
                    && SmpCoreMod.getConfig().blockVanillaEnchantingTable
                    && level.getBlockState(hitResult.getBlockPos()).is(Blocks.ENCHANTING_TABLE)) {
                if (hand == InteractionHand.MAIN_HAND && player instanceof ServerPlayer sp
                        && sp.isAlive() && !sp.isSpectator()) {
                    var economy = SmpCoreMod.getEconomy();
                    var config = SmpCoreMod.getConfig();
                    if (economy != null && config != null) {
                        SoundHelper.play(sp, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                        sp.sendOverlayMessage(Component.literal("[강화소] 바닐라 마법 부여대 대신 인챈트 강화소가 열렸습니다! (/enhance)")
                                .withStyle(ChatFormatting.LIGHT_PURPLE));
                        new EnchantShopGui(sp, economy, config).open();
                    }
                    return InteractionResult.SUCCESS;
                }
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });

        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
            if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
                return true;
            }
            if (serverPlayer.isCreative()) {
                return true;
            }

            ItemStack tool = serverPlayer.getMainHandItem();
            if (tool.isEmpty()) {
                return true;
            }
            Block brokenBlock = state.getBlock();

            // 1. AUTO_SMELT on ores & raw ore blocks (check block eligibility BEFORE reading NBT custom_data)
            Item smeltedOre = SMELT_MAP.get(brokenBlock);
            Item smeltedRawBlock = smeltedOre == null ? RAW_BLOCK_SMELT_MAP.get(brokenBlock) : null;
            Item smelted = smeltedOre != null ? smeltedOre : smeltedRawBlock;
            if (smelted != null
                    && tool.isCorrectToolForDrops(state)
                    && CustomEnchantHelper.hasEnchant(tool, CustomEnchantType.AUTO_SMELT)
                    && CustomEnchantToggleService.isEnabled(serverPlayer.getUUID(), CustomEnchantType.AUTO_SMELT)) {
                var enchRegistry = serverLevel.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
                int silkTouch = enchRegistry.get(Enchantments.SILK_TOUCH)
                        .map(h -> EnchantmentHelper.getItemEnchantmentLevel(h, tool))
                        .orElse(0);
                int fortune = enchRegistry.get(Enchantments.FORTUNE)
                        .map(h -> EnchantmentHelper.getItemEnchantmentLevel(h, tool))
                        .orElse(0);
                if (silkTouch > 0 && (serverPlayer.isShiftKeyDown() || fortune == 0)) {
                    return true; // Silk Touch-only tools keep Silk Touch; Silk+Fortune triggers Silk Touch while sneaking
                }

                int dropCount;
                if (smeltedRawBlock != null) {
                    // Raw ore blocks convert 1:1 into metal blocks without Fortune to prevent craft/place duplication
                    dropCount = 1;
                } else {
                    boolean isCopper = state.is(Blocks.COPPER_ORE) || state.is(Blocks.DEEPSLATE_COPPER_ORE);
                    int baseCount = isCopper ? (2 + RANDOM.nextInt(4)) : 1; // copper: 2~5, iron/gold: 1
                    int multiplier = 1;
                    if (fortune > 0) {
                        // Vanilla ore Fortune formula: uniform in [0, fortune + 1], clamped to >= 1
                        multiplier = Math.max(1, RANDOM.nextInt(fortune + 2));
                    }
                    dropCount = baseCount * multiplier;
                }

                serverLevel.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                while (dropCount > 0) {
                    int stackSize = Math.min(64, dropCount);
                    dropCount -= stackSize;
                    ItemEntity entity = new ItemEntity(
                            serverLevel,
                            pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            new ItemStack(smelted, stackSize)
                    );
                    serverLevel.addFreshEntity(entity);
                }
                tool.hurtAndBreak(1, serverPlayer, EquipmentSlot.MAINHAND);

                if (SmpCoreMod.getQuests() != null) {
                    SmpCoreMod.getQuests().onAutoSmeltOreBroken(serverLevel, pos, serverPlayer, state);
                }
                if (SmpCoreMod.getServerGoals() != null) {
                    SmpCoreMod.getServerGoals().onPlayerAutoSmeltMine(serverLevel, pos, serverPlayer, state);
                }

                // Because BEFORE returns false (skipping AFTER), trigger 3x3 AREA_MINING here if applicable
                tryAreaMine(serverLevel, serverPlayer, pos, tool);
                return false;
            }

            // 2. AUTO_REPLANT on CropBlock, NetherWartBlock, and CocoaBlock (check block type BEFORE reading NBT custom_data)
            if ((brokenBlock instanceof CropBlock || brokenBlock instanceof NetherWartBlock || brokenBlock instanceof CocoaBlock)
                    && CustomEnchantHelper.hasEnchant(tool, CustomEnchantType.AUTO_REPLANT)
                    && CustomEnchantToggleService.isEnabled(serverPlayer.getUUID(), CustomEnchantType.AUTO_REPLANT)) {
                if (brokenBlock instanceof CropBlock crop) {
                    if (!crop.isMaxAge(state)) {
                        return false;
                    }
                    harvestAndReplant(serverLevel, pos, state, blockEntity, serverPlayer, tool, crop.getStateForAge(0));
                    return false;
                }
                if (brokenBlock instanceof NetherWartBlock) {
                    if (state.getValue(NetherWartBlock.AGE) < 3) {
                        return false;
                    }
                    harvestAndReplant(serverLevel, pos, state, blockEntity, serverPlayer, tool, state.setValue(NetherWartBlock.AGE, 0));
                    return false;
                }
                if (brokenBlock instanceof CocoaBlock) {
                    if (state.getValue(CocoaBlock.AGE) < 2) {
                        return false;
                    }
                    harvestAndReplant(serverLevel, pos, state, blockEntity, serverPlayer, tool, state.setValue(CocoaBlock.AGE, 0));
                    return false;
                }
            }

            return true;
        });

        // 3. AREA_MINING (3x3 mining when not sneaking)
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
                return;
            }
            if (serverPlayer.isCreative()) {
                return;
            }
            tryAreaMine(serverLevel, serverPlayer, pos, serverPlayer.getMainHandItem());
        });
    }

    private static void harvestAndReplant(
            ServerLevel serverLevel,
            BlockPos pos,
            BlockState state,
            BlockEntity blockEntity,
            ServerPlayer serverPlayer,
            ItemStack tool,
            BlockState replantedState
    ) {
        List<ItemStack> drops = Block.getDrops(state, serverLevel, pos, blockEntity, serverPlayer, tool);
        ItemStack clone = state.getCloneItemStack(serverLevel, pos, false);
        Item seedItem = !clone.isEmpty() ? clone.getItem() : state.getBlock().asItem();

        boolean consumedSeed = false;
        if (seedItem != Items.AIR) {
            for (ItemStack drop : drops) {
                if (!drop.isEmpty() && drop.is(seedItem) && !SpecialItems.isProtectedSpecialItem(drop)) {
                    drop.shrink(1);
                    consumedSeed = true;
                    break;
                }
            }
            if (!consumedSeed) {
                Inventory inv = serverPlayer.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack invStack = inv.getItem(i);
                    if (!invStack.isEmpty() && invStack.is(seedItem) && !SpecialItems.isProtectedSpecialItem(invStack)) {
                        invStack.shrink(1);
                        inv.setChanged();
                        serverPlayer.inventoryMenu.broadcastChanges();
                        consumedSeed = true;
                        break;
                    }
                }
            }
        }

        for (ItemStack drop : drops) {
            if (!drop.isEmpty()) {
                Block.popResource(serverLevel, pos, drop);
            }
        }
        state.spawnAfterBreak(serverLevel, pos, tool, true, serverPlayer);
        CustomFarmingHandler.tryRollBonusCrop(serverLevel, serverPlayer, pos, state);
        notifyAutoReplantHooks(serverPlayer, state);
        serverLevel.setBlock(pos, consumedSeed ? replantedState : Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        tool.hurtAndBreak(1, serverPlayer, EquipmentSlot.MAINHAND);
    }

    private static void notifyAutoReplantHooks(ServerPlayer player, BlockState state) {
        if (SmpCoreMod.getQuests() != null) {
            SmpCoreMod.getQuests().onMatureCropBroken(player, state);
        }
        if (SmpCoreMod.getServerGoals() != null) {
            SmpCoreMod.getServerGoals().onPlayerAutoReplantHarvest(player);
        }
    }

    /**
     * Called from FishingHookMixin when a player successfully reels in a catch.
     * Triggers ANGLER_FORTUNE bonus Gold if the rod has the custom enchant and it is toggled ON.
     */
    public static void onPlayerFishCatch(ServerPlayer player, ItemStack rod) {
        if (player == null || player.isCreative() || player.isSpectator()) return;
        if (!CustomEnchantHelper.hasEnchant(rod, CustomEnchantType.ANGLER_FORTUNE)) return;
        if (!CustomEnchantToggleService.isEnabled(player.getUUID(), CustomEnchantType.ANGLER_FORTUNE)) return;

        // 35% chance on every catch to award 30G~70G bonus Gold
        if (RANDOM.nextDouble() < 0.35) {
            long bonus = 30L + RANDOM.nextInt(41); // 30..70
            var economy = SmpCoreMod.getEconomy();
            var config = SmpCoreMod.getConfig();
            if (economy != null && config != null) {
                economy.deposit(player.getUUID(), player.getName().getString(), bonus, "ENCHANT_ANGLER_FORTUNE");
                SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.4f);
                player.sendOverlayMessage(Component.literal("✦ [낚시 행운] 보너스 +" + config.formatMoney(bonus) + " 획득!")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
            }
        }
    }

    public static boolean isAreaMining() {
        return RECURSING_AREA.get();
    }

    private static void tryAreaMine(ServerLevel serverLevel, ServerPlayer serverPlayer, BlockPos pos, ItemStack tool) {
        if (RECURSING_AREA.get() || serverPlayer.isShiftKeyDown() || tool.isEmpty()) {
            return;
        }
        if (!CustomEnchantHelper.hasEnchant(tool, CustomEnchantType.AREA_MINING)
                || !CustomEnchantToggleService.isEnabled(serverPlayer.getUUID(), CustomEnchantType.AREA_MINING)) {
            return;
        }

        Direction facing = getBreakPlaneNormal(serverPlayer);
        RECURSING_AREA.set(true);
        try {
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    if (a == 0 && b == 0) continue;
                    if (tool.isEmpty()) break;
                    BlockPos target = offsetOnPlane(pos, facing, a, b);
                    BlockState targetState = serverLevel.getBlockState(target);
                    if (targetState.isAir() || targetState.hasBlockEntity()) continue;
                    float hardness = targetState.getDestroySpeed(serverLevel, target);
                    if (hardness < 0 || hardness > 30.0f) continue; // allow ancient debris (30.0f), skip bedrock (-1) & obsidian (50.0f+)
                    if (!tool.isCorrectToolForDrops(targetState)) continue;

                    serverPlayer.gameMode.destroyBlock(target);
                }
            }
        } finally {
            RECURSING_AREA.set(false);
        }
    }

    private static Direction getBreakPlaneNormal(ServerPlayer player) {
        float pitch = player.getXRot();
        if (pitch > 50f) return Direction.DOWN;
        if (pitch < -50f) return Direction.UP;
        return player.getDirection();
    }

    private static BlockPos offsetOnPlane(BlockPos center, Direction normal, int a, int b) {
        return switch (normal.getAxis()) {
            case Y -> center.offset(a, 0, b);
            case X -> center.offset(0, a, b);
            case Z -> center.offset(a, b, 0);
        };
    }
}
