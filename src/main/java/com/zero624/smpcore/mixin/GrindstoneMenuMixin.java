package com.zero624.smpcore.mixin;

import com.zero624.smpcore.enchant.CustomEnchantHelper;
import com.zero624.smpcore.enchant.EnchantSecurityHelper;
import com.zero624.smpcore.enchant.EnchantValueHelper;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GrindstoneMenu.class)
public abstract class GrindstoneMenuMixin {

    @Inject(method = "removeNonCursesFrom", at = @At("RETURN"))
    private void smpcore$stripCustomEnchantsOnGrindstone(ItemStack stack, CallbackInfoReturnable<ItemStack> cir) {
        ItemStack result = cir.getReturnValue();
        if (result != null && !result.isEmpty()) {
            CustomEnchantHelper.clearAllEnchants(result);
            EnchantSecurityHelper.clearNonCurseApprovals(result);
            EnchantValueHelper.syncValueLore(result);
        }
    }

    @Inject(method = "computeResult", at = @At("RETURN"), cancellable = true)
    private void smpcore$allowPureCustomEnchantRemoval(ItemStack input, ItemStack additional, CallbackInfoReturnable<ItemStack> cir) {
        if (!cir.getReturnValue().isEmpty()) {
            return;
        }
        boolean hasInput = !input.isEmpty();
        boolean hasAdditional = !additional.isEmpty();
        if (hasInput == hasAdditional) {
            return; // either both empty or both present
        }
        ItemStack target = hasInput ? input : additional;
        if (CustomEnchantHelper.hasAnyEnchant(target)) {
            ItemStack cleaned = target.copy();
            CustomEnchantHelper.clearAllEnchants(cleaned);
            EnchantSecurityHelper.clearNonCurseApprovals(cleaned);
            EnchantValueHelper.syncValueLore(cleaned);
            cir.setReturnValue(cleaned);
        }
    }
}
