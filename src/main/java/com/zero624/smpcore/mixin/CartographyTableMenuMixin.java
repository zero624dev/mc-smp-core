package com.zero624.smpcore.mixin;

import com.zero624.smpcore.item.SpecialItems;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CartographyTableMenu.class)
public abstract class CartographyTableMenuMixin extends AbstractContainerMenu {
    @Shadow
    @Final
    private ResultContainer resultContainer;

    protected CartographyTableMenuMixin(@Nullable MenuType<?> menuType, int containerId) {
        super(menuType, containerId);
    }

    @Inject(method = "setupResultSlot", at = @At("HEAD"), cancellable = true)
    private void smpcore$blockProtectedSpecialItemsInCartography(
            ItemStack map,
            ItemStack firstSlotStack,
            ItemStack resultOutput,
            CallbackInfo ci
    ) {
        if (SpecialItems.isProtectedSpecialItem(map) || SpecialItems.isProtectedSpecialItem(firstSlotStack)) {
            this.resultContainer.removeItemNoUpdate(2);
            this.broadcastChanges();
            ci.cancel();
        }
    }
}
