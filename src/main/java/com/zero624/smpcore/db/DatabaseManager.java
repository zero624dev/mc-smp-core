package com.zero624.smpcore.db;

import com.zero624.smpcore.SmpCoreMod;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

public class DatabaseManager implements AutoCloseable {
    private final Path dbPath;
    private Connection connection;
    private final Object lock = new Object();

    public DatabaseManager(Path dataDir) {
        this.dbPath = dataDir.resolve("smpcore.db");
    }

    public void init() throws SQLException, IOException {
        Files.createDirectories(dbPath.getParent());
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver not found", e);
        }

        String url = "jdbc:sqlite:" + dbPath.toAbsolutePath();
        this.connection = DriverManager.getConnection(url);

        try (Statement stmt = connection.createStatement()) {
            stmt.execute("PRAGMA journal_mode = WAL;");
            stmt.execute("PRAGMA synchronous = NORMAL;");
            stmt.execute("PRAGMA foreign_keys = ON;");
            stmt.execute("PRAGMA busy_timeout = 5000;");
        }

        createSchema();
        SmpCoreMod.LOGGER.info("SQLite database initialized at {}", dbPath.toAbsolutePath());
    }

    private void createSchema() throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            // Player economy accounts
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS accounts (
                    uuid TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    balance INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL
                );
                """);

            // Economy audit ledger (Faucet / Flow / Sink tracking)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS economy_ledger (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    uuid TEXT NOT NULL,
                    delta INTEGER NOT NULL,
                    balance_after INTEGER NOT NULL,
                    reason TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                );
                """);

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_ledger_uuid_time
                ON economy_ledger (uuid, created_at DESC);
                """);

            // Dynamic shop current market state
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS shop_market_state (
                    item_id TEXT PRIMARY KEY,
                    current_price INTEGER NOT NULL,
                    previous_price INTEGER NOT NULL,
                    cycle_volume INTEGER NOT NULL DEFAULT 0,
                    is_specialty INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL
                );
                """);

            // Historical shop trade volume (feeds Phase 4 Stock System)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS shop_volume_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    item_id TEXT NOT NULL,
                    category TEXT NOT NULL,
                    volume INTEGER NOT NULL,
                    avg_price INTEGER NOT NULL,
                    cycle_timestamp INTEGER NOT NULL
                );
                """);

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_shop_volume_item_time
                ON shop_volume_history (item_id, cycle_timestamp DESC);
                """);

            // Phase 2: Gacha profiles & collection
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS gacha_profiles (
                    uuid TEXT PRIMARY KEY,
                    pity_count INTEGER NOT NULL DEFAULT 0,
                    gacha_points INTEGER NOT NULL DEFAULT 0,
                    total_pulls INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL
                );
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS gacha_collection (
                    uuid TEXT NOT NULL,
                    item_id TEXT NOT NULL,
                    count INTEGER NOT NULL DEFAULT 1,
                    first_obtained_at INTEGER NOT NULL,
                    PRIMARY KEY (uuid, item_id)
                );
                """);

            // Phase 3: Stunt Challenge points & mute preferences
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS challenge_points (
                    uuid TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    total_points INTEGER NOT NULL DEFAULT 0,
                    weekly_points INTEGER NOT NULL DEFAULT 0,
                    wins INTEGER NOT NULL DEFAULT 0,
                    muted INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL
                );
                """);

            // Phase 3: Codex collection & milestone rewards
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS codex_entries (
                    uuid TEXT NOT NULL,
                    entry_id TEXT NOT NULL,
                    category TEXT NOT NULL,
                    obtained_at INTEGER NOT NULL,
                    PRIMARY KEY (uuid, entry_id)
                );
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS codex_milestones (
                    uuid TEXT NOT NULL,
                    milestone_key TEXT NOT NULL,
                    claimed_at INTEGER NOT NULL,
                    PRIMARY KEY (uuid, milestone_key)
                );
                """);

            // Phase 4: Stock market
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS stocks (
                    symbol TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    category TEXT NOT NULL,
                    current_price INTEGER NOT NULL,
                    previous_price INTEGER NOT NULL,
                    last_news TEXT NOT NULL DEFAULT '',
                    updated_at INTEGER NOT NULL
                );
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS stock_holdings (
                    uuid TEXT NOT NULL,
                    symbol TEXT NOT NULL,
                    shares INTEGER NOT NULL DEFAULT 0,
                    avg_buy_price INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (uuid, symbol)
                );
                """);

            // Player-to-Player Auction House (/ah)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS auction_listings (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    seller_uuid TEXT NOT NULL,
                    seller_name TEXT NOT NULL,
                    price INTEGER NOT NULL,
                    item_nbt TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                );
                """);

            // Per-player custom enchant ON/OFF toggles
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS custom_enchant_toggles (
                    uuid TEXT NOT NULL,
                    enchant_key TEXT NOT NULL,
                    disabled INTEGER NOT NULL DEFAULT 1,
                    PRIMARY KEY (uuid, enchant_key)
                );
                """);
        }
    }

    public <T> T execute(SqlFunction<Connection, T> action) {
        synchronized (lock) {
            try {
                return action.apply(connection);
            } catch (SQLException e) {
                throw new RuntimeException("Database operation failed", e);
            }
        }
    }

    public <T> T executeInTransaction(SqlFunction<Connection, T> action) {
        synchronized (lock) {
            try {
                boolean prevAutoCommit = connection.getAutoCommit();
                connection.setAutoCommit(false);
                try {
                    T result = action.apply(connection);
                    connection.commit();
                    return result;
                } catch (Throwable t) {
                    try {
                        connection.rollback();
                    } catch (SQLException rollbackEx) {
                        t.addSuppressed(rollbackEx);
                    }
                    if (t instanceof RuntimeException re) {
                        throw re;
                    }
                    throw new RuntimeException("Database transaction failed", t);
                } finally {
                    connection.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new RuntimeException("Database transaction setup failed", e);
            }
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (connection != null) {
                try {
                    connection.close();
                    SmpCoreMod.LOGGER.info("SQLite database closed cleanly.");
                } catch (SQLException e) {
                    SmpCoreMod.LOGGER.error("Error closing SQLite database", e);
                }
                connection = null;
            }
        }
    }

    @FunctionalInterface
    public interface SqlFunction<I, O> {
        O apply(I input) throws SQLException;
    }
}
