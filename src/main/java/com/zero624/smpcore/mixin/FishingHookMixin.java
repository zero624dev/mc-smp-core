package com.zero624.smpcore.mixin;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.enchant.CustomEnchantHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FishingHook.class)
public abstract class FishingHookMixin {
    @Shadow
    private int nibble;

    @Shadow
    private int timeUntilLured;

    @Shadow
    private int timeUntilHooked;

    @Shadow
    @Final
    private int lureSpeed;

    @Shadow
    @Nullable
    private Entity hookedIn;

    @Shadow
    public abstract Player getPlayerOwner();

    @Unique
    private boolean smpcore$hadNibble = false;

    @Unique
    private boolean smpcore$wasRollingLure = false;

    /**
     * Fix vanilla Lure IV-VI (lureSpeed > 300):
     * Vanilla rolls Mth.nextInt(100, 600) - lureSpeed, which is ALWAYS <= 0 at Lure VI (lureSpeed = 600),
     * permanently breaking fishing rods so fish never bite. Replace the overcap roll with smooth bounded wait ranges:
     * Lure IV: 2.0-9.0s (40-180t), Lure V: 1.5-6.5s (30-130t), Lure VI+: 1.0-4.5s (20-90t).
     */
    @Inject(method = "catchingFish", at = @At("HEAD"))
    private void smpcore$captureIdleLureState(BlockPos pos, CallbackInfo ci) {
        this.smpcore$wasRollingLure = (this.lureSpeed > 300
                && this.nibble <= 0
                && this.timeUntilHooked <= 0
                && this.timeUntilLured <= 0);
    }

    @Inject(method = "catchingFish", at = @At("TAIL"))
    private void smpcore$fixOvercapLureWait(BlockPos pos, CallbackInfo ci) {
        if (!this.smpcore$wasRollingLure) {
            return;
        }
        this.smpcore$wasRollingLure = false;
        int extraLevels = (this.lureSpeed - 300) / 100; // 1 = Lure IV, 2 = Lure V, 3+ = Lure VI
        int minTicks;
        int maxTicks;
        if (extraLevels >= 3) {
            minTicks = 20;
            maxTicks = 90;
        } else if (extraLevels == 2) {
            minTicks = 30;
            maxTicks = 130;
        } else {
            minTicks = 40;
            maxTicks = 180;
        }
        this.timeUntilLured = Mth.nextInt(((Entity) (Object) this).getRandom(), minTicks, maxTicks);
    }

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
