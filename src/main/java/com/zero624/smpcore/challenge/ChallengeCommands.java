package com.zero624.smpcore.challenge;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;

import java.util.List;

public final class ChallengeCommands {
    private ChallengeCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, ChallengeService challenges) {
        dispatcher.register(
                Commands.literal("challenge")
                        .executes(ctx -> {
                            if (challenges.getPhase() == ChallengeService.Phase.IDLE) {
                                ctx.getSource().sendSuccess(() -> Component.literal("[챌린지] 현재 진행 중인 스턴트 챌린지가 없습니다.")
                                        .withStyle(ChatFormatting.GRAY), false);
                                return 1;
                            }
                            ChallengeType type = challenges.getCurrentType();
                            long secs = challenges.getSecondsRemaining();
                            ctx.getSource().sendSuccess(() -> Component.literal("[챌린지] " + type.title()
                                    + " (" + (challenges.getPhase() == ChallengeService.Phase.PREP ? "예고" : "진행 중")
                                    + ", 남은 시간: " + (secs / 60) + "분 " + (secs % 60) + "초)")
                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
                            ctx.getSource().sendSuccess(() -> Component.literal("규칙: " + challenges.buildDetailedRule())
                                    .withStyle(ChatFormatting.WHITE), false);
                            var top3 = challenges.getCurrentTopScores(3);
                            if (top3.isEmpty()) {
                                ctx.getSource().sendSuccess(() -> Component.literal("현재 순위: 아직 기록이 없습니다.")
                                        .withStyle(ChatFormatting.GRAY), false);
                            } else {
                                for (int i = 0; i < top3.size(); i++) {
                                    int rank = i + 1;
                                    var entry = top3.get(i);
                                    double displayVal = challenges.formatDisplayScore(entry.getValue());
                                    String name = challenges.getParticipantName(entry.getKey());
                                    ctx.getSource().sendSuccess(() -> Component.literal(rank + "위. " + name + " - "
                                            + String.format("%.1f%s", displayVal, type.unit()))
                                            .withStyle(ChatFormatting.YELLOW), false);
                                }
                            }
                            if (ctx.getSource().getEntity() instanceof ServerPlayer sp) {
                                String myText = challenges.hasPlayerScore(sp.getUUID())
                                        ? String.format("%.1f%s", challenges.formatDisplayScore(challenges.getPlayerScore(sp.getUUID())), type.unit())
                                        : "기록 없음";
                                ctx.getSource().sendSuccess(() -> Component.literal("내 현재 기록: " + myText)
                                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD), false);
                            }
                            return 1;
                        })
                        .then(Commands.literal("join")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    String err = challenges.joinGathering(sp);
                                    if (err != null) {
                                        ctx.getSource().sendFailure(Component.literal("[챌린지] " + err));
                                        return 0;
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal("[챌린지] 집결 위치로 이동하여 참가했습니다! (이탈: /challenge leave)")
                                            .withStyle(ChatFormatting.GREEN), false);
                                    return 1;
                                }))
                        .then(Commands.literal("leave")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    String err = challenges.leaveGathering(sp);
                                    if (err != null) {
                                        ctx.getSource().sendFailure(Component.literal("[챌린지] " + err));
                                        return 0;
                                    }
                                    return 1;
                                }))
                        .then(Commands.literal("mute")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    boolean muted = challenges.toggleMute(sp);
                                    ctx.getSource().sendSuccess(() -> Component.literal(muted
                                            ? "[챌린지] 알림 및 보스바를 숨겼습니다. 다시 켜려면 /challenge mute"
                                            : "[챌린지] 알림 및 보스바를 다시 표시합니다.")
                                            .withStyle(muted ? ChatFormatting.GRAY : ChatFormatting.GREEN), false);
                                    return 1;
                                }))
                        .then(Commands.literal("top")
                                .executes(ctx -> {
                                    List<ChallengeService.RankingEntry> top = challenges.getTopRankings(10);
                                    ctx.getSource().sendSuccess(() -> Component.literal("===== [ 챌린지 포인트 랭킹 TOP 10 ] =====")
                                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
                                    int rank = 1;
                                    for (ChallengeService.RankingEntry e : top) {
                                        int r = rank++;
                                        ctx.getSource().sendSuccess(() -> Component.literal(r + "위. ")
                                                .withStyle(ChatFormatting.YELLOW)
                                                .append(Component.literal(e.name() + " ").withStyle(ChatFormatting.WHITE))
                                                .append(Component.literal(e.totalPoints() + "pt (우승 " + e.wins() + "회)")
                                                        .withStyle(ChatFormatting.AQUA)), false);
                                    }
                                    return 1;
                                }))
                        .then(Commands.literal("list")
                                .executes(ctx -> {
                                    ctx.getSource().sendSuccess(() -> Component.literal("===== [ 스턴트 챌린지 풀 (" + ChallengeType.values().length + "종) ] =====")
                                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
                                    for (ChallengeType t : ChallengeType.values()) {
                                        ctx.getSource().sendSuccess(() -> Component.literal("[" + t.theme() + "] " + t.title() + " ")
                                                .withStyle(ChatFormatting.YELLOW)
                                                .append(Component.literal("(" + t.id() + ")").withStyle(ChatFormatting.DARK_GRAY)), false);
                                    }
                                    return 1;
                                }))
                        .then(Commands.literal("start")
                                .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                                .executes(ctx -> {
                                    boolean ok = challenges.startRandomChallenge(ctx.getSource().getServer());
                                    if (!ok) {
                                        ctx.getSource().sendFailure(Component.literal("이미 진행 중인 챌린지가 있습니다."));
                                        return 0;
                                    }
                                    return 1;
                                })
                                .then(Commands.argument("id", StringArgument.word())
                                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> {
                                            String rem = builder.getRemainingLowerCase();
                                            for (ChallengeType t : ChallengeType.values()) {
                                                if (t.id().startsWith(rem)) {
                                                    builder.suggest(t.id(), Component.literal("[" + t.theme() + "] " + t.title()));
                                                }
                                            }
                                            return builder.buildFuture();
                                        }))
                                        .executes(ctx -> {
                                            String id = StringArgument.getString(ctx, "id");
                                            ChallengeType type = ChallengeType.byId(id);
                                            if (type == null) {
                                                ctx.getSource().sendFailure(Component.literal("존재하지 않는 챌린지 ID입니다. /challenge list 로 확인하세요."));
                                                return 0;
                                            }
                                            boolean ok = challenges.startChallenge(ctx.getSource().getServer(), type, true);
                                            if (!ok) {
                                                ctx.getSource().sendFailure(Component.literal("이미 진행 중인 챌린지가 있습니다."));
                                                return 0;
                                            }
                                            return 1;
                                        })))
                        .then(Commands.literal("stop")
                                .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                                .executes(ctx -> {
                                    challenges.forceStop(ctx.getSource().getServer());
                                    return 1;
                                }))
        );
    }
}
