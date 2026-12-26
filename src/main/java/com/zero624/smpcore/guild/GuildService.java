package com.zero624.smpcore.guild;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.quest.QuestAction;
import com.zero624.smpcore.quest.QuestSlotType;
import com.zero624.smpcore.util.ItemStackSerializer;
import com.zero624.smpcore.util.NotificationPrefService;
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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public class GuildService {
    public static final int MAX_CHEST_SIZE = 90;
    public static final int CHEST_PAGE_SIZE = 45;
    public static final int MAX_LEVEL = 10;
    public static final int DAILY_MISSION_SLOTS = 3;
    public static final ZoneId KST = ZoneId.of("Asia/Seoul");

    // Original Guild Level Curve (Lv 1..Lv 10)
    public static final long[] LEVEL_THRESHOLDS = {
            0L,       // Lv 1
            600L,     // Lv 2 (+600)
            1_800L,   // Lv 3 (+1,200)
            4_000L,   // Lv 4 (+2,200)
            7_500L,   // Lv 5 (+3,500)
            13_000L,  // Lv 6 (+5,500)
            21_000L,  // Lv 7 (+8,000)
            32_000L,  // Lv 8 (+11,000)
            47_000L,  // Lv 9 (+15,000)
            70_000L   // Lv 10 (+23,000)
    };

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

        // Guild v2.0 progression, upgrades, buffs
        public volatile int level;
        public volatile long xp;
        public volatile int memberCapTier;
        public volatile int vaultTier;
        public volatile int perkEnhance;
        public volatile int perkShop;
        public volatile int perkXp;
        public volatile GuildBuffType activeBuff;
        public volatile long buffExpiresAt;
        public volatile long buffCooldownUntil;
        public volatile long shopXpRemainder;

        public GuildData(
                long id, String name, String tag, GuildTagColor tagColor, UUID leaderUuid, String leaderName,
                long bankBalance, boolean publicJoin, boolean memberWithdraw, long createdAt,
                int level, long xp, int memberCapTier, int vaultTier, int perkEnhance, int perkShop, int perkXp,
                GuildBuffType activeBuff, long buffExpiresAt, long buffCooldownUntil, long shopXpRemainder
        ) {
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
            this.level = Math.max(1, Math.min(MAX_LEVEL, level));
            this.xp = Math.max(0L, xp);
            this.memberCapTier = Math.max(0, Math.min(5, memberCapTier));
            this.vaultTier = Math.max(0, Math.min(3, vaultTier));
            this.perkEnhance = Math.max(0, Math.min(3, perkEnhance));
            this.perkShop = Math.max(0, Math.min(3, perkShop));
            this.perkXp = Math.max(0, Math.min(3, perkXp));
            this.activeBuff = activeBuff;
            this.buffExpiresAt = Math.max(0L, buffExpiresAt);
            this.buffCooldownUntil = Math.max(0L, buffCooldownUntil);
            this.shopXpRemainder = Math.max(0L, shopXpRemainder);
        }
    }

    public record GuildMember(
            UUID uuid,
            long guildId,
            String name,
            GuildRole role,
            long joinedAt,
            long contributedXp,
            long contributedGold
    ) {
        public GuildMember withName(String newName) {
            return new GuildMember(uuid, guildId, newName, role, joinedAt, contributedXp, contributedGold);
        }

        public GuildMember withRole(GuildRole newRole) {
            return new GuildMember(uuid, guildId, name, newRole, joinedAt, contributedXp, contributedGold);
        }

        public GuildMember withAddedXp(long delta) {
            return new GuildMember(uuid, guildId, name, role, joinedAt, contributedXp + delta, contributedGold);
        }

        public GuildMember withAddedGold(long delta) {
            return new GuildMember(uuid, guildId, name, role, joinedAt, contributedXp, contributedGold + delta);
        }

        public GuildMember withSubtractedGold(long delta) {
            return new GuildMember(uuid, guildId, name, role, joinedAt, contributedXp, Math.max(0L, contributedGold - delta));
        }
    }

    public static class DailyMissionState {
        public final int slotIndex;
        public final GuildMissionDef def;
        public long progress;
        public final long target;
        public boolean completed;
        public volatile boolean dirty;

        public DailyMissionState(int slotIndex, GuildMissionDef def, long progress, long target, boolean completed) {
            this.slotIndex = slotIndex;
            this.def = def;
            this.progress = Math.max(0L, Math.min(target, progress));
            this.target = Math.max(1L, target);
            this.completed = completed;
            this.dirty = false;
        }
    }

    private static class GuildDailyBoard {
        final String dayKey;
        final List<DailyMissionState> missions;
        volatile boolean allClearAwarded;

        GuildDailyBoard(String dayKey, List<DailyMissionState> missions, boolean allClearAwarded) {
            this.dayKey = dayKey;
            this.missions = missions;
            this.allClearAwarded = allClearAwarded;
        }
    }

    public record JoinRequest(long guildId, UUID playerUuid, String playerName, long requestedAt) {}
    public record BankLogEntry(String actorName, long delta, long balanceAfter, long createdAt) {}
    private record PendingInvite(long guildId, String guildName, String inviterName, long expiresAtMs) {}

    private static class SharedChestHolder {
        final SimpleContainer container;
        volatile boolean dirty = false;

        SharedChestHolder() {
            this.container = new SimpleContainer(MAX_CHEST_SIZE) {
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
    private final Random random = new Random();

    private final Map<Long, GuildData> guildsById = new ConcurrentHashMap<>();
    private final Map<UUID, Long> guildByMember = new ConcurrentHashMap<>();
    private final Map<Long, Map<UUID, GuildMember>> membersByGuild = new ConcurrentHashMap<>();
    private final Map<UUID, Map<Long, PendingInvite>> invitesByTarget = new ConcurrentHashMap<>();
    private final Map<Long, SharedChestHolder> chestsByGuild = new ConcurrentHashMap<>();
    private final Map<Long, Set<GuildChestGui>> openChestsByGuild = new ConcurrentHashMap<>();
    private final Map<Long, GuildDailyBoard> dailyMissionsByGuild = new ConcurrentHashMap<>();

    private long tickCounter = 0L;

    public GuildService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
    }

    // ---- Level & Over-Cap Penalty (Option A) Helpers ----

    public static int computeLevelForXp(long xp) {
        int lvl = 1;
        for (int i = 1; i < LEVEL_THRESHOLDS.length; i++) {
            if (xp >= LEVEL_THRESHOLDS[i]) {
                lvl = i + 1;
            } else {
                break;
            }
        }
        return lvl;
    }

    public static long xpThresholdForLevel(int level) {
        int idx = Math.max(0, Math.min(LEVEL_THRESHOLDS.length - 1, level - 1));
        return LEVEL_THRESHOLDS[idx];
    }

    public int getMaxMembers(GuildData guild) {
        if (guild == null) return 3;
        return GuildUpgradeType.maxMembersForTier(guild.memberCapTier);
    }

    public int getUnlockedVaultSlots(GuildData guild) {
        if (guild == null) return 18;
        return GuildUpgradeType.vaultSlotsForTier(guild.vaultTier);
    }

    public int getOverCapCount(GuildData guild) {
        if (guild == null) return 0;
        return Math.max(0, getMemberCount(guild.id) - getMaxMembers(guild));
    }

    public boolean isOverCap(GuildData guild) {
        return getOverCapCount(guild) > 0;
    }

    /**
     * Option A over-cap XP multiplier: -25% per excess member, capped at -75%.
     */
    public double getOverCapXpMultiplier(GuildData guild) {
        int over = getOverCapCount(guild);
        if (over <= 0) return 1.0;
        return Math.max(0.25, 1.0 - 0.25 * over);
    }

    // ---- Perks & Buff Getters (all cleanly disabled while Over-Cap) ----

    public GuildBuffType getActiveBuff(GuildData guild) {
        if (guild == null || guild.activeBuff == null) return null;
        if (Instant.now().getEpochSecond() >= guild.buffExpiresAt) {
            return null;
        }
        return guild.activeBuff;
    }

    public long getBuffRemainingSeconds(GuildData guild) {
        if (getActiveBuff(guild) == null) return 0L;
        return Math.max(0L, guild.buffExpiresAt - Instant.now().getEpochSecond());
    }

    public long getBuffCooldownRemainingSeconds(GuildData guild) {
        if (guild == null) return 0L;
        return Math.max(0L, guild.buffCooldownUntil - Instant.now().getEpochSecond());
    }

    public double getEnhanceDiscountRate(UUID playerUuid) {
        GuildData g = getPlayerGuild(playerUuid);
        if (g == null || isOverCap(g)) return 0.0;
        return GuildUpgradeType.enhanceDiscountForTier(g.perkEnhance);
    }

    public double getShopBonusRate(UUID playerUuid) {
        GuildData g = getPlayerGuild(playerUuid);
        if (g == null || isOverCap(g)) return 0.0;
        return GuildUpgradeType.shopBonusForTier(g.perkShop);
    }

    public double getXpOrbBonusRate(UUID playerUuid) {
        GuildData g = getPlayerGuild(playerUuid);
        if (g == null || isOverCap(g)) return 0.0;
        double bonus = GuildUpgradeType.xpBonusForTier(g.perkXp);
        GuildBuffType active = getActiveBuff(g);
        if (active != null && active.xpOrbBonus() > 0.0) {
            bonus += active.xpOrbBonus();
        }
        return bonus;
    }

    // ---- Open Chest Tracking ----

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

    public void reopenOpenChestsForGuild(long guildId) {
        Set<GuildChestGui> set = openChestsByGuild.get(guildId);
        if (set == null || set.isEmpty()) return;
        for (GuildChestGui gui : new ArrayList<>(set)) {
            gui.reopenOnCurrentTab();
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

    // ---- Load & Query ----

    public void loadAll() {
        guildsById.clear();
        guildByMember.clear();
        membersByGuild.clear();
        dailyMissionsByGuild.clear();

        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT id, name, tag, tag_color, leader_uuid, leader_name, bank_balance,
                           public_join, member_withdraw, created_at,
                           level, xp, member_cap_tier, vault_tier, perk_enhance, perk_shop, perk_xp,
                           active_buff, buff_expires_at, buff_cooldown_until, shop_xp_remainder
                    FROM guilds
                    """);
                 ResultSet rs = ps.executeQuery()) {
                long nowSec = Instant.now().getEpochSecond();
                while (rs.next()) {
                    long id = rs.getLong("id");
                    GuildBuffType loadedBuff = GuildBuffType.byName(rs.getString("active_buff"));
                    long expiresAt = rs.getLong("buff_expires_at");
                    if (loadedBuff != null && nowSec >= expiresAt) {
                        loadedBuff = null;
                        expiresAt = 0L;
                    }
                    long xpVal = Math.max(0L, rs.getLong("xp"));
                    int lvl = Math.max(rs.getInt("level"), computeLevelForXp(xpVal));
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
                            rs.getLong("created_at"),
                            lvl,
                            xpVal,
                            rs.getInt("member_cap_tier"),
                            rs.getInt("vault_tier"),
                            rs.getInt("perk_enhance"),
                            rs.getInt("perk_shop"),
                            rs.getInt("perk_xp"),
                            loadedBuff,
                            expiresAt,
                            rs.getLong("buff_cooldown_until"),
                            rs.getLong("shop_xp_remainder")
                    );
                    guildsById.put(id, g);
                    membersByGuild.put(id, new ConcurrentHashMap<>());
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT uuid, guild_id, name, role, joined_at, contributed_xp, contributed_gold FROM guild_members");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID uuid = UUID.fromString(rs.getString("uuid"));
                    long guildId = rs.getLong("guild_id");
                    if (!guildsById.containsKey(guildId)) continue;
                    GuildMember m = new GuildMember(
                            uuid, guildId, rs.getString("name"),
                            GuildRole.fromDb(rs.getString("role")),
                            rs.getLong("joined_at"),
                            Math.max(0L, rs.getLong("contributed_xp")),
                            Math.max(0L, rs.getLong("contributed_gold"))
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
        if (playerUuid == null) return null;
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
        if (playerUuid == null) return null;
        Long gid = guildByMember.get(playerUuid);
        if (gid == null) return null;
        Map<UUID, GuildMember> map = membersByGuild.get(gid);
        return map == null ? null : map.get(playerUuid);
    }

    public List<GuildMember> getMembers(long guildId) {
        Map<UUID, GuildMember> map = membersByGuild.get(guildId);
        if (map == null) return List.of();
        List<GuildMember> list = new ArrayList<>(map.values());
        list.sort(Comparator.comparingInt((GuildMember m) -> m.role().ordinal())
                .thenComparing(Comparator.comparingLong(GuildMember::contributedXp).reversed())
                .thenComparingLong(GuildMember::joinedAt));
        return list;
    }

    public int getMemberCount(long guildId) {
        Map<UUID, GuildMember> map = membersByGuild.get(guildId);
        return map == null ? 0 : map.size();
    }

    /**
     * Guild Rankings: Level DESC -> Total XP DESC -> Guild Bank DESC -> CreatedAt ASC.
     */
    public List<GuildData> getAllGuildsSorted() {
        List<GuildData> list = new ArrayList<>(guildsById.values());
        list.sort(Comparator
                .comparingInt((GuildData g) -> g.level).reversed()
                .thenComparing(Comparator.comparingLong((GuildData g) -> g.xp).reversed())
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
                    map.put(uuid, m.withName(name));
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
                    "INSERT INTO guild_members (uuid, guild_id, name, role, joined_at, contributed_xp, contributed_gold) VALUES (?, ?, ?, 'LEADER', ?, 0, 0)")) {
                ps.setString(1, uuid.toString());
                ps.setLong(2, newId);
                ps.setString(3, playerName);
                ps.setLong(4, now);
                ps.executeUpdate();
            }
            try (PreparedStatement del = conn.prepareStatement("DELETE FROM guild_join_requests WHERE player_uuid = ?")) {
                del.setString(1, uuid.toString());
                del.executeUpdate();
            }

            GuildData created = new GuildData(newId, name, tag, GuildTagColor.DARK_AQUA, uuid, playerName,
                    0L, false, true, now, 1, 0L, 0, 0, 0, 0, 0, null, 0L, 0L, 0L);
            GuildMember leader = new GuildMember(uuid, newId, playerName, GuildRole.LEADER, now, 0L, 0L);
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
        int cap = getMaxMembers(guild);
        if (getMemberCount(guild.id) >= cap) {
            return "길드 최대 인원(" + cap + "명)에 도달했습니다. 길드 업그레이드에서 정원을 확장하세요!";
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
        int cap = getMaxMembers(guild);
        if (getMemberCount(guild.id) >= cap) {
            return "길드 정원(" + cap + "명)이 가득 찼습니다.";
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
        if (getMemberCount(guild.id) >= getMaxMembers(guild)) {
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
        int cap = getMaxMembers(guild);
        if (getMemberCount(guild.id) >= cap) {
            return "길드 최대 인원(" + cap + "명)에 도달했습니다. 길드 업그레이드에서 정원을 확장하세요!";
        }
        if (guildByMember.containsKey(applicantUuid)) {
            denyJoinRequest(actor, applicantUuid);
            return applicantName + "님은 이미 다른 길드에 가입했습니다.";
        }

        long now = Instant.now().getEpochSecond();
        GuildMember member = new GuildMember(applicantUuid, guild.id, applicantName, GuildRole.MEMBER, now, 0L, 0L);
        String err = db.executeInTransaction(conn -> {
            if (getMemberCount(guild.id) >= getMaxMembers(guild)) {
                return "길드 최대 인원(" + getMaxMembers(guild) + "명)에 도달했습니다. 길드 업그레이드에서 정원을 확장하세요!";
            }
            if (guildByMember.containsKey(applicantUuid)) {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM guild_join_requests WHERE guild_id = ? AND player_uuid = ?")) {
                    del.setLong(1, guild.id);
                    del.setString(2, applicantUuid.toString());
                    del.executeUpdate();
                }
                return applicantName + "님은 이미 다른 길드에 가입했습니다.";
            }
            // Atomically verify and consume the pending join request so denied/stale GUIs cannot force-add a player
            try (PreparedStatement delReq = conn.prepareStatement(
                    "DELETE FROM guild_join_requests WHERE guild_id = ? AND player_uuid = ?")) {
                delReq.setLong(1, guild.id);
                delReq.setString(2, applicantUuid.toString());
                if (delReq.executeUpdate() <= 0) {
                    return "이미 처리되었거나 취소된 가입 신청입니다.";
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO guild_members (uuid, guild_id, name, role, joined_at, contributed_xp, contributed_gold) VALUES (?, ?, ?, 'MEMBER', ?, 0, 0)")) {
                ps.setString(1, applicantUuid.toString());
                ps.setLong(2, guild.id);
                ps.setString(3, applicantName);
                ps.setLong(4, now);
                ps.executeUpdate();
            }
            try (PreparedStatement delOther = conn.prepareStatement(
                    "DELETE FROM guild_join_requests WHERE player_uuid = ?")) {
                delOther.setString(1, applicantUuid.toString());
                delOther.executeUpdate();
            }
            db.runAfterCommit(() -> {
                guildByMember.put(applicantUuid, guild.id);
                membersByGuild.computeIfAbsent(guild.id, k -> new ConcurrentHashMap<>()).put(applicantUuid, member);
            });
            return null;
        });
        if (err != null) {
            return err;
        }

        MinecraftServer server = actor.level().getServer();
        broadcastGuild(server, guild.id, Component.literal("✦ " + applicantName + "님이 길드에 합류했습니다!")
                .withStyle(ChatFormatting.GREEN));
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
        GuildMember member = new GuildMember(uuid, guild.id, name, GuildRole.MEMBER, now, 0L, 0L);
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO guild_members (uuid, guild_id, name, role, joined_at, contributed_xp, contributed_gold) VALUES (?, ?, ?, 'MEMBER', ?, 0, 0)")) {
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

    // ---- Guild v2.0 Progression: XP & Levels ----

    public long addGuildXp(MinecraftServer server, long guildId, UUID contributorUuid, long rawXp, String sourceLabel) {
        if (rawXp <= 0L) return 0L;
        GuildData guild = guildsById.get(guildId);
        if (guild == null) return 0L;

        double mult = getOverCapXpMultiplier(guild);
        long awarded = Math.max(1L, Math.round(rawXp * mult));
        return addGuildXpExact(server, guild, contributorUuid, awarded, sourceLabel);
    }

    private long addGuildXpExact(MinecraftServer server, GuildData guild, UUID contributorUuid, long awarded, String sourceLabel) {
        if (guild == null || awarded <= 0L) return 0L;
        long guildId = guild.id;

        int prevLevel = guild.level;
        long nextXp = guild.xp + awarded;
        int nextLevel = computeLevelForXp(nextXp);

        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE guilds SET xp = ?, level = ? WHERE id = ?")) {
                ps.setLong(1, nextXp);
                ps.setInt(2, nextLevel);
                ps.setLong(3, guildId);
                ps.executeUpdate();
            }
            if (contributorUuid != null) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE guild_members SET contributed_xp = contributed_xp + ? WHERE uuid = ? AND guild_id = ?")) {
                    ps.setLong(1, awarded);
                    ps.setString(2, contributorUuid.toString());
                    ps.setLong(3, guildId);
                    ps.executeUpdate();
                }
            }
            db.runAfterCommit(() -> {
                guild.xp = nextXp;
                guild.level = nextLevel;
                if (contributorUuid != null) {
                    Map<UUID, GuildMember> map = membersByGuild.get(guildId);
                    if (map != null) {
                        map.computeIfPresent(contributorUuid, (k, m) -> m.withAddedXp(awarded));
                    }
                }
            });
            return null;
        });

        if (nextLevel > prevLevel && server != null) {
            Component msg = Component.literal("★ [길드 레벨업!] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("[" + guild.tag + "] " + guild.name + " 길드가 ")
                            .withStyle(ChatFormatting.WHITE))
                    .append(Component.literal("Lv." + nextLevel)
                            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .append(Component.literal("을 달성했습니다! 새로운 길드 업그레이드를 확인하세요 (/guild)")
                            .withStyle(ChatFormatting.GREEN));
            broadcastGuild(server, guildId, msg);
            for (GuildMember m : getMembers(guildId)) {
                ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
                if (sp != null) {
                    SoundHelper.play(sp, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE.value(), 0.8f, 1.15f);
                }
            }
        }
        return awarded;
    }

    /**
     * Only passive Guild XP trickle: +1 XP per 1,000G sold in /shop (remainder persisted).
     * Over-cap XP penalty is applied to goldEarned before remainder accumulation so small sales cannot bypass it.
     */
    public void onShopSoldForGuild(ServerPlayer player, long goldEarned) {
        if (player == null || goldEarned <= 0L) return;
        GuildData guild = getPlayerGuild(player.getUUID());
        if (guild == null) return;

        long effectiveGold = Math.round(goldEarned * getOverCapXpMultiplier(guild));
        if (effectiveGold <= 0L) return;

        long total = guild.shopXpRemainder + effectiveGold;
        long xpToAward = total / 1_000L;
        long newRem = total % 1_000L;

        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE guilds SET shop_xp_remainder = ? WHERE id = ?")) {
                ps.setLong(1, newRem);
                ps.setLong(2, guild.id);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> guild.shopXpRemainder = newRem);
            return null;
        });

        if (xpToAward > 0L) {
            addGuildXpExact(player.level().getServer(), guild, player.getUUID(), xpToAward, "SHOP_SELL");
        }
    }

    public void onQuestClaimedForGuild(ServerPlayer player, QuestSlotType slotType, boolean dailyAllCleared) {
        if (player == null) return;
        GuildData guild = getPlayerGuild(player.getUUID());
        if (guild == null) return;

        long rawXp = (slotType == QuestSlotType.DAILY) ? 30L : 15L;
        if (dailyAllCleared) {
            rawXp += 60L;
        }
        addGuildXp(player.level().getServer(), guild.id, player.getUUID(), rawXp, "QUEST");
        onDailyMissionQuestClaimed(player);
    }

    /**
     * Tuned Stunt Challenge Guild XP: 1st +10, 2nd +6, 3rd +3, Participation +1.
     */
    public void onChallengeCompleted(MinecraftServer server, UUID playerUuid, int rank) {
        if (server == null || playerUuid == null) return;
        GuildData guild = getPlayerGuild(playerUuid);
        if (guild == null) return;

        long rawXp = switch (rank) {
            case 1 -> 10L;
            case 2 -> 6L;
            case 3 -> 3L;
            default -> 1L;
        };
        addGuildXp(server, guild.id, playerUuid, rawXp, "CHALLENGE");
    }

    public void onCodexUnlocked(ServerPlayer player) {
        if (player == null) return;
        GuildData guild = getPlayerGuild(player.getUUID());
        if (guild == null) return;
        addGuildXp(player.level().getServer(), guild.id, player.getUUID(), 10L, "CODEX");
    }

    // ---- Guild v2.0 Permanent Upgrades (Level + Guild Bank Gold) ----

    public String purchaseUpgrade(ServerPlayer actor, GuildUpgradeType type) {
        if (actor == null || type == null) return "잘못된 요청입니다.";
        GuildMember mem = getMember(actor.getUUID());
        if (mem == null || !mem.role().canManageMembers()) {
            return "길드장 또는 부길드장만 업그레이드를 구매할 수 있습니다.";
        }
        GuildData guild = guildsById.get(mem.guildId());
        if (guild == null) return "길드 정보를 찾을 수 없습니다.";

        int currentTier = type.currentTier(guild);
        if (currentTier >= type.maxTier()) {
            return "이미 최대 단계에 도달한 업그레이드입니다.";
        }
        int nextTier = currentTier + 1;
        int reqLevel = type.requiredLevel(nextTier);
        if (guild.level < reqLevel) {
            return "길드 레벨이 부족합니다! (필요: Lv." + reqLevel + " / 현재: Lv." + guild.level + ")";
        }
        long cost = type.cost(nextTier);
        if (guild.bankBalance < cost) {
            return "길드 은행 잔액이 부족합니다! (필요: " + config.formatMoney(cost)
                    + " / 현재: " + config.formatMoney(guild.bankBalance) + ")";
        }

        long now = Instant.now().getEpochSecond();
        String err = db.executeInTransaction(conn -> {
            if (guild.bankBalance < cost) {
                return "길드 은행 잔액이 부족합니다.";
            }
            long newBal = guild.bankBalance - cost;
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE guilds SET bank_balance = ?, " + type.dbColumn() + " = ? WHERE id = ?")) {
                ps.setLong(1, newBal);
                ps.setInt(2, nextTier);
                ps.setLong(3, guild.id);
                ps.executeUpdate();
            }
            insertBankLogInTx(conn, guild.id, actor.getUUID().toString(),
                    actor.getName().getString() + " (" + type.title() + " " + nextTier + "단계)",
                    -cost, newBal, now);
            db.runAfterCommit(() -> {
                guild.bankBalance = newBal;
                switch (type) {
                    case MEMBER_CAP -> guild.memberCapTier = nextTier;
                    case VAULT -> guild.vaultTier = nextTier;
                    case PERK_ENHANCE -> guild.perkEnhance = nextTier;
                    case PERK_SHOP -> guild.perkShop = nextTier;
                    case PERK_XP -> guild.perkXp = nextTier;
                }
            });
            return null;
        });

        if (err == null) {
            MinecraftServer server = actor.level().getServer();
            broadcastGuild(server, guild.id, Component.literal("★ [길드 업그레이드!] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(actor.getName().getString() + "님이 ")
                            .withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(type.title() + " " + nextTier + "단계 (" + type.valueLabel(nextTier) + ")")
                            .withStyle(type.color(), ChatFormatting.BOLD))
                    .append(Component.literal("을(를) 해금했습니다! (-" + config.formatMoney(cost) + ")")
                            .withStyle(ChatFormatting.GREEN)));
            if (type == GuildUpgradeType.VAULT) {
                reopenOpenChestsForGuild(guild.id);
            }
            if (server != null) {
                for (GuildMember m : getMembers(guild.id)) {
                    ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
                    if (sp != null) {
                        SoundHelper.play(sp, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.25f);
                    }
                }
            }
        }
        return err;
    }

    // ---- Guild v2.0 Two-Tier 10-Minute Buffs ----

    public String activateBuff(ServerPlayer actor, GuildBuffType buff) {
        if (actor == null || buff == null) return "잘못된 요청입니다.";
        GuildMember mem = getMember(actor.getUUID());
        if (mem == null || !mem.role().canManageMembers()) {
            return "길드장 또는 부길드장만 길드 버프를 발동할 수 있습니다.";
        }
        GuildData guild = guildsById.get(mem.guildId());
        if (guild == null) return "길드 정보를 찾을 수 없습니다.";
        if (isOverCap(guild)) {
            return "정원 초과 페널티 상태에서는 길드 버프를 발동할 수 없습니다! (인원 정리 또는 정원 확장 필요)";
        }
        GuildBuffType current = getActiveBuff(guild);
        if (current != null) {
            return "이미 [" + current.title() + "] 버프가 활성 중입니다! (남은 시간: "
                    + formatDuration(getBuffRemainingSeconds(guild)) + ")";
        }
        long cd = getBuffCooldownRemainingSeconds(guild);
        if (cd > 0L) {
            return "길드 버프 재사용 대기 중입니다! (남은 시간: " + formatDuration(cd) + ")";
        }
        long cost = buff.cost();
        if (guild.bankBalance < cost) {
            return "길드 은행 잔액이 부족합니다! (필요: " + config.formatMoney(cost)
                    + " / 현재: " + config.formatMoney(guild.bankBalance) + ")";
        }

        long now = Instant.now().getEpochSecond();
        long durationSec = Math.max(60L, config.guildBuffDurationSeconds);
        long cooldownSec = Math.max(durationSec, config.guildBuffCooldownSeconds);
        long expiresAt = now + durationSec;
        long cooldownUntil = now + cooldownSec;

        String err = db.executeInTransaction(conn -> {
            if (guild.bankBalance < cost) {
                return "길드 은행 잔액이 부족합니다.";
            }
            long newBal = guild.bankBalance - cost;
            try (PreparedStatement ps = conn.prepareStatement("""
                    UPDATE guilds
                    SET bank_balance = ?, active_buff = ?, buff_expires_at = ?, buff_cooldown_until = ?
                    WHERE id = ?
                    """)) {
                ps.setLong(1, newBal);
                ps.setString(2, buff.name());
                ps.setLong(3, expiresAt);
                ps.setLong(4, cooldownUntil);
                ps.setLong(5, guild.id);
                ps.executeUpdate();
            }
            insertBankLogInTx(conn, guild.id, actor.getUUID().toString(),
                    actor.getName().getString() + " (버프: " + buff.title() + ")",
                    -cost, newBal, now);
            db.runAfterCommit(() -> {
                guild.bankBalance = newBal;
                guild.activeBuff = buff;
                guild.buffExpiresAt = expiresAt;
                guild.buffCooldownUntil = cooldownUntil;
            });
            return null;
        });

        if (err == null) {
            MinecraftServer server = actor.level().getServer();
            broadcastGuild(server, guild.id, Component.literal("★ [길드 버프 발동!] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(actor.getName().getString() + "님이 ")
                            .withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(buff.title())
                            .withStyle(buff.color(), ChatFormatting.BOLD))
                    .append(Component.literal(" (" + buff.description() + ") 을(를) "
                            + (durationSec / 60L) + "분간 발동했습니다!")
                            .withStyle(ChatFormatting.GREEN)));
            if (server != null) {
                for (GuildMember m : getMembers(guild.id)) {
                    ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
                    if (sp != null) {
                        buff.applyPulseEffect(sp);
                        SoundHelper.play(sp, SoundEvents.BEACON_ACTIVATE, 0.7f, 1.2f);
                    }
                }
            }
        }
        return err;
    }

    // ---- Guild v2.0 Daily Guild Missions (3/day, reset 00:00 KST) ----

    public static String currentDayKey() {
        return LocalDate.now(KST).toString();
    }

    public static long getSecondsUntilDailyReset() {
        ZonedDateTime now = ZonedDateTime.now(KST);
        ZonedDateTime nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(KST);
        return Math.max(1L, Duration.between(now, nextMidnight).getSeconds());
    }

    public static String formatDuration(long seconds) {
        long s = Math.max(0L, seconds);
        long h = s / 3600L;
        long m = (s % 3600L) / 60L;
        long sec = s % 60L;
        if (h > 0) return String.format("%d시간 %02d분", h, m);
        if (m > 0) return String.format("%d분 %02d초", m, sec);
        return sec + "초";
    }

    private GuildDailyBoard ensureDailyBoard(long guildId) {
        String today = currentDayKey();
        GuildDailyBoard cached = dailyMissionsByGuild.get(guildId);
        if (cached != null && today.equals(cached.dayKey)) {
            return cached;
        }
        return dailyMissionsByGuild.compute(guildId, (gid, existing) -> {
            if (existing != null && today.equals(existing.dayKey)) {
                return existing;
            }
            return loadOrCreateDailyBoard(gid, today);
        });
    }

    private GuildDailyBoard loadOrCreateDailyBoard(long guildId, String dayKey) {
        return db.executeInTransaction(conn -> {
            List<DailyMissionState> loaded = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT slot_index, mission_id, progress, target, completed
                    FROM guild_daily_missions
                    WHERE guild_id = ? AND day_key = ?
                    ORDER BY slot_index ASC
                    """)) {
                ps.setLong(1, guildId);
                ps.setString(2, dayKey);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        GuildMissionDef def = GuildMissionDef.byId(rs.getString("mission_id"));
                        if (def == null) continue;
                        loaded.add(new DailyMissionState(
                                rs.getInt("slot_index"),
                                def,
                                rs.getLong("progress"),
                                rs.getLong("target"),
                                rs.getInt("completed") == 1
                        ));
                    }
                }
            }

            boolean allCleared = false;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT day_key FROM guild_daily_mission_bonus WHERE guild_id = ?")) {
                ps.setLong(1, guildId);
                try (ResultSet rs = ps.executeQuery()) {
                    allCleared = rs.next() && dayKey.equals(rs.getString("day_key"));
                }
            }

            if (loaded.size() == DAILY_MISSION_SLOTS) {
                return new GuildDailyBoard(dayKey, loaded, allCleared);
            }

            // Generate 3 distinct-category missions for today
            List<GuildMissionDef> pool = new ArrayList<>(GuildMissionDef.pool());
            Collections.shuffle(pool, random);
            List<GuildMissionDef> chosen = new ArrayList<>();
            Set<String> usedCategories = new HashSet<>();
            for (GuildMissionDef def : pool) {
                if (chosen.size() >= DAILY_MISSION_SLOTS) break;
                if (usedCategories.add(def.category())) {
                    chosen.add(def);
                }
            }

            try (PreparedStatement del = conn.prepareStatement(
                    "DELETE FROM guild_daily_missions WHERE guild_id = ? AND day_key <> ?")) {
                del.setLong(1, guildId);
                del.setString(2, dayKey);
                del.executeUpdate();
            }

            List<DailyMissionState> fresh = new ArrayList<>();
            try (PreparedStatement ins = conn.prepareStatement("""
                    INSERT OR REPLACE INTO guild_daily_missions
                    (guild_id, day_key, slot_index, mission_id, progress, target, completed)
                    VALUES (?, ?, ?, ?, 0, ?, 0)
                    """)) {
                for (int i = 0; i < chosen.size(); i++) {
                    GuildMissionDef def = chosen.get(i);
                    ins.setLong(1, guildId);
                    ins.setString(2, dayKey);
                    ins.setInt(3, i);
                    ins.setString(4, def.id());
                    ins.setLong(5, def.target());
                    ins.addBatch();
                    fresh.add(new DailyMissionState(i, def, 0L, def.target(), false));
                }
                ins.executeBatch();
            }
            return new GuildDailyBoard(dayKey, fresh, allCleared);
        });
    }

    public List<DailyMissionState> getDailyMissions(long guildId) {
        if (!guildsById.containsKey(guildId)) return List.of();
        return ensureDailyBoard(guildId).missions;
    }

    public boolean isDailyAllCleared(long guildId) {
        if (!guildsById.containsKey(guildId)) return false;
        return ensureDailyBoard(guildId).allClearAwarded;
    }

    public int countCompletedDailyMissions(long guildId) {
        int done = 0;
        for (DailyMissionState m : getDailyMissions(guildId)) {
            if (m.completed) done++;
        }
        return done;
    }

    public void onDailyMissionProgress(ServerPlayer player, QuestAction action, long delta) {
        if (player == null || action == null || delta <= 0L || player.isCreative() || player.isSpectator()) return;
        GuildData guild = getPlayerGuild(player.getUUID());
        if (guild == null) return;
        advanceMissions(player, guild, action, false, delta);
    }

    private void onDailyMissionQuestClaimed(ServerPlayer player) {
        GuildData guild = getPlayerGuild(player.getUUID());
        if (guild == null) return;
        advanceMissions(player, guild, null, true, 1L);
    }

    private void advanceMissions(ServerPlayer player, GuildData guild, QuestAction action, boolean questClaim, long delta) {
        GuildDailyBoard board = ensureDailyBoard(guild.id);
        List<GuildMissionDef> completedNow = null;
        MinecraftServer server = player.level().getServer();

        for (DailyMissionState st : board.missions) {
            if (st.completed) continue;
            boolean matches = questClaim
                    ? st.def.tracksQuestClaim()
                    : (st.def.action() == action);
            if (!matches) continue;

            long before = st.progress;
            st.progress = Math.min(st.target, st.progress + delta);
            if (st.progress != before) {
                st.dirty = true;
                if (st.progress >= st.target) {
                    st.completed = true;
                    if (completedNow == null) completedNow = new ArrayList<>(1);
                    completedNow.add(st.def);
                }
            }
        }

        if (completedNow != null) {
            // Persist completed=1 BEFORE awarding XP & Bank Gold so a crash can never double-pay
            flushMissionsForGuild(guild.id);
            for (GuildMissionDef def : completedNow) {
                rewardMissionCompletion(server, guild, player, def, false);
            }
            if (!board.allClearAwarded && board.missions.stream().allMatch(m -> m.completed)) {
                boolean claimedNow = db.executeInTransaction(conn -> {
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO guild_daily_mission_bonus (guild_id, day_key, awarded_at)
                            VALUES (?, ?, ?)
                            ON CONFLICT(guild_id) DO UPDATE SET day_key = excluded.day_key, awarded_at = excluded.awarded_at
                            WHERE guild_daily_mission_bonus.day_key <> excluded.day_key
                            """)) {
                        ps.setLong(1, guild.id);
                        ps.setString(2, board.dayKey);
                        ps.setLong(3, Instant.now().getEpochSecond());
                        return ps.executeUpdate() > 0;
                    }
                });
                board.allClearAwarded = true;
                if (claimedNow) {
                    rewardMissionCompletion(server, guild, player, null, true);
                }
            }
        }
    }

    private void rewardMissionCompletion(MinecraftServer server, GuildData guild, ServerPlayer finisher, GuildMissionDef def, boolean isAllClear) {
        long rawXp = isAllClear ? GuildMissionDef.ALL_CLEAR_XP_BONUS : GuildMissionDef.MISSION_XP_REWARD;
        long rawGold = isAllClear ? GuildMissionDef.ALL_CLEAR_BANK_GOLD_BONUS : GuildMissionDef.MISSION_BANK_GOLD_REWARD;
        boolean overCap = isOverCap(guild);
        long bankGold = overCap ? Math.max(1L, rawGold / 2L) : rawGold;

        long awardedXp = addGuildXp(server, guild.id, finisher != null ? finisher.getUUID() : null, rawXp,
                isAllClear ? "DAILY_MISSION_ALL_CLEAR" : "DAILY_MISSION");

        String logActor = isAllClear ? "일일 미션 올클리어 보상" : ("일일 미션: " + def.title());
        depositBankSystem(guild, bankGold, logActor);

        String titleText = isAllClear
                ? "오늘의 길드 일일 미션 3종 올클리어!"
                : ("[" + def.title() + "] 미션 완료!");
        String penaltyNote = overCap ? " (정원 초과 페널티 적용)" : "";

        broadcastGuild(server, guild.id, Component.literal("✦ [길드 미션 완료!] ")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal(titleText + " ").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal("+" + awardedXp + " 길드 XP · 길드 은행 +" + config.formatMoney(bankGold) + penaltyNote)
                        .withStyle(ChatFormatting.GREEN)));
        if (server != null) {
            for (GuildMember m : getMembers(guild.id)) {
                ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
                if (sp != null) {
                    SoundHelper.play(sp, SoundEvents.PLAYER_LEVELUP, 0.7f, isAllClear ? 1.35f : 1.15f);
                }
            }
        }
    }

    private void depositBankSystem(GuildData guild, long amount, String actorLabel) {
        if (guild == null || amount <= 0L) return;
        long now = Instant.now().getEpochSecond();
        try {
            db.executeInTransaction(conn -> {
                long newBal = Math.addExact(guild.bankBalance, amount);
                try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET bank_balance = ? WHERE id = ?")) {
                    ps.setLong(1, newBal);
                    ps.setLong(2, guild.id);
                    ps.executeUpdate();
                }
                insertBankLogInTx(conn, guild.id, "SYSTEM", actorLabel, amount, newBal, now);
                db.runAfterCommit(() -> guild.bankBalance = newBal);
                return null;
            });
        } catch (ArithmeticException ex) {
            SmpCoreMod.LOGGER.warn("Skipped guild bank system deposit (overflow) for guild #{}", guild.id);
        }
    }

    public void flushMissionsForGuild(long guildId) {
        GuildDailyBoard board = dailyMissionsByGuild.get(guildId);
        if (board == null) return;
        List<DailyMissionState> dirtyList = new ArrayList<>();
        for (DailyMissionState st : board.missions) {
            if (st.dirty) dirtyList.add(st);
        }
        if (dirtyList.isEmpty()) return;

        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    UPDATE guild_daily_missions
                    SET progress = ?, completed = ?
                    WHERE guild_id = ? AND day_key = ? AND slot_index = ?
                    """)) {
                for (DailyMissionState st : dirtyList) {
                    ps.setLong(1, st.progress);
                    ps.setInt(2, st.completed ? 1 : 0);
                    ps.setLong(3, guildId);
                    ps.setString(4, board.dayKey);
                    ps.setInt(5, st.slotIndex);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            db.runAfterCommit(() -> {
                for (DailyMissionState st : dirtyList) {
                    st.dirty = false;
                }
            });
            return null;
        });
    }

    public void flushAllMissions() {
        for (Long gid : new ArrayList<>(dailyMissionsByGuild.keySet())) {
            flushMissionsForGuild(gid);
        }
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
                    map.put(targetUuid, target.withRole(newRole));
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
                    map.put(actor.getUUID(), actorMem.withRole(GuildRole.OFFICER));
                    map.put(targetUuid, target.withRole(GuildRole.LEADER));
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

        closeAllOpenChestsForGuild(gid);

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
                for (String sql : List.of(
                        "DELETE FROM guild_members WHERE guild_id = ?",
                        "DELETE FROM guild_join_requests WHERE guild_id = ?",
                        "DELETE FROM guild_bank_logs WHERE guild_id = ?",
                        "DELETE FROM guild_chests WHERE guild_id = ?",
                        "DELETE FROM guild_daily_missions WHERE guild_id = ?",
                        "DELETE FROM guild_daily_mission_bonus WHERE guild_id = ?",
                        "DELETE FROM guilds WHERE id = ?"
                )) {
                    try (PreparedStatement ps = conn.prepareStatement(sql)) {
                        ps.setLong(1, gid);
                        ps.executeUpdate();
                    }
                }
                db.runAfterCommit(() -> {
                    guildsById.remove(gid);
                    membersByGuild.remove(gid);
                    chestsByGuild.remove(gid);
                    dailyMissionsByGuild.remove(gid);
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
        if (guild == null || member == null) return false;
        return guild.memberWithdraw || member.role().canManageMembers();
    }

    public String depositBank(ServerPlayer player, long amount) {
        if (amount <= 0L) return "입금 금액은 1G 이상이어야 합니다.";
        GuildMember mem = getMember(player.getUUID());
        if (mem == null) return "소속된 길드가 없습니다.";
        GuildData guild = guildsById.get(mem.guildId());
        if (guild == null) return "길드를 찾을 수 없습니다.";

        long now = Instant.now().getEpochSecond();
        UUID uid = player.getUUID();
        try {
            return db.executeInTransaction(conn -> {
                long newBal = Math.addExact(guild.bankBalance, amount);
                boolean paid = economy.withdrawInTx(conn, uid, player.getName().getString(), amount,
                        "GUILD_BANK_DEPOSIT:" + guild.name);
                if (!paid) return "보유 골드가 부족합니다.";

                try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET bank_balance = ? WHERE id = ?")) {
                    ps.setLong(1, newBal);
                    ps.setLong(2, guild.id);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE guild_members SET contributed_gold = contributed_gold + ? WHERE uuid = ? AND guild_id = ?")) {
                    ps.setLong(1, amount);
                    ps.setString(2, uid.toString());
                    ps.setLong(3, guild.id);
                    ps.executeUpdate();
                }
                insertBankLogInTx(conn, guild.id, uid.toString(), player.getName().getString(), amount, newBal, now);
                db.runAfterCommit(() -> {
                    guild.bankBalance = newBal;
                    Map<UUID, GuildMember> map = membersByGuild.get(guild.id);
                    if (map != null) {
                        map.computeIfPresent(uid, (k, m) -> m.withAddedGold(amount));
                    }
                });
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
            return "길드 은행 출금 권한이 없습니다. (임원 전용 설정 중)";
        }

        long now = Instant.now().getEpochSecond();
        try {
            return db.executeInTransaction(conn -> {
                if (guild.bankBalance < amount) {
                    return "길드 은행 잔액이 부족합니다. (현재: " + config.formatMoney(guild.bankBalance) + ")";
                }
                long newBal = guild.bankBalance - amount;
                UUID uid = player.getUUID();
                economy.depositInTx(conn, uid, player.getName().getString(), amount,
                        "GUILD_BANK_WITHDRAW:" + guild.name);
                try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET bank_balance = ? WHERE id = ?")) {
                    ps.setLong(1, newBal);
                    ps.setLong(2, guild.id);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE guild_members SET contributed_gold = MAX(0, contributed_gold - ?) WHERE uuid = ? AND guild_id = ?")) {
                    ps.setLong(1, amount);
                    ps.setString(2, uid.toString());
                    ps.setLong(3, guild.id);
                    ps.executeUpdate();
                }
                insertBankLogInTx(conn, guild.id, uid.toString(), player.getName().getString(), -amount, newBal, now);
                db.runAfterCommit(() -> {
                    guild.bankBalance = newBal;
                    Map<UUID, GuildMember> map = membersByGuild.get(guild.id);
                    if (map != null) {
                        map.computeIfPresent(uid, (k, m) -> m.withSubtractedGold(amount));
                    }
                });
                return null;
            });
        } catch (ArithmeticException e) {
            return "개인 계좌 잔액 한도를 초과하여 출금할 수 없습니다.";
        }
    }

    private void insertBankLogInTx(Connection conn, long guildId, String actorUuid, String actorName,
                                   long delta, long balanceAfter, long now) throws SQLException {
        try (PreparedStatement log = conn.prepareStatement(
                "INSERT INTO guild_bank_logs (guild_id, actor_uuid, actor_name, delta, balance_after, created_at) VALUES (?, ?, ?, ?, ?, ?)")) {
            log.setLong(1, guildId);
            log.setString(2, actorUuid);
            log.setString(3, actorName);
            log.setLong(4, delta);
            log.setLong(5, balanceAfter);
            log.setLong(6, now);
            log.executeUpdate();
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

    // ---- Shared Expandable Guild Vault (up to 90 slots = 2 tabs) ----

    public SimpleContainer getOrLoadChest(long guildId, RegistryAccess registries) {
        SharedChestHolder holder = chestsByGuild.computeIfAbsent(guildId, id -> {
            SharedChestHolder h = new SharedChestHolder();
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
                                    if (slot < MAX_CHEST_SIZE) {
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
                                for (int i = 0; i < MAX_CHEST_SIZE; i++) {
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
        for (int i = 0; i < MAX_CHEST_SIZE; i++) {
            ItemStack stack = holder.container.getItem(i);
            if (!stack.isEmpty()) {
                try {
                    encodedSlots.put(i, ItemStackSerializer.encode(stack, registries));
                } catch (Exception ex) {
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
        // Pulse active Guild Buffs every 2 seconds (40 ticks)
        if (tickCounter % 40 == 13) {
            tickActiveBuffs(server);
        }
        // Auto-save dirty guild chests & missions every 3 seconds (staggered offset 29)
        if (tickCounter % 60 == 29) {
            flushAllChests(server.registryAccess());
            flushAllMissions();
        }
    }

    private void tickActiveBuffs(MinecraftServer server) {
        long now = Instant.now().getEpochSecond();
        for (GuildData g : guildsById.values()) {
            GuildBuffType buff = g.activeBuff;
            if (buff == null) continue;
            if (now >= g.buffExpiresAt) {
                g.activeBuff = null;
                g.buffExpiresAt = 0L;
                db.execute(conn -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE guilds SET active_buff = NULL, buff_expires_at = 0 WHERE id = ?")) {
                        ps.setLong(1, g.id);
                        ps.executeUpdate();
                    }
                    return null;
                });
                broadcastGuild(server, g.id, Component.literal("[길드 버프] ")
                        .withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(buff.title()).withStyle(buff.color()))
                        .append(Component.literal(" 효과가 종료되었습니다.").withStyle(ChatFormatting.GRAY)));
                continue;
            }
            if (isOverCap(g)) continue; // Option A: buffs disabled while over-cap
            for (GuildMember m : getMembers(g.id)) {
                ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
                if (sp != null) {
                    buff.applyPulseEffect(sp);
                }
            }
        }
    }

    // ---- Online-Only Activity Bonus + Automatic +5% Treasury Match ----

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
     * Guild v2.0 Activity Bonus:
     * - Disabled if the guild is over its member cap (Option A).
     * - Online-only personal bonus for online guildmates (no offline AFK payouts).
     * - Automatic +5% Treasury Match minted into the Guild Bank on SHOP/QUEST/CHALLENGE earnings
     *   (never deducts from earner; AUCTION excluded so wash-trading cannot mint bank gold).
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
        GuildData guild = guildsById.get(gid);
        if (guild == null || isOverCap(guild)) return;

        // Block self-deals and same-guild AH sales
        if (counterpartyUuid != null && (counterpartyUuid.equals(earnerUuid) || areInSameGuild(earnerUuid, counterpartyUuid))) {
            return;
        }

        String safeEarner = (earnerName != null && !earnerName.isEmpty()) ? earnerName : "길드원";

        // 1) +5% Automatic Treasury Match into Guild Bank (SHOP, QUEST, CHALLENGE only)
        long treasuryMatch = 0L;
        if (source != BonusSource.AUCTION && config.guildTreasuryMatchRate > 0.0) {
            treasuryMatch = Math.round(baseGold * config.guildTreasuryMatchRate);
        }

        // 2) Online-only personal bonus to other currently online guildmates
        List<ServerPlayer> onlineRecipients = new ArrayList<>();
        for (GuildMember m : getMembers(gid)) {
            if (m.uuid().equals(earnerUuid)) continue;
            ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
            if (sp != null && !sp.isRemoved()) {
                onlineRecipients.add(sp);
            }
        }

        long perRecipient = 0L;
        if (!onlineRecipients.isEmpty()) {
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
                    double safeCap = Math.max(0.0, ahCombinedFee - 0.01);
                    maxTotalRate = Math.min(Math.max(0.0, config.guildShareAhMaxTotal), safeCap);
                }
                default -> {
                    perMemberRate = 0.0;
                    maxTotalRate = 0.0;
                }
            }
            if (perMemberRate > 0.0 && maxTotalRate > 0.0) {
                double effectiveTotalRate = Math.min(maxTotalRate, perMemberRate * onlineRecipients.size());
                perRecipient = Math.round((baseGold * effectiveTotalRate) / onlineRecipients.size());
            }
        }

        if (treasuryMatch < 1L && perRecipient < 1L) return;

        final long finalTreasury = treasuryMatch;
        final long finalPerRecip = perRecipient;
        List<ServerPlayer> paidOnlinePlayers = new ArrayList<>();

        db.executeInTransaction(conn -> {
            if (finalTreasury >= 1L) {
                try {
                    long newBal = Math.addExact(guild.bankBalance, finalTreasury);
                    try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET bank_balance = ? WHERE id = ?")) {
                        ps.setLong(1, newBal);
                        ps.setLong(2, guild.id);
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE guild_members SET contributed_gold = contributed_gold + ? WHERE uuid = ? AND guild_id = ?")) {
                        ps.setLong(1, finalTreasury);
                        ps.setString(2, earnerUuid.toString());
                        ps.setLong(3, guild.id);
                        ps.executeUpdate();
                    }
                    db.runAfterCommit(() -> {
                        guild.bankBalance = newBal;
                        Map<UUID, GuildMember> map = membersByGuild.get(guild.id);
                        if (map != null) {
                            map.computeIfPresent(earnerUuid, (k, m) -> m.withAddedGold(finalTreasury));
                        }
                    });
                } catch (ArithmeticException ex) {
                    SmpCoreMod.LOGGER.warn("Skipped guild treasury match (overflow) for guild #{}", guild.id);
                }
            }

            if (finalPerRecip >= 1L) {
                for (ServerPlayer sp : onlineRecipients) {
                    try {
                        economy.depositInTx(conn, sp.getUUID(), sp.getName().getString(), finalPerRecip,
                                source.ledgerPrefix() + ":" + safeEarner);
                        paidOnlinePlayers.add(sp);
                    } catch (ArithmeticException ex) {
                        SmpCoreMod.LOGGER.warn("Skipped guild bonus deposit (balance overflow) for {}", sp.getName().getString());
                    }
                }
            }
            return null;
        });

        if (paidOnlinePlayers.isEmpty()) return;

        boolean useOverlayOnly = (source == BonusSource.SHOP && finalPerRecip < 100L);
        Component notice = Component.literal("✦ [길드 보너스] ")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal(safeEarner + "님의 " + source.label() + " 보상으로 ")
                        .withStyle(ChatFormatting.GRAY))
                .append(Component.literal("+" + config.formatMoney(finalPerRecip))
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .append(Component.literal(" 획득!").withStyle(ChatFormatting.GRAY));

        for (ServerPlayer sp : paidOnlinePlayers) {
            if (NotificationPrefService.isMuted(sp.getUUID(), NotificationPrefService.GUILD_BONUS)) {
                continue;
            }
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
     * Drains any legacy pre-v2.0 aggregated offline bonus notices upon join.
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
            if (!breakdown.isEmpty()) breakdown.append(" · ");
            breakdown.append(label).append(" +").append(config.formatMoney(row.totalGold()))
                    .append(" (").append(row.count()).append("건)");
        }

        player.sendSystemMessage(Component.literal("✦ [길드 보너스] ")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal("오프라인 동안 길드원 활동 보너스 총 ").withStyle(ChatFormatting.WHITE))
                .append(Component.literal("+" + config.formatMoney(grandTotal)).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .append(Component.literal(" (" + totalCount + "건)이 계좌에 입금되었습니다!").withStyle(ChatFormatting.WHITE)));
        player.sendSystemMessage(Component.literal("  내역: " + breakdown).withStyle(ChatFormatting.GRAY));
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
