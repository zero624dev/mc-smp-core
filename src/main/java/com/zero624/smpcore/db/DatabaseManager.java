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

            // Per-player /sellall hotbar protection preference (absent or 0 = protected, 1 = include hotbar/offhand)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS shop_sellall_prefs (
                    uuid TEXT PRIMARY KEY,
                    include_hotbar INTEGER NOT NULL DEFAULT 0
                );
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

            // One-time offline system notices (e.g. land claim removal 100% refunds)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS system_notices (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    uuid TEXT NOT NULL,
                    message TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                );
                """);

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_system_notices_uuid
                ON system_notices (uuid, created_at ASC);
                """);

            // Cosmetics: purchased items & equipped loadout
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS player_cosmetics (
                    uuid TEXT NOT NULL,
                    cosmetic_id TEXT NOT NULL,
                    purchased_at INTEGER NOT NULL,
                    PRIMARY KEY (uuid, cosmetic_id)
                );
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS player_cosmetic_equipped (
                    uuid TEXT PRIMARY KEY,
                    title_id TEXT,
                    name_color_id TEXT,
                    trail_id TEXT,
                    trail_enabled INTEGER NOT NULL DEFAULT 1,
                    updated_at INTEGER NOT NULL
                );
                """);

            // Server-Wide Goals
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS server_goal_state (
                    id INTEGER PRIMARY KEY CHECK (id = 1),
                    goal_seq INTEGER NOT NULL DEFAULT 1,
                    goal_id TEXT NOT NULL,
                    target_amount INTEGER NOT NULL,
                    current_amount INTEGER NOT NULL DEFAULT 0,
                    phase TEXT NOT NULL DEFAULT 'ACTIVE',
                    next_change_at INTEGER NOT NULL DEFAULT 0,
                    active_buff_type TEXT,
                    buff_expires_at INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL
                );
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS server_goal_contributions (
                    goal_seq INTEGER NOT NULL,
                    uuid TEXT NOT NULL,
                    name TEXT NOT NULL,
                    amount INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY (goal_seq, uuid)
                );
                """);

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_server_goal_contrib_seq
                ON server_goal_contributions (goal_seq, amount DESC);
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS server_goal_muted (
                    uuid TEXT PRIMARY KEY
                );
                """);

            // Personal Rotating Quests (3 short-cycle + 3 daily per player)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS player_quests (
                    uuid TEXT NOT NULL,
                    slot_type TEXT NOT NULL,
                    slot_index INTEGER NOT NULL,
                    quest_id TEXT NOT NULL,
                    progress INTEGER NOT NULL DEFAULT 0,
                    target INTEGER NOT NULL,
                    reward_gold INTEGER NOT NULL,
                    reward_xp INTEGER NOT NULL,
                    claimed INTEGER NOT NULL DEFAULT 0,
                    expires_at INTEGER NOT NULL,
                    rerolled INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (uuid, slot_type, slot_index)
                );
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS player_quest_daily_bonus (
                    uuid TEXT PRIMARY KEY,
                    day_key TEXT NOT NULL,
                    claimed_at INTEGER NOT NULL
                );
                """);

            // Guilds: metadata, levels/upgrades/buffs, members, join requests, bank logs, shared vault, daily missions
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS guilds (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL UNIQUE,
                    tag TEXT NOT NULL UNIQUE,
                    tag_color TEXT NOT NULL DEFAULT 'DARK_AQUA',
                    leader_uuid TEXT NOT NULL,
                    leader_name TEXT NOT NULL,
                    bank_balance INTEGER NOT NULL DEFAULT 0,
                    public_join INTEGER NOT NULL DEFAULT 0,
                    member_withdraw INTEGER NOT NULL DEFAULT 1,
                    created_at INTEGER NOT NULL,
                    level INTEGER NOT NULL DEFAULT 1,
                    xp INTEGER NOT NULL DEFAULT 0,
                    member_cap_tier INTEGER NOT NULL DEFAULT 0,
                    vault_tier INTEGER NOT NULL DEFAULT 0,
                    perk_enhance INTEGER NOT NULL DEFAULT 0,
                    perk_shop INTEGER NOT NULL DEFAULT 0,
                    perk_xp INTEGER NOT NULL DEFAULT 0,
                    active_buff TEXT,
                    buff_expires_at INTEGER NOT NULL DEFAULT 0,
                    buff_cooldown_until INTEGER NOT NULL DEFAULT 0,
                    shop_xp_remainder INTEGER NOT NULL DEFAULT 0
                );
                """);

            // Safe forward migrations for existing live guilds tables
            java.util.Set<String> guildCols = new java.util.HashSet<>();
            try (var rs = stmt.executeQuery("PRAGMA table_info(guilds);")) {
                while (rs.next()) {
                    guildCols.add(rs.getString("name").toLowerCase());
                }
            }
            if (!guildCols.contains("tag_color")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN tag_color TEXT NOT NULL DEFAULT 'DARK_AQUA';");
            }
            if (!guildCols.contains("level")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN level INTEGER NOT NULL DEFAULT 1;");
            }
            if (!guildCols.contains("xp")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN xp INTEGER NOT NULL DEFAULT 0;");
            }
            if (!guildCols.contains("member_cap_tier")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN member_cap_tier INTEGER NOT NULL DEFAULT 0;");
            }
            if (!guildCols.contains("vault_tier")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN vault_tier INTEGER NOT NULL DEFAULT 0;");
            }
            if (!guildCols.contains("perk_enhance")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN perk_enhance INTEGER NOT NULL DEFAULT 0;");
            }
            if (!guildCols.contains("perk_shop")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN perk_shop INTEGER NOT NULL DEFAULT 0;");
            }
            if (!guildCols.contains("perk_xp")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN perk_xp INTEGER NOT NULL DEFAULT 0;");
            }
            if (!guildCols.contains("active_buff")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN active_buff TEXT;");
            }
            if (!guildCols.contains("buff_expires_at")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN buff_expires_at INTEGER NOT NULL DEFAULT 0;");
            }
            if (!guildCols.contains("buff_cooldown_until")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN buff_cooldown_until INTEGER NOT NULL DEFAULT 0;");
            }
            if (!guildCols.contains("shop_xp_remainder")) {
                stmt.execute("ALTER TABLE guilds ADD COLUMN shop_xp_remainder INTEGER NOT NULL DEFAULT 0;");
            }

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS guild_members (
                    uuid TEXT PRIMARY KEY,
                    guild_id INTEGER NOT NULL,
                    name TEXT NOT NULL,
                    role TEXT NOT NULL DEFAULT 'MEMBER',
                    joined_at INTEGER NOT NULL,
                    contributed_xp INTEGER NOT NULL DEFAULT 0,
                    contributed_gold INTEGER NOT NULL DEFAULT 0
                );
                """);

            java.util.Set<String> guildMemberCols = new java.util.HashSet<>();
            try (var rs = stmt.executeQuery("PRAGMA table_info(guild_members);")) {
                while (rs.next()) {
                    guildMemberCols.add(rs.getString("name").toLowerCase());
                }
            }
            if (!guildMemberCols.contains("contributed_xp")) {
                stmt.execute("ALTER TABLE guild_members ADD COLUMN contributed_xp INTEGER NOT NULL DEFAULT 0;");
            }
            if (!guildMemberCols.contains("contributed_gold")) {
                stmt.execute("ALTER TABLE guild_members ADD COLUMN contributed_gold INTEGER NOT NULL DEFAULT 0;");
            }

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS guild_daily_missions (
                    guild_id INTEGER NOT NULL,
                    day_key TEXT NOT NULL,
                    slot_index INTEGER NOT NULL,
                    mission_id TEXT NOT NULL,
                    progress INTEGER NOT NULL DEFAULT 0,
                    target INTEGER NOT NULL,
                    completed INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (guild_id, day_key, slot_index)
                );
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS guild_daily_mission_bonus (
                    guild_id INTEGER PRIMARY KEY,
                    day_key TEXT NOT NULL,
                    awarded_at INTEGER NOT NULL
                );
                """);

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_guild_members_guild
                ON guild_members (guild_id);
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS guild_join_requests (
                    guild_id INTEGER NOT NULL,
                    player_uuid TEXT NOT NULL,
                    player_name TEXT NOT NULL,
                    requested_at INTEGER NOT NULL,
                    PRIMARY KEY (guild_id, player_uuid)
                );
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS guild_bank_logs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    guild_id INTEGER NOT NULL,
                    actor_uuid TEXT NOT NULL,
                    actor_name TEXT NOT NULL,
                    delta INTEGER NOT NULL,
                    balance_after INTEGER NOT NULL,
                    created_at INTEGER NOT NULL
                );
                """);

            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_guild_bank_logs_guild
                ON guild_bank_logs (guild_id, created_at DESC, id DESC);
                """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS guild_chests (
                    guild_id INTEGER NOT NULL,
                    slot INTEGER NOT NULL,
                    item_nbt TEXT NOT NULL,
                    PRIMARY KEY (guild_id, slot)
                );
                """);

            // Aggregated offline guild activity bonus notifications (delivered cleanly on join)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS guild_offline_bonuses (
                    uuid TEXT NOT NULL,
                    source TEXT NOT NULL,
                    total_gold INTEGER NOT NULL DEFAULT 0,
                    bonus_count INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY (uuid, source)
                );
                """);

            // Gathering challenge return points (crash/disconnect safe restoration)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS challenge_return_points (
                    player_uuid TEXT PRIMARY KEY,
                    session_id TEXT NOT NULL,
                    world_id TEXT NOT NULL,
                    x REAL NOT NULL,
                    y REAL NOT NULL,
                    z REAL NOT NULL,
                    yaw REAL NOT NULL,
                    pitch REAL NOT NULL,
                    joined_at INTEGER NOT NULL
                );
                """);

            // Per-player notification mute toggles (/notify)
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS player_notification_mutes (
                    uuid TEXT NOT NULL,
                    notif_key TEXT NOT NULL,
                    muted INTEGER NOT NULL DEFAULT 1,
                    PRIMARY KEY (uuid, notif_key)
                );
                """);

            // Buy Orders (/order) — escrow-backed item requests with partial fills & offline claim box
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS buy_orders (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    buyer_uuid TEXT NOT NULL,
                    buyer_name TEXT NOT NULL,
                    item_key TEXT NOT NULL,
                    display_name TEXT NOT NULL,
                    total_qty INTEGER NOT NULL,
                    filled_qty INTEGER NOT NULL DEFAULT 0,
                    unit_price INTEGER NOT NULL,
                    escrow_remaining INTEGER NOT NULL,
                    created_at INTEGER NOT NULL
                );
                """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_buy_orders_buyer ON buy_orders(buyer_uuid);");

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS buy_order_claims (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    owner_uuid TEXT NOT NULL,
                    item_key TEXT NOT NULL,
                    display_name TEXT NOT NULL,
                    quantity INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    UNIQUE(owner_uuid, item_key)
                );
                """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_buy_order_claims_owner ON buy_order_claims(owner_uuid);");

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS buy_order_notifications (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    buyer_uuid TEXT NOT NULL,
                    seller_name TEXT NOT NULL,
                    display_name TEXT NOT NULL,
                    quantity INTEGER NOT NULL,
                    total_paid INTEGER NOT NULL,
                    created_at INTEGER NOT NULL
                );
                """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_buy_order_notifs_buyer ON buy_order_notifications(buyer_uuid);");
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
