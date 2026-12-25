package com.zero624.smpcore.menu;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.auction.AuctionService;
import com.zero624.smpcore.challenge.ChallengeService;
import com.zero624.smpcore.codex.CodexService;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.cosmetic.CosmeticService;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.goal.ServerGoalService;
import com.zero624.smpcore.guild.GuildService;
import com.zero624.smpcore.quest.QuestService;
import com.zero624.smpcore.shop.DynamicShopService;
import com.zero624.smpcore.stock.StockService;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public final class MenuCommands {
    private MenuCommands() {}

    private static boolean canOpenGui(ServerPlayer sp, CommandSourceStack source) {
        if (!sp.isAlive() || sp.isSpectator()) {
            source.sendFailure(Component.literal("사망 또는 관전자 상태에서는 메뉴를 열 수 없습니다."));
            return false;
        }
        return true;
    }

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            SmpConfig config,
            EconomyService economy,
            DynamicShopService shop,
            ChallengeService challenges,
            CodexService codex,
            StockService stocks,
            AuctionService auction,
            CosmeticService cosmetics,
            ServerGoalService serverGoals,
            QuestService quests,
            GuildService guilds
    ) {
        var menuNode = dispatcher.register(
                Commands.literal("menu")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            new MainMenuGui(sp, config, economy, shop, challenges, codex, stocks, auction,
                                    cosmetics, serverGoals, quests, guilds).open();
                            return 1;
                        })
        );
        dispatcher.register(
                Commands.literal("smp")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            new MainMenuGui(sp, config, economy, shop, challenges, codex, stocks, auction,
                                    cosmetics, serverGoals, quests, guilds).open();
                            return 1;
                        })
                        .redirect(menuNode)
        );

        // /notify (alias: /alerts) -> Unified notification & bossbar settings GUI
        var notifyNode = dispatcher.register(
                Commands.literal("notify")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            new NotificationSettingsGui(sp, challenges, stocks, serverGoals).open();
                            return 1;
                        })
        );
        dispatcher.register(
                Commands.literal("alerts")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            new NotificationSettingsGui(sp, challenges, stocks, serverGoals).open();
                            return 1;
                        })
                        .redirect(notifyNode)
        );

        // /profile [player] (alias: /info) -> Player profile card GUI (supports online & offline players)
        var profileNode = dispatcher.register(
                Commands.literal("profile")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            new ProfileGui(sp, sp.getUUID(), sp.getName().getString(), config, economy, stocks,
                                    guilds, codex, challenges, quests, serverGoals, cosmetics).open();
                            return 1;
                        })
                        .then(Commands.argument("target", StringArgument.word())
                                .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> {
                                    String rem = builder.getRemainingLowerCase();
                                    for (ServerPlayer online : server.getPlayerList().getPlayers()) {
                                        String n = online.getName().getString();
                                        if (n.toLowerCase().startsWith(rem)) {
                                            builder.suggest(n);
                                        }
                                    }
                                    return builder.buildFuture();
                                }))
                                .executes(ctx -> {
                                    ServerPlayer viewer = ctx.getSource().getPlayerOrException();
                                    if (!canOpenGui(viewer, ctx.getSource())) return 0;
                                    String targetName = StringArgument.getString(ctx, "target");
                                    ServerPlayer online = ctx.getSource().getServer().getPlayerList().getPlayerByName(targetName);
                                    if (online != null) {
                                        new ProfileGui(viewer, online.getUUID(), online.getName().getString(), config, economy, stocks,
                                                guilds, codex, challenges, quests, serverGoals, cosmetics).open();
                                        return 1;
                                    }
                                    EconomyService.BalanceEntry offline = economy.findAccountByName(targetName);
                                    if (offline == null) {
                                        ctx.getSource().sendFailure(Component.literal("[프로필] 해당 유저 기록을 찾을 수 없습니다: " + targetName));
                                        return 0;
                                    }
                                    new ProfileGui(viewer, offline.uuid(), offline.name(), config, economy, stocks,
                                            guilds, codex, challenges, quests, serverGoals, cosmetics).open();
                                    return 1;
                                }))
        );
        dispatcher.register(
                Commands.literal("info")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            new ProfileGui(sp, sp.getUUID(), sp.getName().getString(), config, economy, stocks,
                                    guilds, codex, challenges, quests, serverGoals, cosmetics).open();
                            return 1;
                        })
                        .redirect(profileNode)
        );
    }
}
