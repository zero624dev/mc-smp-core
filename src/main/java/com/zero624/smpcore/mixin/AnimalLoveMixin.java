package com.zero624.smpcore.mixin;

import com.zero624.smpcore.SmpCoreMod;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Animal.class)
public abstract class AnimalLoveMixin {

    @Inject(method = "setInLove", at = @At("TAIL"))
    private void smpcore$trackAnimalMatchmaker(@Nullable Player player, CallbackInfo ci) {
        if (player instanceof ServerPlayer sp && SmpCoreMod.getChallenges() != null) {
            SmpCoreMod.getChallenges().onAnimalBred(sp);
        }
    }
}
