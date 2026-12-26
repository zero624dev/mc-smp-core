package com.zero624.smpcore.util;

import com.zero624.smpcore.db.DatabaseManager;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-player notification mute toggles persisted in SQLite (used by /notify).
 * Notifications are ON by default; only muted keys are stored.
 */
public final class NotificationPrefService {
    public static final String MARKET_REFRESH = "market_refresh";
    public static final String GUILD_BONUS = "guild_bonus";

    private static DatabaseManager db;
    private static final Map<UUID, Set<String>> MUTED_CACHE = new ConcurrentHashMap<>();

    private NotificationPrefService() {}

    public static void init(DatabaseManager databaseManager) {
        db = databaseManager;
        MUTED_CACHE.clear();
        if (db == null) return;
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT uuid, notif_key FROM player_notification_mutes WHERE muted = 1");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID uuid = UUID.fromString(rs.getString("uuid"));
                    String key = rs.getString("notif_key");
                    MUTED_CACHE.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet()).add(key);
                }
            }
            return null;
        });
    }

    public static boolean isMuted(UUID uuid, String key) {
        Set<String> set = MUTED_CACHE.get(uuid);
        return set != null && set.contains(key);
    }

    /**
     * Toggles the mute flag for the given player and notification key.
     * @return true if now MUTED, false if now UNMUTED (ON).
     */
    public static boolean toggleMute(UUID uuid, String key) {
        Set<String> set = MUTED_CACHE.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet());
        boolean nowMuted;
        if (set.contains(key)) {
            set.remove(key);
            nowMuted = false;
        } else {
            set.add(key);
            nowMuted = true;
        }
        persist(uuid, key, nowMuted);
        return nowMuted;
    }

    public static void setMuted(UUID uuid, String key, boolean muted) {
        if (isMuted(uuid, key) == muted) return;
        toggleMute(uuid, key);
    }

    private static void persist(UUID uuid, String key, boolean muted) {
        if (db == null) return;
        db.execute(conn -> {
            if (!muted) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "DELETE FROM player_notification_mutes WHERE uuid = ? AND notif_key = ?")) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, key);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO player_notification_mutes (uuid, notif_key, muted)
                        VALUES (?, ?, 1)
                        ON CONFLICT(uuid, notif_key) DO UPDATE SET muted = 1
                        """)) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, key);
                    ps.executeUpdate();
                }
            }
            return null;
        });
    }
}
