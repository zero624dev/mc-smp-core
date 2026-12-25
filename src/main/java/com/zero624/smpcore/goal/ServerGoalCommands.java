package com.zero624.smpcore.goal;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;

public final class ServerGoalCommands {
    private ServerGoalCommands() {}

    private static boolean canOpenGui(ServerPlayer sp, CommandSourceStack source) {
        if (!sp.isAlive() || sp.isSpectator()) {
            source.sendFailure(Component.literal("사망 또는 관전자 상태에서는 메뉴를 열 수 없습니다."));
            return false;
        }
        return true;
    }

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            ServerGoalService goals,
            EconomyService economy,
            SmpConfig config
    ) {
        var main = dispatcher.register(
                Commands.literal("goal")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            new ServerGoalGui(sp, goals, economy, config).open();
                            return 1;
                        })
                        .then(Commands.literal("mute")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    boolean muted = goals.toggleMute(sp);
                                    ctx.getSource().sendSuccess(() -> Component.literal(muted
                                            ? "[공동 목표] 보스바를 숨겼습니다."
                                            : "[공동 목표] 보스바를 다시 표시합니다.")
                                            .withStyle(muted ? ChatFormatting.GRAY : ChatFormatting.GREEN), false);
                                    return 1;
                                }))
                        .then(Commands.literal("skip")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (sp.isSpectator()) {
                                        ctx.getSource().sendFailure(Component.literal("[공동 목표] 관전자는 투표할 수 없습니다."));
                                        return 0;
                                    }
                                    ServerGoalService.SkipVoteResult res = goals.voteSkip(sp, ctx.getSource().getServer());
                                    switch (res.status()) {
                                        case NOT_ACTIVE -> {
                                            ctx.getSource().sendFailure(Component.literal("[공동 목표] 현재 진행 중인 공동 목표가 없습니다."));
                                            return 0;
                                        }
                                        case PROGRESS_TOO_HIGH -> {
                                            ctx.getSource().sendFailure(Component.literal("[공동 목표] 진행도가 50% 이상인 목표는 건너뛸 수 없습니다."));
                                            return 0;
                                        }
                                        case COOLDOWN -> {
                                            long mins = res.cooldownSecs() / 60;
                                            long secs = res.cooldownSecs() % 60;
                                            ctx.getSource().sendFailure(Component.literal(
                                                    String.format("[공동 목표] 건너뛰기 쿨타임이 남아 있습니다. (%d분 %02d초 후 가능)", mins, secs)));
                                            return 0;
                                        }
                                        case UNVOTED -> {
                                            ctx.getSource().sendSuccess(() -> Component.literal("[공동 목표] 건너뛰기 투표를 취소했습니다. ("
                                                    + res.currentVotes() + "/" + res.requiredVotes() + "명)")
                                                    .withStyle(ChatFormatting.GRAY), false);
                                            return 1;
                                        }
                                        case VOTED, SKIPPED -> {
                                            return 1;
                                        }
                                    }
                                    return 1;
                                })
                                .then(Commands.literal("force")
                                        .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                                        .executes(ctx -> {
                                            if (!goals.forceSkip(ctx.getSource().getServer())) {
                                                ctx.getSource().sendFailure(Component.literal("[공동 목표] 현재 진행 중인 공동 목표가 없습니다."));
                                                return 0;
                                            }
                                            return 1;
                                        })))
                        .then(Commands.literal("start")
                                .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                                .executes(ctx -> {
                                    goals.startNewGoal(ctx.getSource().getServer(), null);
                                    return 1;
                                })
                                .then(Commands.argument("id", StringArgument.word())
                                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> {
                                            String rem = builder.getRemainingLowerCase();
                                            for (ServerGoalType t : ServerGoalType.values()) {
                                                if (t.id().startsWith(rem)) {
                                                    builder.suggest(t.id(), Component.literal(t.title()));
                                                }
                                            }
                                            return builder.buildFuture();
                                        }))
                                        .executes(ctx -> {
                                            String id = StringArgument.getString(ctx, "id");
                                            ServerGoalType type = ServerGoalType.byId(id);
                                            if (type == null) {
                                                ctx.getSource().sendFailure(Component.literal("존재하지 않는 목표 ID입니다: " + id));
                                                return 0;
                                            }
                                            goals.startNewGoal(ctx.getSource().getServer(), type);
                                            return 1;
                                        })))
                        .then(Commands.literal("complete")
                                .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                                .executes(ctx -> {
                                    if (goals.getPhase() != ServerGoalService.Phase.ACTIVE) {
                                        ctx.getSource().sendFailure(Component.literal("현재 진행 중인 공동 목표가 없습니다."));
                                        return 0;
                                    }
                                    goals.forceComplete(ctx.getSource().getServer());
                                    return 1;
                                }))
        );

        dispatcher.register(Commands.literal("project").executes(ctx -> {
            ServerPlayer sp = ctx.getSource().getPlayerOrException();
            if (!canOpenGui(sp, ctx.getSource())) return 0;
            new ServerGoalGui(sp, goals, economy, config).open();
            return 1;
        }).redirect(main));
    }
}
