package com.zero624.smpcore.stock;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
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
                        .then(Commands.literal("mute")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    boolean muted = stocks.toggleNewsMute(sp);
                                    ctx.getSource().sendSuccess(() -> Component.literal(muted
                                            ? "[주식] 증시 속보 알림을 숨겼습니다. 다시 켜려면 /stock mute"
                                            : "[주식] 증시 속보 알림을 다시 표시합니다.")
                                            .withStyle(muted ? ChatFormatting.GRAY : ChatFormatting.GREEN), false);
                                    return 1;
                                }))
                        .then(Commands.literal("refresh")
                                .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                                .executes(ctx -> {
                                    stocks.refreshMarket(ctx.getSource().getServer());
                                    ctx.getSource().sendSuccess(() -> Component.literal("[주식] 증시 시세가 즉시 갱신되었습니다.")
                                            .withStyle(ChatFormatting.GREEN), true);
                                    return 1;
                                }))
        );
    }
}
