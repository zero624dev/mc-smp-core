package com.zero624.smpcore.item;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.LongArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;

public final class TicketCommands {
    private TicketCommands() {}

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            EconomyService economy,
            SmpConfig config
    ) {
        // /withdraw <amount> (alias: /cash) — withdraw balance into a physical check item
        var withdrawNode = dispatcher.register(
                Commands.literal("withdraw")
                        .then(Commands.argument("amount", LongArgument.longArg(1))
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (!sp.isAlive() || sp.isSpectator()) {
                                        ctx.getSource().sendFailure(Component.literal("[수표] 사망 또는 관전자 상태에서는 수표를 발행할 수 없습니다."));
                                        return 0;
                                    }
                                    long amount = LongArgument.getLong(ctx, "amount");
                                    boolean ok = economy.withdraw(sp.getUUID(), sp.getName().getString(), amount, "CASH_CHECK_WITHDRAW");
                                    if (!ok) {
                                        ctx.getSource().sendFailure(Component.literal("[수표] 잔액이 부족합니다."));
                                        return 0;
                                    }
                                    SpecialItems.giveOrDrop(sp, SpecialItems.createCashCheck(amount, config));
                                    SoundHelper.play(sp, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.0f);
                                    ctx.getSource().sendSuccess(() -> Component.literal("[수표] ")
                                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                                            .append(Component.literal(config.formatMoney(amount) + " 수표를 발행했습니다! (우클릭으로 입금)")
                                                    .withStyle(ChatFormatting.WHITE)),
                                            false);
                                    return 1;
                                }))
        );
        dispatcher.register(Commands.literal("cash").redirect(withdrawNode));
    }
}
