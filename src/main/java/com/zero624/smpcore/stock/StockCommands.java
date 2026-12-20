package com.zero624.smpcore.stock;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;

public final class StockCommands {
    private StockCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, StockService stocks, EconomyService economy, SmpConfig config) {
        dispatcher.register(
                Commands.literal("stock")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            new StockGui(sp, stocks, economy, config).open();
                            return 1;
                        })
                        .then(Commands.literal("refresh")
                                .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                                .executes(ctx -> {
                                    stocks.refreshMarket(ctx.getSource().getServer());
                                    return 1;
                                }))
        );
    }
}
