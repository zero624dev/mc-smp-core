package com.zero624.smpcore.enchant;

import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayDeque;
import java.util.Deque;

public final class SilkTouchContext {
    private static final ThreadLocal<Deque<ServerPlayer>> STACK = ThreadLocal.withInitial(ArrayDeque::new);

    private SilkTouchContext() {}

    public static void push(ServerPlayer player) {
        STACK.get().push(player);
    }

    public static ServerPlayer get() {
        Deque<ServerPlayer> deque = STACK.get();
        return deque.isEmpty() ? null : deque.peek();
    }

    public static void pop() {
        Deque<ServerPlayer> deque = STACK.get();
        if (!deque.isEmpty()) {
            deque.pop();
        }
        if (deque.isEmpty()) {
            STACK.remove();
        }
    }
}
