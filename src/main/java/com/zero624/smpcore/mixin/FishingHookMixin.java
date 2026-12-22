package com.zero624.smpcore.mixin;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.enchant.CustomEnchantHandler;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FishingHook.class)
public abstract class FishingHookMixin {
    @Shadow
    private int nibble;

    @Shadow
    @Nullable
    private Entity hookedIn;

    @Shadow
    public abstract Player getPlayerOwner();

    @Unique
    private boolean smpcore$hadNibble = false;

    @Inject(method = "pullEntity", at = @At("HEAD"))
    private void smpcore$onPullEntity(Entity entity, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        Player owner = this.getPlayerOwner();
        if (owner instanceof ServerPlayer sp && SmpCoreMod.getChallenges() != null) {
            SmpCoreMod.getChallenges().onHumanFishingPull(sp, entity);
        }
    }

    @Inject(method = "retrieve", at = @At("HEAD"))
    private void smpcore$captureNibble(ItemStack rod, CallbackInfoReturnable<Integer> cir) {
        this.smpcore$hadNibble = (this.hookedIn == null && this.nibble > 0);
    }

    @Inject(method = "retrieve", at = @At("RETURN"))
    private void smpcore$onFishCaught(ItemStack rod, CallbackInfoReturnable<Integer> cir) {
        if (!this.smpcore$hadNibble) {
            return;
        }
        this.smpcore$hadNibble = false;
        if (cir.getReturnValue() <= 0) {
            return;
        }
        Player owner = this.getPlayerOwner();
        if (owner instanceof ServerPlayer sp) {
            CustomEnchantHandler.onPlayerFishCatch(sp, rod);
            if (SmpCoreMod.getChallenges() != null) {
                SmpCoreMod.getChallenges().onPlayerFishCatch(sp);
            }
            if (SmpCoreMod.getServerGoals() != null) {
                SmpCoreMod.getServerGoals().onPlayerFishCatch(sp);
            }
            if (SmpCoreMod.getQuests() != null) {
                SmpCoreMod.getQuests().onFishCaught(sp);
            }
        }
    }
}
