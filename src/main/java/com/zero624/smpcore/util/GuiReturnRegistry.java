package com.zero624.smpcore.util;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Guarantees that items placed inside custom server GUIs are safely returned to the player
 * before player data is saved on disconnect or server shutdown (idempotent — no loss, no dupe).
 */
public final class GuiReturnRegistry {
    private static final Map<UUID, Runnable> ACTIVE_HANDLERS = new ConcurrentHashMap<>();

    private GuiReturnRegistry() {}

    public static void registerEvents() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            returnFor(handler.getPlayer().getUUID());
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (UUID id : ACTIVE_HANDLERS.keySet()) {
                returnFor(id);
            }
        });
    }

    public static void track(UUID playerId, Runnable returnAction) {
        ACTIVE_HANDLERS.put(playerId, returnAction);
    }

    public static void untrack(UUID playerId, Runnable returnAction) {
        ACTIVE_HANDLERS.remove(playerId, returnAction);
    }

    public static void returnFor(UUID playerId) {
        Runnable action = ACTIVE_HANDLERS.remove(playerId);
        if (action != null) {
            action.run();
        }
    }

    public static void returnContainerToPlayer(ServerPlayer player, Container container) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.removeItemNoUpdate(i);
            if (!stack.isEmpty()) {
                if (!player.getInventory().add(stack)) {
                    player.level().addFreshEntity(new ItemEntity(
                            player.level(),
                            player.getX(),
                            player.getY() + 0.5,
                            player.getZ(),
                            stack
                    ));
                }
            }
        }
    }
}
