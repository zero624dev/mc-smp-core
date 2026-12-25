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
        // /shop -> open SGui dynamic shop (plus /shop blocks, /shop buy)
        dispatcher.register(
                Commands.literal("shop")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            if (!player.isAlive() || player.isSpectator()) {
                                ctx.getSource().sendFailure(Component.literal("사망 또는 관전자 상태에서는 상점을 열 수 없습니다."));
                                return 0;
                            }
                            new ShopGui(player, shop, economy, config, ShopCategory.FARMING).open();
                            return 1;
                        })
                        .then(Commands.literal("blocks")
                                .executes(ctx -> {
                                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    if (!player.isAlive() || player.isSpectator()) {
                                        ctx.getSource().sendFailure(Component.literal("사망 또는 관전자 상태에서는 상점을 열 수 없습니다."));
                                        return 0;
                                    }
                                    new ShopGui(player, shop, economy, config, ShopCategory.FARMING, ShopGui.TabMode.BUILDING_BLOCKS).open();
                                    return 1;
                                }))
                        .then(Commands.literal("buy")
                                .executes(ctx -> {
                                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    if (!player.isAlive() || player.isSpectator()) {
                                        ctx.getSource().sendFailure(Component.literal("사망 또는 관전자 상태에서는 상점을 열 수 없습니다."));
                                        return 0;
                                    }
                                    new ShopGui(player, shop, economy, config, ShopCategory.FARMING, ShopGui.TabMode.BUILDING_BLOCKS).open();
                                    return 1;
                                }))
        );

        // /sellall [all] -> quick sell shop items in inventory (respects hotbar protection by default)
        dispatcher.register(
                Commands.literal("sellall")
                        .executes(ctx -> executeSellAll(ctx.getSource(), shop, config, false))
                        .then(Commands.literal("all")
                                .executes(ctx -> executeSellAll(ctx.getSource(), shop, config, true)))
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

    private static int executeSellAll(
            CommandSourceStack source,
            DynamicShopService shop,
            SmpConfig config,
            boolean forceIncludeHotbar
    ) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        boolean includeHotbar = forceIncludeHotbar || !shop.isSellAllHotbarProtected(player.getUUID());
        DynamicShopService.SellResult res = shop.sellAllFromInventory(player, includeHotbar);
        if (res.itemsSold() <= 0) {
            if (!includeHotbar && shop.estimateInventorySellAll(player, true).itemsSold() > 0) {
                source.sendFailure(Component.literal("가방에 판매할 품목이 없습니다. (핫바·보조손 품목은 보호됨 — 함께 팔려면 /sellall all)"));
            } else {
                source.sendFailure(Component.literal("판매할 수 있는 상점 품목이 인벤토리에 없습니다."));
            }
            return 0;
        }
        String suffix = includeHotbar ? "" : " (핫바 보호)";
        source.sendSuccess(() -> Component.literal("[상점] ")
                .withStyle(ChatFormatting.GOLD)
                .append(Component.literal("총 " + res.itemsSold() + "개 판매 완료" + suffix + "! ")
                        .withStyle(ChatFormatting.GRAY))
                .append(Component.literal("+" + config.formatMoney(res.totalEarned()))
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)),
                false);
        return 1;
    }
}
