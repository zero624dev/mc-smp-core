package com.zero624.smpcore.economy;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.stock.StockService;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.LongArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class EconomyCommands {
    private EconomyCommands() {}

    public record NetWorthEntry(UUID uuid, String name, long cash, long stockValue, long total) {}

    public static List<NetWorthEntry> computeTopNetWorth(EconomyService economy, StockService stocks, int limit) {
        Map<UUID, Long> portfolios = (stocks != null) ? stocks.getAllPortfolioValues() : Map.of();
        return economy.getTopBalances(10000).stream()
                .map(e -> {
                    long stockVal = portfolios.getOrDefault(e.uuid(), 0L);
                    long total;
                    try {
                        total = Math.addExact(e.balance(), stockVal);
                    } catch (ArithmeticException ex) {
                        total = Long.MAX_VALUE;
                    }
                    return new NetWorthEntry(e.uuid(), e.name(), e.balance(), stockVal, total);
                })
                .sorted(Comparator.comparingLong(NetWorthEntry::total).reversed())
                .limit(limit)
                .toList();
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, EconomyService economy, StockService stocks, SmpConfig config) {
        // /money (alias: /bal)
        var moneyNode = dispatcher.register(
                Commands.literal("money")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            long bal = economy.getBalance(player.getUUID());
                            ctx.getSource().sendSuccess(() -> Component.literal("[경제] ")
                                    .withStyle(ChatFormatting.GOLD)
                                    .append(Component.literal("현재 보유 재화: ").withStyle(ChatFormatting.GRAY))
                                    .append(Component.literal(config.formatMoney(bal)).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)),
                                    false);
                            return 1;
                        })
                        .then(Commands.argument("target", EntityArgument.player())
                                .executes(ctx -> {
                                    ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                    long bal = economy.getBalance(target.getUUID());
                                    ctx.getSource().sendSuccess(() -> Component.literal("[경제] ")
                                            .withStyle(ChatFormatting.GOLD)
                                            .append(Component.literal(target.getName().getString() + "님의 보유 재화: ").withStyle(ChatFormatting.GRAY))
                                            .append(Component.literal(config.formatMoney(bal)).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)),
                                            false);
                                    return 1;
                                }))
        );
        dispatcher.register(
                Commands.literal("bal")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            long bal = economy.getBalance(player.getUUID());
                            ctx.getSource().sendSuccess(() -> Component.literal("[경제] ")
                                    .withStyle(ChatFormatting.GOLD)
                                    .append(Component.literal("현재 보유 재화: ").withStyle(ChatFormatting.GRAY))
                                    .append(Component.literal(config.formatMoney(bal)).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)),
                                    false);
                            return 1;
                        })
                        .redirect(moneyNode)
        );

        // /pay <player> <amount>
        dispatcher.register(
                Commands.literal("pay")
                        .then(Commands.argument("target", EntityArgument.player())
                                .then(Commands.argument("amount", LongArgument.longArg(1))
                                        .executes(ctx -> {
                                            ServerPlayer sender = ctx.getSource().getPlayerOrException();
                                            ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                            long amount = LongArgument.getLong(ctx, "amount");

                                            if (sender.getUUID().equals(target.getUUID())) {
                                                ctx.getSource().sendFailure(Component.literal("자기 자신에게는 송금할 수 없습니다."));
                                                return 0;
                                            }

                                            boolean ok = economy.transfer(
                                                    sender.getUUID(), sender.getName().getString(),
                                                    target.getUUID(), target.getName().getString(),
                                                    amount
                                            );
                                            if (!ok) {
                                                ctx.getSource().sendFailure(Component.literal("잔액이 부족합니다."));
                                                return 0;
                                            }

                                            sender.sendSystemMessage(Component.literal("[경제] ")
                                                    .withStyle(ChatFormatting.GOLD)
                                                    .append(Component.literal(target.getName().getString() + "님에게 ")
                                                            .withStyle(ChatFormatting.GRAY))
                                                    .append(Component.literal(config.formatMoney(amount))
                                                            .withStyle(ChatFormatting.YELLOW))
                                                    .append(Component.literal("을(를) 송금했습니다.").withStyle(ChatFormatting.GRAY)));

                                            target.sendSystemMessage(Component.literal("[경제] ")
                                                    .withStyle(ChatFormatting.GOLD)
                                                    .append(Component.literal(sender.getName().getString() + "님으로부터 ")
                                                            .withStyle(ChatFormatting.GRAY))
                                                    .append(Component.literal(config.formatMoney(amount))
                                                            .withStyle(ChatFormatting.GREEN))
                                                    .append(Component.literal("을(를) 받았습니다.").withStyle(ChatFormatting.GRAY)));
                                            return 1;
                                        })))
        );

        // /baltop (cash + stock portfolio value)
        dispatcher.register(
                Commands.literal("baltop")
                        .executes(ctx -> {
                            List<NetWorthEntry> top = computeTopNetWorth(economy, stocks, 10);
                            ctx.getSource().sendSuccess(() -> Component.literal("===== [ 부자 랭킹 TOP 10 (현금+주식) ] =====")
                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
                            int rank = 1;
                            for (NetWorthEntry entry : top) {
                                int currentRank = rank++;
                                ctx.getSource().sendSuccess(() -> Component.literal(currentRank + "위. ")
                                        .withStyle(ChatFormatting.YELLOW)
                                        .append(Component.literal(entry.name() + " ").withStyle(ChatFormatting.WHITE))
                                        .append(Component.literal("- " + config.formatMoney(entry.total()))
                                                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                                        .append(Component.literal(" (현금 " + config.formatMoney(entry.cash())
                                                + " + 주식 " + config.formatMoney(entry.stockValue()) + ")")
                                                .withStyle(ChatFormatting.GRAY)), false);
                            }
                            return 1;
                        })
        );

        // /eco <give|take|set> <player> <amount> (OP level 2)
        dispatcher.register(
                Commands.literal("eco")
                        .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                        .then(Commands.literal("give")
                                .then(Commands.argument("target", EntityArgument.player())
                                        .then(Commands.argument("amount", LongArgument.longArg(1))
                                                .executes(ctx -> {
                                                    ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                                    long amount = LongArgument.getLong(ctx, "amount");
                                                    long after = economy.deposit(target.getUUID(), target.getName().getString(), amount, "ADMIN_GIVE");
                                                    ctx.getSource().sendSuccess(() -> Component.literal("[관리자] " + target.getName().getString()
                                                            + "에게 " + config.formatMoney(amount) + " 지급 (잔액: " + config.formatMoney(after) + ")")
                                                            .withStyle(ChatFormatting.GREEN), true);
                                                    return 1;
                                                }))))
                        .then(Commands.literal("take")
                                .then(Commands.argument("target", EntityArgument.player())
                                        .then(Commands.argument("amount", LongArgument.longArg(1))
                                                .executes(ctx -> {
                                                    ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                                    long amount = LongArgument.getLong(ctx, "amount");
                                                    boolean ok = economy.withdraw(target.getUUID(), target.getName().getString(), amount, "ADMIN_TAKE");
                                                    if (!ok) {
                                                        ctx.getSource().sendFailure(Component.literal("대상 유저의 잔액이 부족합니다."));
                                                        return 0;
                                                    }
                                                    long after = economy.getBalance(target.getUUID());
                                                    ctx.getSource().sendSuccess(() -> Component.literal("[관리자] " + target.getName().getString()
                                                            + "에게서 " + config.formatMoney(amount) + " 차감 (잔액: " + config.formatMoney(after) + ")")
                                                            .withStyle(ChatFormatting.YELLOW), true);
                                                    return 1;
                                                }))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("target", EntityArgument.player())
                                        .then(Commands.argument("amount", LongArgument.longArg(0))
                                                .executes(ctx -> {
                                                    ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                                    long amount = LongArgument.getLong(ctx, "amount");
                                                    economy.setBalance(target.getUUID(), target.getName().getString(), amount, "ADMIN_SET");
                                                    ctx.getSource().sendSuccess(() -> Component.literal("[관리자] " + target.getName().getString()
                                                            + "의 잔액을 " + config.formatMoney(amount) + "(으)로 설정했습니다.")
                                                            .withStyle(ChatFormatting.AQUA), true);
                                                    return 1;
                                                }))))
        );
    }
}
