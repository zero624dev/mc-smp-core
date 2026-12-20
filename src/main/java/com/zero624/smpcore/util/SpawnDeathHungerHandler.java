package com.zero624.smpcore.util;

import com.zero624.smpcore.SmpCoreMod;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Prevents hunger/saturation from resetting to full when a player dies near their spawn point
 * (including a personal bed / respawn anchor spawn) to prevent cheap suicide-refill abuse.
 */
public final class SpawnDeathHungerHandler {
    private record SavedHunger(int foodLevel, float saturation) {}

    private static final Map<UUID, SavedHunger> SAVED = new ConcurrentHashMap<>();

    private SpawnDeathHungerHandler() {}

    public static void register() {
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity instanceof ServerPlayer sp)) return;
            double radius = (SmpCoreMod.getConfig() != null)
                    ? SmpCoreMod.getConfig().spawnDeathHungerKeepRadius
                    : 32.0;
            if (radius <= 0.0) return;

            if (isNearAnySpawn(sp, radius)) {
                SAVED.put(sp.getUUID(), new SavedHunger(
                        sp.getFoodData().getFoodLevel(),
                        sp.getFoodData().getSaturationLevel()
                ));
            }
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (alive) return;
            SavedHunger saved = SAVED.remove(newPlayer.getUUID());
            if (saved != null) {
                newPlayer.getFoodData().setFoodLevel(saved.foodLevel());
                newPlayer.getFoodData().setSaturation(saved.saturation());
                newPlayer.sendSystemMessage(Component.literal("[안내] 스폰 인근 사망으로 배고픔 수치가 초기화되지 않았습니다.")
                        .withStyle(ChatFormatting.GRAY));
            }
        });
    }

    private static boolean isNearAnySpawn(ServerPlayer sp, double radius) {
        double radiusSq = radius * radius;
        ResourceKey<Level> currentDim = sp.level().dimension();

        // Check world spawn (overworld)
        ServerLevel overworld = sp.level().getServer().overworld();
        if (currentDim.equals(overworld.dimension())) {
            BlockPos worldSpawn = overworld.getRespawnData().pos();
            if (sp.distanceToSqr(worldSpawn.getX() + 0.5, worldSpawn.getY(), worldSpawn.getZ() + 0.5) <= radiusSq) {
                return true;
            }
        }

        // Check personal spawn (bed / respawn anchor)
        ServerPlayer.RespawnConfig rc = sp.getRespawnConfig();
        if (rc != null && currentDim.equals(rc.respawnData().dimension())) {
            BlockPos bedPos = rc.respawnData().pos();
            if (sp.distanceToSqr(bedPos.getX() + 0.5, bedPos.getY(), bedPos.getZ() + 0.5) <= radiusSq) {
                return true;
            }
        }

        return false;
    }
}
