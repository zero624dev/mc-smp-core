package com.zero624.smpcore.enchant;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * Uncaps movement-attribute enchants whose vanilla attributes hard-clamp at 1.0 on vanilla clients:
 * - Depth Strider IV-VI (WATER_MOVEMENT_EFFICIENCY clamps at 1.0 by Lv 3):
 *   Applies a transient MOVEMENT_SPEED bonus while in water (+18% per level above 3),
 *   which vanilla's LivingEntity.travelInWater() uses directly via getSpeed().
 * - Swift Sneak VI (SNEAKING_SPEED clamps at 1.0 by Lv 5):
 *   Applies a transient MOVEMENT_SPEED bonus while crouching (+15% per level above 5).
 */
public final class OvercapEnchantHandler {
    private static final Identifier DEPTH_STRIDER_ID = Identifier.fromNamespaceAndPath("smpcore", "overcap_depth_strider");
    private static final Identifier SWIFT_SNEAK_ID = Identifier.fromNamespaceAndPath("smpcore", "overcap_swift_sneak");

    private OvercapEnchantHandler() {}

    public static void tick(MinecraftServer server) {
        var registry = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var depthStriderHolder = registry.get(Enchantments.DEPTH_STRIDER).orElse(null);
        var swiftSneakHolder = registry.get(Enchantments.SWIFT_SNEAK).orElse(null);

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            AttributeInstance moveSpeed = player.getAttribute(Attributes.MOVEMENT_SPEED);
            if (moveSpeed == null) {
                continue;
            }

            if (!player.isAlive() || player.isRemoved() || player.isSpectator()) {
                clearModifier(moveSpeed, DEPTH_STRIDER_ID);
                clearModifier(moveSpeed, SWIFT_SNEAK_ID);
                continue;
            }

            // 1. Depth Strider IV-VI (+18% underwater speed per level above 3)
            double depthBonus = 0.0;
            if (depthStriderHolder != null && player.isInWater()) {
                ItemStack boots = player.getItemBySlot(EquipmentSlot.FEET);
                if (!boots.isEmpty()) {
                    int lvl = EnchantmentHelper.getItemEnchantmentLevel(depthStriderHolder, boots);
                    if (lvl > 3) {
                        depthBonus = 0.18 * (lvl - 3); // Lv 4: +18%, Lv 5: +36%, Lv 6: +54%
                    }
                }
            }
            syncModifier(moveSpeed, DEPTH_STRIDER_ID, depthBonus);

            // 2. Swift Sneak VI (+15% speed while crouching per level above 5)
            double sneakBonus = 0.0;
            if (swiftSneakHolder != null && player.isCrouching()) {
                ItemStack legs = player.getItemBySlot(EquipmentSlot.LEGS);
                if (!legs.isEmpty()) {
                    int lvl = EnchantmentHelper.getItemEnchantmentLevel(swiftSneakHolder, legs);
                    if (lvl > 5) {
                        sneakBonus = 0.15 * (lvl - 5); // Lv 6: +15%
                    }
                }
            }
            syncModifier(moveSpeed, SWIFT_SNEAK_ID, sneakBonus);
        }
    }

    private static void syncModifier(AttributeInstance attr, Identifier id, double desired) {
        AttributeModifier existing = attr.getModifier(id);
        if (desired <= 0.0) {
            if (existing != null) {
                attr.removeModifier(id);
            }
            return;
        }
        if (existing != null && Math.abs(existing.amount() - desired) < 1e-6) {
            return; // Already synchronized — zero packet traffic
        }
        attr.addOrUpdateTransientModifier(
                new AttributeModifier(id, desired, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        );
    }

    private static void clearModifier(AttributeInstance attr, Identifier id) {
        if (attr.getModifier(id) != null) {
            attr.removeModifier(id);
        }
    }
}
