package com.zero624.smpcore.item;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.guild.GuildService;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lets players share their current dimension and coordinates in global chat (/here [memo])
 * or guild chat (/gc here [memo]), with click-to-copy and Nether/Overworld portal conversion on hover.
 */
public final class CoordShareCommands {
    private static final long COOLDOWN_MS = 5_000L;
    private static final int MAX_MEMO_LENGTH = 100;
    private static final Map<UUID, Long> LAST_SHARE_MS = new ConcurrentHashMap<>();

    private CoordShareCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var hereNode = dispatcher.register(
                Commands.literal("here")
                        .executes(ctx -> executeGlobalShare(ctx.getSource().getPlayerOrException(), null))
                        .then(Commands.argument("memo", StringArgument.greedyString())
                                .executes(ctx -> executeGlobalShare(
                                        ctx.getSource().getPlayerOrException(),
                                        StringArgument.getString(ctx, "memo"))))
        );

        dispatcher.register(
                Commands.literal("coords")
                        .executes(ctx -> executeGlobalShare(ctx.getSource().getPlayerOrException(), null))
                        .redirect(hereNode)
        );

        dispatcher.register(
                Commands.literal("pos")
                        .executes(ctx -> executeGlobalShare(ctx.getSource().getPlayerOrException(), null))
                        .redirect(hereNode)
        );
    }

    public static void onPlayerDisconnect(UUID uuid) {
        LAST_SHARE_MS.remove(uuid);
    }

    public static int executeGlobalShare(ServerPlayer player, String rawMemo) {
        return shareCoords(player, rawMemo, null, false);
    }

    public static int executeGuildShare(ServerPlayer player, String rawMemo, GuildService guilds) {
        return shareCoords(player, rawMemo, guilds, true);
    }

    private static int shareCoords(ServerPlayer player, String rawMemo, GuildService guilds, boolean guildOnly) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) {
            return 0;
        }

        GuildService.GuildData guild = null;
        GuildService.GuildMember member = null;
        if (guildOnly) {
            if (guilds == null) return 0;
            member = guilds.getMember(player.getUUID());
            guild = (member != null) ? guilds.getGuild(member.guildId()) : null;
            if (guild == null) {
                player.sendSystemMessage(Component.literal("[길드] 소속된 길드가 없습니다.")
                        .withStyle(ChatFormatting.RED));
                return 0;
            }
        }

        long now = System.currentTimeMillis();
        long prev = LAST_SHARE_MS.getOrDefault(player.getUUID(), 0L);
        long remainingMs = COOLDOWN_MS - (now - prev);
        if (remainingMs > 0L) {
            long secs = Math.max(1L, (remainingMs + 999L) / 1000L);
            player.sendSystemMessage(Component.literal("[좌표] 잠시 후 다시 공유할 수 있습니다. (" + secs + "초 남음)")
                    .withStyle(ChatFormatting.YELLOW));
            return 0;
        }
        LAST_SHARE_MS.put(player.getUUID(), now);

        int x = player.getBlockX();
        int y = player.getBlockY();
        int z = player.getBlockZ();
        ResourceKey<Level> dim = player.level().dimension();

        String dimName;
        ChatFormatting dimColor;
        String portalNote = null;
        if (dim.equals(Level.OVERWORLD)) {
            dimName = "오버월드";
            dimColor = ChatFormatting.GREEN;
            portalNote = String.format("네더 포탈 환산: X %d, Z %d", Math.floorDiv(x, 8), Math.floorDiv(z, 8));
        } else if (dim.equals(Level.NETHER)) {
            dimName = "네더";
            dimColor = ChatFormatting.RED;
            portalNote = String.format("오버월드 포탈 환산: X %d, Z %d", x * 8, z * 8);
        } else if (dim.equals(Level.END)) {
            dimName = "엔드";
            dimColor = ChatFormatting.LIGHT_PURPLE;
        } else {
            dimName = dim.identifier().getPath();
            dimColor = ChatFormatting.AQUA;
        }

        String copyText = x + " " + y + " " + z;
        MutableComponent hover = Component.literal("좌표: " + x + ", " + y + ", " + z + " (" + dimName + ")")
                .withStyle(ChatFormatting.YELLOW);
        if (portalNote != null) {
            hover.append(Component.literal("\n" + portalNote).withStyle(ChatFormatting.AQUA));
        }
        hover.append(Component.literal("\n클릭하여 좌표 복사").withStyle(ChatFormatting.GRAY));

        MutableComponent coordBadge = Component.literal("[" + dimName + " ")
                .withStyle(style -> style
                        .withColor(dimColor)
                        .withBold(true)
                        .withClickEvent(new ClickEvent.CopyToClipboard(copyText))
                        .withHoverEvent(new HoverEvent.ShowText(hover)))
                .append(Component.literal("X:" + x + " Y:" + y + " Z:" + z)
                        .withStyle(style -> style
                                .withColor(ChatFormatting.YELLOW)
                                .withBold(false)
                                .withClickEvent(new ClickEvent.CopyToClipboard(copyText))
                                .withHoverEvent(new HoverEvent.ShowText(hover))))
                .append(Component.literal("]")
                        .withStyle(style -> style
                                .withColor(dimColor)
                                .withBold(true)
                                .withClickEvent(new ClickEvent.CopyToClipboard(copyText))
                                .withHoverEvent(new HoverEvent.ShowText(hover))));

        String memo = sanitizeMemo(rawMemo);
        MutableComponent broadcast;
        if (guildOnly) {
            broadcast = Component.literal("[" + guild.tag + " 길드좌표] ")
                    .withStyle(guild.tagColor.formatting(), ChatFormatting.BOLD)
                    .append(Component.literal(player.getName().getString()).withStyle(ChatFormatting.WHITE));
        } else {
            broadcast = Component.literal("[좌표] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(player.getName().getString()).withStyle(ChatFormatting.AQUA));
        }

        if (memo.isEmpty()) {
            broadcast.append(Component.literal("님의 위치: ").withStyle(ChatFormatting.GRAY))
                    .append(coordBadge);
        } else {
            broadcast.append(Component.literal(": ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(memo + " ").withStyle(ChatFormatting.WHITE))
                    .append(coordBadge);
        }

        var server = player.level().getServer();
        if (guildOnly) {
            guilds.broadcastGuild(server, guild.id, broadcast);
        } else if (server != null) {
            server.getPlayerList().broadcastSystemMessage(broadcast, false);
        } else {
            player.sendSystemMessage(broadcast);
        }

        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.25f);
        return 1;
    }

    private static String sanitizeMemo(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[\\p{Cc}§]", "").trim();
        if (cleaned.length() > MAX_MEMO_LENGTH) {
            cleaned = cleaned.substring(0, MAX_MEMO_LENGTH);
        }
        return cleaned;
    }
}
