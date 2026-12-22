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
import net.minecraft.server.level.ServerPlayer;

public final class MenuCommands {
    private MenuCommands() {}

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
                            new MainMenuGui(sp, config, economy, shop, challenges, codex, stocks, auction,
                                    cosmetics, serverGoals, quests, guilds).open();
                            return 1;
                        })
        );
        dispatcher.register(
                Commands.literal("smp")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            new MainMenuGui(sp, config, economy, shop, challenges, codex, stocks, auction,
                                    cosmetics, serverGoals, quests, guilds).open();
                            return 1;
                        })
                        .redirect(menuNode)
        );
    }
}
