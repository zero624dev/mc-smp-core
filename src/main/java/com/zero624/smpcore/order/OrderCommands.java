package com.zero624.smpcore.order;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.Item;

public final class OrderCommands {
    private OrderCommands() {}

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            OrderService orders,
            EconomyService economy,
            SmpConfig config
    ) {
        var root = Commands.literal("order")
                .executes(ctx -> {
                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                    if (!sp.isAlive() || sp.isSpectator()) {
                        ctx.getSource().sendFailure(Component.literal("[구매 의뢰] 사망 또는 관전자 상태에서는 열 수 없습니다."));
                        return 0;
                    }
                    new OrderGui(sp, orders, economy, config, OrderGui.Tab.ALL).open();
                    return 1;
                })
                .then(Commands.literal("claim")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!sp.isAlive() || sp.isSpectator()) {
                                ctx.getSource().sendFailure(Component.literal("[구매 의뢰] 사망 또는 관전자 상태에서는 열 수 없습니다."));
                                return 0;
                            }
                            new OrderGui(sp, orders, economy, config, OrderGui.Tab.CLAIMS).open();
                            return 1;
                        }))
                .then(Commands.literal("create")
                        .then(Commands.argument("item", ItemArgument.item())
                                .then(Commands.argument("quantity", IntegerArgumentType.integer(1, Math.max(1, config.orderMaxQuantity)))
                                        .then(Commands.argument("unitPrice", LongArgumentType.longArg(1L, 100_000_000L))
                                                .executes(ctx -> {
                                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                                    if (!sp.isAlive() || sp.isSpectator()) {
                                                        ctx.getSource().sendFailure(Component.literal("[구매 의뢰] 사망 또는 관전자 상태에서는 등록할 수 없습니다."));
                                                        return 0;
                                                    }
                                                    ItemInput input = ItemArgument.getItem(ctx, "item");
                                                    Item item = input.item().value();
                                                    if (!OrderItemHelper.isOrderableItem(item)) {
                                                        ctx.getSource().sendFailure(Component.literal("[구매 의뢰] 등록할 수 없는 아이템입니다."));
                                                        return 0;
                                                    }
                                                    Identifier id = BuiltInRegistries.ITEM.getKey(item);
                                                    String key = id.toString();
                                                    String display = OrderItemHelper.resolveDisplayName(key);
                                                    int qty = IntegerArgumentType.getInteger(ctx, "quantity");
                                                    long unitPrice = LongArgumentType.getLong(ctx, "unitPrice");

                                                    String err = orders.createOrder(sp, key, display, qty, unitPrice);
                                                    if (err != null) {
                                                        SoundHelper.play(sp, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                                                        ctx.getSource().sendFailure(Component.literal("[구매 의뢰] " + err));
                                                        return 0;
                                                    }
                                                    SoundHelper.play(sp, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
                                                    return 1;
                                                })))));

        var node = dispatcher.register(root);
        dispatcher.register(Commands.literal("orders").executes(node.getCommand()).redirect(node));
        dispatcher.register(Commands.literal("req").executes(node.getCommand()).redirect(node));
    }
}
