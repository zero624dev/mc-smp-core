package com.zero624.smpcore.mixin;

import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Uncaps overcap combat enchantments cleanly on the server:
 * 1. Protection / Fire / Blast / Projectile Protection / Feather Falling (EPF > 20):
 *    Vanilla hard-clamps EPF at 20 (80% reduction). Above 20 EPF, smoothly scale with
 *    diminishing returns approaching 92% reduction so Prot VI-VIII & Feather Falling VI-VIII
 *    stay meaningful without ever granting 100% invincibility.
 * 2. Breach > 6 (Lv 7-8):
 *    Vanilla Breach hits 100% armor ignore by Lv 6 (-0.90 vs max 0.80 armor ratio).
 *    Levels above 6 grant +6% armor-shred bonus damage per level against armored targets.
 */
@Mixin(CombatRules.class)
public abstract class CombatRulesMixin {

    @Inject(method = "getDamageAfterMagicAbsorb", at = @At("HEAD"), cancellable = true)
    private static void smpcore$uncapProtectionOver20(float damage, float enchantModifiers, CallbackInfoReturnable<Float> cir) {
        if (enchantModifiers <= 20.0f) {
            return; // Keep exact vanilla formula up to 20 EPF (80% reduction)
        }
        double extra = enchantModifiers - 20.0;
        // 20 EPF -> 0.20x dmg (80.0%), 24 -> 0.159x (84.1%), 28 -> 0.132x (86.8%), 32 -> 0.114x (88.6%), 40 -> 0.095x (90.5%)
        double multiplier = 0.08 + 0.12 * Math.pow(0.90, extra);
        cir.setReturnValue((float) (damage * multiplier));
    }

    @Inject(method = "getDamageAfterAbsorb", at = @At("RETURN"), cancellable = true)
    private static void smpcore$breachOvercapShred(
            LivingEntity victim,
            float damage,
            DamageSource source,
            float armorValue,
            float armorToughness,
            CallbackInfoReturnable<Float> cir
    ) {
        if (armorValue <= 0.0f || !(victim.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        ItemStack weapon = source.getWeaponItem();
        if (weapon == null || weapon.isEmpty()) {
            return;
        }
        var registry = serverLevel.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        int breachLevel = registry.get(Enchantments.BREACH)
                .map(holder -> EnchantmentHelper.getItemEnchantmentLevel(holder, weapon))
                .orElse(0);
        if (breachLevel > 6) {
            float bonusMult = 1.0f + 0.06f * (breachLevel - 6); // Lv 7: +6%, Lv 8: +12%
            cir.setReturnValue(cir.getReturnValue() * bonusMult);
        }
    }
}
