package com.zero624.smpcore.mixin;

import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gives Quick Charge VI (Lv 6+) a real effect beyond Quick Charge V's 0-second charge cap:
 * automatically reloads the next arrow/rocket from inventory after firing with a brief 4-tick cooldown.
 */
@Mixin(CrossbowItem.class)
public abstract class CrossbowItemMixin {
    @Shadow
    private static boolean tryLoadProjectiles(LivingEntity shooter, ItemStack crossbow) {
        throw new AssertionError();
    }

    @Inject(method = "performShooting", at = @At("RETURN"))
    private void smpcore$quickChargeOvercapAutoReload(
            Level level,
            LivingEntity shooter,
            InteractionHand hand,
            ItemStack crossbow,
            float velocity,
            float inaccuracy,
            @Nullable LivingEntity target,
            CallbackInfo ci
    ) {
        if (level.isClientSide() || !(shooter instanceof ServerPlayer sp)) {
            return;
        }
        if (crossbow.isEmpty() || CrossbowItem.isCharged(crossbow)) {
            return;
        }
        var registry = sp.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        int quickCharge = registry.get(Enchantments.QUICK_CHARGE)
                .map(holder -> EnchantmentHelper.getItemEnchantmentLevel(holder, crossbow))
                .orElse(0);
        if (quickCharge < 6) {
            return;
        }
        if (tryLoadProjectiles(sp, crossbow)) {
            SoundHelper.play(sp, SoundEvents.CROSSBOW_LOADING_END.value(), 0.5f, 1.35f);
            sp.getCooldowns().addCooldown(crossbow, 4); // 0.2s semi-auto cadence
        }
    }
}
