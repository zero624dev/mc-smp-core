package com.zero624.smpcore.enchant;

import net.minecraft.server.level.ServerPlayer;

public final class SilkTouchContext {
    private static final ThreadLocal<ServerPlayer> BREAKING_PLAYER = new ThreadLocal<>();

    private SilkTouchContext() {}

    public static void set(ServerPlayer player) {
        BREAKING_PLAYER.set(player);
    }

    public static ServerPlayer get() {
        return BREAKING_PLAYER.get();
    }

    public static void clear() {
        BREAKING_PLAYER.remove();
    }
}
