package com.zero624.smpcore.codex;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;

public final class CodexCommands {
    private CodexCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CodexService codex, SmpConfig config) {
        dispatcher.register(
                Commands.literal("codex")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            new CodexGui(sp, codex, config).open();
                            return 1;
                        })
        );
    }
}
