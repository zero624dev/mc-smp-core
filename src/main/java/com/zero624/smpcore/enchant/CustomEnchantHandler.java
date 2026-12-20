package com.zero624.smpcore.enchant;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.farming.CustomFarmingHandler;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;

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

    private CustomEnchantHandler() {}

    public static void register() {
        // Block vanilla Enchanting Table so players use /enhance gold sink
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (!level.isClientSide()
                    && SmpCoreMod.getConfig() != null
                    && SmpCoreMod.getConfig().blockVanillaEnchantingTable
                    && level.getBlockState(hitResult.getBlockPos()).is(Blocks.ENCHANTING_TABLE)) {
                if (hand == InteractionHand.MAIN_HAND && player instanceof ServerPlayer sp) {
                    sp.sendSystemMessage(Component.literal("[강화소] ")
                            .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                            .append(Component.literal("바닐라 마법 부여대는 비활성화되어 있습니다. ")
                                    .withStyle(ChatFormatting.RED))
                            .append(Component.literal("/enhance 명령어로 인챈트 강화소를 이용해 주세요!")
                                    .withStyle(ChatFormatting.YELLOW)));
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

            // 1. AUTO_SMELT on ores (respects toggle, Fortune & skips if Silk Touch is present)
            if (CustomEnchantHelper.hasEnchant(tool, CustomEnchantType.AUTO_SMELT)
                    && CustomEnchantToggleService.isEnabled(serverPlayer.getUUID(), CustomEnchantType.AUTO_SMELT)) {
                Item smelted = SMELT_MAP.get(state.getBlock());
                if (smelted != null && tool.isCorrectToolForDrops(state)) {
                    var enchRegistry = serverLevel.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
                    int silkTouch = enchRegistry.get(Enchantments.SILK_TOUCH)
                            .map(h -> EnchantmentHelper.getItemEnchantmentLevel(h, tool))
                            .orElse(0);
                    int fortune = enchRegistry.get(Enchantments.FORTUNE)
                            .map(h -> EnchantmentHelper.getItemEnchantmentLevel(h, tool))
                            .orElse(0);
                    if (silkTouch > 0 && (serverPlayer.isShiftKeyDown() || fortune == 0)) {
                        return true; // Silk Touch-only tools always keep Silk Touch; Silk+Fortune triggers Silk Touch while sneaking
                    }

                    boolean isCopper = state.is(Blocks.COPPER_ORE) || state.is(Blocks.DEEPSLATE_COPPER_ORE);
                    int baseCount = isCopper ? (2 + RANDOM.nextInt(4)) : 1; // copper: 2~5, iron/gold: 1
                    int multiplier = 1;
                    if (fortune > 0) {
                        // Vanilla ore Fortune formula: uniform in [0, fortune + 1], clamped to >= 1
                        multiplier = Math.max(1, RANDOM.nextInt(fortune + 2));
                    }
                    int dropCount = baseCount * multiplier;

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
                    return false;
                }
            }

            // 2. AUTO_REPLANT on crops (prevent breaking immature crops!)
            if (CustomEnchantHelper.hasEnchant(tool, CustomEnchantType.AUTO_REPLANT)
                    && CustomEnchantToggleService.isEnabled(serverPlayer.getUUID(), CustomEnchantType.AUTO_REPLANT)
                    && state.getBlock() instanceof CropBlock crop) {
                if (!crop.isMaxAge(state)) {
                    return false; // protect immature crop while holding Auto-Replant hoe
                }
                Block.dropResources(state, serverLevel, pos, blockEntity, serverPlayer, tool);
                CustomFarmingHandler.tryRollBonusCrop(serverLevel, serverPlayer, pos, state);
                serverLevel.setBlock(pos, crop.getStateForAge(0), Block.UPDATE_ALL);
                tool.hurtAndBreak(1, serverPlayer, EquipmentSlot.MAINHAND);
                return false;
            }

            return true;
        });

        // 3. AREA_MINING (3x3 mining when not sneaking)
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
                return;
            }
            if (RECURSING_AREA.get() || serverPlayer.isCreative() || serverPlayer.isShiftKeyDown()) {
                return;
            }
            ItemStack tool = serverPlayer.getMainHandItem();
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
                        BlockPos target = offsetOnPlane(pos, facing, a, b);
                        BlockState targetState = serverLevel.getBlockState(target);
                        if (targetState.isAir() || targetState.hasBlockEntity()) continue;
                        float hardness = targetState.getDestroySpeed(serverLevel, target);
                        if (hardness < 0 || hardness > 20.0f) continue; // skip bedrock/obsidian
                        if (!tool.isCorrectToolForDrops(targetState)) continue;

                        serverPlayer.gameMode.destroyBlock(target);
                    }
                }
            } finally {
                RECURSING_AREA.set(false);
            }
        });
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
