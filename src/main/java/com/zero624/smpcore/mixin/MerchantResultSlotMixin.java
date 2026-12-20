package com.zero624.smpcore.mixin;

import com.zero624.smpcore.SmpCoreMod;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MerchantContainer;
import net.minecraft.world.inventory.MerchantResultSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MerchantResultSlot.class)
public abstract class MerchantResultSlotMixin {
    @Shadow
    @Final
    private MerchantContainer slots;

    @Inject(method = "onTake", at = @At("HEAD"))
    private void smpcore$trackVillagerTradeChallenge(Player player, ItemStack stack, CallbackInfo ci) {
        if (!(player instanceof ServerPlayer sp)) return;
        if (SmpCoreMod.getChallenges() == null) return;
        MerchantOffer offer = this.slots.getActiveOffer();
        if (offer == null || offer.isOutOfStock()) return;

        int emeralds = 0;
        ItemStack costA = offer.getCostA();
        ItemStack costB = offer.getCostB();
        if (costA.is(Items.EMERALD)) emeralds += costA.getCount();
        if (costB.is(Items.EMERALD)) emeralds += costB.getCount();
        if (emeralds <= 0) {
            ItemStack result = offer.getResult();
            if (result.is(Items.EMERALD)) {
                emeralds = result.getCount();
            } else if (stack.is(Items.EMERALD)) {
                emeralds = stack.getCount();
            }
        }
        SmpCoreMod.getChallenges().onVillagerTrade(sp, Math.max(1, emeralds));
    }
}
