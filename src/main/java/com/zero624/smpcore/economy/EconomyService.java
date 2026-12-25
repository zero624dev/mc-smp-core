package com.zero624.smpcore.economy;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class EconomyService {
    private final DatabaseManager db;
    private final SmpConfig config;
    private final Map<UUID, Long> balanceCache = new ConcurrentHashMap<>();

    public EconomyService(DatabaseManager db, SmpConfig config) {
        this.db = db;
        this.config = config;
    }

    public void evictCache(UUID uuid) {
        balanceCache.remove(uuid);
    }

    public record BalanceEntry(UUID uuid, String name, long balance) {}

    public boolean ensureAccount(UUID uuid, String name) {
        return db.executeInTransaction(conn -> {
            long now = Instant.now().getEpochSecond();
            boolean exists = accountExists(conn, uuid);
            if (!exists) {
                long starter = Math.max(0L, config.starterBalance);
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO accounts (uuid, name, balance, updated_at) VALUES (?, ?, ?, ?)")) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, name);
                    ps.setLong(3, starter);
                    ps.setLong(4, now);
                    ps.executeUpdate();
                }
                if (starter > 0) {
                    insertLedger(conn, uuid, starter, starter, "STARTER_GRANT", now);
                }
                db.runAfterCommit(() -> balanceCache.put(uuid, starter));
                return true;
            } else {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE accounts SET name = ?, updated_at = ? WHERE uuid = ?")) {
                    ps.setString(1, name);
                    ps.setLong(2, now);
                    ps.setString(3, uuid.toString());
                    ps.executeUpdate();
                }
                long current = queryBalance(conn, uuid);
                db.runAfterCommit(() -> balanceCache.put(uuid, current));
                return false;
            }
        });
    }

    public long getBalance(UUID uuid) {
        return balanceCache.computeIfAbsent(uuid, id -> db.execute(conn -> queryBalance(conn, id)));
    }

    public long deposit(UUID uuid, String name, long amount, String reason) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Deposit amount must be positive");
        }
        return db.executeInTransaction(conn -> depositInTx(conn, uuid, name, amount, reason));
    }

    public long depositInTx(Connection conn, UUID uuid, String name, long amount, String reason) throws SQLException {
        if (amount <= 0) {
            throw new IllegalArgumentException("Deposit amount must be positive");
        }
        long now = Instant.now().getEpochSecond();
        ensureAccountInTx(conn, uuid, name, now);
        long current = queryBalance(conn, uuid);
        long updated = Math.addExact(current, amount);
        updateBalance(conn, uuid, name, updated, now);
        insertLedger(conn, uuid, amount, updated, reason, now);
        return updated;
    }

    public boolean withdraw(UUID uuid, String name, long amount, String reason) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Withdraw amount must be positive");
        }
        return db.executeInTransaction(conn -> withdrawInTx(conn, uuid, name, amount, reason));
    }

    public boolean withdrawInTx(Connection conn, UUID uuid, String name, long amount, String reason) throws SQLException {
        if (amount <= 0) {
            throw new IllegalArgumentException("Withdraw amount must be positive");
        }
        long now = Instant.now().getEpochSecond();
        ensureAccountInTx(conn, uuid, name, now);
        long current = queryBalance(conn, uuid);
        if (current < amount) {
            return false;
        }
        long updated = current - amount;
        updateBalance(conn, uuid, name, updated, now);
        insertLedger(conn, uuid, -amount, updated, reason, now);
        return true;
    }

    public void setBalance(UUID uuid, String name, long newBalance, String reason) {
        if (newBalance < 0) {
            throw new IllegalArgumentException("Balance cannot be negative");
        }
        db.executeInTransaction(conn -> {
            long now = Instant.now().getEpochSecond();
            ensureAccountInTx(conn, uuid, name, now);
            long current = queryBalance(conn, uuid);
            long delta = newBalance - current;
            updateBalance(conn, uuid, name, newBalance, now);
            insertLedger(conn, uuid, delta, newBalance, reason, now);
            return null;
        });
    }

    public boolean transfer(UUID fromUuid, String fromName, UUID toUuid, String toName, long amount) {
        if (amount <= 0 || fromUuid.equals(toUuid)) {
            return false;
        }
        return db.executeInTransaction(conn -> transferInTx(conn, fromUuid, fromName, toUuid, toName, amount));
    }

    public boolean transferInTx(Connection conn, UUID fromUuid, String fromName, UUID toUuid, String toName, long amount) throws SQLException {
        return transferInTx(conn, fromUuid, fromName, toUuid, toName, amount, "PAY");
    }

    public boolean transferInTx(Connection conn, UUID fromUuid, String fromName, UUID toUuid, String toName, long amount, String reasonPrefix) throws SQLException {
        if (amount <= 0 || fromUuid.equals(toUuid)) {
            return false;
        }
        long now = Instant.now().getEpochSecond();
        ensureAccountInTx(conn, fromUuid, fromName, now);
        ensureAccountInTx(conn, toUuid, toName, now);

        long fromBalance = queryBalance(conn, fromUuid);
        if (fromBalance < amount) {
            return false;
        }
        long toBalance = queryBalance(conn, toUuid);
        long newFrom = fromBalance - amount;
        long newTo = Math.addExact(toBalance, amount);

        updateBalance(conn, fromUuid, fromName, newFrom, now);
        updateBalance(conn, toUuid, toName, newTo, now);

        insertLedger(conn, fromUuid, -amount, newFrom, reasonPrefix + "_TO:" + toName, now);
        insertLedger(conn, toUuid, amount, newTo, reasonPrefix + "_FROM:" + fromName, now);
        return true;
    }

    public List<BalanceEntry> getTopBalances(int limit) {
        return db.execute(conn -> {
            List<BalanceEntry> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT uuid, name, balance FROM accounts ORDER BY balance DESC LIMIT ?")) {
                ps.setInt(1, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new BalanceEntry(
                                UUID.fromString(rs.getString("uuid")),
                                rs.getString("name"),
                                rs.getLong("balance")
                        ));
                    }
                }
            }
            return list;
        });
    }

    public BalanceEntry findAccountByName(String name) {
        if (name == null || name.isBlank()) return null;
        return db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT uuid, name, balance FROM accounts WHERE LOWER(name) = LOWER(?) ORDER BY updated_at DESC LIMIT 1")) {
                ps.setString(1, name.trim());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return new BalanceEntry(
                                UUID.fromString(rs.getString("uuid")),
                                rs.getString("name"),
                                rs.getLong("balance")
                        );
                    }
                }
            }
            return null;
        });
    }

    private boolean accountExists(Connection conn, UUID uuid) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM accounts WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private void ensureAccountInTx(Connection conn, UUID uuid, String name, long now) throws SQLException {
        if (!accountExists(conn, uuid)) {
            long starter = Math.max(0L, config.starterBalance);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO accounts (uuid, name, balance, updated_at) VALUES (?, ?, ?, ?)")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, (name != null && !name.isEmpty()) ? name : "Player");
                ps.setLong(3, starter);
                ps.setLong(4, now);
                ps.executeUpdate();
            }
            if (starter > 0) {
                insertLedger(conn, uuid, starter, starter, "STARTER_GRANT", now);
            }
            db.runAfterCommit(() -> balanceCache.put(uuid, starter));
        }
    }

    private long queryBalance(Connection conn, UUID uuid) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT balance FROM accounts WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong("balance") : 0L;
            }
        }
    }

    private void updateBalance(Connection conn, UUID uuid, String name, long balance, long now) throws SQLException {
        if (name == null || name.isEmpty()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE accounts SET balance = ?, updated_at = ? WHERE uuid = ?")) {
                ps.setLong(1, balance);
                ps.setLong(2, now);
                ps.setString(3, uuid.toString());
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> balanceCache.put(uuid, balance));
            return;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE accounts SET name = ?, balance = ?, updated_at = ? WHERE uuid = ?")) {
            ps.setString(1, name);
            ps.setLong(2, balance);
            ps.setLong(3, now);
            ps.setString(4, uuid.toString());
            ps.executeUpdate();
        }
        db.runAfterCommit(() -> balanceCache.put(uuid, balance));
    }

    private void insertLedger(Connection conn, UUID uuid, long delta, long balanceAfter, String reason, long now) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO economy_ledger (uuid, delta, balance_after, reason, created_at) VALUES (?, ?, ?, ?, ?)")) {
            ps.setString(1, uuid.toString());
            ps.setLong(2, delta);
            ps.setLong(3, balanceAfter);
            ps.setString(4, reason);
            ps.setLong(5, now);
            ps.executeUpdate();
        }
    }
}
