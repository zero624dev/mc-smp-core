package com.zero624.smpcore.util;

import com.zero624.smpcore.item.SpecialItemHandlers;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Guarantees that items placed inside custom server GUIs are safely returned to the player
 * before player data is saved on disconnect, death, or server shutdown (idempotent — no loss, no dupe).
 */
public final class GuiReturnRegistry {
    private static final Map<UUID, Set<Runnable>> ACTIVE_HANDLERS = new ConcurrentHashMap<>();

    private GuiReturnRegistry() {}

    public static void registerEvents() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            returnFor(handler.getPlayer().getUUID());
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (UUID id : new ArrayList<>(ACTIVE_HANDLERS.keySet())) {
                returnFor(id);
            }
        });
    }

    public static void track(UUID playerId, Runnable returnAction) {
        ACTIVE_HANDLERS.computeIfAbsent(playerId, k -> ConcurrentHashMap.newKeySet()).add(returnAction);
    }

    public static void untrack(UUID playerId, Runnable returnAction) {
        Set<Runnable> set = ACTIVE_HANDLERS.get(playerId);
        if (set != null) {
            set.remove(returnAction);
            if (set.isEmpty()) {
                ACTIVE_HANDLERS.remove(playerId, set);
            }
        }
    }

    public static void returnFor(UUID playerId) {
        Set<Runnable> set = ACTIVE_HANDLERS.remove(playerId);
        if (set != null) {
            List<Runnable> actions = new ArrayList<>(set);
            for (Runnable action : actions) {
                action.run();
            }
        }
    }

    public static void returnContainerToPlayer(ServerPlayer player, Container container) {
        boolean droppedAny = false;
        boolean playerDead = !player.isAlive() || player.isRemoved();
        boolean keepInventoryRule = Boolean.TRUE.equals(player.level().getGameRules().get(GameRules.KEEP_INVENTORY));

        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.removeItemNoUpdate(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (playerDead) {
                if (keepInventoryRule && !player.isRemoved()) {
                    // keepInventory is true and oldPlayer is not yet removed: ServerPlayer.restoreFrom copies inventory to respawned player
                    if (!player.getInventory().add(stack)) {
                        dropAtPlayer(player, stack);
                        droppedAny = true;
                    }
                } else if (!SpecialItemHandlers.appendToPendingKeepInv(player, stack)) {
                    // Never insert into a dead ServerPlayer's inventory without keepInventory (it gets discarded on respawn!)
                    dropAtPlayer(player, stack);
                    droppedAny = true;
                }
            } else {
                if (!player.getInventory().add(stack)) {
                    dropAtPlayer(player, stack);
                    droppedAny = true;
                }
            }
        }

        if (droppedAny && !playerDead) {
            player.sendSystemMessage(Component.literal("[안내] 인벤토리가 가득 차 일부 반환 아이템이 발밑에 드롭되었습니다!")
                    .withStyle(ChatFormatting.YELLOW));
        }
    }

    private static void dropAtPlayer(ServerPlayer player, ItemStack stack) {
        player.level().addFreshEntity(new ItemEntity(
                player.level(),
                player.getX(),
                player.getY() + 0.5,
                player.getZ(),
                stack
        ));
    }
}
