package com.zero624.smpcore.mixin;

import com.zero624.smpcore.SmpCoreMod;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Applies Guild v2.0 XP orb bonus (permanent Shared Wisdom perk + active Wisdom Guild Buff)
 * cleanly on orb pickup, using probabilistic fractional rounding so even 1-XP orbs scale accurately.
 */
@Mixin(ExperienceOrb.class)
public abstract class ExperienceOrbMixin {

    @ModifyArgs(
            method = "playerTouch",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/ExperienceOrb;repairPlayerItems(Lnet/minecraft/server/level/ServerPlayer;I)I"
            )
    )
    private void smpcore$applyGuildXpBonus(Args args) {
        ServerPlayer sp = args.get(0);
        int baseXp = args.get(1);
        if (sp == null || baseXp <= 0 || SmpCoreMod.getGuilds() == null) {
            return;
        }
        double bonusRate = SmpCoreMod.getGuilds().getXpOrbBonusRate(sp.getUUID());
        if (bonusRate <= 0.0) {
            return;
        }
        double scaled = baseXp * (1.0 + bonusRate);
        int floor = (int) Math.floor(scaled);
        double frac = scaled - floor;
        int finalXp = floor + (ThreadLocalRandom.current().nextDouble() < frac ? 1 : 0);
        args.set(1, Math.max(baseXp, finalXp));
    }
}
