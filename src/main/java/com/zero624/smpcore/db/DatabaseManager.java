package com.zero624.smpcore.db;

import com.zero624.smpcore.SmpCoreMod;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class DatabaseManager implements AutoCloseable {
    private final Path dbPath;
    private Connection connection;
    private final Object lock = new Object();
    private int txDepth = 0;
    private final List<Runnable> postCommitActions = new ArrayList<>();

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
            stmt.execute("PRAGMA temp_store = MEMORY;");
            stmt.execute("PRAGMA cache_size = -8000;");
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

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_shop_volume_time
                ON shop_volume_history (cycle_timestamp DESC);
                """);

            // Persisted Keep-Inventory Ticket death snapshots (survives restarts/disconnects)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS pending_keep_inv (
                    uuid TEXT PRIMARY KEY,
                    items_nbt TEXT NOT NULL,
                    total_xp INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL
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

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_stock_holdings_symbol
                ON stock_holdings (symbol);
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

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_auction_seller
                ON auction_listings (seller_uuid, created_at DESC, id DESC);
                """);

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_auction_created
                ON auction_listings (created_at DESC, id DESC);
                """);

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_auction_price
                ON auction_listings (price, id DESC);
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

            // Offline Auction House sale notifications (delivered on next join)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS auction_notifications (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    seller_uuid TEXT NOT NULL,
                    buyer_name TEXT NOT NULL,
                    item_name TEXT NOT NULL,
                    net_amount INTEGER NOT NULL,
                    fee INTEGER NOT NULL,
                    sold_at INTEGER NOT NULL
                );
                """);

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_auction_notif_seller
                ON auction_notifications (seller_uuid, sold_at ASC);
                """);

            // Per-player Stock News broadcast mute preferences
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS stock_muted (
                    uuid TEXT PRIMARY KEY
                );
                """);

            // Chunk-based Land Claims (all dimensions)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS land_claims (
                    dimension TEXT NOT NULL,
                    chunk_x INTEGER NOT NULL,
                    chunk_z INTEGER NOT NULL,
                    owner_uuid TEXT NOT NULL,
                    owner_name TEXT NOT NULL,
                    paid_price INTEGER NOT NULL DEFAULT 0,
                    claimed_at INTEGER NOT NULL,
                    PRIMARY KEY (dimension, chunk_x, chunk_z)
                );
                """);

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_land_claims_owner
                ON land_claims (owner_uuid);
                """);

            // Global per-owner allowed player list for Land Claims (level: 2 = Guest, 3 = Member)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS land_claim_allowed (
                    owner_uuid TEXT NOT NULL,
                    allowed_uuid TEXT NOT NULL,
                    allowed_name TEXT NOT NULL,
                    level INTEGER NOT NULL DEFAULT 3,
                    added_at INTEGER NOT NULL,
                    PRIMARY KEY (owner_uuid, allowed_uuid)
                );
                """);

            // Safe migration if land_claim_allowed was created before the Guest tier (level column)
            boolean hasLevelCol = false;
            try (var rs = stmt.executeQuery("PRAGMA table_info(land_claim_allowed);")) {
                while (rs.next()) {
                    if ("level".equalsIgnoreCase(rs.getString("name"))) {
                        hasLevelCol = true;
                        break;
                    }
                }
            }
            if (!hasLevelCol) {
                stmt.execute("ALTER TABLE land_claim_allowed ADD COLUMN level INTEGER NOT NULL DEFAULT 3;");
            }

            // Per-owner Land Claim settings (e.g., public access toggle)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS land_claim_settings (
                    owner_uuid TEXT PRIMARY KEY,
                    public_access INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL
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

    /**
     * Registers a cache-update callback to run strictly AFTER the current transaction commits.
     * If rolled back, the callback is discarded. If not inside a transaction, runs immediately.
     */
    public void runAfterCommit(Runnable action) {
        synchronized (lock) {
            if (txDepth > 0) {
                postCommitActions.add(action);
                return;
            }
        }
        action.run();
    }

    public <T> T executeInTransaction(SqlFunction<Connection, T> action) {
        List<Runnable> committedCallbacks = null;
        T result;
        synchronized (lock) {
            // Re-entrant nested call participates in the active outer transaction without premature commit
            if (txDepth > 0) {
                txDepth++;
                try {
                    return action.apply(connection);
                } catch (SQLException e) {
                    throw new RuntimeException("Nested database transaction failed", e);
                } finally {
                    txDepth--;
                }
            }
            try {
                boolean prevAutoCommit = connection.getAutoCommit();
                connection.setAutoCommit(false);
                txDepth = 1;
                postCommitActions.clear();
                try {
                    result = action.apply(connection);
                    connection.commit();
                    if (!postCommitActions.isEmpty()) {
                        committedCallbacks = new ArrayList<>(postCommitActions);
                    }
                } catch (Throwable t) {
                    postCommitActions.clear();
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
                    postCommitActions.clear();
                    txDepth = 0;
                    connection.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new RuntimeException("Database transaction setup failed", e);
            }
        }
        if (committedCallbacks != null) {
            for (Runnable cb : committedCallbacks) {
                cb.run();
            }
        }
        return result;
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
