package com.zero624.smpcore.mixin;

import com.zero624.smpcore.SmpCoreMod;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
public abstract class PlayerConsumeMixin {
    @Inject(method = "canEat", at = @At("HEAD"), cancellable = true)
    private void smpcore$allowGluttonyEat(boolean ignoreHunger, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof ServerPlayer sp
                && SmpCoreMod.getChallenges() != null
                && SmpCoreMod.getChallenges().isGluttonyActiveFor(sp)) {
            cir.setReturnValue(true);
        }
    }
}
