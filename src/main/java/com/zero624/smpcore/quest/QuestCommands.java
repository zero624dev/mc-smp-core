package com.zero624.smpcore.quest;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public final class QuestCommands {
    private QuestCommands() {}

    private static boolean canOpenGui(ServerPlayer sp, CommandSourceStack source) {
        if (!sp.isAlive() || sp.isSpectator()) {
            source.sendFailure(Component.literal("사망 또는 관전자 상태에서는 메뉴를 열 수 없습니다."));
            return false;
        }
        return true;
    }

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            QuestService quests,
            EconomyService economy,
            SmpConfig config
    ) {
        var main = dispatcher.register(
                Commands.literal("quest")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            new QuestGui(sp, quests, economy, config).open();
                            return 1;
                        })
        );
        dispatcher.register(
                Commands.literal("q")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            new QuestGui(sp, quests, economy, config).open();
                            return 1;
                        })
                        .redirect(main)
        );
    }
}
