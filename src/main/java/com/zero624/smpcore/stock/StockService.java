package com.zero624.smpcore.stock;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class StockService {
    public record StockState(long currentPrice, long previousPrice, String lastNews) {
        public double changePercent() {
            if (previousPrice <= 0) return 0.0;
            return ((double) (currentPrice - previousPrice) / previousPrice) * 100.0;
        }
    }

    public record Holding(int shares, long avgBuyPrice) {}
    public record SellStockResult(int sharesSold, long grossAmount, long feeBurned, long netAmount) {}

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;
    private final Random random = new Random();

    private final List<StockDef> catalog = new ArrayList<>();
    private final Map<String, StockDef> bySymbol = new LinkedHashMap<>();
    private final Map<String, StockState> states = new ConcurrentHashMap<>();

    private long ticksUntilNextCycle;

    public StockService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
        this.ticksUntilNextCycle = cycleTicks();
        registerDefaultStocks();
    }

    private long cycleTicks() {
        return Math.max(1, config.stockCycleMinutes) * 60L * 20L;
    }

    private void registerDefaultStocks() {
        add("FARM", "대농장 협회", "FARMING", Items.HAY_BLOCK, 200L, 0.14);
        add("FISH", "대양 수산 조합", "FISHING", Items.SALMON, 250L, 0.16);
        add("MINE", "깊은암석 광산 길드", "MINING", Items.DIAMOND_PICKAXE, 350L, 0.15);
        add("HUNT", "모험가 헌터 조합", "MOB_DROPS", Items.IRON_SWORD, 300L, 0.17);
        add("NETHER", "네더 에너지 공사", "THEME", Items.BLAZE_ROD, 500L, 0.24);
        add("BANK", "주민 중앙 은행", "THEME", Items.EMERALD, 400L, 0.10);
    }

    private void add(String symbol, String name, String cat, net.minecraft.world.item.Item icon, long base, double vol) {
        StockDef def = StockDef.of(symbol, name, cat, icon, base, vol);
        catalog.add(def);
        bySymbol.put(symbol, def);
    }

    public void loadOrInitStocks() {
        db.executeInTransaction(conn -> {
            Map<String, StockState> loaded = new HashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT symbol, current_price, previous_price, last_news FROM stocks");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    loaded.put(rs.getString("symbol"), new StockState(
                            rs.getLong("current_price"),
                            rs.getLong("previous_price"),
                            rs.getString("last_news")
                    ));
                }
            }

            long now = Instant.now().getEpochSecond();
            for (StockDef def : catalog) {
                for (StockProductMode mode : StockProductMode.values()) {
                    String sym = mode.symbolFor(def.symbol());
                    StockState st = loaded.get(sym);
                    if (st == null) {
                        st = new StockState(def.basePrice(), def.basePrice(), "시장 개장 — 안정세 유지 중");
                        try (PreparedStatement ins = conn.prepareStatement("""
                                INSERT INTO stocks (symbol, name, category, current_price, previous_price, last_news, updated_at)
                                VALUES (?, ?, ?, ?, ?, ?, ?)
                                """)) {
                            ins.setString(1, sym);
                            ins.setString(2, def.name() + (mode == StockProductMode.NORMAL ? "" : " " + mode.label()));
                            ins.setString(3, def.linkedCategory());
                            ins.setLong(4, st.currentPrice());
                            ins.setLong(5, st.previousPrice());
                            ins.setString(6, st.lastNews());
                            ins.setLong(7, now);
                            ins.executeUpdate();
                        }
                    }
                    states.put(sym, st);
                }
            }
            return null;
        });
        SmpCoreMod.LOGGER.info("Stock market initialized with {} base stocks ({} total products with inverse/leverage).",
                catalog.size(), catalog.size() * StockProductMode.values().length);
    }

    public void tick(MinecraftServer server) {
        ticksUntilNextCycle--;
        if (ticksUntilNextCycle <= 0) {
            ticksUntilNextCycle = cycleTicks();
            refreshMarket(server);
        }
    }

    public void refreshMarket(MinecraftServer server) {
        // Pick 1 featured news stock (bullish or bearish)
        StockDef newsTarget = catalog.get(random.nextInt(catalog.size()));
        boolean bullishNews = random.nextBoolean();
        String headline = buildNewsHeadline(newsTarget, bullishNews);

        db.executeInTransaction(conn -> {
            long now = Instant.now().getEpochSecond();
            long oneHourAgo = now - Math.max(60L, config.stockCycleMinutes * 60L);

            // Aggregate recent shop volume by category
            Map<String, Long> volumeByCat = new HashMap<>();
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT category, SUM(volume) AS total_vol
                    FROM shop_volume_history
                    WHERE cycle_timestamp >= ?
                    GROUP BY category
                    """)) {
                ps.setLong(1, oneHourAgo);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        volumeByCat.put(rs.getString("category"), rs.getLong("total_vol"));
                    }
                }
            }

            for (StockDef def : catalog) {
                StockState old = states.getOrDefault(def.symbol(), new StockState(def.basePrice(), def.basePrice(), ""));
                double reverted = old.currentPrice() * 0.85 + def.basePrice() * 0.15;

                // Shop volume influence (+0% to +8% boost when sector is actively traded)
                long sectorVol = volumeByCat.getOrDefault(def.linkedCategory(), 0L);
                double volumeBoost = Math.min(0.08, sectorVol * 0.00015);

                // Random market swing
                double swing = ((random.nextDouble() * 2.0) - 1.0) * def.volatility();

                // News catalyst
                String news = old.lastNews();
                if (def.symbol().equals(newsTarget.symbol())) {
                    swing += bullishNews ? 0.12 : -0.11;
                    news = headline;
                } else if (sectorVol > 200) {
                    news = "상점 거래량 급증(" + sectorVol + "건)으로 거래 활발";
                } else {
                    news = "보합권 등락 지속";
                }

                // No hard upper/lower cap — extreme prices trigger stock split / reverse split
                long nextPrice = Math.max(1L, Math.round(reverted * (1.0 + swing + volumeBoost)));

                double baseMoveRatio = old.currentPrice() > 0
                        ? (double) (nextPrice - old.currentPrice()) / old.currentPrice()
                        : 0.0;

                // Check 2:1 Stock Split or 1:2 Reverse Split for base stock
                long finalBasePrice = applySplitOrMerge(conn, server, def.symbol(), def.name(), def.basePrice(), nextPrice, now);
                StockState next = new StockState(finalBasePrice, old.currentPrice(), news);
                states.put(def.symbol(), next);

                try (PreparedStatement upd = conn.prepareStatement("""
                        UPDATE stocks
                        SET current_price = ?, previous_price = ?, last_news = ?, updated_at = ?
                        WHERE symbol = ?
                        """)) {
                    upd.setLong(1, next.currentPrice());
                    upd.setLong(2, next.previousPrice());
                    upd.setString(3, next.lastNews());
                    upd.setLong(4, now);
                    upd.setString(5, def.symbol());
                    upd.executeUpdate();
                }

                // Update Inverse (-1x), Leverage (2x), and Inverse Leverage (-2x) products based on base % move
                for (StockProductMode mode : StockProductMode.values()) {
                    if (mode == StockProductMode.NORMAL) continue;
                    String derivSym = mode.symbolFor(def.symbol());
                    String derivName = def.name() + " " + mode.label();
                    StockState oldDeriv = states.getOrDefault(derivSym, new StockState(def.basePrice(), def.basePrice(), ""));
                    double derivMove = Math.max(-0.85, baseMoveRatio * mode.multiplier());
                    long rawDerivPrice = Math.max(1L, Math.round(oldDeriv.currentPrice() * (1.0 + derivMove)));
                    long nextDerivPrice = applySplitOrMerge(conn, server, derivSym, derivName, def.basePrice(), rawDerivPrice, now);
                    String derivNews = String.format("기초종목 %+.1f%% → %+.1f%% 반영", baseMoveRatio * 100.0, derivMove * 100.0);

                    StockState nextDeriv = new StockState(nextDerivPrice, oldDeriv.currentPrice(), derivNews);
                    states.put(derivSym, nextDeriv);

                    try (PreparedStatement updD = conn.prepareStatement("""
                            UPDATE stocks
                            SET current_price = ?, previous_price = ?, last_news = ?, updated_at = ?
                            WHERE symbol = ?
                            """)) {
                        updD.setLong(1, nextDeriv.currentPrice());
                        updD.setLong(2, nextDeriv.previousPrice());
                        updD.setString(3, nextDeriv.lastNews());
                        updD.setLong(4, now);
                        updD.setString(5, derivSym);
                        updD.executeUpdate();
                    }
                }
            }
            return null;
        });

        ticksUntilNextCycle = cycleTicks();

        if (server != null) {
            StockState ns = getState(newsTarget);
            Component msg = Component.literal("[증시 속보] ")
                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                    .append(Component.literal(headline + " ").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(String.format("(%s: %s, %+.1f%%)",
                            newsTarget.name(), config.formatMoney(ns.currentPrice()), ns.changePercent()))
                            .withStyle(ns.changePercent() >= 0 ? ChatFormatting.GREEN : ChatFormatting.RED));
            server.getPlayerList().broadcastSystemMessage(msg, false);
        }
    }

    public boolean buyShares(ServerPlayer player, StockDef def, StockProductMode mode, int quantity) {
        if (quantity <= 0) return false;
        String sym = mode.symbolFor(def.symbol());
        long price = getState(def, mode).currentPrice();
        long totalCost = price * quantity;

        boolean paid = economy.withdraw(player.getUUID(), player.getName().getString(), totalCost,
                "STOCK_BUY:" + sym + "x" + quantity);
        if (!paid) return false;

        db.executeInTransaction(conn -> {
            int oldShares = 0;
            long oldAvg = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT shares, avg_buy_price FROM stock_holdings WHERE uuid = ? AND symbol = ?")) {
                ps.setString(1, player.getUUID().toString());
                ps.setString(2, sym);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        oldShares = rs.getInt("shares");
                        oldAvg = rs.getLong("avg_buy_price");
                    }
                }
            }
            int newShares = oldShares + quantity;
            long newAvg = Math.round(((double) oldShares * oldAvg + (double) quantity * price) / newShares);

            try (PreparedStatement up = conn.prepareStatement("""
                    INSERT INTO stock_holdings (uuid, symbol, shares, avg_buy_price)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT(uuid, symbol) DO UPDATE SET
                        shares = excluded.shares,
                        avg_buy_price = excluded.avg_buy_price
                    """)) {
                up.setString(1, player.getUUID().toString());
                up.setString(2, sym);
                up.setInt(3, newShares);
                up.setLong(4, newAvg);
                up.executeUpdate();
            }
            return null;
        });
        return true;
    }

    public SellStockResult sellShares(ServerPlayer player, StockDef def, StockProductMode mode, int requestedQty) {
        if (requestedQty <= 0) return new SellStockResult(0, 0, 0, 0);
        String sym = mode.symbolFor(def.symbol());

        int sold = db.executeInTransaction(conn -> {
            int owned = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT shares FROM stock_holdings WHERE uuid = ? AND symbol = ?")) {
                ps.setString(1, player.getUUID().toString());
                ps.setString(2, sym);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) owned = rs.getInt("shares");
                }
            }
            int toSell = Math.min(owned, requestedQty);
            if (toSell <= 0) return 0;

            int remaining = owned - toSell;
            if (remaining <= 0) {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM stock_holdings WHERE uuid = ? AND symbol = ?")) {
                    del.setString(1, player.getUUID().toString());
                    del.setString(2, sym);
                    del.executeUpdate();
                }
            } else {
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE stock_holdings SET shares = ? WHERE uuid = ? AND symbol = ?")) {
                    upd.setInt(1, remaining);
                    upd.setString(2, player.getUUID().toString());
                    upd.setString(3, sym);
                    upd.executeUpdate();
                }
            }
            return toSell;
        });

        if (sold <= 0) {
            return new SellStockResult(0, 0, 0, 0);
        }

        long gross = getState(def, mode).currentPrice() * sold;
        long fee = Math.max(1L, Math.round(gross * config.stockSellFeeRate));
        long net = Math.max(0L, gross - fee);

        if (net > 0) {
            economy.deposit(player.getUUID(), player.getName().getString(), net,
                    "STOCK_SELL:" + sym + "x" + sold + ":fee=" + fee);
        }
        return new SellStockResult(sold, gross, fee, net);
    }

    public Map<String, Holding> getHoldings(UUID uuid) {
        return db.execute(conn -> {
            Map<String, Holding> map = new HashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT symbol, shares, avg_buy_price FROM stock_holdings WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        map.put(rs.getString("symbol"), new Holding(rs.getInt("shares"), rs.getLong("avg_buy_price")));
                    }
                }
            }
            return map;
        });
    }

    public Map<UUID, Long> getAllPortfolioValues() {
        return db.execute(conn -> {
            Map<UUID, Long> values = new HashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT uuid, symbol, shares FROM stock_holdings WHERE shares > 0");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID uid = UUID.fromString(rs.getString("uuid"));
                    String sym = rs.getString("symbol");
                    int shares = rs.getInt("shares");
                    StockState st = states.get(sym);
                    if (st != null && shares > 0) {
                        values.merge(uid, st.currentPrice() * shares, Long::sum);
                    }
                }
            }
            return values;
        });
    }

    private String buildNewsHeadline(StockDef def, boolean bullish) {
        return switch (def.symbol()) {
            case "FARM" -> bullish ? "풍년 소식! 대농장 협회 곡물 수출 급증" : "이상 기후 우려로 농산물 수확량 감소 전망";
            case "FISH" -> bullish ? "희귀 어군 대거 출현, 수산 조합 실적 호조" : "폭풍우 예보로 조업 일시 중단 소식";
            case "MINE" -> bullish ? "심층암 대규모 광맥 발견! 광산 길드 급등" : "광산 장비 유지비 상승으로 수익성 둔화";
            case "HUNT" -> bullish ? "야간 몬스터 토벌 의뢰 폭증, 헌터 조합 호황" : "평화로운 밤 지속으로 전리품 수요 감소";
            case "NETHER" -> bullish ? "신규 네더 발전소 가동 승인! 에너지 주가 강세" : "용암 파이프라인 점검으로 공급 일시 차질";
            default -> bullish ? "주민 중앙 은행 금리 안정화 발표, 투자 심리 개선" : "주민 거래세 개편 논의로 은행주 관망세";
        };
    }

    public List<StockDef> getCatalog() { return catalog; }

    private long applySplitOrMerge(
            java.sql.Connection conn,
            MinecraftServer server,
            String symbol,
            String displayName,
            long basePrice,
            long candidatePrice,
            long now
    ) throws java.sql.SQLException {
        long splitThreshold = basePrice * 5L;
        long mergeThreshold = Math.max(20L, Math.round(basePrice * 0.2));

        // 2:1 Stock Split when price >= 5x base price
        if (candidatePrice >= splitThreshold) {
            long newPrice = Math.max(1L, Math.round(candidatePrice / 2.0));
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE stock_holdings SET shares = shares * 2, avg_buy_price = MAX(1, avg_buy_price / 2) WHERE symbol = ?")) {
                ps.setString(1, symbol);
                ps.executeUpdate();
            }
            return newPrice;
        }

        // 1:2 Reverse Split (Merge) when price <= 0.2x base price (or <= 20G)
        if (candidatePrice <= mergeThreshold) {
            long newPrice = candidatePrice * 2L;
            List<String[]> refunds = new ArrayList<>();
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT uuid, shares, avg_buy_price FROM stock_holdings WHERE symbol = ?")) {
                sel.setString(1, symbol);
                try (ResultSet rs = sel.executeQuery()) {
                    while (rs.next()) {
                        String uid = rs.getString("uuid");
                        int shares = rs.getInt("shares");
                        long avg = rs.getLong("avg_buy_price");
                        int newShares = shares / 2;
                        int remainder = shares % 2;
                        if (newShares <= 0) {
                            try (PreparedStatement del = conn.prepareStatement(
                                    "DELETE FROM stock_holdings WHERE uuid = ? AND symbol = ?")) {
                                del.setString(1, uid);
                                del.setString(2, symbol);
                                del.executeUpdate();
                            }
                        } else {
                            try (PreparedStatement upd = conn.prepareStatement(
                                    "UPDATE stock_holdings SET shares = ?, avg_buy_price = ? WHERE uuid = ? AND symbol = ?")) {
                                upd.setInt(1, newShares);
                                upd.setLong(2, avg * 2L);
                                upd.setString(3, uid);
                                upd.setString(4, symbol);
                                upd.executeUpdate();
                            }
                        }
                        if (remainder > 0) {
                            refunds.add(new String[]{uid, String.valueOf(candidatePrice * remainder)});
                        }
                    }
                }
            }
            for (String[] r : refunds) {
                long refundAmt = Long.parseLong(r[1]);
                try (PreparedStatement balUpd = conn.prepareStatement(
                        "UPDATE accounts SET balance = balance + ?, updated_at = ? WHERE uuid = ?")) {
                    balUpd.setLong(1, refundAmt);
                    balUpd.setLong(2, now);
                    balUpd.setString(3, r[0]);
                    balUpd.executeUpdate();
                }
                try (PreparedStatement led = conn.prepareStatement(
                        "INSERT INTO economy_ledger (uuid, delta, balance_after, reason, created_at) " +
                                "VALUES (?, ?, (SELECT balance FROM accounts WHERE uuid = ?), ?, ?)")) {
                    led.setString(1, r[0]);
                    led.setLong(2, refundAmt);
                    led.setString(3, r[0]);
                    led.setString(4, "STOCK_MERGE_ODD_REFUND:" + symbol);
                    led.setLong(5, now);
                    led.executeUpdate();
                }
            }
            return newPrice;
        }

        return candidatePrice;
    }
    public StockState getState(StockDef def) {
        return getState(def, StockProductMode.NORMAL);
    }
    public StockState getState(StockDef def, StockProductMode mode) {
        return states.getOrDefault(mode.symbolFor(def.symbol()), new StockState(def.basePrice(), def.basePrice(), ""));
    }
    public long getSecondsUntilNextCycle() { return Math.max(0L, ticksUntilNextCycle / 20L); }
}
