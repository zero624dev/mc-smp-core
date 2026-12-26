package com.zero624.smpcore.farming;

import com.zero624.smpcore.enchant.CustomEnchantHelper;
import com.zero624.smpcore.enchant.CustomEnchantToggleService;
import com.zero624.smpcore.enchant.CustomEnchantType;
import com.zero624.smpcore.util.SoundHelper;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.AttachedStemBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CartographyTableBlock;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.GrindstoneBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.LoomBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.SmithingTableBlock;
import net.minecraft.world.level.block.StonecutterBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class CustomFarmingHandler {
    private static final Random RANDOM = new Random();

    private record CropInfo(Item item, String koreanName) {}
    private record DimPos(String dim, BlockPos pos) {}

    // Tracks pumpkins/melons confirmed to have an attached stem BEFORE the block is removed
    private static final Set<DimPos> STEM_ATTACHED_GOURDS = ConcurrentHashMap.newKeySet();

    private static final Map<Block, CropInfo> CROP_MAP = Map.of(
            Blocks.WHEAT, new CropInfo(Items.WHEAT, "밀"),
            Blocks.CARROTS, new CropInfo(Items.CARROT, "당근"),
            Blocks.POTATOES, new CropInfo(Items.POTATO, "감자"),
            Blocks.BEETROOTS, new CropInfo(Items.BEETROOT, "비트"),
            Blocks.NETHER_WART, new CropInfo(Items.NETHER_WART, "네더 사마귀"),
            Blocks.COCOA, new CropInfo(Items.COCOA_BEANS, "코코아 콩"),
            Blocks.PUMPKIN, new CropInfo(Items.PUMPKIN, "호박"),
            Blocks.MELON, new CropInfo(Items.MELON_SLICE, "수박 조각")
    );

    private CustomFarmingHandler() {}

    public static void register() {
        // Prevent accidental planting/placing/composting of Special/Golden graded crops while allowing chest/door interactions
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (level.isClientSide() || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            ItemStack held = sp.getItemInHand(hand);
            CropGrade grade = CropGrade.fromStack(held);
            if (grade == CropGrade.NORMAL) {
                return InteractionResult.PASS;
            }
            BlockPos hitPos = hitResult.getBlockPos();
            BlockState clicked = level.getBlockState(hitPos);
            if (clicked.is(Blocks.COMPOSTER)) {
                sp.sendOverlayMessage(Component.literal("[커스텀 농사] 특상품/황금 작물은 퇴비통에 넣을 수 없습니다! (/shop 판매 전용)")
                        .withStyle(ChatFormatting.YELLOW));
                return InteractionResult.FAIL;
            }
            if (!(held.getItem() instanceof BlockItem)) {
                return InteractionResult.PASS;
            }
            if (held.is(Items.CARROT) || held.is(Items.POTATO)) {
                if (clicked.is(Blocks.FARMLAND)) {
                    sp.sendOverlayMessage(Component.literal("[커스텀 농사] 특상품/황금 작물은 심을 수 없습니다! (/shop 판매 전용)")
                            .withStyle(ChatFormatting.YELLOW));
                    return InteractionResult.FAIL;
                }
                return InteractionResult.PASS;
            }
            if (held.is(Items.NETHER_WART)) {
                if (clicked.is(Blocks.SOUL_SAND)) {
                    sp.sendOverlayMessage(Component.literal("[커스텀 농사] 특상품/황금 작물은 심을 수 없습니다! (/shop 판매 전용)")
                            .withStyle(ChatFormatting.YELLOW));
                    return InteractionResult.FAIL;
                }
                return InteractionResult.PASS;
            }
            if (held.is(Items.COCOA_BEANS)) {
                if (clicked.is(BlockTags.JUNGLE_LOGS)) {
                    sp.sendOverlayMessage(Component.literal("[커스텀 농사] 특상품/황금 작물은 심을 수 없습니다! (/shop 판매 전용)")
                            .withStyle(ChatFormatting.YELLOW));
                    return InteractionResult.FAIL;
                }
                return InteractionResult.PASS;
            }
            // Other placeable graded crops (e.g., Pumpkin): allow interacting with containers/doors/workstations when not sneaking
            if (!sp.isShiftKeyDown() && isInteractiveBlock(clicked)) {
                return InteractionResult.PASS;
            }
            sp.sendOverlayMessage(Component.literal("[커스텀 농사] 특상품/황금 작물은 설치하거나 심을 수 없습니다! (/shop 판매 전용)")
                    .withStyle(ChatFormatting.YELLOW));
            return InteractionResult.FAIL;
        });

        // Check stem attachment BEFORE block removal (breaking a gourd detaches its stem before AFTER fires)
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
            if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer sp)) return true;
            if (sp.isCreative()) return true;
            if ((state.is(Blocks.PUMPKIN) || state.is(Blocks.MELON)) && hasAttachedStem(serverLevel, pos, state)) {
                STEM_ATTACHED_GOURDS.add(new DimPos(serverLevel.dimension().identifier().toString(), pos.immutable()));
            }
            return true;
        });

        PlayerBlockBreakEvents.CANCELED.register((level, player, pos, state, blockEntity) -> {
            if (level instanceof ServerLevel serverLevel) {
                STEM_ATTACHED_GOURDS.remove(new DimPos(serverLevel.dimension().identifier().toString(), pos));
            }
        });

        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer sp)) return;
            DimPos key = new DimPos(serverLevel.dimension().identifier().toString(), pos);
            boolean stemAttached = STEM_ATTACHED_GOURDS.remove(key);
            if (sp.isCreative()) return;

            if (state.is(Blocks.PUMPKIN) || state.is(Blocks.MELON)) {
                if (!stemAttached) return; // Block place-and-break infinite golden pumpkin/melon exploit
            }
            tryRollBonusCrop(serverLevel, sp, pos, state);
        });
    }

    private static boolean hasAttachedStem(ServerLevel level, BlockPos gourdPos, BlockState gourdState) {
        Block expectedStem = gourdState.is(Blocks.PUMPKIN) ? Blocks.ATTACHED_PUMPKIN_STEM : Blocks.ATTACHED_MELON_STEM;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos neighborPos = gourdPos.relative(dir);
            BlockState neighbor = level.getBlockState(neighborPos);
            if (neighbor.is(expectedStem) && neighbor.hasProperty(AttachedStemBlock.FACING)) {
                // Stem's FACING points FROM the stem TOWARD the gourd (opposite of dir)
                if (neighbor.getValue(AttachedStemBlock.FACING) == dir.getOpposite()) {
                    return true;
                }
            }
        }
        return false;
    }

    public static void tryRollBonusCrop(ServerLevel serverLevel, ServerPlayer player, BlockPos pos, BlockState state) {
        CropInfo info = CROP_MAP.get(state.getBlock());
        if (info == null) return;
        if (!isMature(state)) return;

        boolean hasReplantEnchant = CustomEnchantHelper.hasEnchant(player.getMainHandItem(), CustomEnchantType.AUTO_REPLANT)
                && CustomEnchantToggleService.isEnabled(player.getUUID(), CustomEnchantType.AUTO_REPLANT);
        double farmLuckMult = (com.zero624.smpcore.SmpCoreMod.getServerGoals() != null)
                ? com.zero624.smpcore.SmpCoreMod.getServerGoals().getFarmLuckMultiplier()
                : 1.0;
        double goldenChance = (hasReplantEnchant ? 0.04 : 0.025) * farmLuckMult;
        double specialChance = (hasReplantEnchant ? 0.17 : 0.12) * farmLuckMult;

        double roll = RANDOM.nextDouble();
        CropGrade grade;
        if (roll < goldenChance) {
            grade = CropGrade.GOLDEN;
        } else if (roll < goldenChance + specialChance) {
            grade = CropGrade.SPECIAL;
        } else {
            return;
        }

        if (com.zero624.smpcore.SmpCoreMod.getQuests() != null) {
            com.zero624.smpcore.SmpCoreMod.getQuests().onGradedCropHarvested(player);
        }
        if (com.zero624.smpcore.SmpCoreMod.getChallenges() != null) {
            com.zero624.smpcore.SmpCoreMod.getChallenges().onCustomCropHarvest(player, grade);
        }

        ItemStack bonus = grade.createCropStack(info.item(), info.koreanName());
        serverLevel.addFreshEntity(new ItemEntity(
                serverLevel,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                bonus
        ));

        if (grade == CropGrade.GOLDEN) {
            SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.4f);
            player.sendSystemMessage(Component.literal("[커스텀 농사] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("★★ 황금 " + info.koreanName() + " 수확! (상점 6배 가격)")
                            .withStyle(ChatFormatting.YELLOW)));
        } else {
            SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.5f, 1.3f);
            player.sendOverlayMessage(Component.literal("✦ [커스텀 농사] 특상품 " + info.koreanName() + " 획득! (상점 2.5배)")
                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
        }
    }

    private static boolean isInteractiveBlock(BlockState state) {
        if (state.hasBlockEntity()) return true;
        Block b = state.getBlock();
        return b instanceof DoorBlock
                || b instanceof TrapDoorBlock
                || b instanceof FenceGateBlock
                || b instanceof ButtonBlock
                || b instanceof LeverBlock
                || b instanceof CraftingTableBlock
                || b instanceof AnvilBlock
                || b instanceof GrindstoneBlock
                || b instanceof LoomBlock
                || b instanceof StonecutterBlock
                || b instanceof CartographyTableBlock
                || b instanceof SmithingTableBlock
                || b instanceof BedBlock;
    }

    private static boolean isMature(BlockState state) {
        if (state.getBlock() instanceof CropBlock crop) {
            return crop.isMaxAge(state);
        }
        if (state.getBlock() instanceof NetherWartBlock) {
            return state.getValue(NetherWartBlock.AGE) >= 3;
        }
        if (state.getBlock() instanceof CocoaBlock) {
            return state.getValue(CocoaBlock.AGE) >= 2;
        }
        return state.is(Blocks.PUMPKIN) || state.is(Blocks.MELON);
    }
}
