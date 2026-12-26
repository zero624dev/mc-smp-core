package com.zero624.smpcore.enchant;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.util.SoundHelper;
import com.zero624.smpcore.util.XpHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Aether Boost (에테르 부스트) custom Elytra enchant handler:
 * - Hold Shift while fall-flying with an enchanted Elytra to continuously accelerate
 *   along your look direction by spending raw XP points.
 * - No gameplay cooldown and zero extra Elytra durability loss.
 * - Soft-capped near firework cruise speed so long flights feel smooth without breaking chunk loading.
 */
public final class AetherBoostHandler {
    private static final int LOW_XP_NOTICE_INTERVAL_TICKS = 30; // 1.5s throttle
    private static final int SOUND_INTERVAL_TICKS = 8;          // 0.4s subtle hum while held
    private static final double MAX_PRESERVED_DIVE_SPEED = 2.2;

    private static final class BoostState {
        int lastPulseTick = Integer.MIN_VALUE / 2;
        int lastSoundTick = Integer.MIN_VALUE / 2;
        int lastLowXpNoticeTick = Integer.MIN_VALUE / 2;
        Vec3 lastSentVel = null;
    }

    private static final Map<UUID, BoostState> STATES = new ConcurrentHashMap<>();

    private AetherBoostHandler() {}

    public static void onPlayerDisconnect(UUID uuid) {
        STATES.remove(uuid);
    }

    public static void tick(MinecraftServer server) {
        SmpConfig config = SmpCoreMod.getConfig();
        if (config == null || !config.aetherBoostEnabled) {
            return;
        }

        int nowTick = server.getTickCount();
        int pulseTicks = Math.max(1, config.aetherBoostPulseTicks);
        int xpCost = Math.max(0, config.aetherBoostXpPerPulse);
        double targetSpeed = Math.max(0.2, Math.min(2.5, config.aetherBoostTargetSpeed));
        double accel = Math.max(0.05, Math.min(1.0, config.aetherBoostAccelFactor));

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isAlive() || player.isRemoved() || player.isSpectator()) {
                continue;
            }

            UUID id = player.getUUID();
            if (!player.isFallFlying() || player.isInWater() || player.isInLava()) {
                BoostState existing = STATES.get(id);
                if (existing != null) {
                    existing.lastSentVel = null;
                }
                continue;
            }

            Input input = player.getLastClientInput();
            boolean shiftHeld = (input != null && input.shift()) || player.isShiftKeyDown();
            if (!shiftHeld) {
                BoostState existing = STATES.get(id);
                if (existing != null) {
                    existing.lastSentVel = null;
                }
                continue;
            }

            ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
            if (!chest.is(Items.ELYTRA)
                    || !CustomEnchantHelper.hasEnchant(chest, CustomEnchantType.AETHER_BOOST)
                    || !CustomEnchantToggleService.isEnabled(id, CustomEnchantType.AETHER_BOOST)) {
                continue;
            }

            BoostState state = STATES.computeIfAbsent(id, k -> new BoostState());
            if (nowTick - state.lastPulseTick < pulseTicks) {
                continue;
            }

            // Deduct raw XP points (skip cost in Creative so admins can test freely)
            if (!player.isCreative() && xpCost > 0) {
                if (!XpHelper.consumeXpPoints(player, xpCost)) {
                    state.lastSentVel = null;
                    if (nowTick - state.lastLowXpNoticeTick >= LOW_XP_NOTICE_INTERVAL_TICKS) {
                        state.lastLowXpNoticeTick = nowTick;
                        int remaining = XpHelper.getTotalXpPoints(player);
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.35f, 1.1f);
                        player.sendOverlayMessage(Component.literal("[에테르 부스트] 경험치가 부족합니다! (보유: "
                                        + String.format("%,d", remaining) + " XP)")
                                .withStyle(ChatFormatting.RED));
                    }
                    continue;
                }
            }

            Vec3 look = player.getLookAngle();
            Vec3 knownVel = player.getKnownMovement();
            boolean continuing = (nowTick - state.lastPulseTick) <= (pulseTicks + 3) && state.lastSentVel != null;

            Vec3 baseVel = knownVel;
            if (continuing) {
                // Smoothly guard against RTT lag snapping velocity backward during initial ramp-up,
                // while still respecting collisions/stalls when client speed drops near zero.
                Vec3 predicted = state.lastSentVel.scale(0.95);
                if (knownVel.lengthSqr() >= 0.04 && predicted.lengthSqr() > knownVel.lengthSqr()) {
                    baseVel = knownVel.lerp(predicted, 0.5);
                }
            }

            double currentSpeed = baseVel.length();
            Vec3 nextVel;
            if (currentSpeed > targetSpeed && baseVel.dot(look) > targetSpeed * 0.7) {
                // Already moving faster than cruise speed (e.g., pulling out of a dive):
                // preserve momentum without braking while gently steering toward look direction.
                double keptSpeed = Math.min(currentSpeed, MAX_PRESERVED_DIVE_SPEED);
                nextVel = baseVel.lerp(look.scale(keptSpeed), accel * 0.6);
            } else {
                nextVel = baseVel.lerp(look.scale(targetSpeed), accel);
            }

            if (!Double.isFinite(nextVel.x) || !Double.isFinite(nextVel.y) || !Double.isFinite(nextVel.z)) {
                continue;
            }

            player.setDeltaMovement(nextVel);
            player.syncVelocity = true;
            state.lastPulseTick = nowTick;
            state.lastSentVel = nextVel;

            // Ethereal exhaust particles spawned slightly behind the player to keep first-person view clear
            if (player.level() instanceof ServerLevel serverLevel) {
                double px = player.getX() - look.x * 0.7;
                double py = player.getY() + 0.4 - look.y * 0.5;
                double pz = player.getZ() - look.z * 0.7;
                serverLevel.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, px, py, pz, 2, 0.14, 0.14, 0.14, 0.02);
                serverLevel.sendParticles(ParticleTypes.END_ROD, px, py, pz, 1, 0.08, 0.08, 0.08, 0.02);
            }

            // Subtle audio feedback (gentle chime on ignition, soft wind hum while sustained)
            if (!continuing) {
                SoundHelper.play(player, SoundEvents.AMETHYST_BLOCK_CHIME, 0.28f, 1.45f);
                SoundHelper.play(player, SoundEvents.BREEZE_IDLE_AIR, 0.24f, 1.35f);
                state.lastSoundTick = nowTick;
            } else if (nowTick - state.lastSoundTick >= SOUND_INTERVAL_TICKS) {
                float pitch = 1.3f + player.getRandom().nextFloat() * 0.2f;
                SoundHelper.play(player, SoundEvents.BREEZE_IDLE_AIR, 0.20f, pitch);
                state.lastSoundTick = nowTick;
            }
        }
    }
}
