package com.zero624.smpcore.enchant;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;

public final class EnchantCommands {
    private EnchantCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, EconomyService economy, SmpConfig config) {
        var enhanceNode = dispatcher.register(
                Commands.literal("enhance")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            new EnchantShopGui(player, economy, config).open();
                            return 1;
                        })
                        .then(Commands.literal("toggle")
                                .executes(ctx -> {
                                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    new CustomEnchantToggleGui(player).open();
                                    return 1;
                                }))
        );
        dispatcher.register(Commands.literal("enchantshop").redirect(enhanceNode));
        dispatcher.register(
                Commands.literal("enchanttoggle")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            new CustomEnchantToggleGui(player).open();
                            return 1;
                        })
        );
    }
}
