package com.zero624.smpcore.auction;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.LongArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public final class AuctionCommands {
    private AuctionCommands() {}

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            AuctionService auction,
            EconomyService economy,
            SmpConfig config
    ) {
        var ahNode = dispatcher.register(
                Commands.literal("ah")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!sp.isAlive() || sp.isSpectator()) {
                                ctx.getSource().sendFailure(Component.literal("[거래소] 현재 상태에서는 거래소를 열 수 없습니다."));
                                return 0;
                            }
                            new AuctionGui(sp, auction, economy, config).open();
                            return 1;
                        })
                        .then(Commands.literal("sell")
                                .then(Commands.argument("price", LongArgument.longArg(1, AuctionService.MAX_LISTING_PRICE))
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            if (!sp.isAlive() || sp.isSpectator()) {
                                                ctx.getSource().sendFailure(Component.literal("[거래소] 현재 상태에서는 물품을 등록할 수 없습니다."));
                                                return 0;
                                            }
                                            long price = LongArgument.getLong(ctx, "price");
                                            long listingFee = auction.computeListingFee(price);
                                            String err = auction.listHeldItem(sp, price);
                                            if (err != null) {
                                                ctx.getSource().sendFailure(Component.literal("[거래소] " + err));
                                                return 0;
                                            }
                                            ctx.getSource().sendSuccess(() -> Component.literal("[거래소] ")
                                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                                    .append(Component.literal("손에 든 아이템을 ")
                                                            .withStyle(ChatFormatting.WHITE))
                                                    .append(Component.literal(config.formatMoney(price))
                                                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                                                    .append(Component.literal("에 등록했습니다! (/ah 로 확인)")
                                                            .withStyle(ChatFormatting.GREEN))
                                                    .append(Component.literal(" (등록 수수료 -" + config.formatMoney(listingFee) + ")")
                                                            .withStyle(ChatFormatting.GRAY)),
                                                    false);
                                            return 1;
                                        })))
        );
        dispatcher.register(
                Commands.literal("auction")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!sp.isAlive() || sp.isSpectator()) {
                                ctx.getSource().sendFailure(Component.literal("[거래소] 현재 상태에서는 거래소를 열 수 없습니다."));
                                return 0;
                            }
                            new AuctionGui(sp, auction, economy, config).open();
                            return 1;
                        })
                        .redirect(ahNode)
        );
    }
}
