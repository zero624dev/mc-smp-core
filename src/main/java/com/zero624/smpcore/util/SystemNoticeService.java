package com.zero624.smpcore.util;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Stores one-time offline player notifications and performs atomic one-time startup migrations
 * such as the 100% automatic Land Claim removal refund.
 */
public class SystemNoticeService {
    private final DatabaseManager db;

    public SystemNoticeService(DatabaseManager db) {
        this.db = db;
    }

    public void addNoticeInTx(Connection conn, UUID uuid, String message) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO system_notices (uuid, message, created_at) VALUES (?, ?, ?)")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, message);
            ps.setLong(3, Instant.now().getEpochSecond());
            ps.executeUpdate();
        }
    }

    public void addNotice(UUID uuid, String message) {
        db.execute(conn -> {
            addNoticeInTx(conn, uuid, message);
            return null;
        });
    }

    public void deliverOnJoin(ServerPlayer player) {
        UUID id = player.getUUID();
        List<String> messages = db.executeInTransaction(conn -> {
            List<String> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT message FROM system_notices WHERE uuid = ? ORDER BY created_at ASC, id ASC")) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(rs.getString("message"));
                    }
                }
            }
            if (!list.isEmpty()) {
                try (PreparedStatement del = conn.prepareStatement("DELETE FROM system_notices WHERE uuid = ?")) {
                    del.setString(1, id.toString());
                    del.executeUpdate();
                }
            }
            return list;
        });

        for (String msg : messages) {
            player.sendSystemMessage(Component.literal("✦ [서버 안내] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(msg).withStyle(ChatFormatting.YELLOW)));
        }
    }

    /**
     * One-time atomic migration that refunds 100% of paid_price for all active land_claims,
     * queues a login notice for each refunded player, and drops the legacy claim tables.
     * Safe & idempotent: if land_claims does not exist, returns immediately.
     */
    public void runLandClaimRemovalMigration(EconomyService economy, SmpConfig config) {
        db.executeInTransaction(conn -> {
            boolean tableExists;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'land_claims'")) {
                try (ResultSet rs = ps.executeQuery()) {
                    tableExists = rs.next();
                }
            }
            if (!tableExists) {
                // Ensure any lingering helper tables are cleaned up too
                try (Statement st = conn.createStatement()) {
                    st.execute("DROP TABLE IF EXISTS land_claim_allowed;");
                    st.execute("DROP TABLE IF EXISTS land_claim_settings;");
                }
                return null;
            }

            int playersRefunded = 0;
            int totalChunks = 0;
            long totalGold = 0L;

            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT owner_uuid, MAX(owner_name) AS owner_name, COUNT(*) AS cnt, COALESCE(SUM(paid_price), 0) AS total_paid
                    FROM land_claims
                    GROUP BY owner_uuid
                    """);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID ownerUuid = UUID.fromString(rs.getString("owner_uuid"));
                    String ownerName = rs.getString("owner_name");
                    int cnt = rs.getInt("cnt");
                    long paid = rs.getLong("total_paid");
                    totalChunks += cnt;
                    if (paid > 0L) {
                        economy.depositInTx(conn, ownerUuid, ownerName, paid, "LAND_CLAIM_REMOVAL_REFUND:" + cnt);
                        addNoticeInTx(conn, ownerUuid,
                                "영토 점령 시스템이 종료되어 보유 영토 " + cnt + "청크 구매 금액 "
                                        + config.formatMoney(paid) + "가 100% 전액 환급되었습니다!");
                        playersRefunded++;
                        totalGold += paid;
                    } else if (cnt > 0) {
                        addNoticeInTx(conn, ownerUuid,
                                "영토 점령 시스템이 종료되어 보유 영토 " + cnt + "청크가 해제되었습니다.");
                    }
                }
            }

            try (Statement st = conn.createStatement()) {
                st.execute("DROP TABLE IF EXISTS land_claims;");
                st.execute("DROP TABLE IF EXISTS land_claim_allowed;");
                st.execute("DROP TABLE IF EXISTS land_claim_settings;");
            }

            SmpCoreMod.LOGGER.info(
                    "Land Claim removal migration complete: refunded {} players across {} chunks (total {}). Dropped legacy claim tables.",
                    playersRefunded, totalChunks, config.formatMoney(totalGold));
            return null;
        });
    }
}
