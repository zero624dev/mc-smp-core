package com.zero624.smpcore.mixin;

import com.zero624.smpcore.enchant.SilkTouchContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Block.class)
public abstract class BlockSilkTouchMixin {

    /**
     * When a tool has BOTH Silk Touch and Fortune:
     * - Ender Chest always keeps Silk Touch.
     * - Sneaking keeps Silk Touch.
     * - Standing strips Silk Touch so Fortune (and ore XP) works normally.
     * When a tool has ONLY Silk Touch (no Fortune), Silk Touch always works normally.
     */
    @ModifyVariable(
            method = "getDrops(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemInstance;)Ljava/util/List;",
            at = @At("HEAD"),
            argsOnly = true
    )
    private static ItemInstance smpcore$silkTouchOnlyWhileSneaking(
            ItemInstance tool,
            BlockState state,
            ServerLevel level,
            BlockPos pos,
            BlockEntity blockEntity,
            Entity entity
    ) {
        if (!(entity instanceof ServerPlayer player) || player.isShiftKeyDown()) {
            return tool;
        }
        if (state.is(Blocks.ENDER_CHEST)) {
            return tool;
        }
        if (!(tool instanceof ItemStack stack) || stack.isEmpty()) {
            return tool;
        }
        return stripSilkTouchIfFortunePresent(level, stack);
    }

    @ModifyVariable(
            method = "tryDropExperience",
            at = @At("HEAD"),
            argsOnly = true
    )
    private ItemStack smpcore$allowOreXpWhenSilkTouchSuppressed(
            ItemStack tool,
            ServerLevel level,
            BlockPos pos,
            ItemStack ignored,
            IntProvider xpRange
    ) {
        ServerPlayer player = SilkTouchContext.get();
        if (player == null || player.isShiftKeyDown() || tool.isEmpty()) {
            return tool;
        }
        return stripSilkTouchIfFortunePresent(level, tool);
    }

    private static ItemStack stripSilkTouchIfFortunePresent(ServerLevel level, ItemStack stack) {
        // Fast-exit: a tool cannot have BOTH Silk Touch and Fortune unless it has at least 2 enchantments
        ItemEnchantments enchants = stack.get(DataComponents.ENCHANTMENTS);
        if (enchants == null || enchants.size() < 2) {
            return stack;
        }
        var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var silkOpt = registry.get(Enchantments.SILK_TOUCH);
        var fortuneOpt = registry.get(Enchantments.FORTUNE);
        if (silkOpt.isEmpty() || fortuneOpt.isEmpty()) {
            return stack;
        }
        var silkHolder = silkOpt.get();
        var fortuneHolder = fortuneOpt.get();
        if (EnchantmentHelper.getItemEnchantmentLevel(silkHolder, stack) <= 0) {
            return stack;
        }
        if (EnchantmentHelper.getItemEnchantmentLevel(fortuneHolder, stack) <= 0) {
            return stack;
        }
        ItemStack copy = stack.copy();
        EnchantmentHelper.updateEnchantments(copy, mutable -> mutable.set(silkHolder, 0));
        return copy;
    }
}
