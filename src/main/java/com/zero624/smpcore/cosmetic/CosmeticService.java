package com.zero624.smpcore.cosmetic;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.guild.GuildService;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class CosmeticService {
    public record EquippedLoadout(String titleId, String nameColorId, String trailId, boolean trailEnabled) {
        public static final EquippedLoadout EMPTY = new EquippedLoadout(null, null, null, true);
    }

    public enum PurchaseStatus { SUCCESS, ALREADY_OWNED, INSUFFICIENT_FUNDS }

    private static final long PREVIEW_DURATION_MS = 10_000L;
    private record TrailPreview(CosmeticDef def, long expiresAtMs) {}

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;

    private final Map<UUID, Set<String>> ownedCache = new ConcurrentHashMap<>();
    private final Map<UUID, EquippedLoadout> equippedCache = new ConcurrentHashMap<>();
    private final Map<UUID, Vec3> lastTrailPos = new ConcurrentHashMap<>();
    private final Map<UUID, TrailPreview> activePreviews = new ConcurrentHashMap<>();
    private long tickCounter = 0L;

    public CosmeticService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
    }

    public void evictCache(UUID uuid) {
        ownedCache.remove(uuid);
        equippedCache.remove(uuid);
        lastTrailPos.remove(uuid);
        activePreviews.remove(uuid);
    }

    public void startTrailPreview(ServerPlayer player, CosmeticDef def) {
        if (player == null || def == null || def.category() != CosmeticCategory.TRAIL || def.trailSpec() == null) {
            return;
        }
        long expiresAt = System.currentTimeMillis() + PREVIEW_DURATION_MS;
        activePreviews.put(player.getUUID(), new TrailPreview(def, expiresAt));
        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.35f);

        Component backBtn = Component.literal("[트레일 상점으로 돌아가기]")
                .withStyle(style -> style
                        .withColor(ChatFormatting.YELLOW)
                        .withBold(true)
                        .withClickEvent(new ClickEvent.RunCommand("/cosmetic trails"))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 파티클 트레일 상점을 다시 엽니다"))));

        player.sendSystemMessage(Component.literal("✦ [트레일 미리보기] ")
                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                .append(Component.literal("[" + def.tier().label() + "] " + def.displayName())
                        .withStyle(def.tier().color(), ChatFormatting.BOLD))
                .append(Component.literal(" — 10초 체험 시작! (F5 3인칭 시점으로 걸어보세요 / 본인에게만 표시) ")
                        .withStyle(ChatFormatting.WHITE))
                .append(backBtn));
    }

    public Set<String> getOwned(UUID uuid) {
        return ownedCache.computeIfAbsent(uuid, id -> db.execute(conn -> {
            Set<String> set = ConcurrentHashMap.newKeySet();
            try (PreparedStatement ps = conn.prepareStatement("SELECT cosmetic_id FROM player_cosmetics WHERE uuid = ?")) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        set.add(rs.getString("cosmetic_id"));
                    }
                }
            }
            return set;
        }));
    }

    public boolean owns(UUID uuid, String cosmeticId) {
        return getOwned(uuid).contains(cosmeticId);
    }

    public EquippedLoadout getEquipped(UUID uuid) {
        return equippedCache.computeIfAbsent(uuid, id -> db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT title_id, name_color_id, trail_id, trail_enabled FROM player_cosmetic_equipped WHERE uuid = ?")) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return new EquippedLoadout(
                                rs.getString("title_id"),
                                rs.getString("name_color_id"),
                                rs.getString("trail_id"),
                                rs.getInt("trail_enabled") == 1
                        );
                    }
                }
            }
            return EquippedLoadout.EMPTY;
        }));
    }

    public PurchaseStatus purchase(ServerPlayer player, CosmeticDef def) {
        UUID uuid = player.getUUID();
        if (owns(uuid, def.id())) {
            return PurchaseStatus.ALREADY_OWNED;
        }
        long now = Instant.now().getEpochSecond();
        return db.executeInTransaction(conn -> {
            boolean already;
            try (PreparedStatement check = conn.prepareStatement(
                    "SELECT 1 FROM player_cosmetics WHERE uuid = ? AND cosmetic_id = ?")) {
                check.setString(1, uuid.toString());
                check.setString(2, def.id());
                try (ResultSet rs = check.executeQuery()) {
                    already = rs.next();
                }
            }
            if (already) {
                return PurchaseStatus.ALREADY_OWNED;
            }
            boolean paid = economy.withdrawInTx(conn, uuid, player.getName().getString(), def.price(), "COSMETIC_BUY:" + def.id());
            if (!paid) {
                return PurchaseStatus.INSUFFICIENT_FUNDS;
            }
            try (PreparedStatement ins = conn.prepareStatement(
                    "INSERT INTO player_cosmetics (uuid, cosmetic_id, purchased_at) VALUES (?, ?, ?)")) {
                ins.setString(1, uuid.toString());
                ins.setString(2, def.id());
                ins.setLong(3, now);
                ins.executeUpdate();
            }
            db.runAfterCommit(() -> {
                Set<String> set = ownedCache.get(uuid);
                if (set != null) set.add(def.id());
            });
            return PurchaseStatus.SUCCESS;
        });
    }

    public boolean grantFree(UUID uuid, String cosmeticId) {
        CosmeticDef def = CosmeticDef.byId(cosmeticId);
        if (def == null) return false;
        long now = Instant.now().getEpochSecond();
        boolean inserted = db.executeInTransaction(conn -> {
            try (PreparedStatement ins = conn.prepareStatement(
                    "INSERT OR IGNORE INTO player_cosmetics (uuid, cosmetic_id, purchased_at) VALUES (?, ?, ?)")) {
                ins.setString(1, uuid.toString());
                ins.setString(2, def.id());
                ins.setLong(3, now);
                boolean ok = ins.executeUpdate() > 0;
                if (ok) {
                    db.runAfterCommit(() -> {
                        Set<String> set = ownedCache.get(uuid);
                        if (set != null) set.add(def.id());
                    });
                }
                return ok;
            }
        });
        return inserted;
    }

    public void equip(ServerPlayer player, CosmeticDef def) {
        UUID uuid = player.getUUID();
        if (!owns(uuid, def.id())) return;
        EquippedLoadout cur = getEquipped(uuid);
        EquippedLoadout next = switch (def.category()) {
            case NAME_COLOR -> new EquippedLoadout(null, def.id(), cur.trailId(), cur.trailEnabled());
            case TRAIL -> new EquippedLoadout(null, cur.nameColorId(), def.id(), true);
        };
        saveEquipped(uuid, next);
        refreshPlayerAppearance(player);
    }

    public void unequip(ServerPlayer player, CosmeticCategory category) {
        UUID uuid = player.getUUID();
        EquippedLoadout cur = getEquipped(uuid);
        EquippedLoadout next = switch (category) {
            case NAME_COLOR -> new EquippedLoadout(null, null, cur.trailId(), cur.trailEnabled());
            case TRAIL -> new EquippedLoadout(null, cur.nameColorId(), null, cur.trailEnabled());
        };
        saveEquipped(uuid, next);
        refreshPlayerAppearance(player);
    }

    public boolean toggleTrail(ServerPlayer player) {
        UUID uuid = player.getUUID();
        EquippedLoadout cur = getEquipped(uuid);
        boolean nextEnabled = !cur.trailEnabled();
        EquippedLoadout next = new EquippedLoadout(null, cur.nameColorId(), cur.trailId(), nextEnabled);
        saveEquipped(uuid, next);
        return nextEnabled;
    }

    private void saveEquipped(UUID uuid, EquippedLoadout loadout) {
        long now = Instant.now().getEpochSecond();
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO player_cosmetic_equipped (uuid, title_id, name_color_id, trail_id, trail_enabled, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        title_id = excluded.title_id,
                        name_color_id = excluded.name_color_id,
                        trail_id = excluded.trail_id,
                        trail_enabled = excluded.trail_enabled,
                        updated_at = excluded.updated_at
                    """)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, loadout.titleId());
                ps.setString(3, loadout.nameColorId());
                ps.setString(4, loadout.trailId());
                ps.setInt(5, loadout.trailEnabled() ? 1 : 0);
                ps.setLong(6, now);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> equippedCache.put(uuid, loadout));
            return null;
        });
    }

    public void refreshPlayerAppearance(ServerPlayer player) {
        if (player == null || player.level().getServer() == null) return;
        player.level().getServer().getPlayerList().broadcastAll(
                new ClientboundPlayerInfoUpdatePacket(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME, player)
        );
    }

    /**
     * Builds the unified decorated display name: [GuildTag] ColoredPlayerName
     * Returns null if the player has no guild tag and no name-color cosmetic equipped.
     */
    public MutableComponent buildFormattedName(ServerPlayer player) {
        UUID uuid = player.getUUID();
        EquippedLoadout eq = getEquipped(uuid);
        CosmeticDef colorDef = CosmeticDef.byId(eq.nameColorId());

        GuildService guilds = SmpCoreMod.getGuilds();
        String guildTag = (guilds != null) ? guilds.getPlayerGuildTag(uuid) : null;
        ChatFormatting guildColor = (guilds != null && guildTag != null)
                ? guilds.getPlayerGuildTagColor(uuid).formatting()
                : ChatFormatting.DARK_AQUA;

        if (guildTag == null && colorDef == null) {
            return null;
        }

        MutableComponent out = Component.empty();
        if (guildTag != null && !guildTag.isEmpty()) {
            out.append(Component.literal("[" + guildTag + "] ")
                    .withStyle(guildColor, ChatFormatting.BOLD));
        }
        String rawName = player.getName().getString();
        if (colorDef != null) {
            out.append(colorDef.renderStyledText(rawName));
        } else {
            out.append(Component.literal(rawName).withStyle(ChatFormatting.WHITE));
        }
        return out;
    }

    public void tick(MinecraftServer server) {
        tickCounter++;
        if (tickCounter % 3 != 0) return;

        long nowMs = System.currentTimeMillis();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isAlive() || player.isSpectator()) continue;

            UUID uuid = player.getUUID();
            TrailPreview preview = activePreviews.get(uuid);
            boolean isPreview = false;
            CosmeticDef trailDef = null;

            if (preview != null) {
                if (nowMs >= preview.expiresAtMs()) {
                    activePreviews.remove(uuid);
                    player.sendOverlayMessage(Component.literal("[트레일 미리보기] 체험이 종료되었습니다. (/cosmetic trails)")
                            .withStyle(ChatFormatting.GRAY));
                } else {
                    isPreview = true;
                    trailDef = preview.def();
                    if (tickCounter % 9 == 0) {
                        long remSec = Math.max(1L, (preview.expiresAtMs() - nowMs + 999L) / 1000L);
                        player.sendOverlayMessage(Component.literal("✦ [미리보기 중] ")
                                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                                .append(Component.literal(trailDef.displayName())
                                        .withStyle(trailDef.tier().color(), ChatFormatting.BOLD))
                                .append(Component.literal(" (남은 시간: " + remSec + "초)")
                                        .withStyle(ChatFormatting.YELLOW)));
                    }
                }
            }

            if (!isPreview) {
                if (player.isInvisible()) continue;
                EquippedLoadout eq = getEquipped(uuid);
                if (!eq.trailEnabled() || eq.trailId() == null) continue;
                trailDef = CosmeticDef.byId(eq.trailId());
            }

            if (trailDef == null || trailDef.trailSpec() == null) continue;

            Vec3 curPos = player.position();
            Vec3 prev = lastTrailPos.put(uuid, curPos);
            boolean moving = prev != null && prev.distanceToSqr(curPos) > 0.0025;
            if (!isPreview && !moving && (tickCounter % 9 != 0)) {
                continue; // Gentle ambient pulse when idle, rich trail while moving
            }

            CosmeticDef.TrailSpec spec = trailDef.trailSpec();
            ParticleOptions particle = spec.rainbowDust()
                    ? CosmeticDef.rainbowDustForTick(tickCounter)
                    : spec.particle();
            if (particle == null) continue;

            int count = (moving || isPreview) ? spec.count() : Math.max(1, spec.count() / 2);
            double x = curPos.x;
            double y = curPos.y + 0.35;
            double z = curPos.z;
            if (player.level() instanceof ServerLevel sl) {
                if (isPreview) {
                    // Preview renders exclusively for the previewing player (force=true for clear visibility)
                    sl.sendParticles(player, particle, true, false, x, y, z, count, spec.spread(), 0.25, spec.spread(), spec.speed());
                } else {
                    sl.sendParticles(particle, x, y, z, count, spec.spread(), 0.25, spec.spread(), spec.speed());
                }
            }
        }
    }

    public record CosmeticProfileSummary(int ownedCount, int totalCount, EquippedLoadout equipped) {}

    public CosmeticProfileSummary getProfileSummary(UUID uuid) {
        Set<String> cachedOwned = ownedCache.get(uuid);
        int ownedCount;
        if (cachedOwned != null) {
            ownedCount = cachedOwned.size();
        } else {
            ownedCount = db.execute(conn -> {
                try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM player_cosmetics WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next() ? rs.getInt(1) : 0;
                    }
                }
            });
        }
        EquippedLoadout eq = equippedCache.get(uuid);
        if (eq == null) {
            eq = db.execute(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT title_id, name_color_id, trail_id, trail_enabled FROM player_cosmetic_equipped WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            return new EquippedLoadout(
                                    rs.getString("title_id"),
                                    rs.getString("name_color_id"),
                                    rs.getString("trail_id"),
                                    rs.getInt("trail_enabled") == 1
                            );
                        }
                    }
                }
                return EquippedLoadout.EMPTY;
            });
        }
        return new CosmeticProfileSummary(ownedCount, CosmeticDef.all().size(), eq);
    }

    public SmpConfig getConfig() {
        return config;
    }
}
