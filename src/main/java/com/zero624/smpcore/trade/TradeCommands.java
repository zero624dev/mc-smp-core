package com.zero624.smpcore.trade;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.SoundHelper;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class TradeCommands {
    private record PendingRequest(UUID senderUuid, long expiresAtMs) {}

    private static final Map<UUID, PendingRequest> PENDING = new ConcurrentHashMap<>();
    private static final Set<UUID> ACTIVE_TRADES = ConcurrentHashMap.newKeySet();
    private static final long REQUEST_TTL_MS = 60_000L;

    private TradeCommands() {}

    public static void registerEvents() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            UUID id = handler.getPlayer().getUUID();
            PENDING.remove(id);
            PENDING.entrySet().removeIf(e -> e.getValue().senderUuid().equals(id));
            ACTIVE_TRADES.remove(id);
        });
    }

    static void markTrading(UUID a, UUID b) {
        ACTIVE_TRADES.add(a);
        ACTIVE_TRADES.add(b);
    }

    static void unmarkTrading(UUID a, UUID b) {
        ACTIVE_TRADES.remove(a);
        ACTIVE_TRADES.remove(b);
    }

    public static boolean isTrading(UUID uuid) {
        return ACTIVE_TRADES.contains(uuid);
    }

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            EconomyService economy,
            SmpConfig config
    ) {
        dispatcher.register(
                Commands.literal("trade")
                        .then(Commands.literal("accept")
                                .executes(ctx -> {
                                    ServerPlayer target = ctx.getSource().getPlayerOrException();
                                    PendingRequest req = PENDING.get(target.getUUID());
                                    if (req == null || System.currentTimeMillis() > req.expiresAtMs()) {
                                        PENDING.remove(target.getUUID(), req);
                                        ctx.getSource().sendFailure(Component.literal("[거래] 대기 중인 거래 요청이 없거나 만료되었습니다."));
                                        return 0;
                                    }
                                    ServerPlayer sender = ctx.getSource().getServer().getPlayerList().getPlayer(req.senderUuid());
                                    if (sender == null) {
                                        PENDING.remove(target.getUUID(), req);
                                        ctx.getSource().sendFailure(Component.literal("[거래] 요청한 유저가 오프라인 상태입니다."));
                                        return 0;
                                    }
                                    if (!target.isAlive() || !sender.isAlive() || target.isSpectator() || sender.isSpectator()) {
                                        ctx.getSource().sendFailure(Component.literal("[거래] 사망 또는 관전 상태에서는 거래를 시작할 수 없습니다."));
                                        return 0;
                                    }
                                    if (isTrading(target.getUUID()) || isTrading(sender.getUUID())) {
                                        ctx.getSource().sendFailure(Component.literal("[거래] 이미 다른 거래를 진행 중입니다."));
                                        return 0;
                                    }
                                    if (target.containerMenu != target.inventoryMenu) {
                                        ctx.getSource().sendFailure(Component.literal("[거래] 열려 있는 창을 먼저 닫은 뒤 수락해 주세요."));
                                        return 0;
                                    }
                                    if (sender.containerMenu != sender.inventoryMenu) {
                                        ctx.getSource().sendFailure(Component.literal("[거래] 상대방이 다른 창을 열고 있어 거래를 시작할 수 없습니다."));
                                        sender.sendSystemMessage(Component.literal("[거래] " + target.getName().getString()
                                                + "님이 수락하려 했으나 다른 GUI가 열려 있어 대기 중입니다. 창을 닫은 뒤 상대방이 다시 수락하면 시작됩니다.")
                                                .withStyle(ChatFormatting.YELLOW));
                                        return 0;
                                    }
                                    if (!PENDING.remove(target.getUUID(), req)) {
                                        return 0;
                                    }
                                    new TradeSession(sender, target, economy, config).open();
                                    return 1;
                                }))
                        .then(Commands.literal("deny")
                                .executes(ctx -> {
                                    ServerPlayer target = ctx.getSource().getPlayerOrException();
                                    PendingRequest req = PENDING.remove(target.getUUID());
                                    if (req == null) {
                                        ctx.getSource().sendFailure(Component.literal("[거래] 대기 중인 거래 요청이 없습니다."));
                                        return 0;
                                    }
                                    ServerPlayer sender = ctx.getSource().getServer().getPlayerList().getPlayer(req.senderUuid());
                                    if (sender != null) {
                                        sender.sendSystemMessage(Component.literal("[거래] " + target.getName().getString() + "님이 거래 요청을 거절했습니다.")
                                                .withStyle(ChatFormatting.RED));
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal("[거래] 거래 요청을 거절했습니다.")
                                            .withStyle(ChatFormatting.GRAY), false);
                                    return 1;
                                }))
                        .then(Commands.argument("target", EntityArgument.player())
                                .executes(ctx -> {
                                    ServerPlayer sender = ctx.getSource().getPlayerOrException();
                                    ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                    if (sender.getUUID().equals(target.getUUID())) {
                                        ctx.getSource().sendFailure(Component.literal("[거래] 자기 자신에게는 거래를 요청할 수 없습니다."));
                                        return 0;
                                    }
                                    if (!sender.isAlive() || !target.isAlive() || sender.isSpectator() || target.isSpectator()) {
                                        ctx.getSource().sendFailure(Component.literal("[거래] 사망 또는 관전 상태에서는 거래를 요청할 수 없습니다."));
                                        return 0;
                                    }
                                    if (isTrading(sender.getUUID()) || isTrading(target.getUUID())) {
                                        ctx.getSource().sendFailure(Component.literal("[거래] 현재 거래 중인 유저입니다."));
                                        return 0;
                                    }
                                    long now = System.currentTimeMillis();
                                    PendingRequest prev = PENDING.put(target.getUUID(), new PendingRequest(sender.getUUID(), now + REQUEST_TTL_MS));
                                    if (prev != null && prev.expiresAtMs() > now && !prev.senderUuid().equals(sender.getUUID())) {
                                        ServerPlayer prevSender = ctx.getSource().getServer().getPlayerList().getPlayer(prev.senderUuid());
                                        if (prevSender != null) {
                                            prevSender.sendSystemMessage(Component.literal("[거래] " + target.getName().getString()
                                                    + "님에게 보낸 거래 요청이 새 요청으로 대체되었습니다.")
                                                    .withStyle(ChatFormatting.GRAY));
                                        }
                                    }
                                    SoundHelper.play(target, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.3f);
                                    ctx.getSource().sendSuccess(() -> Component.literal("[거래] " + target.getName().getString() + "님에게 거래 요청을 보냈습니다. (60초 유효)")
                                            .withStyle(ChatFormatting.GREEN), false);
                                    Component acceptBtn = Component.literal("[✔ 수락]")
                                            .withStyle(style -> style
                                                    .withColor(ChatFormatting.GREEN)
                                                    .withBold(true)
                                                    .withClickEvent(new ClickEvent.RunCommand("/trade accept"))
                                                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 거래 요청을 수락합니다 (/trade accept)"))));
                                    Component denyBtn = Component.literal("[✘ 거절]")
                                            .withStyle(style -> style
                                                    .withColor(ChatFormatting.RED)
                                                    .withBold(true)
                                                    .withClickEvent(new ClickEvent.RunCommand("/trade deny"))
                                                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 거래 요청을 거절합니다 (/trade deny)"))));
                                    target.sendSystemMessage(Component.literal("[거래] ")
                                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                            .append(Component.literal(sender.getName().getString() + "님이 1:1 거래를 요청했습니다! ")
                                                    .withStyle(ChatFormatting.WHITE))
                                            .append(acceptBtn)
                                            .append(Component.literal(" "))
                                            .append(denyBtn));
                                    return 1;
                                }))
        );
    }
}
