package com.zero624.smpcore.guild;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.ItemStackSerializer;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public class GuildService {
    public static final int CHEST_SIZE = 45;
    private static final long INVITE_TTL_MS = 5 * 60 * 1000L;
    private static final Pattern VALID_NAME = Pattern.compile("^[a-zA-Z0-9가-힣_-]{2,12}$");
    private static final Pattern VALID_TAG = Pattern.compile("^[a-zA-Z0-9가-힣]{2,4}$");

    public static class GuildData {
        public final long id;
        public volatile String name;
        public volatile String tag;
        public volatile GuildTagColor tagColor;
        public UUID leaderUuid;
        public String leaderName;
        public long bankBalance;
        public boolean publicJoin;
        public boolean memberWithdraw;
        public final long createdAt;

        public GuildData(long id, String name, String tag, GuildTagColor tagColor, UUID leaderUuid, String leaderName,
                         long bankBalance, boolean publicJoin, boolean memberWithdraw, long createdAt) {
            this.id = id;
            this.name = name;
            this.tag = tag;
            this.tagColor = tagColor != null ? tagColor : GuildTagColor.DARK_AQUA;
            this.leaderUuid = leaderUuid;
            this.leaderName = leaderName;
            this.bankBalance = bankBalance;
            this.publicJoin = publicJoin;
            this.memberWithdraw = memberWithdraw;
            this.createdAt = createdAt;
        }
    }

    public record GuildMember(UUID uuid, long guildId, String name, GuildRole role, long joinedAt) {}
    public record JoinRequest(long guildId, UUID playerUuid, String playerName, long requestedAt) {}
    public record BankLogEntry(String actorName, long delta, long balanceAfter, long createdAt) {}
    private record PendingInvite(long guildId, String guildName, String inviterName, long expiresAtMs) {}

    private static class SharedChestHolder {
        final SimpleContainer container;
        volatile boolean dirty = false;

        SharedChestHolder(long guildId, GuildService owner) {
            this.container = new SimpleContainer(CHEST_SIZE) {
                @Override
                public void setChanged() {
                    super.setChanged();
                    dirty = true;
                }
            };
        }
    }

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;

    private final Map<Long, GuildData> guildsById = new ConcurrentHashMap<>();
    private final Map<UUID, Long> guildByMember = new ConcurrentHashMap<>();
    private final Map<Long, Map<UUID, GuildMember>> membersByGuild = new ConcurrentHashMap<>();
    private final Map<UUID, Map<Long, PendingInvite>> invitesByTarget = new ConcurrentHashMap<>();
    private final Map<Long, SharedChestHolder> chestsByGuild = new ConcurrentHashMap<>();
    private final Map<Long, Set<GuildChestGui>> openChestsByGuild = new ConcurrentHashMap<>();

    private long tickCounter = 0L;

    public void trackOpenChest(long guildId, GuildChestGui gui) {
        openChestsByGuild.computeIfAbsent(guildId, k -> ConcurrentHashMap.newKeySet()).add(gui);
    }

    public void untrackOpenChest(long guildId, GuildChestGui gui) {
        Set<GuildChestGui> set = openChestsByGuild.get(guildId);
        if (set != null) {
            set.remove(gui);
            if (set.isEmpty()) openChestsByGuild.remove(guildId, set);
        }
    }

    public void closeOpenChestsForPlayer(long guildId, UUID playerUuid) {
        Set<GuildChestGui> set = openChestsByGuild.get(guildId);
        if (set == null || set.isEmpty()) return;
        for (GuildChestGui gui : new ArrayList<>(set)) {
            if (gui.getPlayer().getUUID().equals(playerUuid)) {
                gui.close();
            }
        }
    }

    public void closeAllOpenChestsForGuild(long guildId) {
        Set<GuildChestGui> set = openChestsByGuild.get(guildId);
        if (set == null || set.isEmpty()) return;
        for (GuildChestGui gui : new ArrayList<>(set)) {
            gui.close();
        }
    }

    public void onPlayerDisconnect(UUID uuid) {
        invitesByTarget.remove(uuid);
    }

    public void closeAllOpenChests() {
        for (Long gid : new ArrayList<>(openChestsByGuild.keySet())) {
            closeAllOpenChestsForGuild(gid);
        }
    }

    public GuildService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
    }

    public void loadAll() {
        guildsById.clear();
        guildByMember.clear();
        membersByGuild.clear();

        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, name, tag, tag_color, leader_uuid, leader_name, bank_balance, public_join, member_withdraw, created_at FROM guilds");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long id = rs.getLong("id");
                    GuildData g = new GuildData(
                            id,
                            rs.getString("name"),
                            rs.getString("tag"),
                            GuildTagColor.fromString(rs.getString("tag_color")),
                            UUID.fromString(rs.getString("leader_uuid")),
                            rs.getString("leader_name"),
                            rs.getLong("bank_balance"),
                            rs.getInt("public_join") == 1,
                            rs.getInt("member_withdraw") == 1,
                            rs.getLong("created_at")
                    );
                    guildsById.put(id, g);
                    membersByGuild.put(id, new ConcurrentHashMap<>());
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT uuid, guild_id, name, role, joined_at FROM guild_members");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID uuid = UUID.fromString(rs.getString("uuid"));
                    long guildId = rs.getLong("guild_id");
                    if (!guildsById.containsKey(guildId)) continue;
                    GuildMember m = new GuildMember(
                            uuid, guildId, rs.getString("name"),
                            GuildRole.fromDb(rs.getString("role")),
                            rs.getLong("joined_at")
                    );
                    guildByMember.put(uuid, guildId);
                    membersByGuild.computeIfAbsent(guildId, k -> new ConcurrentHashMap<>()).put(uuid, m);
                }
            }
            return null;
        });

        SmpCoreMod.LOGGER.info("Loaded {} guilds ({} total members).", guildsById.size(), guildByMember.size());
    }

    public GuildData getGuild(long guildId) {
        return guildsById.get(guildId);
    }

    public GuildData getPlayerGuild(UUID playerUuid) {
        Long gid = guildByMember.get(playerUuid);
        return gid == null ? null : guildsById.get(gid);
    }

    public String getPlayerGuildTag(UUID playerUuid) {
        GuildData g = getPlayerGuild(playerUuid);
        return g == null ? null : g.tag;
    }

    public GuildTagColor getPlayerGuildTagColor(UUID playerUuid) {
        GuildData g = getPlayerGuild(playerUuid);
        return g == null ? GuildTagColor.DARK_AQUA : g.tagColor;
    }

    public GuildMember getMember(UUID playerUuid) {
        Long gid = guildByMember.get(playerUuid);
        if (gid == null) return null;
        Map<UUID, GuildMember> map = membersByGuild.get(gid);
        return map == null ? null : map.get(playerUuid);
    }

    public List<GuildMember> getMembers(long guildId) {
        Map<UUID, GuildMember> map = membersByGuild.get(guildId);
        if (map == null) return List.of();
        List<GuildMember> list = new ArrayList<>(map.values());
        list.sort(Comparator.comparingInt((GuildMember m) -> m.role().ordinal()).thenComparingLong(GuildMember::joinedAt));
        return list;
    }

    public int getMemberCount(long guildId) {
        Map<UUID, GuildMember> map = membersByGuild.get(guildId);
        return map == null ? 0 : map.size();
    }

    public List<GuildData> getAllGuildsSorted() {
        List<GuildData> list = new ArrayList<>(guildsById.values());
        list.sort(Comparator
                .comparingInt((GuildData g) -> getMemberCount(g.id)).reversed()
                .thenComparing(Comparator.comparingLong((GuildData g) -> g.bankBalance).reversed())
                .thenComparingLong(g -> g.createdAt));
        return list;
    }

    public GuildData findGuildByNameOrTag(String query) {
        if (query == null) return null;
        for (GuildData g : guildsById.values()) {
            if (g.name.equalsIgnoreCase(query) || g.tag.equalsIgnoreCase(query)) {
                return g;
            }
        }
        return null;
    }

    public void syncPlayerName(ServerPlayer player) {
        UUID uuid = player.getUUID();
        String name = player.getName().getString();
        Long gid = guildByMember.get(uuid);
        if (gid == null) return;
        GuildMember m = getMember(uuid);
        if (m == null || name.equals(m.name())) return;

        GuildData g = guildsById.get(gid);
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE guild_members SET name = ? WHERE uuid = ?")) {
                ps.setString(1, name);
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            }
            if (g != null && g.leaderUuid.equals(uuid)) {
                try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET leader_name = ? WHERE id = ?")) {
                    ps.setString(1, name);
                    ps.setLong(2, gid);
                    ps.executeUpdate();
                }
            }
            db.runAfterCommit(() -> {
                Map<UUID, GuildMember> map = membersByGuild.get(gid);
                if (map != null) {
                    map.put(uuid, new GuildMember(uuid, gid, name, m.role(), m.joinedAt()));
                }
                if (g != null && g.leaderUuid.equals(uuid)) {
                    g.leaderName = name;
                }
            });
            return null;
        });
    }

    // ---- Creation ----

    public String createGuild(ServerPlayer player, String name, String tag) {
        if (guildByMember.containsKey(player.getUUID())) {
            return "이미 길드에 소속되어 있습니다.";
        }
        if (!VALID_NAME.matcher(name).matches()) {
            return "길드 이름은 한글/영문/숫자 2~12자여야 합니다.";
        }
        if (!VALID_TAG.matcher(tag).matches()) {
            return "길드 태그는 한글/영문/숫자 2~4자여야 합니다.";
        }
        for (GuildData g : guildsById.values()) {
            if (g.name.equalsIgnoreCase(name)) return "이미 사용 중인 길드 이름입니다.";
            if (g.tag.equalsIgnoreCase(tag)) return "이미 사용 중인 길드 태그입니다.";
        }

        long cost = Math.max(0L, config.guildCreationCost);
        long now = Instant.now().getEpochSecond();
        UUID uuid = player.getUUID();
        String playerName = player.getName().getString();

        String err = db.executeInTransaction(conn -> {
            if (cost > 0L) {
                boolean paid = economy.withdrawInTx(conn, uuid, playerName, cost, "GUILD_CREATE:" + name);
                if (!paid) {
                    return "길드 창설 비용(" + config.formatMoney(cost) + ")이 부족합니다.";
                }
            }
            long newId;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO guilds (name, tag, tag_color, leader_uuid, leader_name, bank_balance, public_join, member_withdraw, created_at) VALUES (?, ?, 'DARK_AQUA', ?, ?, 0, 0, 1, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, name);
                ps.setString(2, tag);
                ps.setString(3, uuid.toString());
                ps.setString(4, playerName);
                ps.setLong(5, now);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (!keys.next()) throw new RuntimeException("No guild id returned");
                    newId = keys.getLong(1);
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO guild_members (uuid, guild_id, name, role, joined_at) VALUES (?, ?, ?, 'LEADER', ?)")) {
                ps.setString(1, uuid.toString());
                ps.setLong(2, newId);
                ps.setString(3, playerName);
                ps.setLong(4, now);
                ps.executeUpdate();
            }
            // Clear any pending join requests by this player
            try (PreparedStatement del = conn.prepareStatement("DELETE FROM guild_join_requests WHERE player_uuid = ?")) {
                del.setString(1, uuid.toString());
                del.executeUpdate();
            }

            GuildData created = new GuildData(newId, name, tag, GuildTagColor.DARK_AQUA, uuid, playerName, 0L, false, true, now);
            GuildMember leader = new GuildMember(uuid, newId, playerName, GuildRole.LEADER, now);
            db.runAfterCommit(() -> {
                guildsById.put(newId, created);
                Map<UUID, GuildMember> m = new ConcurrentHashMap<>();
                m.put(uuid, leader);
                membersByGuild.put(newId, m);
                guildByMember.put(uuid, newId);
            });
            return null;
        });

        if (err == null) {
            refreshAppearance(player);
        }
        return err;
    }

    // ---- Invite & Join Request / Public Join ----

    public String invitePlayer(ServerPlayer actor, ServerPlayer target) {
        GuildMember actorMem = getMember(actor.getUUID());
        if (actorMem == null || !actorMem.role().canManageMembers()) {
            return "길드장 또는 부길드장만 초대할 수 있습니다.";
        }
        GuildData guild = guildsById.get(actorMem.guildId());
        if (guild == null) return "길드 정보를 찾을 수 없습니다.";
        if (guildByMember.containsKey(target.getUUID())) {
            return target.getName().getString() + "님은 이미 다른 길드에 소속되어 있습니다.";
        }
        if (getMemberCount(guild.id) >= config.guildMaxMembers) {
            return "길드 최대 인원(" + config.guildMaxMembers + "명)에 도달했습니다.";
        }

        invitesByTarget.computeIfAbsent(target.getUUID(), k -> new ConcurrentHashMap<>())
                .put(guild.id, new PendingInvite(guild.id, guild.name, actor.getName().getString(),
                        System.currentTimeMillis() + INVITE_TTL_MS));

        Component acceptBtn = Component.literal("[✔ 길드 가입 수락]")
                .withStyle(style -> style
                        .withColor(ChatFormatting.GREEN)
                        .withBold(true)
                        .withClickEvent(new ClickEvent.RunCommand("/guild accept " + guild.name))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 [" + guild.tag + "] " + guild.name + " 길드에 가입합니다"))));
        target.sendSystemMessage(Component.literal("✦ [길드 초대] ")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal(actor.getName().getString() + "님이 ")
                        .withStyle(ChatFormatting.WHITE))
                .append(Component.literal("[" + guild.tag + "] " + guild.name)
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .append(Component.literal(" 길드로 초대했습니다! ").withStyle(ChatFormatting.WHITE))
                .append(acceptBtn));
        SoundHelper.play(target, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
        return null;
    }

    public String acceptInvite(ServerPlayer player, String guildNameOrTag) {
        if (guildByMember.containsKey(player.getUUID())) {
            return "이미 길드에 소속되어 있습니다.";
        }
        GuildData guild = findGuildByNameOrTag(guildNameOrTag);
        if (guild == null) return "존재하지 않는 길드입니다.";

        Map<Long, PendingInvite> map = invitesByTarget.get(player.getUUID());
        PendingInvite inv = map == null ? null : map.get(guild.id);
        if (inv == null || System.currentTimeMillis() > inv.expiresAtMs()) {
            if (map != null) map.remove(guild.id);
            return "유효한 초대가 없거나 만료되었습니다.";
        }
        if (getMemberCount(guild.id) >= config.guildMaxMembers) {
            return "길드 정원(" + config.guildMaxMembers + "명)이 가득 찼습니다.";
        }

        map.remove(guild.id);
        addMemberInternal(guild, player.getUUID(), player.getName().getString(), player.level().getServer());
        refreshAppearance(player);
        return null;
    }

    public enum JoinAttemptStatus { JOINED_IMMEDIATELY, REQUEST_SENT, ALREADY_IN_GUILD, GUILD_NOT_FOUND, FULL, ALREADY_REQUESTED }

    public JoinAttemptStatus requestOrJoinGuild(ServerPlayer player, long guildId) {
        if (guildByMember.containsKey(player.getUUID())) {
            return JoinAttemptStatus.ALREADY_IN_GUILD;
        }
        GuildData guild = guildsById.get(guildId);
        if (guild == null) return JoinAttemptStatus.GUILD_NOT_FOUND;
        if (getMemberCount(guild.id) >= config.guildMaxMembers) {
            return JoinAttemptStatus.FULL;
        }

        if (guild.publicJoin) {
            addMemberInternal(guild, player.getUUID(), player.getName().getString(), player.level().getServer());
            refreshAppearance(player);
            return JoinAttemptStatus.JOINED_IMMEDIATELY;
        }

        boolean inserted = db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT OR IGNORE INTO guild_join_requests (guild_id, player_uuid, player_name, requested_at) VALUES (?, ?, ?, ?)")) {
                ps.setLong(1, guildId);
                ps.setString(2, player.getUUID().toString());
                ps.setString(3, player.getName().getString());
                ps.setLong(4, Instant.now().getEpochSecond());
                return ps.executeUpdate() > 0;
            }
        });
        if (!inserted) {
            return JoinAttemptStatus.ALREADY_REQUESTED;
        }

        // Notify online leader & officers
        MinecraftServer server = player.level().getServer();
        if (server != null) {
            Component openBtn = Component.literal("[/guild 신청 확인]")
                    .withStyle(style -> style
                            .withColor(ChatFormatting.GREEN)
                            .withBold(true)
                            .withClickEvent(new ClickEvent.RunCommand("/guild"))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 길드 관리 창을 엽니다"))));
            for (GuildMember m : getMembers(guildId)) {
                if (!m.role().canManageMembers()) continue;
                ServerPlayer staff = server.getPlayerList().getPlayer(m.uuid());
                if (staff != null) {
                    staff.sendSystemMessage(Component.literal("✦ [길드 가입 신청] ")
                            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                            .append(Component.literal(player.getName().getString() + "님이 가입을 신청했습니다! ")
                                    .withStyle(ChatFormatting.WHITE))
                            .append(openBtn));
                    SoundHelper.play(staff, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
                }
            }
        }
        return JoinAttemptStatus.REQUEST_SENT;
    }

    public List<JoinRequest> getJoinRequests(long guildId) {
        return db.execute(conn -> {
            List<JoinRequest> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT player_uuid, player_name, requested_at FROM guild_join_requests WHERE guild_id = ? ORDER BY requested_at ASC")) {
                ps.setLong(1, guildId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new JoinRequest(
                                guildId,
                                UUID.fromString(rs.getString("player_uuid")),
                                rs.getString("player_name"),
                                rs.getLong("requested_at")
                        ));
                    }
                }
            }
            return list;
        });
    }

    public int countJoinRequests(long guildId) {
        return db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM guild_join_requests WHERE guild_id = ?")) {
                ps.setLong(1, guildId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    public String approveJoinRequest(ServerPlayer actor, UUID applicantUuid, String applicantName) {
        GuildMember actorMem = getMember(actor.getUUID());
        if (actorMem == null || !actorMem.role().canManageMembers()) {
            return "길드장 또는 부길드장만 승인할 수 있습니다.";
        }
        GuildData guild = guildsById.get(actorMem.guildId());
        if (guild == null) return "길드를 찾을 수 없습니다.";
        if (getMemberCount(guild.id) >= config.guildMaxMembers) {
            return "길드 최대 인원(" + config.guildMaxMembers + "명)에 도달했습니다.";
        }
        if (guildByMember.containsKey(applicantUuid)) {
            denyJoinRequest(actor, applicantUuid);
            return applicantName + "님은 이미 다른 길드에 가입했습니다.";
        }

        addMemberInternal(guild, applicantUuid, applicantName, actor.level().getServer());
        MinecraftServer server = actor.level().getServer();
        ServerPlayer onlineApplicant = server != null ? server.getPlayerList().getPlayer(applicantUuid) : null;
        if (onlineApplicant != null) {
            refreshAppearance(onlineApplicant);
            onlineApplicant.sendSystemMessage(Component.literal("✦ [길드] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("[" + guild.tag + "] " + guild.name + " 길드 가입이 승인되었습니다!")
                            .withStyle(ChatFormatting.GREEN)));
            SoundHelper.play(onlineApplicant, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
        } else if (SmpCoreMod.getNotices() != null) {
            SmpCoreMod.getNotices().addNotice(applicantUuid,
                    "[" + guild.tag + "] " + guild.name + " 길드 가입 신청이 승인되었습니다!");
        }
        return null;
    }

    public boolean denyJoinRequest(ServerPlayer actor, UUID applicantUuid) {
        GuildMember actorMem = getMember(actor.getUUID());
        if (actorMem == null || !actorMem.role().canManageMembers()) return false;
        return db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM guild_join_requests WHERE guild_id = ? AND player_uuid = ?")) {
                ps.setLong(1, actorMem.guildId());
                ps.setString(2, applicantUuid.toString());
                return ps.executeUpdate() > 0;
            }
        });
    }

    private void addMemberInternal(GuildData guild, UUID uuid, String name, MinecraftServer server) {
        long now = Instant.now().getEpochSecond();
        GuildMember member = new GuildMember(uuid, guild.id, name, GuildRole.MEMBER, now);
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO guild_members (uuid, guild_id, name, role, joined_at) VALUES (?, ?, ?, 'MEMBER', ?)")) {
                ps.setString(1, uuid.toString());
                ps.setLong(2, guild.id);
                ps.setString(3, name);
                ps.setLong(4, now);
                ps.executeUpdate();
            }
            try (PreparedStatement del = conn.prepareStatement(
                    "DELETE FROM guild_join_requests WHERE player_uuid = ?")) {
                del.setString(1, uuid.toString());
                del.executeUpdate();
            }
            db.runAfterCommit(() -> {
                guildByMember.put(uuid, guild.id);
                membersByGuild.computeIfAbsent(guild.id, k -> new ConcurrentHashMap<>()).put(uuid, member);
            });
            return null;
        });

        broadcastGuild(server, guild.id, Component.literal("✦ " + name + "님이 길드에 합류했습니다!")
                .withStyle(ChatFormatting.GREEN));
    }

    // ---- Settings & Member Management ----

    public String renameGuild(ServerPlayer actor, String newName) {
        if (newName == null) return "길드 이름을 입력해주세요.";
        String trimmed = newName.trim();
        GuildMember mem = getMember(actor.getUUID());
        if (mem == null || mem.role() != GuildRole.LEADER) {
            return "길드장만 길드 이름을 변경할 수 있습니다.";
        }
        GuildData g = guildsById.get(mem.guildId());
        if (g == null) return "길드를 찾을 수 없습니다.";
        if (!VALID_NAME.matcher(trimmed).matches()) {
            return "길드 이름은 한글/영문/숫자 2~12자여야 합니다.";
        }
        if (g.name.equals(trimmed)) {
            return "현재와 동일한 길드 이름입니다.";
        }
        for (GuildData other : guildsById.values()) {
            if (other.id != g.id && other.name.equalsIgnoreCase(trimmed)) {
                return "이미 사용 중인 길드 이름입니다.";
            }
        }
        String oldName = g.name;
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET name = ? WHERE id = ?")) {
                ps.setString(1, trimmed);
                ps.setLong(2, g.id);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> g.name = trimmed);
            return null;
        });

        MinecraftServer server = actor.level().getServer();
        broadcastGuild(server, g.id, Component.literal("✦ 길드 이름이 ")
                .withStyle(ChatFormatting.GRAY)
                .append(Component.literal(oldName).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" → ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(trimmed).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .append(Component.literal("으로 변경되었습니다!").withStyle(ChatFormatting.GRAY)));
        return null;
    }

    public String setTag(ServerPlayer actor, String newTag) {
        if (newTag == null) return "길드 태그를 입력해주세요.";
        String trimmed = newTag.trim();
        GuildMember mem = getMember(actor.getUUID());
        if (mem == null || mem.role() != GuildRole.LEADER) {
            return "길드장만 길드 태그를 변경할 수 있습니다.";
        }
        GuildData g = guildsById.get(mem.guildId());
        if (g == null) return "길드를 찾을 수 없습니다.";
        if (!VALID_TAG.matcher(trimmed).matches()) {
            return "길드 태그는 한글/영문/숫자 2~4자여야 합니다.";
        }
        if (g.tag.equals(trimmed)) {
            return "현재와 동일한 길드 태그입니다.";
        }
        for (GuildData other : guildsById.values()) {
            if (other.id != g.id && other.tag.equalsIgnoreCase(trimmed)) {
                return "이미 사용 중인 길드 태그입니다.";
            }
        }
        String oldTag = g.tag;
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET tag = ? WHERE id = ?")) {
                ps.setString(1, trimmed);
                ps.setLong(2, g.id);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> g.tag = trimmed);
            return null;
        });

        MinecraftServer server = actor.level().getServer();
        if (server != null) {
            for (GuildMember m : getMembers(g.id)) {
                ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
                if (sp != null) {
                    refreshAppearance(sp);
                }
            }
            broadcastGuild(server, g.id, Component.literal("✦ 길드 태그가 ")
                    .withStyle(ChatFormatting.GRAY)
                    .append(Component.literal("[" + oldTag + "]").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(" → ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal("[" + trimmed + "]").withStyle(g.tagColor.formatting(), ChatFormatting.BOLD))
                    .append(Component.literal("으로 변경되었습니다!").withStyle(ChatFormatting.GRAY)));
        }
        return null;
    }

    public String setTagColor(ServerPlayer actor, GuildTagColor color) {
        if (color == null) return "잘못된 색상입니다.";
        GuildMember mem = getMember(actor.getUUID());
        if (mem == null || mem.role() != GuildRole.LEADER) {
            return "길드장만 길드 태그 색상을 변경할 수 있습니다.";
        }
        GuildData g = guildsById.get(mem.guildId());
        if (g == null) return "길드를 찾을 수 없습니다.";

        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET tag_color = ? WHERE id = ?")) {
                ps.setString(1, color.name());
                ps.setLong(2, g.id);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> g.tagColor = color);
            return null;
        });

        MinecraftServer server = actor.level().getServer();
        if (server != null) {
            for (GuildMember m : getMembers(g.id)) {
                ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
                if (sp != null) {
                    refreshAppearance(sp);
                }
            }
            broadcastGuild(server, g.id, Component.literal("✦ 길드 태그 색상이 ")
                    .withStyle(ChatFormatting.GRAY)
                    .append(Component.literal("[" + g.tag + "] (" + color.label() + ")")
                            .withStyle(color.formatting(), ChatFormatting.BOLD))
                    .append(Component.literal("으로 변경되었습니다!").withStyle(ChatFormatting.GRAY)));
        }
        return null;
    }

    public boolean togglePublicJoin(ServerPlayer actor) {
        GuildMember mem = getMember(actor.getUUID());
        if (mem == null || mem.role() != GuildRole.LEADER) return false;
        GuildData g = guildsById.get(mem.guildId());
        if (g == null) return false;
        boolean next = !g.publicJoin;
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET public_join = ? WHERE id = ?")) {
                ps.setInt(1, next ? 1 : 0);
                ps.setLong(2, g.id);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> g.publicJoin = next);
            return null;
        });
        return true;
    }

    public boolean toggleMemberWithdraw(ServerPlayer actor) {
        GuildMember mem = getMember(actor.getUUID());
        if (mem == null || mem.role() != GuildRole.LEADER) return false;
        GuildData g = guildsById.get(mem.guildId());
        if (g == null) return false;
        boolean next = !g.memberWithdraw;
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET member_withdraw = ? WHERE id = ?")) {
                ps.setInt(1, next ? 1 : 0);
                ps.setLong(2, g.id);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> g.memberWithdraw = next);
            return null;
        });
        return true;
    }

    public String setMemberRole(ServerPlayer actor, UUID targetUuid, GuildRole newRole) {
        GuildMember actorMem = getMember(actor.getUUID());
        if (actorMem == null || actorMem.role() != GuildRole.LEADER) {
            return "길드장만 직급을 변경할 수 있습니다.";
        }
        if (actor.getUUID().equals(targetUuid) || newRole == GuildRole.LEADER) {
            return "잘못된 대상입니다.";
        }
        GuildMember target = getMember(targetUuid);
        if (target == null || target.guildId() != actorMem.guildId()) {
            return "같은 길드원이 아닙니다.";
        }
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE guild_members SET role = ? WHERE uuid = ?")) {
                ps.setString(1, newRole.name());
                ps.setString(2, targetUuid.toString());
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> {
                Map<UUID, GuildMember> map = membersByGuild.get(actorMem.guildId());
                if (map != null) {
                    map.put(targetUuid, new GuildMember(target.uuid(), target.guildId(), target.name(), newRole, target.joinedAt()));
                }
            });
            return null;
        });
        broadcastGuild(actor.level().getServer(), actorMem.guildId(),
                Component.literal(target.name() + "님의 직급이 [" + newRole.label() + "]으로 변경되었습니다.")
                        .withStyle(ChatFormatting.YELLOW));
        return null;
    }

    public String transferLeadership(ServerPlayer actor, UUID targetUuid) {
        GuildMember actorMem = getMember(actor.getUUID());
        if (actorMem == null || actorMem.role() != GuildRole.LEADER) {
            return "길드장만 권한을 위임할 수 있습니다.";
        }
        if (actor.getUUID().equals(targetUuid)) return "자기 자신에게 위임할 수 없습니다.";
        GuildMember target = getMember(targetUuid);
        if (target == null || target.guildId() != actorMem.guildId()) {
            return "같은 길드원이 아닙니다.";
        }
        GuildData g = guildsById.get(actorMem.guildId());
        if (g == null) return "길드를 찾을 수 없습니다.";

        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE guild_members SET role = 'OFFICER' WHERE uuid = ?")) {
                ps.setString(1, actor.getUUID().toString());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("UPDATE guild_members SET role = 'LEADER' WHERE uuid = ?")) {
                ps.setString(1, targetUuid.toString());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET leader_uuid = ?, leader_name = ? WHERE id = ?")) {
                ps.setString(1, targetUuid.toString());
                ps.setString(2, target.name());
                ps.setLong(3, g.id);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> {
                g.leaderUuid = targetUuid;
                g.leaderName = target.name();
                Map<UUID, GuildMember> map = membersByGuild.get(g.id);
                if (map != null) {
                    map.put(actor.getUUID(), new GuildMember(actorMem.uuid(), g.id, actorMem.name(), GuildRole.OFFICER, actorMem.joinedAt()));
                    map.put(targetUuid, new GuildMember(target.uuid(), g.id, target.name(), GuildRole.LEADER, target.joinedAt()));
                }
            });
            return null;
        });

        broadcastGuild(actor.level().getServer(), g.id,
                Component.literal("★ 길드장이 " + target.name() + "님에게 위임되었습니다!")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        return null;
    }

    public String kickMember(ServerPlayer actor, UUID targetUuid) {
        GuildMember actorMem = getMember(actor.getUUID());
        if (actorMem == null || !actorMem.role().canManageMembers()) {
            return "길드장 또는 부길드장만 추방할 수 있습니다.";
        }
        if (actor.getUUID().equals(targetUuid)) return "자기 자신을 추방할 수 없습니다.";
        GuildMember target = getMember(targetUuid);
        if (target == null || target.guildId() != actorMem.guildId()) {
            return "같은 길드원이 아닙니다.";
        }
        if (target.role() == GuildRole.LEADER || (actorMem.role() == GuildRole.OFFICER && target.role() == GuildRole.OFFICER)) {
            return "동급 이상 직급의 길드원은 추방할 수 없습니다.";
        }

        closeOpenChestsForPlayer(actorMem.guildId(), targetUuid);
        removeMemberInternal(actorMem.guildId(), targetUuid);
        MinecraftServer server = actor.level().getServer();
        broadcastGuild(server, actorMem.guildId(),
                Component.literal(target.name() + "님이 길드에서 추방되었습니다.").withStyle(ChatFormatting.RED));
        if (server != null) {
            ServerPlayer kicked = server.getPlayerList().getPlayer(targetUuid);
            if (kicked != null) {
                refreshAppearance(kicked);
                kicked.sendSystemMessage(Component.literal("[길드] 길드에서 추방되었습니다.").withStyle(ChatFormatting.RED));
            }
        }
        return null;
    }

    public String leaveGuild(ServerPlayer player) {
        GuildMember mem = getMember(player.getUUID());
        if (mem == null) return "소속된 길드가 없습니다.";
        if (mem.role() == GuildRole.LEADER) {
            return "길드장은 탈퇴할 수 없습니다. 다른 길드원에게 길드장을 위임하거나 길드를 해산하세요.";
        }
        long gid = mem.guildId();
        closeOpenChestsForPlayer(gid, player.getUUID());
        removeMemberInternal(gid, player.getUUID());
        refreshAppearance(player);
        broadcastGuild(player.level().getServer(), gid,
                Component.literal(player.getName().getString() + "님이 길드를 탈퇴했습니다.").withStyle(ChatFormatting.GRAY));
        return null;
    }

    public String disbandGuild(ServerPlayer actor) {
        GuildMember mem = getMember(actor.getUUID());
        if (mem == null || mem.role() != GuildRole.LEADER) {
            return "길드장만 길드를 해산할 수 있습니다.";
        }
        long gid = mem.guildId();
        GuildData guild = guildsById.get(gid);
        if (guild == null) return "길드를 찾을 수 없습니다.";

        // Close all open guild chest viewers first (returns cursor items and prevents void-dropping into a detached chest)
        closeAllOpenChestsForGuild(gid);

        // Prevent accidental item loss: shared chest must be empty before disbanding
        SimpleContainer chest = getOrLoadChest(gid, actor.registryAccess());
        for (int i = 0; i < chest.getContainerSize(); i++) {
            if (!chest.getItem(i).isEmpty()) {
                return "길드 창고에 아이템이 남아 있습니다! 창고를 먼저 비운 뒤 해산해주세요.";
            }
        }

        List<GuildMember> oldMembers = getMembers(gid);
        long bankRefund = Math.max(0L, guild.bankBalance);

        try {
            db.executeInTransaction(conn -> {
                if (bankRefund > 0L) {
                    economy.depositInTx(conn, actor.getUUID(), actor.getName().getString(), bankRefund,
                            "GUILD_DISBAND_BANK:" + guild.name);
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guild_members WHERE guild_id = ?")) {
                    ps.setLong(1, gid);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guild_join_requests WHERE guild_id = ?")) {
                    ps.setLong(1, gid);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guild_bank_logs WHERE guild_id = ?")) {
                    ps.setLong(1, gid);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guild_chests WHERE guild_id = ?")) {
                    ps.setLong(1, gid);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guilds WHERE id = ?")) {
                    ps.setLong(1, gid);
                    ps.executeUpdate();
                }
                db.runAfterCommit(() -> {
                    guildsById.remove(gid);
                    membersByGuild.remove(gid);
                    chestsByGuild.remove(gid);
                    for (GuildMember m : oldMembers) {
                        guildByMember.remove(m.uuid());
                    }
                });
                return null;
            });
        } catch (ArithmeticException e) {
            return "길드 은행 잔액 반환 시 계좌 한도를 초과합니다. 은행 잔액을 먼저 정리해주세요.";
        }

        MinecraftServer server = actor.level().getServer();
        if (server != null) {
            for (GuildMember m : oldMembers) {
                ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
                if (sp != null) {
                    refreshAppearance(sp);
                    sp.sendSystemMessage(Component.literal("[길드] [" + guild.tag + "] " + guild.name + " 길드가 해산되었습니다.")
                            .withStyle(ChatFormatting.RED));
                }
            }
        }
        return null;
    }

    private void removeMemberInternal(long guildId, UUID uuid) {
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guild_members WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> {
                guildByMember.remove(uuid);
                Map<UUID, GuildMember> map = membersByGuild.get(guildId);
                if (map != null) map.remove(uuid);
            });
            return null;
        });
    }

    // ---- Shared Guild Bank ----

    public boolean canWithdrawBank(GuildData guild, GuildMember member) {
        return guild != null && member != null;
    }

    public String depositBank(ServerPlayer player, long amount) {
        if (amount <= 0L) return "입금 금액은 1G 이상이어야 합니다.";
        GuildMember mem = getMember(player.getUUID());
        if (mem == null) return "소속된 길드가 없습니다.";
        GuildData guild = guildsById.get(mem.guildId());
        if (guild == null) return "길드를 찾을 수 없습니다.";

        long now = Instant.now().getEpochSecond();
        try {
            return db.executeInTransaction(conn -> {
                long newBal = Math.addExact(guild.bankBalance, amount);
                boolean paid = economy.withdrawInTx(conn, player.getUUID(), player.getName().getString(), amount,
                        "GUILD_BANK_DEPOSIT:" + guild.name);
                if (!paid) return "보유 골드가 부족합니다.";

                try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET bank_balance = ? WHERE id = ?")) {
                    ps.setLong(1, newBal);
                    ps.setLong(2, guild.id);
                    ps.executeUpdate();
                }
                try (PreparedStatement log = conn.prepareStatement(
                        "INSERT INTO guild_bank_logs (guild_id, actor_uuid, actor_name, delta, balance_after, created_at) VALUES (?, ?, ?, ?, ?, ?)")) {
                    log.setLong(1, guild.id);
                    log.setString(2, player.getUUID().toString());
                    log.setString(3, player.getName().getString());
                    log.setLong(4, amount);
                    log.setLong(5, newBal);
                    log.setLong(6, now);
                    log.executeUpdate();
                }
                db.runAfterCommit(() -> guild.bankBalance = newBal);
                return null;
            });
        } catch (ArithmeticException e) {
            return "길드 은행 잔액 한도를 초과하여 입금할 수 없습니다.";
        }
    }

    public String withdrawBank(ServerPlayer player, long amount) {
        if (amount <= 0L) return "출금 금액은 1G 이상이어야 합니다.";
        GuildMember mem = getMember(player.getUUID());
        if (mem == null) return "소속된 길드가 없습니다.";
        GuildData guild = guildsById.get(mem.guildId());
        if (guild == null) return "길드를 찾을 수 없습니다.";
        if (!canWithdrawBank(guild, mem)) {
            return "길드 은행 출금 권한이 없습니다. (길드장/부길드장 전용)";
        }

        long now = Instant.now().getEpochSecond();
        try {
            return db.executeInTransaction(conn -> {
                if (guild.bankBalance < amount) {
                    return "길드 은행 잔액이 부족합니다. (현재: " + config.formatMoney(guild.bankBalance) + ")";
                }
                long newBal = guild.bankBalance - amount;
                economy.depositInTx(conn, player.getUUID(), player.getName().getString(), amount,
                        "GUILD_BANK_WITHDRAW:" + guild.name);
                try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET bank_balance = ? WHERE id = ?")) {
                    ps.setLong(1, newBal);
                    ps.setLong(2, guild.id);
                    ps.executeUpdate();
                }
                try (PreparedStatement log = conn.prepareStatement(
                        "INSERT INTO guild_bank_logs (guild_id, actor_uuid, actor_name, delta, balance_after, created_at) VALUES (?, ?, ?, ?, ?, ?)")) {
                    log.setLong(1, guild.id);
                    log.setString(2, player.getUUID().toString());
                    log.setString(3, player.getName().getString());
                    log.setLong(4, -amount);
                    log.setLong(5, newBal);
                    log.setLong(6, now);
                    log.executeUpdate();
                }
                db.runAfterCommit(() -> guild.bankBalance = newBal);
                return null;
            });
        } catch (ArithmeticException e) {
            return "개인 계좌 잔액 한도를 초과하여 출금할 수 없습니다.";
        }
    }

    public List<BankLogEntry> getRecentBankLogs(long guildId, int limit) {
        return db.execute(conn -> {
            List<BankLogEntry> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT actor_name, delta, balance_after, created_at FROM guild_bank_logs WHERE guild_id = ? ORDER BY created_at DESC, id DESC LIMIT ?")) {
                ps.setLong(1, guildId);
                ps.setInt(2, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new BankLogEntry(
                                rs.getString("actor_name"),
                                rs.getLong("delta"),
                                rs.getLong("balance_after"),
                                rs.getLong("created_at")
                        ));
                    }
                }
            }
            return list;
        });
    }

    // ---- Shared 45-slot Guild Chest (live synchronized SimpleContainer) ----

    public SimpleContainer getOrLoadChest(long guildId, RegistryAccess registries) {
        SharedChestHolder holder = chestsByGuild.computeIfAbsent(guildId, id -> {
            SharedChestHolder h = new SharedChestHolder(id, this);
            boolean hadOverflow = db.execute(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT slot, item_nbt FROM guild_chests WHERE guild_id = ?")) {
                    ps.setLong(1, id);
                    try (ResultSet rs = ps.executeQuery()) {
                        List<ItemStack> overflow = new ArrayList<>();
                        while (rs.next()) {
                            int slot = rs.getInt("slot");
                            if (slot < 0) continue;
                            try {
                                ItemStack stack = ItemStackSerializer.decode(rs.getString("item_nbt"), registries);
                                if (!stack.isEmpty()) {
                                    if (slot < CHEST_SIZE) {
                                        h.container.setItem(slot, stack);
                                    } else {
                                        overflow.add(stack);
                                    }
                                }
                            } catch (Exception ex) {
                                SmpCoreMod.LOGGER.warn("Failed to decode guild #{} chest slot {}", id, slot, ex);
                            }
                        }
                        if (!overflow.isEmpty()) {
                            for (ItemStack extra : overflow) {
                                for (int i = 0; i < CHEST_SIZE; i++) {
                                    if (h.container.getItem(i).isEmpty()) {
                                        h.container.setItem(i, extra);
                                        break;
                                    }
                                }
                            }
                            return true;
                        }
                    }
                }
                return false;
            });
            h.dirty = hadOverflow;
            return h;
        });
        return holder.container;
    }

    public void flushChest(long guildId, RegistryAccess registries) {
        SharedChestHolder holder = chestsByGuild.get(guildId);
        if (holder == null || !holder.dirty) return;

        Map<Integer, String> encodedSlots = new LinkedHashMap<>();
        for (int i = 0; i < CHEST_SIZE; i++) {
            ItemStack stack = holder.container.getItem(i);
            if (!stack.isEmpty()) {
                try {
                    encodedSlots.put(i, ItemStackSerializer.encode(stack, registries));
                } catch (Exception ex) {
                    // Abort flush rather than wiping persisted DB slots on a transient encode error
                    SmpCoreMod.LOGGER.error("Failed to encode guild #{} chest slot {}; preserving existing DB snapshot", guildId, i, ex);
                    return;
                }
            }
        }

        db.executeInTransaction(conn -> {
            try (PreparedStatement del = conn.prepareStatement("DELETE FROM guild_chests WHERE guild_id = ?")) {
                del.setLong(1, guildId);
                del.executeUpdate();
            }
            if (!encodedSlots.isEmpty()) {
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO guild_chests (guild_id, slot, item_nbt) VALUES (?, ?, ?)")) {
                    for (Map.Entry<Integer, String> entry : encodedSlots.entrySet()) {
                        ins.setLong(1, guildId);
                        ins.setInt(2, entry.getKey());
                        ins.setString(3, entry.getValue());
                        ins.addBatch();
                    }
                    ins.executeBatch();
                }
            }
            db.runAfterCommit(() -> holder.dirty = false);
            return null;
        });
    }

    public void flushAllChests(RegistryAccess registries) {
        if (registries == null) return;
        for (Long guildId : new ArrayList<>(chestsByGuild.keySet())) {
            flushChest(guildId, registries);
        }
    }

    public void tick(MinecraftServer server) {
        tickCounter++;
        // Auto-save dirty guild chests every 3 seconds (staggered offset 29)
        if (tickCounter % 60 == 29) {
            flushAllChests(server.registryAccess());
        }
    }

    public enum BonusSource {
        QUEST("퀘스트 완료", "GUILD_BONUS_QUEST"),
        CHALLENGE("스턴트 챌린지", "GUILD_BONUS_CHALLENGE"),
        SHOP("상점 판매", "GUILD_BONUS_SHOP"),
        AUCTION("거래소 판매", "GUILD_BONUS_AH");

        private final String label;
        private final String ledgerPrefix;

        BonusSource(String label, String ledgerPrefix) {
            this.label = label;
            this.ledgerPrefix = ledgerPrefix;
        }

        public String label() { return label; }
        public String ledgerPrefix() { return ledgerPrefix; }
    }

    public boolean areInSameGuild(UUID a, UUID b) {
        if (a == null || b == null) return false;
        Long ga = guildByMember.get(a);
        if (ga == null) return false;
        return ga.equals(guildByMember.get(b));
    }

    /**
     * Awards an extra fraction of an activity's Gold profit to all OTHER guildmates (both online and offline).
     * Never deducts from the original earner, and directly deposits without re-triggering activity hooks (no loops).
     * Online members receive an immediate notice; offline members receive an aggregated summary upon next join.
     * For AUCTION sales, same-guild buyer/seller transactions are strictly excluded, and the total
     * payout pool across all guildmates is strictly capped below the combined AH listing+sale fee
     * so cross-guild wash trading is mathematically unprofitable.
     */
    public void distributeActivityBonus(
            MinecraftServer server,
            UUID earnerUuid,
            String earnerName,
            UUID counterpartyUuid,
            long baseGold,
            BonusSource source
    ) {
        if (!config.guildShareEnabled || server == null || earnerUuid == null || baseGold <= 0L || source == null) {
            return;
        }
        Long gid = guildByMember.get(earnerUuid);
        if (gid == null) return;

        // Block self-deals and same-guild AH sales (prevents infinite money farming)
        if (counterpartyUuid != null && (counterpartyUuid.equals(earnerUuid) || areInSameGuild(earnerUuid, counterpartyUuid))) {
            return;
        }

        List<GuildMember> recipients = new ArrayList<>();
        for (GuildMember m : getMembers(gid)) {
            if (m.uuid().equals(earnerUuid)) continue;
            recipients.add(m);
        }
        if (recipients.isEmpty()) return;

        double perMemberRate;
        double maxTotalRate;
        switch (source) {
            case QUEST -> {
                perMemberRate = Math.max(0.0, config.guildShareQuestPerMember);
                maxTotalRate = Math.max(0.0, config.guildShareQuestMaxTotal);
            }
            case CHALLENGE -> {
                perMemberRate = Math.max(0.0, config.guildShareChallengePerMember);
                maxTotalRate = Math.max(0.0, config.guildShareChallengeMaxTotal);
            }
            case SHOP -> {
                perMemberRate = Math.max(0.0, config.guildShareShopPerMember);
                maxTotalRate = Math.max(0.0, config.guildShareShopMaxTotal);
            }
            case AUCTION -> {
                perMemberRate = Math.max(0.0, config.guildShareAhPerMember);
                double ahCombinedFee = Math.max(0.0, config.auctionListingFeeRate) + Math.max(0.0, config.auctionFeeRate);
                double safeCap = Math.max(0.0, ahCombinedFee - 0.01); // always at least 1% below burned AH fees
                maxTotalRate = Math.min(Math.max(0.0, config.guildShareAhMaxTotal), safeCap);
            }
            default -> {
                return;
            }
        }

        if (perMemberRate <= 0.0 || maxTotalRate <= 0.0) return;

        double effectiveTotalRate = Math.min(maxTotalRate, perMemberRate * recipients.size());
        long perRecipient = Math.round((baseGold * effectiveTotalRate) / recipients.size());
        if (perRecipient < 1L) return;

        String safeEarner = (earnerName != null && !earnerName.isEmpty()) ? earnerName : "길드원";
        List<ServerPlayer> paidOnlinePlayers = new ArrayList<>();
        long now = Instant.now().getEpochSecond();

        db.executeInTransaction(conn -> {
            List<UUID> paidOfflineUuids = new ArrayList<>();
            for (GuildMember m : recipients) {
                ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
                boolean isOnline = (sp != null && !sp.isRemoved());
                try {
                    economy.depositInTx(conn, m.uuid(), isOnline ? sp.getName().getString() : null, perRecipient,
                            source.ledgerPrefix() + ":" + safeEarner);
                    if (isOnline) {
                        paidOnlinePlayers.add(sp);
                    } else {
                        paidOfflineUuids.add(m.uuid());
                    }
                } catch (ArithmeticException ex) {
                    SmpCoreMod.LOGGER.warn("Skipped guild bonus deposit (balance overflow) for {}", m.name());
                }
            }

            if (!paidOfflineUuids.isEmpty()) {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO guild_offline_bonuses (uuid, source, total_gold, bonus_count, updated_at)
                        VALUES (?, ?, ?, 1, ?)
                        ON CONFLICT(uuid, source) DO UPDATE SET
                            total_gold = guild_offline_bonuses.total_gold + excluded.total_gold,
                            bonus_count = guild_offline_bonuses.bonus_count + 1,
                            updated_at = excluded.updated_at
                        """)) {
                    for (UUID offlineUid : paidOfflineUuids) {
                        ps.setString(1, offlineUid.toString());
                        ps.setString(2, source.name());
                        ps.setLong(3, perRecipient);
                        ps.setLong(4, now);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            return null;
        });

        boolean useOverlayOnly = (source == BonusSource.SHOP && perRecipient < 100L);
        Component notice = Component.literal("✦ [길드 보너스] ")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal(safeEarner + "님의 " + source.label() + " 보상으로 ")
                        .withStyle(ChatFormatting.GRAY))
                .append(Component.literal("+" + config.formatMoney(perRecipient))
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .append(Component.literal(" 획득!").withStyle(ChatFormatting.GRAY));

        for (ServerPlayer sp : paidOnlinePlayers) {
            if (useOverlayOnly) {
                sp.sendOverlayMessage(notice);
            } else {
                sp.sendSystemMessage(notice);
                SoundHelper.play(sp, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.35f, 1.45f);
            }
        }
    }

    private record OfflineBonusRow(String sourceName, long totalGold, int count) {}

    /**
     * Atomically consumes and delivers any aggregated offline guild activity bonuses to the joining player.
     */
    public void deliverOfflineBonusNotices(ServerPlayer player) {
        if (player == null) return;
        UUID uuid = player.getUUID();
        List<OfflineBonusRow> rows = db.executeInTransaction(conn -> {
            List<OfflineBonusRow> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT source, total_gold, bonus_count
                    FROM guild_offline_bonuses
                    WHERE uuid = ?
                    ORDER BY total_gold DESC
                    """)) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long gold = rs.getLong("total_gold");
                        int cnt = rs.getInt("bonus_count");
                        if (gold > 0L) {
                            list.add(new OfflineBonusRow(rs.getString("source"), gold, Math.max(1, cnt)));
                        }
                    }
                }
            }
            if (!list.isEmpty()) {
                try (PreparedStatement del = conn.prepareStatement("DELETE FROM guild_offline_bonuses WHERE uuid = ?")) {
                    del.setString(1, uuid.toString());
                    del.executeUpdate();
                }
            }
            return list;
        });

        if (rows.isEmpty()) return;

        long grandTotal = 0L;
        int totalCount = 0;
        StringBuilder breakdown = new StringBuilder();
        for (OfflineBonusRow row : rows) {
            grandTotal += row.totalGold();
            totalCount += row.count();
            String label = row.sourceName();
            try {
                label = BonusSource.valueOf(row.sourceName()).label();
            } catch (IllegalArgumentException ignored) {}
            if (!breakdown.isEmpty()) {
                breakdown.append(" · ");
            }
            breakdown.append(label).append(" +").append(config.formatMoney(row.totalGold()))
                    .append(" (").append(row.count()).append("건)");
        }

        player.sendSystemMessage(Component.literal("✦ [길드 보너스] ")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal("오프라인 동안 길드원 활동 보너스 총 ").withStyle(ChatFormatting.WHITE))
                .append(Component.literal("+" + config.formatMoney(grandTotal)).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .append(Component.literal(" (" + totalCount + "건)이 계좌에 입금되었습니다!").withStyle(ChatFormatting.WHITE)));
        player.sendSystemMessage(Component.literal("  내역: " + breakdown)
                .withStyle(ChatFormatting.GRAY));
        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.55f, 1.35f);
    }

    // ---- Guild Chat & Helpers ----

    public boolean sendGuildChat(ServerPlayer sender, String message) {
        GuildMember mem = getMember(sender.getUUID());
        if (mem == null) return false;
        GuildData guild = guildsById.get(mem.guildId());
        if (guild == null) return false;

        Component formatted = Component.literal("[" + guild.tag + " 길드챗] ")
                .withStyle(guild.tagColor.formatting(), ChatFormatting.BOLD)
                .append(Component.literal("[" + mem.role().label() + "] ")
                        .withStyle(mem.role().color()))
                .append(Component.literal(sender.getName().getString() + ": ")
                        .withStyle(ChatFormatting.WHITE))
                .append(Component.literal(message).withStyle(ChatFormatting.AQUA));
        broadcastGuild(sender.level().getServer(), guild.id, formatted);
        return true;
    }

    public void broadcastGuild(MinecraftServer server, long guildId, Component msg) {
        if (server == null) return;
        for (GuildMember m : getMembers(guildId)) {
            ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
            if (sp != null) {
                sp.sendSystemMessage(msg);
            }
        }
    }

    private void refreshAppearance(ServerPlayer player) {
        if (SmpCoreMod.getCosmetics() != null) {
            SmpCoreMod.getCosmetics().refreshPlayerAppearance(player);
        }
    }

    public SmpConfig getConfig() { return config; }
}
