package com.zero624.smpcore.item;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.SoundHelper;
import com.zero624.smpcore.util.XpHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.LongArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class TicketCommands {
    private record TpaRequest(UUID requesterUuid, long expiresAtMs) {}

    private static final Map<UUID, TpaRequest> PENDING_TPA = new ConcurrentHashMap<>();
    private static final long TPA_TTL_MS = 60_000L;

    private TicketCommands() {}

    public static int calculateTpXpCost(SmpConfig config, ServerPlayer player, ServerLevel targetLevel, double tx, double ty, double tz) {
        double dist = Math.sqrt(
                Math.pow(tx - player.getX(), 2)
                        + Math.pow(ty - player.getY(), 2)
                        + Math.pow(tz - player.getZ(), 2)
        );
        int unit = Math.max(1, config.tpDistanceUnit);
        int distCost = (int) Math.floor(dist / unit) * Math.max(0, config.tpXpPerUnit);
        boolean crossDim = !player.level().dimension().equals(targetLevel.dimension());
        int dimCost = crossDim ? Math.max(0, config.tpCrossDimExtraXp) : 0;
        return Math.max(0, config.tpBaseXp) + distCost + dimCost;
    }

    public static String formatTpCostBreakdown(SmpConfig config, ServerPlayer player, ServerLevel targetLevel, double tx, double ty, double tz) {
        double dist = Math.sqrt(
                Math.pow(tx - player.getX(), 2)
                        + Math.pow(ty - player.getY(), 2)
                        + Math.pow(tz - player.getZ(), 2)
        );
        int unit = Math.max(1, config.tpDistanceUnit);
        int distCost = (int) Math.floor(dist / unit) * Math.max(0, config.tpXpPerUnit);
        boolean crossDim = !player.level().dimension().equals(targetLevel.dimension());
        int dimCost = crossDim ? Math.max(0, config.tpCrossDimExtraXp) : 0;
        int total = Math.max(0, config.tpBaseXp) + distCost + dimCost;
        if (crossDim) {
            return String.format("총 %dXP (기본 %d + 거리 %.0fm:%d + 차원이동 %d)", total, config.tpBaseXp, dist, distCost, dimCost);
        }
        return String.format("총 %dXP (기본 %d + 거리 %.0fm:%d)", total, config.tpBaseXp, dist, distCost);
    }

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            EconomyService economy,
            SmpConfig config
    ) {
        // /tpuse [overworld|nether|end] <x> <y> <z> — consumes XP points proportional to distance (+ cross-dim fee)
        dispatcher.register(
                Commands.literal("tpuse")
                        .then(Commands.literal("overworld").then(coordTeleportArgs("overworld", "오버월드", config)))
                        .then(Commands.literal("nether").then(coordTeleportArgs("nether", "네더", config)))
                        .then(Commands.literal("end").then(coordTeleportArgs("end", "엔드", config)))
                        .then(Commands.argument("x", IntegerArgument.integer())
                                .then(Commands.argument("y", IntegerArgument.integer(-64, 320))
                                        .then(Commands.argument("z", IntegerArgument.integer())
                                                .executes(ctx -> executeCoordTp(
                                                        ctx.getSource(),
                                                        config,
                                                        ctx.getSource().getPlayerOrException().level(),
                                                        "현재 차원",
                                                        IntegerArgument.getInteger(ctx, "x"),
                                                        IntegerArgument.getInteger(ctx, "y"),
                                                        IntegerArgument.getInteger(ctx, "z")
                                                )))))
        );

        // /tpa <player> — request teleport to target player (requires target consent & XP points)
        dispatcher.register(
                Commands.literal("tpa")
                        .then(Commands.argument("target", EntityArgument.player())
                                .executes(ctx -> {
                                    ServerPlayer requester = ctx.getSource().getPlayerOrException();
                                    ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                    if (requester.getUUID().equals(target.getUUID())) {
                                        ctx.getSource().sendFailure(Component.literal("[TP] 자기 자신에게는 요청할 수 없습니다."));
                                        return 0;
                                    }
                                    int cost = calculateTpXpCost(config, requester, target.level(), target.getX(), target.getY(), target.getZ());
                                    int myXp = XpHelper.getTotalXpPoints(requester);
                                    if (myXp < cost) {
                                        String detail = formatTpCostBreakdown(config, requester, target.level(), target.getX(), target.getY(), target.getZ());
                                        ctx.getSource().sendFailure(Component.literal("[TP] 경험치가 부족합니다! 필요: " + detail + " / 보유: " + myXp + "XP"));
                                        return 0;
                                    }
                                    String detail = formatTpCostBreakdown(config, requester, target.level(), target.getX(), target.getY(), target.getZ());
                                    PENDING_TPA.put(target.getUUID(), new TpaRequest(requester.getUUID(), System.currentTimeMillis() + TPA_TTL_MS));
                                    SoundHelper.play(target, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.3f);
                                    ctx.getSource().sendSuccess(() -> Component.literal("[TP] " + target.getName().getString()
                                            + "님에게 텔레포트 요청을 보냈습니다. (수락 시 " + detail + " 소모 / 60초 유효)")
                                            .withStyle(ChatFormatting.AQUA), false);
                                    target.sendSystemMessage(Component.literal("[TP 요청] ")
                                            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                                            .append(Component.literal(requester.getName().getString() + "님이 당신에게 텔레포트를 요청했습니다! ")
                                                    .withStyle(ChatFormatting.WHITE))
                                            .append(Component.literal("(/tpaccept 또는 /tpdeny)")
                                                    .withStyle(ChatFormatting.YELLOW)));
                                    return 1;
                                }))
        );

        // /tpaccept
        dispatcher.register(
                Commands.literal("tpaccept")
                        .executes(ctx -> {
                            ServerPlayer target = ctx.getSource().getPlayerOrException();
                            TpaRequest req = PENDING_TPA.remove(target.getUUID());
                            if (req == null || System.currentTimeMillis() > req.expiresAtMs()) {
                                ctx.getSource().sendFailure(Component.literal("[TP 요청] 대기 중인 요청이 없거나 만료되었습니다."));
                                return 0;
                            }
                            ServerPlayer requester = ctx.getSource().getServer().getPlayerList().getPlayer(req.requesterUuid());
                            if (requester == null) {
                                ctx.getSource().sendFailure(Component.literal("[TP 요청] 요청한 유저가 오프라인 상태입니다."));
                                return 0;
                            }
                            int cost = calculateTpXpCost(config, requester, target.level(), target.getX(), target.getY(), target.getZ());
                            String detail = formatTpCostBreakdown(config, requester, target.level(), target.getX(), target.getY(), target.getZ());
                            if (!XpHelper.consumeXpPoints(requester, cost)) {
                                int curXp = XpHelper.getTotalXpPoints(requester);
                                requester.sendSystemMessage(Component.literal("[TP] 경험치가 부족하여 이동이 취소되었습니다. (필요: " + cost + "XP / 보유: " + curXp + "XP)")
                                        .withStyle(ChatFormatting.RED));
                                ctx.getSource().sendFailure(Component.literal("[TP 요청] 상대방의 경험치가 부족해 취소되었습니다."));
                                return 0;
                            }
                            requester.teleportTo(target.level(), target.getX(), target.getY(), target.getZ(), Set.of(), target.getYRot(), target.getXRot(), false);
                            SoundHelper.play(requester, SoundEvents.ENDERMAN_TELEPORT, 0.8f, 1.0f);
                            SoundHelper.play(target, SoundEvents.ENDERMAN_TELEPORT, 0.6f, 1.1f);
                            requester.sendSystemMessage(Component.literal("[TP] " + target.getName().getString()
                                    + "님에게 이동했습니다! (" + detail + " 소모)")
                                    .withStyle(ChatFormatting.GREEN));
                            target.sendSystemMessage(Component.literal("[TP 요청] " + requester.getName().getString() + "님의 텔레포트 요청을 수락했습니다.")
                                    .withStyle(ChatFormatting.GREEN));
                            return 1;
                        })
        );

        // /tpdeny
        dispatcher.register(
                Commands.literal("tpdeny")
                        .executes(ctx -> {
                            ServerPlayer target = ctx.getSource().getPlayerOrException();
                            TpaRequest req = PENDING_TPA.remove(target.getUUID());
                            if (req == null) {
                                ctx.getSource().sendFailure(Component.literal("[TP 요청] 대기 중인 요청이 없습니다."));
                                return 0;
                            }
                            ServerPlayer requester = ctx.getSource().getServer().getPlayerList().getPlayer(req.requesterUuid());
                            if (requester != null) {
                                requester.sendSystemMessage(Component.literal("[TP 요청] " + target.getName().getString() + "님이 요청을 거절했습니다.")
                                        .withStyle(ChatFormatting.RED));
                            }
                            ctx.getSource().sendSuccess(() -> Component.literal("[TP 요청] 요청을 거절했습니다.")
                                    .withStyle(ChatFormatting.GRAY), false);
                            return 1;
                        })
        );

        // /withdraw <amount> (alias: /cash) — withdraw balance into a physical check item
        var withdrawNode = dispatcher.register(
                Commands.literal("withdraw")
                        .then(Commands.argument("amount", LongArgument.longArg(1))
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    long amount = LongArgument.getLong(ctx, "amount");
                                    boolean ok = economy.withdraw(sp.getUUID(), sp.getName().getString(), amount, "CASH_CHECK_WITHDRAW");
                                    if (!ok) {
                                        ctx.getSource().sendFailure(Component.literal("[수표] 잔액이 부족합니다."));
                                        return 0;
                                    }
                                    SpecialItems.giveOrDrop(sp, SpecialItems.createCashCheck(amount, config));
                                    SoundHelper.play(sp, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.0f);
                                    ctx.getSource().sendSuccess(() -> Component.literal("[수표] ")
                                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                                            .append(Component.literal(config.formatMoney(amount) + " 수표를 발행했습니다! (우클릭으로 입금)")
                                                    .withStyle(ChatFormatting.WHITE)),
                                            false);
                                    return 1;
                                }))
        );
        dispatcher.register(Commands.literal("cash").redirect(withdrawNode));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> coordTeleportArgs(String dimKey, String dimLabel, SmpConfig config) {
        return Commands.argument("x", IntegerArgument.integer())
                .then(Commands.argument("y", IntegerArgument.integer(-64, 320))
                        .then(Commands.argument("z", IntegerArgument.integer())
                                .executes(ctx -> {
                                    var server = ctx.getSource().getServer();
                                    ServerLevel targetLevel = switch (dimKey) {
                                        case "nether" -> server.getLevel(Level.NETHER);
                                        case "end" -> server.getLevel(Level.END);
                                        default -> server.overworld();
                                    };
                                    if (targetLevel == null) {
                                        ctx.getSource().sendFailure(Component.literal("[TP] 해당 차원을 찾을 수 없습니다."));
                                        return 0;
                                    }
                                    return executeCoordTp(
                                            ctx.getSource(),
                                            config,
                                            targetLevel,
                                            dimLabel,
                                            IntegerArgument.getInteger(ctx, "x"),
                                            IntegerArgument.getInteger(ctx, "y"),
                                            IntegerArgument.getInteger(ctx, "z")
                                    );
                                })));
    }

    private static int executeCoordTp(CommandSourceStack source, SmpConfig config, ServerLevel targetLevel, String dimLabel, int x, int y, int z) throws CommandSyntaxException {
        ServerPlayer sp = source.getPlayerOrException();
        int cost = calculateTpXpCost(config, sp, targetLevel, x + 0.5, y, z + 0.5);
        String detail = formatTpCostBreakdown(config, sp, targetLevel, x + 0.5, y, z + 0.5);
        if (!XpHelper.consumeXpPoints(sp, cost)) {
            int curXp = XpHelper.getTotalXpPoints(sp);
            source.sendFailure(Component.literal("[TP] 경험치가 부족합니다! 필요: " + detail + " / 보유: " + curXp + "XP"));
            return 0;
        }
        sp.teleportTo(targetLevel, x + 0.5, y, z + 0.5, Set.of(), sp.getYRot(), sp.getXRot(), false);
        SoundHelper.play(sp, SoundEvents.ENDERMAN_TELEPORT, 0.8f, 1.0f);
        source.sendSuccess(() -> Component.literal("[TP] ")
                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                .append(Component.literal(String.format("%s (%d, %d, %d) 이동 완료! (%s 소모)", dimLabel, x, y, z, detail))
                        .withStyle(ChatFormatting.GREEN)),
                false);
        return 1;
    }
}
