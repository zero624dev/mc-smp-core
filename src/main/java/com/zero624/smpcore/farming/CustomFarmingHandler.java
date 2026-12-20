package com.zero624.smpcore.farming;

import com.zero624.smpcore.enchant.CustomEnchantHelper;
import com.zero624.smpcore.enchant.CustomEnchantToggleService;
import com.zero624.smpcore.enchant.CustomEnchantType;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.Random;

public final class CustomFarmingHandler {
    private static final Random RANDOM = new Random();

    private record CropInfo(Item item, String koreanName) {}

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
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer sp)) return;
            if (sp.isCreative()) return;
            tryRollBonusCrop(serverLevel, sp, pos, state);
        });
    }

    public static void tryRollBonusCrop(ServerLevel serverLevel, ServerPlayer player, BlockPos pos, BlockState state) {
        CropInfo info = CROP_MAP.get(state.getBlock());
        if (info == null) return;
        if (!isMature(state)) return;

        boolean hasReplantEnchant = CustomEnchantHelper.hasEnchant(player.getMainHandItem(), CustomEnchantType.AUTO_REPLANT)
                && CustomEnchantToggleService.isEnabled(player.getUUID(), CustomEnchantType.AUTO_REPLANT);
        double goldenChance = hasReplantEnchant ? 0.04 : 0.025;
        double specialChance = hasReplantEnchant ? 0.17 : 0.12;

        double roll = RANDOM.nextDouble();
        CropGrade grade;
        if (roll < goldenChance) {
            grade = CropGrade.GOLDEN;
        } else if (roll < goldenChance + specialChance) {
            grade = CropGrade.SPECIAL;
        } else {
            return;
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
            player.sendOverlayMessage(Component.literal("★ 특상품 " + info.koreanName() + " 획득! (상점 2.5배)")
                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
        }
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
