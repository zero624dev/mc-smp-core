package com.zero624.smpcore.mixin;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.challenge.ChallengeService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

@Mixin(ServerPlayer.class)
public abstract class ServerPlayerTeleportMixin {
    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FFZ)Z", at = @At("RETURN"))
    private void smpcore$onTeleportLevel(
            ServerLevel level, double x, double y, double z, Set<Relative> relatives, float yaw, float pitch, boolean resetCamera,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (Boolean.TRUE.equals(cir.getReturnValue()) && SmpCoreMod.getChallenges() != null) {
            SmpCoreMod.getChallenges().onPlayerTeleported((ServerPlayer) (Object) this);
        }
    }

    @Inject(method = "teleportTo(DDD)V", at = @At("TAIL"))
    private void smpcore$onTeleportPos(double x, double y, double z, CallbackInfo ci) {
        if (SmpCoreMod.getChallenges() != null) {
            SmpCoreMod.getChallenges().onPlayerTeleported((ServerPlayer) (Object) this);
        }
    }

    @Inject(method = "teleport(Lnet/minecraft/world/level/portal/TeleportTransition;)Lnet/minecraft/server/level/ServerPlayer;", at = @At("RETURN"))
    private void smpcore$onTeleportTransition(TeleportTransition transition, CallbackInfoReturnable<ServerPlayer> cir) {
        ServerPlayer sp = cir.getReturnValue();
        if (sp != null && SmpCoreMod.getChallenges() != null) {
            SmpCoreMod.getChallenges().onPlayerTeleported(sp);
        }
    }

    @Inject(method = "drop(Z)V", at = @At("HEAD"), cancellable = true)
    private void smpcore$blockBombDropKey(boolean dropAll, CallbackInfo ci) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        if (ChallengeService.isBombTag(self.getInventory().getSelectedItem())) {
            self.inventoryMenu.broadcastFullState();
            ci.cancel();
        }
    }

    @Inject(method = "drop(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;)Lnet/minecraft/world/entity/item/ItemEntity;", at = @At("HEAD"), cancellable = true)
    private void smpcore$blockBombDropStack(ItemStack stack, boolean throwRandomly, Prediction prediction, CallbackInfoReturnable<ItemEntity> cir) {
        if (ChallengeService.isBombTag(stack)) {
            cir.setReturnValue(null);
        }
    }
}
