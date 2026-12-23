package com.zero624.smpcore.shop;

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

import java.util.List;

public final class ShopCommands {
    private ShopCommands() {}

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            DynamicShopService shop,
            EconomyService economy,
            SmpConfig config
    ) {
        // /shop -> open SGui dynamic shop
        dispatcher.register(
                Commands.literal("shop")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            ShopGui gui = new ShopGui(player, shop, economy, config, ShopCategory.FARMING);
                            gui.open();
                            return 1;
                        })
        );

        // /sellall -> quick sell all shop items in inventory
        dispatcher.register(
                Commands.literal("sellall")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            DynamicShopService.SellResult res = shop.sellAllFromInventory(player);
                            if (res.itemsSold() <= 0) {
                                ctx.getSource().sendFailure(Component.literal("판매할 수 있는 상점 품목이 인벤토리에 없습니다."));
                                return 0;
                            }
                            ctx.getSource().sendSuccess(() -> Component.literal("[상점] ")
                                    .withStyle(ChatFormatting.GOLD)
                                    .append(Component.literal("총 " + res.itemsSold() + "개 판매 완료! ")
                                            .withStyle(ChatFormatting.GRAY))
                                    .append(Component.literal("+" + config.formatMoney(res.totalEarned()))
                                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)),
                                    false);
                            return 1;
                        })
        );

        // /market -> show specialties & timer; /market refresh (OP)
        dispatcher.register(
                Commands.literal("market")
                        .executes(ctx -> {
                            List<ShopItemDef> specs = shop.getSpecialties();
                            long secs = shop.getSecondsUntilNextCycle();
                            ctx.getSource().sendSuccess(() -> Component.literal("===== [ 변동 시세 상점 정보 ] =====")
                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    String.format("다음 시세 변동까지: %d분 %02d초", secs / 60, secs % 60))
                                    .withStyle(ChatFormatting.AQUA), false);
                            for (ShopItemDef def : specs) {
                                long price = shop.getEffectivePrice(def);
                                ctx.getSource().sendSuccess(() -> Component.literal(String.format("★ 특산물(%.1f배): ", config.specialtyMultiplier))
                                        .withStyle(ChatFormatting.GOLD)
                                        .append(Component.literal("[" + def.category().displayName() + "] ")
                                                .withStyle(def.category().color()))
                                        .append(Component.literal(def.displayName() + " ").withStyle(ChatFormatting.WHITE))
                                        .append(Component.literal(config.formatMoney(price)).withStyle(ChatFormatting.YELLOW)),
                                        false);
                            }
                            return 1;
                        })
                        .then(Commands.literal("refresh")
                                .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                                .executes(ctx -> {
                                    shop.refreshMarket(ctx.getSource().getServer());
                                    return 1;
                                }))
        );
    }
}
