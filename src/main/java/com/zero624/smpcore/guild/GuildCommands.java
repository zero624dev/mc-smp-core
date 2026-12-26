package com.zero624.smpcore.guild;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.LongArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;

import java.util.List;

public final class GuildCommands {
    private GuildCommands() {}

    private static boolean canOpenGui(ServerPlayer sp, CommandSourceStack source) {
        if (!sp.isAlive() || sp.isSpectator()) {
            source.sendFailure(Component.literal("사망 또는 관전자 상태에서는 메뉴를 열 수 없습니다."));
            return false;
        }
        return true;
    }

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            GuildService guilds,
            EconomyService economy,
            SmpConfig config
    ) {
        var main = dispatcher.register(
                Commands.literal("guild")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            GuildGui.openFor(sp, guilds, economy, config);
                            return 1;
                        })
                        .then(Commands.literal("browse")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (!canOpenGui(sp, ctx.getSource())) return 0;
                                    new GuildBrowserGui(sp, guilds, economy, config).open();
                                    return 1;
                                }))
                        .then(Commands.literal("missions")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (!canOpenGui(sp, ctx.getSource())) return 0;
                                    if (guilds.getPlayerGuild(sp.getUUID()) == null) {
                                        ctx.getSource().sendFailure(Component.literal("[길드] 소속된 길드가 없습니다."));
                                        return 0;
                                    }
                                    new GuildMissionsGui(sp, guilds, economy, config).open();
                                    return 1;
                                }))
                        .then(Commands.literal("upgrades")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (!canOpenGui(sp, ctx.getSource())) return 0;
                                    if (guilds.getPlayerGuild(sp.getUUID()) == null) {
                                        ctx.getSource().sendFailure(Component.literal("[길드] 소속된 길드가 없습니다."));
                                        return 0;
                                    }
                                    new GuildUpgradesGui(sp, guilds, economy, config).open();
                                    return 1;
                                }))
                        .then(Commands.literal("buffs")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (!canOpenGui(sp, ctx.getSource())) return 0;
                                    if (guilds.getPlayerGuild(sp.getUUID()) == null) {
                                        ctx.getSource().sendFailure(Component.literal("[길드] 소속된 길드가 없습니다."));
                                        return 0;
                                    }
                                    new GuildBuffsGui(sp, guilds, economy, config).open();
                                    return 1;
                                }))
                        .then(Commands.literal("top")
                                .executes(ctx -> {
                                    List<GuildService.GuildData> top = guilds.getAllGuildsSorted();
                                    ctx.getSource().sendSuccess(() -> Component.literal("─── ★ [길드 랭킹 TOP 10] ───")
                                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
                                    if (top.isEmpty()) {
                                        ctx.getSource().sendSuccess(() -> Component.literal("아직 창설된 길드가 없습니다.")
                                                .withStyle(ChatFormatting.GRAY), false);
                                        return 1;
                                    }
                                    int limit = Math.min(10, top.size());
                                    for (int i = 0; i < limit; i++) {
                                        GuildService.GuildData g = top.get(i);
                                        int rank = i + 1;
                                        int mems = guilds.getMemberCount(g.id);
                                        int cap = guilds.getMaxMembers(g);
                                        ctx.getSource().sendSuccess(() -> Component.literal(rank + "위. ")
                                                .withStyle(ChatFormatting.YELLOW)
                                                .append(Component.literal("[" + g.tag + "] ")
                                                        .withStyle(g.tagColor.formatting(), ChatFormatting.BOLD))
                                                .append(Component.literal(g.name + " ").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
                                                .append(Component.literal(String.format("Lv.%d (%,d XP) ", g.level, g.xp))
                                                        .withStyle(ChatFormatting.AQUA))
                                                .append(Component.literal("| " + mems + "/" + cap + "명 | 은행 " + config.formatMoney(g.bankBalance))
                                                        .withStyle(ChatFormatting.GRAY)), false);
                                    }
                                    return 1;
                                }))
                        .then(Commands.literal("create")
                                .then(Commands.argument("name_and_tag", StringArgument.greedyString())
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String raw = StringArgument.getString(ctx, "name_and_tag").trim();
                                            String[] parts = raw.split("\\s+");
                                            if (parts.length != 2) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] 사용법: /guild create <길드이름> <태그> (공백 없이 각각 2~12자, 2~4자)"));
                                                return 0;
                                            }
                                            String name = parts[0];
                                            String tag = parts[1];
                                            String err = guilds.createGuild(sp, name, tag);
                                            if (err != null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] " + err));
                                                return 0;
                                            }
                                            SoundHelper.play(sp, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE.value(), 0.8f, 1.1f);
                                            ctx.getSource().sendSuccess(() -> Component.literal("✦ [길드 창설 완료] ")
                                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                                    .append(Component.literal("[" + tag + "] " + name + " 길드가 창설되었습니다! (/guild)")
                                                            .withStyle(ChatFormatting.GREEN)), false);
                                            return 1;
                                        })))
                        .then(Commands.literal("invite")
                                .then(Commands.argument("target", EntityArgument.player())
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                            String err = guilds.invitePlayer(sp, target);
                                            if (err != null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] " + err));
                                                return 0;
                                            }
                                            ctx.getSource().sendSuccess(() -> Component.literal("[길드] " + target.getName().getString()
                                                    + "님에게 길드 초대를 보냈습니다.").withStyle(ChatFormatting.GREEN), false);
                                            return 1;
                                        })))
                        .then(Commands.literal("accept")
                                .then(Commands.argument("guild", StringArgument.greedyString())
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String gName = StringArgument.getString(ctx, "guild").trim();
                                            String err = guilds.acceptInvite(sp, gName);
                                            if (err != null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] " + err));
                                                return 0;
                                            }
                                            SoundHelper.play(sp, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
                                            ctx.getSource().sendSuccess(() -> Component.literal("✦ [길드] " + gName + " 길드에 가입했습니다!")
                                                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD), false);
                                            return 1;
                                        })))
                        .then(Commands.literal("join")
                                .then(Commands.argument("guild", StringArgument.greedyString())
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String gName = StringArgument.getString(ctx, "guild").trim();
                                            GuildService.GuildData g = guilds.findGuildByNameOrTag(gName);
                                            if (g == null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] 존재하지 않는 길드입니다: " + gName));
                                                return 0;
                                            }
                                            GuildService.JoinAttemptStatus st = guilds.requestOrJoinGuild(sp, g.id);
                                            switch (st) {
                                                case JOINED_IMMEDIATELY -> {
                                                    SoundHelper.play(sp, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
                                                    ctx.getSource().sendSuccess(() -> Component.literal("✦ [길드] [" + g.tag + "] " + g.name + " 길드에 가입했습니다!")
                                                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD), false);
                                                }
                                                case REQUEST_SENT -> ctx.getSource().sendSuccess(() -> Component.literal("[길드] [" + g.tag + "] " + g.name
                                                        + " 길드에 가입 신청을 보냈습니다!").withStyle(ChatFormatting.AQUA), false);
                                                case ALREADY_IN_GUILD -> ctx.getSource().sendFailure(Component.literal("[길드] 이미 길드에 소속되어 있습니다."));
                                                case FULL -> ctx.getSource().sendFailure(Component.literal("[길드] 길드 정원이 가득 찼습니다."));
                                                case ALREADY_REQUESTED -> ctx.getSource().sendFailure(Component.literal("[길드] 이미 가입 신청을 보냈습니다."));
                                                default -> {}
                                            }
                                            return 1;
                                        })))
                        .then(Commands.literal("chest")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (!canOpenGui(sp, ctx.getSource())) return 0;
                                    GuildService.GuildData g = guilds.getPlayerGuild(sp.getUUID());
                                    if (g == null) {
                                        ctx.getSource().sendFailure(Component.literal("[길드] 소속된 길드가 없습니다."));
                                        return 0;
                                    }
                                    SoundHelper.play(sp, SoundEvents.CHEST_OPEN, 0.7f, 1.0f);
                                    new GuildChestGui(sp, guilds, economy, config, g.id, g.tag, g.name).open();
                                    return 1;
                                }))
                        .then(Commands.literal("bank")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (!canOpenGui(sp, ctx.getSource())) return 0;
                                    if (guilds.getPlayerGuild(sp.getUUID()) == null) {
                                        ctx.getSource().sendFailure(Component.literal("[길드] 소속된 길드가 없습니다."));
                                        return 0;
                                    }
                                    new GuildBankGui(sp, guilds, economy, config).open();
                                    return 1;
                                })
                                .then(Commands.literal("deposit")
                                        .then(Commands.argument("amount", LongArgument.longArg(1))
                                                .executes(ctx -> {
                                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                                    long amt = LongArgument.getLong(ctx, "amount");
                                                    String err = guilds.depositBank(sp, amt);
                                                    if (err != null) {
                                                        ctx.getSource().sendFailure(Component.literal("[길드 은행] " + err));
                                                        return 0;
                                                    }
                                                    ctx.getSource().sendSuccess(() -> Component.literal("[길드 은행] " + config.formatMoney(amt)
                                                            + "을(를) 입금했습니다.").withStyle(ChatFormatting.GREEN), false);
                                                    return 1;
                                                })))
                                .then(Commands.literal("withdraw")
                                        .then(Commands.argument("amount", LongArgument.longArg(1))
                                                .executes(ctx -> {
                                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                                    long amt = LongArgument.getLong(ctx, "amount");
                                                    String err = guilds.withdrawBank(sp, amt);
                                                    if (err != null) {
                                                        ctx.getSource().sendFailure(Component.literal("[길드 은행] " + err));
                                                        return 0;
                                                    }
                                                    ctx.getSource().sendSuccess(() -> Component.literal("[길드 은행] " + config.formatMoney(amt)
                                                            + "을(를) 출금했습니다.").withStyle(ChatFormatting.YELLOW), false);
                                                    return 1;
                                                }))))
                        .then(Commands.literal("rename")
                                .then(Commands.argument("name", StringArgument.greedyString())
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String newName = StringArgument.getString(ctx, "name").trim();
                                            if (newName.isEmpty() || newName.contains(" ")) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] 사용법: /guild rename <새이름> (공백 없이 2~12자)"));
                                                return 0;
                                            }
                                            String err = guilds.renameGuild(sp, newName);
                                            if (err != null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] " + err));
                                                return 0;
                                            }
                                            SoundHelper.play(sp, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
                                            return 1;
                                        })))
                        .then(Commands.literal("tag")
                                .then(Commands.argument("tag", StringArgument.greedyString())
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String newTag = StringArgument.getString(ctx, "tag").trim();
                                            if (newTag.isEmpty() || newTag.contains(" ")) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] 사용법: /guild tag <새태그> (공백 없이 2~4자)"));
                                                return 0;
                                            }
                                            String err = guilds.setTag(sp, newTag);
                                            if (err != null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] " + err));
                                                return 0;
                                            }
                                            SoundHelper.play(sp, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
                                            return 1;
                                        })))
                        .then(Commands.literal("color")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (!canOpenGui(sp, ctx.getSource())) return 0;
                                    if (guilds.getPlayerGuild(sp.getUUID()) == null) {
                                        ctx.getSource().sendFailure(Component.literal("[길드] 소속된 길드가 없습니다."));
                                        return 0;
                                    }
                                    new GuildColorGui(sp, guilds, economy, config).open();
                                    return 1;
                                })
                                .then(Commands.argument("color", StringArgument.greedyString())
                                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> {
                                            String rem = builder.getRemainingLowerCase();
                                            for (GuildTagColor c : GuildTagColor.values()) {
                                                String key = c.name().toLowerCase();
                                                if (key.startsWith(rem) || c.label().startsWith(rem)) {
                                                    builder.suggest(key, Component.literal(c.label()).withStyle(c.formatting()));
                                                }
                                            }
                                            return builder.buildFuture();
                                        }))
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String raw = StringArgument.getString(ctx, "color").trim();
                                            GuildTagColor color = GuildTagColor.parseStrict(raw);
                                            if (color == null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] 알 수 없는 색상입니다. /guild color 로 GUI에서 선택해보세요!"));
                                                return 0;
                                            }
                                            String err = guilds.setTagColor(sp, color);
                                            if (err != null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] " + err));
                                                return 0;
                                            }
                                            SoundHelper.play(sp, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
                                            return 1;
                                        })))
                        .then(Commands.literal("public")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (!guilds.togglePublicJoin(sp)) {
                                        ctx.getSource().sendFailure(Component.literal("[길드] 길드장만 공개 가입 설정을 변경할 수 있습니다."));
                                        return 0;
                                    }
                                    GuildService.GuildData g = guilds.getPlayerGuild(sp.getUUID());
                                    ctx.getSource().sendSuccess(() -> Component.literal("[길드] 공개 가입이 "
                                            + (g != null && g.publicJoin ? "ON (즉시 가입)" : "OFF (승인/초대 전용)") + "으로 변경되었습니다.")
                                            .withStyle(ChatFormatting.AQUA), false);
                                    return 1;
                                }))
                        .then(Commands.literal("transfer")
                                .then(Commands.argument("target", StringArgument.word())
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String targetName = StringArgument.getString(ctx, "target");
                                            GuildService.GuildData g = guilds.getPlayerGuild(sp.getUUID());
                                            if (g == null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] 소속된 길드가 없습니다."));
                                                return 0;
                                            }
                                            GuildService.GuildMember target = findMemberByName(guilds.getMembers(g.id), targetName);
                                            if (target == null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] 해당 닉네임의 길드원을 찾을 수 없습니다."));
                                                return 0;
                                            }
                                            String err = guilds.transferLeadership(sp, target.uuid());
                                            if (err != null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] " + err));
                                                return 0;
                                            }
                                            return 1;
                                        })))
                        .then(Commands.literal("kick")
                                .then(Commands.argument("target", StringArgument.word())
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String targetName = StringArgument.getString(ctx, "target");
                                            GuildService.GuildData g = guilds.getPlayerGuild(sp.getUUID());
                                            if (g == null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] 소속된 길드가 없습니다."));
                                                return 0;
                                            }
                                            GuildService.GuildMember target = findMemberByName(guilds.getMembers(g.id), targetName);
                                            if (target == null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] 해당 닉네임의 길드원을 찾을 수 없습니다."));
                                                return 0;
                                            }
                                            String err = guilds.kickMember(sp, target.uuid());
                                            if (err != null) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] " + err));
                                                return 0;
                                            }
                                            return 1;
                                        })))
                        .then(Commands.literal("leave")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    String err = guilds.leaveGuild(sp);
                                    if (err != null) {
                                        ctx.getSource().sendFailure(Component.literal("[길드] " + err));
                                        return 0;
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal("[길드] 길드에서 탈퇴했습니다.")
                                            .withStyle(ChatFormatting.YELLOW), false);
                                    return 1;
                                }))
                        .then(Commands.literal("disband")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    String err = guilds.disbandGuild(sp);
                                    if (err != null) {
                                        ctx.getSource().sendFailure(Component.literal("[길드] " + err));
                                        return 0;
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal("[길드] 길드를 해산했습니다.")
                                            .withStyle(ChatFormatting.RED), false);
                                    return 1;
                                }))
                        .then(Commands.literal("chat")
                                .then(Commands.literal("here")
                                        .executes(ctx -> com.zero624.smpcore.item.CoordShareCommands.executeGuildShare(
                                                ctx.getSource().getPlayerOrException(), null, guilds))
                                        .then(Commands.argument("memo", StringArgument.greedyString())
                                                .executes(ctx -> com.zero624.smpcore.item.CoordShareCommands.executeGuildShare(
                                                        ctx.getSource().getPlayerOrException(),
                                                        StringArgument.getString(ctx, "memo"), guilds))))
                                .then(Commands.argument("message", StringArgument.greedyString())
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String msg = StringArgument.getString(ctx, "message");
                                            if (!guilds.sendGuildChat(sp, msg)) {
                                                ctx.getSource().sendFailure(Component.literal("[길드] 소속된 길드가 없습니다."));
                                                return 0;
                                            }
                                            return 1;
                                        })))
        );

        dispatcher.register(Commands.literal("g").executes(ctx -> {
            ServerPlayer sp = ctx.getSource().getPlayerOrException();
            if (!canOpenGui(sp, ctx.getSource())) return 0;
            GuildGui.openFor(sp, guilds, economy, config);
            return 1;
        }).redirect(main));

        dispatcher.register(Commands.literal("gc")
                .then(Commands.literal("here")
                        .executes(ctx -> com.zero624.smpcore.item.CoordShareCommands.executeGuildShare(
                                ctx.getSource().getPlayerOrException(), null, guilds))
                        .then(Commands.argument("memo", StringArgument.greedyString())
                                .executes(ctx -> com.zero624.smpcore.item.CoordShareCommands.executeGuildShare(
                                        ctx.getSource().getPlayerOrException(),
                                        StringArgument.getString(ctx, "memo"), guilds))))
                .then(Commands.argument("message", StringArgument.greedyString())
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            String msg = StringArgument.getString(ctx, "message");
                            if (!guilds.sendGuildChat(sp, msg)) {
                                ctx.getSource().sendFailure(Component.literal("[길드] 소속된 길드가 없습니다."));
                                return 0;
                            }
                            return 1;
                        })));
    }

    private static GuildService.GuildMember findMemberByName(List<GuildService.GuildMember> list, String name) {
        for (GuildService.GuildMember m : list) {
            if (m.name().equalsIgnoreCase(name)) return m;
        }
        return null;
    }
}
