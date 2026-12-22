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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class StockService {
    public record StockState(long currentPrice, long previousPrice, String lastNews) {
        public double changePercent() {
            if (previousPrice <= 0) return 0.0;
            return ((double) (currentPrice - previousPrice) / previousPrice) * 100.0;
        }
    }

    public record Holding(long shares, long avgBuyPrice) {}

    public enum BuyStatus { SUCCESS, INSUFFICIENT_FUNDS, MAX_SHARES_EXCEEDED, INVALID_AMOUNT }
    public record BuyStockResult(BuyStatus status, long sharesBought, long unitPrice, long totalCost) {}
    public record SellStockResult(long sharesSold, long grossAmount, long feeBurned, long netAmount) {}

    private record SplitOutcome(long finalPrice, long adjustedPreviousPrice) {}
    private record MergeRefund(UUID uuid, long netRefund, long feeBurned) {}

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;
    private final Random random = new Random();

    private final List<StockDef> catalog = new ArrayList<>();
    private final Map<String, StockDef> bySymbol = new LinkedHashMap<>();
    private final Map<String, StockState> states = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Holding>> holdingsCache = new ConcurrentHashMap<>();
    private final Set<UUID> mutedNewsPlayers = ConcurrentHashMap.newKeySet();
    private final AtomicLong marketVersion = new AtomicLong(0);

    private long ticksUntilNextCycle;

    public StockService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
        this.ticksUntilNextCycle = cycleTicks();
        registerDefaultStocks();
        loadMutedPlayers();
    }

    public void evictCache(UUID uuid) {
        holdingsCache.remove(uuid);
    }

    public boolean isNewsMuted(UUID uuid) {
        return mutedNewsPlayers.contains(uuid);
    }

    public boolean toggleNewsMute(ServerPlayer player) {
        UUID id = player.getUUID();
        boolean nowMuted;
        if (mutedNewsPlayers.remove(id)) {
            nowMuted = false;
        } else {
            mutedNewsPlayers.add(id);
            nowMuted = true;
        }
        db.execute(conn -> {
            if (nowMuted) {
                try (PreparedStatement ps = conn.prepareStatement("INSERT OR IGNORE INTO stock_muted (uuid) VALUES (?)")) {
                    ps.setString(1, id.toString());
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM stock_muted WHERE uuid = ?")) {
                    ps.setString(1, id.toString());
                    ps.executeUpdate();
                }
            }
            return null;
        });
        return nowMuted;
    }

    private void loadMutedPlayers() {
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT uuid FROM stock_muted");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    mutedNewsPlayers.add(UUID.fromString(rs.getString("uuid")));
                }
            }
            return null;
        });
    }

    public long getMarketVersion() {
        return marketVersion.get();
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
        Map<String, StockState> staged = db.executeInTransaction(conn -> {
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
            Map<String, StockState> resultMap = new HashMap<>();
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
                    resultMap.put(sym, st);
                }
            }
            return resultMap;
        });
        states.clear();
        states.putAll(staged);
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
        // Pick 1 featured news stock (symmetric bullish or bearish)
        StockDef newsTarget = catalog.get(random.nextInt(catalog.size()));
        boolean bullishNews = random.nextBoolean();
        String headline = buildNewsHeadline(newsTarget, bullishNews);

        List<Component> splitBroadcasts = new ArrayList<>();
        Map<UUID, List<Component>> personalRefundNotices = new HashMap<>();

        Map<String, StockState> stagedStates = db.executeInTransaction(conn -> {
            Map<String, StockState> nextStates = new HashMap<>();
            long now = Instant.now().getEpochSecond();
            long oneHourAgo = now - 3600L; // Rolling 1-hour window

            // Aggregate recent shop volume by category (VOLATILITY-ONLY link — zero directional bias!)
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

                // Volatility-only linkage: active shop trading widens swings symmetrically (up OR down, 0% directional edge)
                long sectorVol = volumeByCat.getOrDefault(def.linkedCategory(), 0L);
                double volMultiplier = 1.0 + Math.min(0.45, sectorVol * 0.00015);

                // Strictly capped log-space mean pull (<= +/-0.8% base, <= +/-1.6% at 2x leverage — always below 4% sell fee)
                double meanPull = Math.clamp(Math.log((double) def.basePrice() / Math.max(1L, old.currentPrice())) * 0.005, -0.008, 0.008);
                double swing = meanPull + ((random.nextDouble() * 2.0) - 1.0) * (def.volatility() * volMultiplier);

                // Symmetric news catalyst (+11% / -11%)
                String news;
                if (def.symbol().equals(newsTarget.symbol())) {
                    swing += bullishNews ? 0.11 : -0.11;
                    news = headline;
                } else if (sectorVol > 500) {
                    news = "상점 거래량 급증(" + sectorVol + "건)으로 변동성 확대";
                } else {
                    news = "보합권 등락 지속";
                }

                // Clamp single-cycle base move symmetrically to [-35%, +35%]
                double clampedMove = Math.max(-0.35, Math.min(0.35, swing));
                long nextPrice = Math.max(1L, Math.round(old.currentPrice() * (1.0 + clampedMove)));

                double baseMoveRatio = old.currentPrice() > 0
                        ? (double) (nextPrice - old.currentPrice()) / old.currentPrice()
                        : 0.0;

                // Check 2:1 Stock Split or 1:2 Reverse Split for base stock
                SplitOutcome baseSplit = applySplitOrMerge(
                        conn, def.symbol(), def.name(), def.basePrice(), nextPrice, old.currentPrice(),
                        now, splitBroadcasts, personalRefundNotices
                );
                StockState next = new StockState(baseSplit.finalPrice(), baseSplit.adjustedPreviousPrice(), news);
                nextStates.put(def.symbol(), next);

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

                // Update Inverse (-1x), Leverage (2x), and Inverse Leverage (-2x) products with symmetric caps
                for (StockProductMode mode : StockProductMode.values()) {
                    if (mode == StockProductMode.NORMAL) continue;
                    String derivSym = mode.symbolFor(def.symbol());
                    String derivName = def.name() + " " + mode.label();
                    StockState oldDeriv = states.getOrDefault(derivSym, new StockState(def.basePrice(), def.basePrice(), ""));
                    double derivMove = Math.max(-0.55, Math.min(0.55, baseMoveRatio * mode.multiplier()));
                    long rawDerivPrice = Math.max(1L, Math.round(oldDeriv.currentPrice() * (1.0 + derivMove)));
                    SplitOutcome derivSplit = applySplitOrMerge(
                            conn, derivSym, derivName, def.basePrice(), rawDerivPrice, oldDeriv.currentPrice(),
                            now, splitBroadcasts, personalRefundNotices
                    );
                    String derivNews = String.format("기초종목 %+.1f%% → %+.1f%% 반영", baseMoveRatio * 100.0, derivMove * 100.0);

                    StockState nextDeriv = new StockState(derivSplit.finalPrice(), derivSplit.adjustedPreviousPrice(), derivNews);
                    nextStates.put(derivSym, nextDeriv);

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
            return nextStates;
        });

        // Apply staged in-memory state updates ONLY AFTER SQLite commit succeeds
        states.putAll(stagedStates);
        if (!splitBroadcasts.isEmpty()) {
            holdingsCache.clear();
        }
        if (SmpCoreMod.getChallenges() != null) {
            SmpCoreMod.getChallenges().onStockPricesUpdated(server);
        }

        ticksUntilNextCycle = cycleTicks();
        marketVersion.incrementAndGet();

        if (server != null) {
            StockState ns = getState(newsTarget);
            Component msg = Component.literal("[증시 속보] ")
                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                    .append(Component.literal(headline + " ").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(String.format("(%s: %s, %+.1f%%)",
                            newsTarget.name(), config.formatMoney(ns.currentPrice()), ns.changePercent()))
                            .withStyle(ns.changePercent() >= 0 ? ChatFormatting.GREEN : ChatFormatting.RED));
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if (!mutedNewsPlayers.contains(sp.getUUID())) {
                    sp.sendSystemMessage(msg);
                }
            }

            for (Component splitMsg : splitBroadcasts) {
                for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                    if (!mutedNewsPlayers.contains(sp.getUUID())) {
                        sp.sendSystemMessage(splitMsg);
                    }
                }
            }
            for (Map.Entry<UUID, List<Component>> entry : personalRefundNotices.entrySet()) {
                ServerPlayer sp = server.getPlayerList().getPlayer(entry.getKey());
                if (sp != null) {
                    for (Component notice : entry.getValue()) {
                        sp.sendSystemMessage(notice);
                    }
                }
            }
        }
    }

    public BuyStockResult buyShares(ServerPlayer player, StockDef def, StockProductMode mode, long quantity) {
        if (quantity <= 0) {
            return new BuyStockResult(BuyStatus.INVALID_AMOUNT, 0L, 0L, 0L);
        }
        String sym = mode.symbolFor(def.symbol());
        long price = getState(def, mode).currentPrice();
        long maxShares = Math.max(1L, config.stockMaxSharesPerSymbol);

        long totalCost;
        try {
            totalCost = Math.multiplyExact(price, quantity);
        } catch (ArithmeticException e) {
            return new BuyStockResult(BuyStatus.INVALID_AMOUNT, 0L, price, 0L);
        }
        if (totalCost <= 0) {
            return new BuyStockResult(BuyStatus.INVALID_AMOUNT, 0L, price, 0L);
        }

        // Single atomic transaction: check share cap + withdraw Gold + update holdings
        return db.executeInTransaction(conn -> {
            long oldShares = 0L;
            long oldAvg = 0L;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT shares, avg_buy_price FROM stock_holdings WHERE uuid = ? AND symbol = ?")) {
                ps.setString(1, player.getUUID().toString());
                ps.setString(2, sym);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        oldShares = rs.getLong("shares");
                        oldAvg = rs.getLong("avg_buy_price");
                    }
                }
            }

            long newShares;
            try {
                newShares = Math.addExact(oldShares, quantity);
            } catch (ArithmeticException e) {
                return new BuyStockResult(BuyStatus.MAX_SHARES_EXCEEDED, 0L, price, 0L);
            }
            if (newShares > maxShares) {
                return new BuyStockResult(BuyStatus.MAX_SHARES_EXCEEDED, 0L, price, 0L);
            }

            boolean paid = economy.withdrawInTx(
                    conn, player.getUUID(), player.getName().getString(), totalCost,
                    "STOCK_BUY:" + sym + "x" + quantity
            );
            if (!paid) {
                return new BuyStockResult(BuyStatus.INSUFFICIENT_FUNDS, 0L, price, totalCost);
            }

            long newAvg = Math.max(1L, Math.round(((double) oldShares * oldAvg + (double) quantity * price) / newShares));
            try (PreparedStatement up = conn.prepareStatement("""
                    INSERT INTO stock_holdings (uuid, symbol, shares, avg_buy_price)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT(uuid, symbol) DO UPDATE SET
                        shares = excluded.shares,
                        avg_buy_price = excluded.avg_buy_price
                    """)) {
                up.setString(1, player.getUUID().toString());
                up.setString(2, sym);
                up.setLong(3, newShares);
                up.setLong(4, newAvg);
                up.executeUpdate();
            }
            db.runAfterCommit(() -> {
                holdingsCache.remove(player.getUUID());
                if (SmpCoreMod.getQuests() != null) {
                    SmpCoreMod.getQuests().onStockTraded(player);
                }
                if (SmpCoreMod.getChallenges() != null) {
                    SmpCoreMod.getChallenges().onStockBuy(player, sym, quantity, totalCost);
                }
            });
            return new BuyStockResult(BuyStatus.SUCCESS, quantity, price, totalCost);
        });
    }

    public SellStockResult sellShares(ServerPlayer player, StockDef def, StockProductMode mode, long requestedQty) {
        if (requestedQty <= 0) return new SellStockResult(0, 0, 0, 0);
        String sym = mode.symbolFor(def.symbol());
        long unitPrice = getState(def, mode).currentPrice();

        // Single atomic transaction: deduct shares + deposit net proceeds
        return db.executeInTransaction(conn -> {
            long owned = 0L;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT shares FROM stock_holdings WHERE uuid = ? AND symbol = ?")) {
                ps.setString(1, player.getUUID().toString());
                ps.setString(2, sym);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) owned = rs.getLong("shares");
                }
            }
            long toSell = Math.min(owned, requestedQty);
            if (toSell <= 0) return new SellStockResult(0, 0, 0, 0);

            // Prevent silently destroying excess shares if unitPrice * toSell would overflow Long.MAX_VALUE
            if (unitPrice > 0 && toSell > Long.MAX_VALUE / unitPrice) {
                toSell = Math.max(1L, Long.MAX_VALUE / unitPrice);
            }
            long gross = Math.multiplyExact(unitPrice, toSell);
            double feeRate = Math.max(0.0, config.stockSellFeeRate);
            long fee = feeRate <= 0.0
                    ? 0L
                    : Math.min(gross, Math.max(1L, Math.round(gross * feeRate)));
            long net = Math.max(0L, gross - fee);

            long remaining = owned - toSell;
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
                    upd.setLong(1, remaining);
                    upd.setString(2, player.getUUID().toString());
                    upd.setString(3, sym);
                    upd.executeUpdate();
                }
            }

            if (net > 0) {
                economy.depositInTx(
                        conn, player.getUUID(), player.getName().getString(), net,
                        "STOCK_SELL:" + sym + "x" + toSell + ":fee=" + fee
                );
            }
            final long soldQty = toSell;
            final long soldGross = gross;
            db.runAfterCommit(() -> {
                holdingsCache.remove(player.getUUID());
                if (SmpCoreMod.getQuests() != null) {
                    SmpCoreMod.getQuests().onStockTraded(player);
                }
                if (SmpCoreMod.getChallenges() != null) {
                    SmpCoreMod.getChallenges().onStockSell(player, sym, soldQty, soldGross);
                }
            });
            return new SellStockResult(toSell, gross, fee, net);
        });
    }

    public Map<String, Holding> getHoldings(UUID uuid) {
        return holdingsCache.computeIfAbsent(uuid, id -> db.execute(conn -> {
            Map<String, Holding> map = new HashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT symbol, shares, avg_buy_price FROM stock_holdings WHERE uuid = ?")) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        map.put(rs.getString("symbol"), new Holding(rs.getLong("shares"), rs.getLong("avg_buy_price")));
                    }
                }
            }
            return Map.copyOf(map);
        }));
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
                    long shares = rs.getLong("shares");
                    StockState st = states.get(sym);
                    if (st != null && shares > 0) {
                        long val;
                        try {
                            val = Math.multiplyExact(st.currentPrice(), shares);
                        } catch (ArithmeticException e) {
                            val = Long.MAX_VALUE;
                        }
                        values.merge(uid, val, (a, b) -> {
                            try {
                                return Math.addExact(a, b);
                            } catch (ArithmeticException e) {
                                return Long.MAX_VALUE;
                            }
                        });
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

    private SplitOutcome applySplitOrMerge(
            java.sql.Connection conn,
            String symbol,
            String displayName,
            long basePrice,
            long candidatePrice,
            long oldPrice,
            long now,
            List<Component> broadcasts,
            Map<UUID, List<Component>> personalNotices
    ) throws java.sql.SQLException {
        long splitThreshold = basePrice * 5L;
        long mergeThreshold = Math.max(20L, Math.round(basePrice * 0.2));

        // 2:1 Stock Split when price >= 5x base price
        if (candidatePrice >= splitThreshold) {
            long newPrice = Math.max(1L, Math.round(candidatePrice / 2.0));
            long adjustedPrev = Math.max(1L, Math.round(oldPrice / 2.0));
            long maxSafeSplitShares = Long.MAX_VALUE / 4L;
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE stock_holdings SET shares = CASE WHEN shares > ? THEN ? ELSE shares * 2 END, avg_buy_price = MAX(1, avg_buy_price / 2) WHERE symbol = ?")) {
                ps.setLong(1, maxSafeSplitShares);
                ps.setLong(2, maxSafeSplitShares * 2L);
                ps.setString(3, symbol);
                ps.executeUpdate();
            }
            broadcasts.add(Component.literal("[증시 공시] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(displayName + " [" + symbol + "] ").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .append(Component.literal("2:1 액면 분할 실행! (주가 " + config.formatMoney(candidatePrice)
                            + " → " + config.formatMoney(newPrice) + ", 보유 수량 2배)")
                            .withStyle(ChatFormatting.GREEN)));
            db.runAfterCommit(() -> {
                if (SmpCoreMod.getChallenges() != null) {
                    SmpCoreMod.getChallenges().onStockSplitOrMerge(symbol, true, 0L);
                }
            });
            return new SplitOutcome(newPrice, adjustedPrev);
        }

        // 1:2 Reverse Split (Merge) when price <= 0.2x base price (or <= 20G); repeat if steep derivative drop stays <= threshold
        long curPrice = candidatePrice;
        long curPrev = oldPrice;
        int merges = 0;
        while (curPrice <= mergeThreshold && merges < 3) {
            merges++;
            long beforePrice = curPrice;
            long newPrice = curPrice * 2L;
            long adjustedPrev = Math.min(Long.MAX_VALUE / 2L, curPrev) * 2L;
            List<MergeRefund> refunds = new ArrayList<>();
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT uuid, shares, avg_buy_price FROM stock_holdings WHERE symbol = ?")) {
                sel.setString(1, symbol);
                try (ResultSet rs = sel.executeQuery()) {
                    while (rs.next()) {
                        String uidStr = rs.getString("uuid");
                        long shares = rs.getLong("shares");
                        long avg = rs.getLong("avg_buy_price");
                        long newShares = shares / 2L;
                        long remainder = shares % 2L;
                        if (newShares <= 0) {
                            try (PreparedStatement del = conn.prepareStatement(
                                    "DELETE FROM stock_holdings WHERE uuid = ? AND symbol = ?")) {
                                del.setString(1, uidStr);
                                del.setString(2, symbol);
                                del.executeUpdate();
                            }
                        } else {
                            try (PreparedStatement upd = conn.prepareStatement(
                                    "UPDATE stock_holdings SET shares = ?, avg_buy_price = ? WHERE uuid = ? AND symbol = ?")) {
                                upd.setLong(1, newShares);
                                upd.setLong(2, Math.min(Long.MAX_VALUE / 2L, avg) * 2L);
                                upd.setString(3, uidStr);
                                upd.setString(4, symbol);
                                upd.executeUpdate();
                            }
                        }
                        if (remainder > 0) {
                            long gross = beforePrice * remainder;
                            double feeRate = Math.max(0.0, config.stockSellFeeRate);
                            long fee = Math.min(gross, Math.max(0L, Math.round(gross * feeRate)));
                            long net = Math.max(0L, gross - fee);
                            refunds.add(new MergeRefund(UUID.fromString(uidStr), net, fee));
                        }
                    }
                }
            }
            for (MergeRefund r : refunds) {
                if (r.netRefund() > 0) {
                    // Pass null name so existing player usernames in accounts table are preserved
                    economy.depositInTx(conn, r.uuid(), null, r.netRefund(),
                            "STOCK_MERGE_ODD_REFUND:" + symbol + ":fee=" + r.feeBurned());
                    personalNotices.computeIfAbsent(r.uuid(), k -> new ArrayList<>())
                            .add(Component.literal("[주식 병합 정산] ")
                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                    .append(Component.literal(displayName + " 1:2 병합으로 단주 1주가 현금 정산되었습니다: ")
                                            .withStyle(ChatFormatting.WHITE))
                                    .append(Component.literal("+" + config.formatMoney(r.netRefund()))
                                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
                }
            }
            broadcasts.add(Component.literal("[증시 공시] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(displayName + " [" + symbol + "] ").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .append(Component.literal("1:2 액면 병합 실행! (주가 " + config.formatMoney(beforePrice)
                            + " → " + config.formatMoney(newPrice) + ", 단주는 현금 정산)")
                            .withStyle(ChatFormatting.RED)));
            final long mergeBeforePrice = beforePrice;
            db.runAfterCommit(() -> {
                if (SmpCoreMod.getChallenges() != null) {
                    SmpCoreMod.getChallenges().onStockSplitOrMerge(symbol, false, mergeBeforePrice);
                }
            });
            curPrice = newPrice;
            curPrev = adjustedPrev;
        }
        if (merges > 0) {
            return new SplitOutcome(curPrice, curPrev);
        }

        return new SplitOutcome(candidatePrice, oldPrice);
    }

    public StockState getState(StockDef def) {
        return getState(def, StockProductMode.NORMAL);
    }
    public StockState getState(StockDef def, StockProductMode mode) {
        return states.getOrDefault(mode.symbolFor(def.symbol()), new StockState(def.basePrice(), def.basePrice(), ""));
    }
    public long getCurrentPrice(String symbol) {
        StockState st = states.get(symbol);
        return st != null ? st.currentPrice() : 0L;
    }
    public long getSecondsUntilNextCycle() { return Math.max(0L, ticksUntilNextCycle / 20L); }
}
