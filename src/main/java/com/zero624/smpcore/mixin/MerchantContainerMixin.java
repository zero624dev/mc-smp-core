package com.zero624.smpcore.mixin;

import com.zero624.smpcore.item.SpecialItems;
import net.minecraft.core.NonNullList;
import net.minecraft.world.inventory.MerchantContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MerchantContainer.class)
public abstract class MerchantContainerMixin {
    @Shadow
    @Final
    private NonNullList<ItemStack> itemStacks;

    @Shadow
    @Nullable
    private MerchantOffer activeOffer;

    @Shadow
    public abstract void setItem(int slot, ItemStack stack);

    @Inject(method = "updateSellItem", at = @At("HEAD"), cancellable = true)
    private void smpcore$blockProtectedSpecialItemsInVillagerTrade(CallbackInfo ci) {
        if (SpecialItems.isProtectedSpecialItem(this.itemStacks.get(0))
                || SpecialItems.isProtectedSpecialItem(this.itemStacks.get(1))) {
            this.activeOffer = null;
            this.setItem(2, ItemStack.EMPTY);
            ci.cancel();
        }
    }
}
