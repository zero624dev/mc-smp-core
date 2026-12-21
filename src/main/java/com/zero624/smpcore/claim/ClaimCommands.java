package com.zero624.smpcore.claim;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class ClaimCommands {
    private ClaimCommands() {}

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            ClaimService claimService,
            ClaimMovementHandler movement,
            EconomyService economy,
            SmpConfig config
    ) {
        var claimNode = dispatcher.register(
                Commands.literal("claim")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            openMap(sp, claimService, movement, economy, config);
                            return 1;
                        })
                        .then(Commands.literal("map")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    openMap(sp, claimService, movement, economy, config);
                                    return 1;
                                }))
                        .then(Commands.literal("here")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    return claimCurrentChunk(sp, claimService, movement, config);
                                }))
                        .then(Commands.literal("unclaim")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    return unclaimCurrentChunk(sp, claimService, config);
                                }))
                        .then(Commands.literal("border")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    boolean nowOn = movement.toggleBorderPreview(sp);
                                    SoundHelper.play(sp, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowOn ? 1.25f : 0.8f);
                                    sp.sendSystemMessage(Component.literal("[영토] ")
                                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                                            .append(Component.literal(nowOn
                                                    ? "청크 경계선 미리보기를 켰습니다. (60초간 내 화면에만 표시)"
                                                    : "청크 경계선 미리보기를 껐습니다.")
                                                    .withStyle(nowOn ? ChatFormatting.YELLOW : ChatFormatting.GRAY)));
                                    return 1;
                                }))
                        .then(Commands.literal("public")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    boolean nowPublic = claimService.togglePublicAccess(sp.getUUID());
                                    if (!nowPublic && sp.level().getServer() != null) {
                                        movement.ejectUnauthorizedForOwner(sp.level().getServer(), sp.getUUID());
                                    }
                                    SoundHelper.play(sp, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowPublic ? 1.2f : 0.8f);
                                    sp.sendSystemMessage(Component.literal("[영토] ")
                                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                                            .append(Component.literal(nowPublic
                                                    ? "내 영토를 '전체 손님 허용 (Lv.2)' 상태로 전환했습니다."
                                                    : "내 영토를 '비공개 (Lv.1 차단)' 상태로 전환했습니다.")
                                                    .withStyle(nowPublic ? ChatFormatting.YELLOW : ChatFormatting.RED)));
                                    return 1;
                                }))
                        // /claim guest <player> -> Lv.2 Guest
                        .then(Commands.literal("guest")
                                .then(Commands.argument("player", StringArgument.word())
                                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) ->
                                                suggestOnlineOthers(ctx.getSource(), builder)))
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String targetName = StringArgument.getString(ctx, "player");
                                            return setPlayerAccessByName(sp, targetName, ClaimAccessLevel.GUEST, claimService);
                                        })))
                        // /claim allow <player> [guest|member] -> defaults to Lv.3 Member
                        .then(Commands.literal("allow")
                                .then(Commands.argument("player", StringArgument.word())
                                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) ->
                                                suggestOnlineOthers(ctx.getSource(), builder)))
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String targetName = StringArgument.getString(ctx, "player");
                                            return setPlayerAccessByName(sp, targetName, ClaimAccessLevel.MEMBER, claimService);
                                        })
                                        .then(Commands.argument("tier", StringArgument.word())
                                                .suggests(SuggestionProviders.serverOnly((server, ctx, builder) ->
                                                        suggestStrings(List.of("guest", "member"), builder)))
                                                .executes(ctx -> {
                                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                                    String targetName = StringArgument.getString(ctx, "player");
                                                    String tierStr = StringArgument.getString(ctx, "tier").toLowerCase(Locale.ROOT);
                                                    ClaimAccessLevel lvl;
                                                    if (tierStr.equals("guest") || tierStr.equals("2") || tierStr.equals("손님")) {
                                                        lvl = ClaimAccessLevel.GUEST;
                                                    } else if (tierStr.equals("member") || tierStr.equals("3") || tierStr.equals("멤버")) {
                                                        lvl = ClaimAccessLevel.MEMBER;
                                                    } else {
                                                        sp.sendSystemMessage(Component.literal("[영토] 등급은 guest(손님) 또는 member(멤버)만 지정할 수 있습니다.")
                                                                .withStyle(ChatFormatting.RED));
                                                        return 0;
                                                    }
                                                    return setPlayerAccessByName(sp, targetName, lvl, claimService);
                                                }))))
                        .then(Commands.literal("disallow")
                                .then(Commands.argument("player", StringArgument.word())
                                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) ->
                                                suggestAllowedNames(ctx.getSource(), claimService, builder)))
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String targetName = StringArgument.getString(ctx, "player");
                                            return disallowPlayerByName(sp, targetName, claimService, movement);
                                        })))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("player", StringArgument.word())
                                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) ->
                                                suggestAllowedNames(ctx.getSource(), claimService, builder)))
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String targetName = StringArgument.getString(ctx, "player");
                                            return disallowPlayerByName(sp, targetName, claimService, movement);
                                        })))
                        .then(Commands.literal("list")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    return sendClaimList(sp, claimService, config);
                                }))
                        // OP moderation tools (OPs still obey claims normally unless they explicitly toggle /claim admin bypass)
                        .then(Commands.literal("admin")
                                .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                                .then(Commands.literal("unclaim")
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String dim = sp.level().dimension().identifier().toString();
                                            int cx = sp.blockPosition().getX() >> 4;
                                            int cz = sp.blockPosition().getZ() >> 4;
                                            ClaimService.ChunkClaim removed = claimService.adminUnclaimChunk(dim, cx, cz);
                                            if (removed == null) {
                                                ctx.getSource().sendFailure(Component.literal("현재 서 있는 청크는 점령되어 있지 않습니다."));
                                                return 0;
                                            }
                                            ctx.getSource().sendSuccess(() -> Component.literal("[관리자] ")
                                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                                    .append(Component.literal(String.format("%s (%d, %d) — %s님의 영토를 강제 해제했습니다.",
                                                            ClaimService.formatDimensionName(dim), cx, cz, removed.ownerName()))
                                                            .withStyle(ChatFormatting.YELLOW)), true);
                                            MinecraftServer server = sp.level().getServer();
                                            if (server != null) {
                                                ServerPlayer owner = server.getPlayerList().getPlayer(removed.ownerUuid());
                                                if (owner != null && !owner.getUUID().equals(sp.getUUID())) {
                                                    owner.sendSystemMessage(Component.literal("[영토] 관리자에 의해 "
                                                            + ClaimService.formatDimensionName(dim) + " (" + cx + ", " + cz + ") 청크 영토가 해제되었습니다.")
                                                            .withStyle(ChatFormatting.RED));
                                                }
                                            }
                                            return 1;
                                        }))
                                .then(Commands.literal("info")
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String dim = sp.level().dimension().identifier().toString();
                                            int cx = sp.blockPosition().getX() >> 4;
                                            int cz = sp.blockPosition().getZ() >> 4;
                                            ClaimService.ChunkClaim claim = claimService.getClaim(dim, cx, cz);
                                            if (claim == null) {
                                                sp.sendSystemMessage(Component.literal(String.format("[영토 정보] %s (%d, %d): 미점령 야생 구역",
                                                        ClaimService.formatDimensionName(dim), cx, cz)).withStyle(ChatFormatting.GRAY));
                                                return 1;
                                            }
                                            boolean pub = claimService.isPublicAccess(claim.ownerUuid());
                                            int members = claimService.countByLevel(claim.ownerUuid(), ClaimAccessLevel.MEMBER);
                                            int guests = claimService.countByLevel(claim.ownerUuid(), ClaimAccessLevel.GUEST);
                                            sp.sendSystemMessage(Component.literal(String.format(
                                                    "[영토 정보] %s (%d, %d) | 소유자: %s | 구매가: %s | 전체손님: %s | 멤버 %d명 · 손님 %d명",
                                                    ClaimService.formatDimensionName(dim), cx, cz,
                                                    claim.ownerName(), config.formatMoney(claim.paidPrice()),
                                                    pub ? "ON" : "OFF", members, guests))
                                                    .withStyle(ChatFormatting.AQUA));
                                            return 1;
                                        }))
                                .then(Commands.literal("bypass")
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            boolean nowOn = claimService.toggleAdminBypass(sp.getUUID());
                                            ctx.getSource().sendSuccess(() -> Component.literal("[관리자] 영토 제한 무시(Bypass): ")
                                                    .withStyle(ChatFormatting.GOLD)
                                                    .append(Component.literal(nowOn ? "ON (이번 접속 중 유지)" : "OFF")
                                                            .withStyle(nowOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)), false);
                                            return 1;
                                        })))
        );

        dispatcher.register(
                Commands.literal("land")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            openMap(sp, claimService, movement, economy, config);
                            return 1;
                        })
                        .redirect(claimNode)
        );
    }

    private static CompletableFuture<Suggestions> suggestOnlineOthers(SuggestionContext source, SuggestionsBuilder builder) {
        MinecraftServer server = source.server();
        List<String> names = new ArrayList<>();
        String self = (source.entity() instanceof ServerPlayer sp) ? sp.getName().getString() : "";
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            String n = online.getName().getString();
            if (!n.equalsIgnoreCase(self)) {
                names.add(n);
            }
        }
        return suggestStrings(names, builder);
    }

    private static CompletableFuture<Suggestions> suggestAllowedNames(
            SuggestionContext source,
            ClaimService claimService,
            SuggestionsBuilder builder
    ) {
        if (source.entity() instanceof ServerPlayer sp) {
            List<String> names = new ArrayList<>();
            for (ClaimService.AllowedEntry e : claimService.getAllowedEntries(sp.getUUID()).values()) {
                names.add(e.name());
            }
            return suggestStrings(names, builder);
        }
        return builder.buildFuture();
    }

    private static void openMap(
            ServerPlayer sp,
            ClaimService claimService,
            ClaimMovementHandler movement,
            EconomyService economy,
            SmpConfig config
    ) {
        if (!sp.isAlive() || sp.isRemoved() || sp.isSpectator()) return;
        SoundHelper.play(sp, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
        new ClaimMapGui(sp, claimService, movement, economy, config).open();
    }

    private static int claimCurrentChunk(
            ServerPlayer sp,
            ClaimService claimService,
            ClaimMovementHandler movement,
            SmpConfig config
    ) {
        String dim = sp.level().dimension().identifier().toString();
        int cx = sp.blockPosition().getX() >> 4;
        int cz = sp.blockPosition().getZ() >> 4;

        ClaimService.ClaimActionResult res = claimService.claimChunk(sp, dim, cx, cz);
        return switch (res.status()) {
            case SUCCESS -> {
                SoundHelper.play(sp, SoundEvents.PLAYER_LEVELUP, 0.55f, 1.3f);
                sp.sendSystemMessage(Component.literal("[영토] ")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                        .append(Component.literal(String.format("%s 청크 (%d, %d) 점령 완료! ",
                                ClaimService.formatDimensionName(dim), cx, cz)).withStyle(ChatFormatting.WHITE))
                        .append(Component.literal("-" + config.formatMoney(-res.goldDelta()))
                                .withStyle(ChatFormatting.YELLOW)));
                if (sp.level().getServer() != null) {
                    movement.ejectUnauthorizedInChunk(sp.level().getServer(), dim, cx, cz);
                }
                movement.enableBriefBorderPreview(sp);
                yield 1;
            }
            case ALREADY_CLAIMED_BY_SELF -> {
                sp.sendSystemMessage(Component.literal("[영토] 이미 내가 점령한 청크입니다.").withStyle(ChatFormatting.YELLOW));
                yield 0;
            }
            case ALREADY_CLAIMED_BY_OTHER -> {
                sp.sendSystemMessage(Component.literal("[영토] 이미 " + res.claim().ownerName() + "님이 점령한 청크입니다.")
                        .withStyle(ChatFormatting.RED));
                yield 0;
            }
            case INSUFFICIENT_FUNDS -> {
                SoundHelper.play(sp, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                sp.sendSystemMessage(Component.literal("[영토] 골드가 부족합니다! (필요: "
                        + config.formatMoney(claimService.getClaimPrice()) + ")").withStyle(ChatFormatting.RED));
                yield 0;
            }
            case LIMIT_REACHED -> {
                sp.sendSystemMessage(Component.literal("[영토] 최대 보유 가능 청크 수("
                        + config.claimMaxChunksPerPlayer + "개)에 도달했습니다.").withStyle(ChatFormatting.RED));
                yield 0;
            }
            case DISABLED -> {
                sp.sendSystemMessage(Component.literal("[영토] 현재 영토 점령 기능이 비활성화되어 있습니다.").withStyle(ChatFormatting.RED));
                yield 0;
            }
            default -> 0;
        };
    }

    private static int unclaimCurrentChunk(ServerPlayer sp, ClaimService claimService, SmpConfig config) {
        String dim = sp.level().dimension().identifier().toString();
        int cx = sp.blockPosition().getX() >> 4;
        int cz = sp.blockPosition().getZ() >> 4;

        ClaimService.ClaimActionResult res = claimService.unclaimChunk(sp, dim, cx, cz);
        return switch (res.status()) {
            case SUCCESS -> {
                SoundHelper.play(sp, SoundEvents.UI_BUTTON_CLICK.value(), 0.7f, 0.85f);
                sp.sendSystemMessage(Component.literal("[영토] ")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                        .append(Component.literal(String.format("%s 청크 (%d, %d) 점령 해제! ",
                                ClaimService.formatDimensionName(dim), cx, cz)).withStyle(ChatFormatting.WHITE))
                        .append(Component.literal("환급: +" + config.formatMoney(res.goldDelta()))
                                .withStyle(ChatFormatting.YELLOW)));
                yield 1;
            }
            case NOT_CLAIMED -> {
                sp.sendSystemMessage(Component.literal("[영토] 현재 서 있는 청크는 점령되어 있지 않습니다.").withStyle(ChatFormatting.GRAY));
                yield 0;
            }
            case NOT_OWNER -> {
                sp.sendSystemMessage(Component.literal("[영토] 본인의 영토만 해제할 수 있습니다. (소유자: "
                        + res.claim().ownerName() + ")").withStyle(ChatFormatting.RED));
                yield 0;
            }
            default -> 0;
        };
    }

    private static int setPlayerAccessByName(
            ServerPlayer sp,
            String inputName,
            ClaimAccessLevel level,
            ClaimService claimService
    ) {
        MinecraftServer server = sp.level().getServer();
        Optional<ClaimService.ResolvedPlayer> resolvedOpt = claimService.resolvePlayerByName(server, inputName);
        if (resolvedOpt.isEmpty()) {
            sp.sendSystemMessage(Component.literal("[영토] '" + inputName + "' 유저를 찾을 수 없습니다. (서버 접속 기록이 필요합니다)")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }
        ClaimService.ResolvedPlayer target = resolvedOpt.get();
        if (target.uuid().equals(sp.getUUID())) {
            sp.sendSystemMessage(Component.literal("[영토] 자기 자신은 별도로 설정할 필요가 없습니다.").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        boolean changed = claimService.setPlayerAccess(sp.getUUID(), target.uuid(), target.name(), level);
        if (!changed) {
            sp.sendSystemMessage(Component.literal("[영토] " + target.name() + "님은 이미 " + level.shortLabel() + " 권한입니다.")
                    .withStyle(ChatFormatting.YELLOW));
            return 0;
        }
        SoundHelper.play(sp, SoundEvents.PLAYER_LEVELUP, 0.5f, level == ClaimAccessLevel.MEMBER ? 1.3f : 1.1f);
        sp.sendSystemMessage(Component.literal("[영토] ")
                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                .append(Component.literal(target.name() + "님을 ").withStyle(ChatFormatting.WHITE))
                .append(Component.literal(level.shortLabel()).withStyle(level.color(), ChatFormatting.BOLD))
                .append(Component.literal("(으)로 설정했습니다.").withStyle(ChatFormatting.WHITE)));
        if (server != null) {
            ServerPlayer onlineTarget = server.getPlayerList().getPlayer(target.uuid());
            if (onlineTarget != null) {
                onlineTarget.sendSystemMessage(Component.literal("[영토] ")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                        .append(Component.literal(sp.getName().getString() + "님이 영토 ")
                                .withStyle(ChatFormatting.GRAY))
                        .append(Component.literal(level.shortLabel()).withStyle(level.color(), ChatFormatting.BOLD))
                        .append(Component.literal(" 권한을 부여했습니다.").withStyle(ChatFormatting.GRAY)));
            }
        }
        return 1;
    }

    private static int disallowPlayerByName(
            ServerPlayer sp,
            String inputName,
            ClaimService claimService,
            ClaimMovementHandler movement
    ) {
        Map<UUID, ClaimService.AllowedEntry> allowed = claimService.getAllowedEntries(sp.getUUID());
        UUID foundUuid = null;
        String foundName = null;
        for (ClaimService.AllowedEntry e : allowed.values()) {
            if (e.name().equalsIgnoreCase(inputName)) {
                foundUuid = e.uuid();
                foundName = e.name();
                break;
            }
        }
        if (foundUuid == null) {
            sp.sendSystemMessage(Component.literal("[영토] '" + inputName + "'님은 권한 목록에 없습니다.")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }
        claimService.disallowPlayer(sp.getUUID(), foundUuid);
        if (sp.level().getServer() != null) {
            movement.ejectUnauthorizedForOwner(sp.level().getServer(), sp.getUUID());
        }
        SoundHelper.play(sp, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.8f);
        sp.sendSystemMessage(Component.literal("[영토] ")
                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                .append(Component.literal(foundName + "님의 영토 권한을 해제했습니다. (Lv.1 차단)")
                        .withStyle(ChatFormatting.RED)));
        return 1;
    }

    private static int sendClaimList(ServerPlayer sp, ClaimService claimService, SmpConfig config) {
        UUID uuid = sp.getUUID();
        int total = claimService.getOwnedChunkCount(uuid);
        Map<String, Integer> byDim = claimService.getOwnedCountsByDimension(uuid);
        Map<UUID, ClaimService.AllowedEntry> allowed = claimService.getAllowedEntries(uuid);
        boolean isPublic = claimService.isPublicAccess(uuid);

        List<String> members = new ArrayList<>();
        List<String> guests = new ArrayList<>();
        for (ClaimService.AllowedEntry e : allowed.values()) {
            if (e.level() == ClaimAccessLevel.MEMBER) {
                members.add(e.name());
            } else if (e.level() == ClaimAccessLevel.GUEST) {
                guests.add(e.name());
            }
        }

        sp.sendSystemMessage(Component.literal("===== [ 내 영토 현황 ] =====")
                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
        sp.sendSystemMessage(Component.literal("총 보유 영토: " + total + "청크 (점령가: "
                + config.formatMoney(claimService.getClaimPrice()) + "/청크)")
                .withStyle(ChatFormatting.YELLOW));
        for (Map.Entry<String, Integer> entry : byDim.entrySet()) {
            sp.sendSystemMessage(Component.literal("  • " + ClaimService.formatDimensionName(entry.getKey())
                    + ": " + entry.getValue() + "청크").withStyle(ChatFormatting.GRAY));
        }
        sp.sendSystemMessage(Component.literal("전체 출입 설정: " + (isPublic ? "전체 손님 허용 (Lv.2)" : "비공개 (Lv.1 차단)"))
                .withStyle(isPublic ? ChatFormatting.YELLOW : ChatFormatting.WHITE));
        sp.sendSystemMessage(Component.literal("멤버 Lv.3 (" + members.size() + "명): "
                + (members.isEmpty() ? "없음" : String.join(", ", members)))
                .withStyle(ChatFormatting.GREEN));
        sp.sendSystemMessage(Component.literal("손님 Lv.2 (" + guests.size() + "명): "
                + (guests.isEmpty() ? "없음" : String.join(", ", guests)))
                .withStyle(ChatFormatting.YELLOW));
        return 1;
    }

    private static CompletableFuture<Suggestions> suggestStrings(Iterable<String> candidates, SuggestionsBuilder builder) {
        String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);
        for (String s : candidates) {
            if (s != null && s.toLowerCase(Locale.ROOT).startsWith(remaining)) {
                builder.suggest(s);
            }
        }
        return builder.buildFuture();
    }
}
