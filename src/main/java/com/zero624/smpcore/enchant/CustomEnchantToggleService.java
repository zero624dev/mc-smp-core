package com.zero624.smpcore.enchant;

import com.zero624.smpcore.db.DatabaseManager;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks per-player ON/OFF toggles for custom enchants (3x3 mining, auto smelt, auto replant, angler fortune).
 * All custom enchants are enabled by default; only disabled keys are stored.
 */
public final class CustomEnchantToggleService {
    private static DatabaseManager db;
    private static final Map<UUID, Set<String>> DISABLED_CACHE = new ConcurrentHashMap<>();

    private CustomEnchantToggleService() {}

    public static void init(DatabaseManager databaseManager) {
        db = databaseManager;
        DISABLED_CACHE.clear();
        if (db == null) return;
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT uuid, enchant_key FROM custom_enchant_toggles WHERE disabled = 1");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID uuid = UUID.fromString(rs.getString("uuid"));
                    String key = rs.getString("enchant_key");
                    DISABLED_CACHE.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet()).add(key);
                }
            }
            return null;
        });
    }

    public static boolean isEnabled(UUID uuid, CustomEnchantType type) {
        Set<String> disabled = DISABLED_CACHE.get(uuid);
        return disabled == null || !disabled.contains(type.key());
    }

    /**
     * Toggles the given custom enchant for the player.
     * @return true if the enchant is now ENABLED, false if DISABLED.
     */
    public static boolean toggle(UUID uuid, CustomEnchantType type) {
        boolean nowEnabled;
        Set<String> disabled = DISABLED_CACHE.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet());
        if (disabled.contains(type.key())) {
            disabled.remove(type.key());
            nowEnabled = true;
        } else {
            disabled.add(type.key());
            nowEnabled = false;
        }
        persist(uuid, type.key(), !nowEnabled);
        return nowEnabled;
    }

    public static void setAll(UUID uuid, boolean enabled) {
        Set<String> disabled = DISABLED_CACHE.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet());
        for (CustomEnchantType type : CustomEnchantType.values()) {
            if (enabled) {
                disabled.remove(type.key());
            } else {
                disabled.add(type.key());
            }
        }
        if (db == null) return;
        db.executeInTransaction(conn -> {
            if (enabled) {
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM custom_enchant_toggles WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO custom_enchant_toggles (uuid, enchant_key, disabled)
                        VALUES (?, ?, 1)
                        ON CONFLICT(uuid, enchant_key) DO UPDATE SET disabled = 1
                        """)) {
                    for (CustomEnchantType type : CustomEnchantType.values()) {
                        ps.setString(1, uuid.toString());
                        ps.setString(2, type.key());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            return null;
        });
    }

    private static void persist(UUID uuid, String key, boolean isDisabled) {
        if (db == null) return;
        db.execute(conn -> {
            if (!isDisabled) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "DELETE FROM custom_enchant_toggles WHERE uuid = ? AND enchant_key = ?")) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, key);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO custom_enchant_toggles (uuid, enchant_key, disabled)
                        VALUES (?, ?, 1)
                        ON CONFLICT(uuid, enchant_key) DO UPDATE SET disabled = 1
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
