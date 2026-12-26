package com.zero624.smpcore.shop;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.NotificationPrefService;
import com.zero624.smpcore.farming.CropGrade;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class DynamicShopService {
    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;
    private final Random random = new Random();

    private final List<ShopItemDef> catalog = new ArrayList<>();
    private final Map<Item, ShopItemDef> byItem = new LinkedHashMap<>();
    private final Map<String, ShopItemDef> byId = new LinkedHashMap<>();
    private final Map<String, MarketPriceState> marketStates = new ConcurrentHashMap<>();
    private final Set<UUID> sellAllIncludeHotbar = ConcurrentHashMap.newKeySet();
    private final AtomicLong marketVersion = new AtomicLong(0);

    private long ticksUntilNextCycle;

    public long getMarketVersion() {
        return marketVersion.get();
    }

    public record SellResult(int itemsSold, long totalEarned) {}

    public enum BuyBlockStatus { SUCCESS, INSUFFICIENT_FUNDS, INSUFFICIENT_SPACE }
    public record BuyBlockResult(BuyBlockStatus status, int stacksBought, long totalCost, int availableStacks) {}
    public record BuildingBlockOffer(Item item, String displayName, long stackPrice, int guiSlot) {}

    public DynamicShopService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
        this.ticksUntilNextCycle = cycleTicks();
        registerDefaultCatalog();
    }

    private long cycleTicks() {
        return Math.max(1, config.marketCycleMinutes) * 60L * 20L;
    }

    private void registerDefaultCatalog() {
        // 농사 (Farming — 16종)
        add(Items.WHEAT, "밀", ShopCategory.FARMING, 18);
        add(Items.CARROT, "당근", ShopCategory.FARMING, 4);
        add(Items.POTATO, "감자", ShopCategory.FARMING, 4);
        add(Items.BEETROOT, "비트", ShopCategory.FARMING, 22);
        add(Items.SUGAR_CANE, "사탕수수", ShopCategory.FARMING, 4);
        add(Items.MELON_SLICE, "수박 조각", ShopCategory.FARMING, 3);
        add(Items.PUMPKIN, "호박", ShopCategory.FARMING, 10);
        add(Items.NETHER_WART, "네더 사마귀", ShopCategory.FARMING, 7);
        add(Items.COCOA_BEANS, "코코아 콩", ShopCategory.FARMING, 12);
        add(Items.SWEET_BERRIES, "달콤한 열매", ShopCategory.FARMING, 5);
        add(Items.GLOW_BERRIES, "발광 열매", ShopCategory.FARMING, 8);
        add(Items.CHORUS_FRUIT, "후렴과", ShopCategory.FARMING, 16);
        add(Items.HONEYCOMB, "벌집 조각", ShopCategory.FARMING, 15);
        add(Items.BROWN_MUSHROOM, "갈색 버섯", ShopCategory.FARMING, 10);
        add(Items.RED_MUSHROOM, "빨간 버섯", ShopCategory.FARMING, 10);
        add(Items.APPLE, "사과", ShopCategory.FARMING, 18);

        // 낚시 / 해양 (Fishing — 바닐라 8종 + Gone Fishing! 22종)
        add(Items.COD, "생대구", ShopCategory.FISHING, 18);
        add(Items.SALMON, "생연어", ShopCategory.FISHING, 28);
        add(Items.TROPICAL_FISH, "열대어", ShopCategory.FISHING, 85);
        add(Items.PUFFERFISH, "복어", ShopCategory.FISHING, 50);
        add(Items.NAUTILUS_SHELL, "앵무조개 껍데기", ShopCategory.FISHING, 140);
        add(Items.INK_SAC, "먹물 주머니", ShopCategory.FISHING, 12);
        add(Items.GLOW_INK_SAC, "발광 먹물 주머니", ShopCategory.FISHING, 22);
        add(Items.PRISMARINE_SHARD, "프리즈머린 조각", ShopCategory.FISHING, 16);

        // 광물 (Mining — 11종)
        add(Items.COAL, "석탄", ShopCategory.MINING, 12);
        add(Items.COPPER_INGOT, "구리 주괴", ShopCategory.MINING, 7);
        add(Items.IRON_INGOT, "철 주괴", ShopCategory.MINING, 16);
        add(Items.GOLD_INGOT, "금 주괴", ShopCategory.MINING, 26);
        add(Items.REDSTONE, "레드스톤", ShopCategory.MINING, 5);
        add(Items.LAPIS_LAZULI, "청금석", ShopCategory.MINING, 7);
        add(Items.QUARTZ, "네더 석영", ShopCategory.MINING, 10);
        add(Items.AMETHYST_SHARD, "자수정 조각", ShopCategory.MINING, 14);
        add(Items.GLOWSTONE_DUST, "발광석 가루", ShopCategory.MINING, 10);
        add(Items.DIAMOND, "다이아몬드", ShopCategory.MINING, 220);
        add(Items.EMERALD, "에메랄드", ShopCategory.MINING, 22);

        // 도축 (Butchery — 16종)
        add(Items.LEATHER, "가죽", ShopCategory.BUTCHERY, 12);
        add(Items.RABBIT_HIDE, "토끼 가죽", ShopCategory.BUTCHERY, 16);
        add(Items.RABBIT_FOOT, "토끼 발", ShopCategory.BUTCHERY, 65);
        add(Items.FEATHER, "깃털", ShopCategory.BUTCHERY, 4);
        add(Items.EGG, "달걀", ShopCategory.BUTCHERY, 3);
        add(Items.WOOL.white(), "흰색 양모", ShopCategory.BUTCHERY, 6);
        add(Items.BEEF, "익히지 않은 소고기", ShopCategory.BUTCHERY, 10);
        add(Items.COOKED_BEEF, "스테이크", ShopCategory.BUTCHERY, 12);
        add(Items.PORKCHOP, "익히지 않은 돼지고기", ShopCategory.BUTCHERY, 10);
        add(Items.COOKED_PORKCHOP, "익힌 돼지고기", ShopCategory.BUTCHERY, 12);
        add(Items.MUTTON, "익히지 않은 양고기", ShopCategory.BUTCHERY, 8);
        add(Items.COOKED_MUTTON, "익힌 양고기", ShopCategory.BUTCHERY, 10);
        add(Items.CHICKEN, "익히지 않은 닭고기", ShopCategory.BUTCHERY, 6);
        add(Items.COOKED_CHICKEN, "익힌 닭고기", ShopCategory.BUTCHERY, 8);
        add(Items.RABBIT, "익히지 않은 토끼고기", ShopCategory.BUTCHERY, 14);
        add(Items.COOKED_RABBIT, "익힌 토끼고기", ShopCategory.BUTCHERY, 16);

        // 전리품 (Mob Drops — 12종)
        add(Items.ROTTEN_FLESH, "썩은 살점", ShopCategory.MOB_DROPS, 5);
        add(Items.BONE, "뼈", ShopCategory.MOB_DROPS, 10);
        add(Items.STRING, "실", ShopCategory.MOB_DROPS, 9);
        add(Items.SPIDER_EYE, "거미 눈", ShopCategory.MOB_DROPS, 8);
        add(Items.GUNPOWDER, "화약", ShopCategory.MOB_DROPS, 13);
        add(Items.ENDER_PEARL, "엔더 진주", ShopCategory.MOB_DROPS, 12);
        add(Items.SLIME_BALL, "슬라임볼", ShopCategory.MOB_DROPS, 24);
        add(Items.MAGMA_CREAM, "마그마 크림", ShopCategory.MOB_DROPS, 22);
        add(Items.BLAZE_ROD, "블레이즈 막대", ShopCategory.MOB_DROPS, 42);
        add(Items.PHANTOM_MEMBRANE, "팬텀 막", ShopCategory.MOB_DROPS, 55);
        add(Items.BREEZE_ROD, "브리즈 막대기", ShopCategory.MOB_DROPS, 60);
        add(Items.GHAST_TEAR, "가스트의 눈물", ShopCategory.MOB_DROPS, 80);
    }

    private void add(Item item, String displayName, ShopCategory category, long basePrice) {
        ShopItemDef def = ShopItemDef.of(item, displayName, category, basePrice);
        catalog.add(def);
        byItem.put(item, def);
        byId.put(def.id(), def);
    }

    private void addOptional(String itemId, String displayName, ShopCategory category, long basePrice) {
        BuiltInRegistries.ITEM.getOptional(Identifier.parse(itemId)).ifPresent(item -> {
            if (!byItem.containsKey(item)) {
                add(item, displayName, category, basePrice);
            }
        });
    }

    public void registerModdedCatalog() {
        // Gone Fishing! (gofish) custom fish integration
        addOptional("gofish:oakfish", "참나무 물고기", ShopCategory.FISHING, 40);
        addOptional("gofish:carrot_carp", "당근 잉어", ShopCategory.FISHING, 45);
        addOptional("gofish:lilyfish", "수련 물고기", ShopCategory.FISHING, 50);
        addOptional("gofish:rainy_bass", "빗물 농어", ShopCategory.FISHING, 65);
        addOptional("gofish:thundering_bass", "뇌우 농어", ShopCategory.FISHING, 110);
        addOptional("gofish:icicle_fish", "고드름 물고기", ShopCategory.FISHING, 75);
        addOptional("gofish:blizzard_bass", "눈보라 농어", ShopCategory.FISHING, 120);
        addOptional("gofish:cloudy_crab", "구름 게", ShopCategory.FISHING, 85);
        addOptional("gofish:slimefish", "슬라임 물고기", ShopCategory.FISHING, 90);
        addOptional("gofish:basalt_bass", "현무암 농어", ShopCategory.FISHING, 110);
        addOptional("gofish:blackstone_trout", "흑암 송어", ShopCategory.FISHING, 125);
        addOptional("gofish:magma_cod", "마그마 대구", ShopCategory.FISHING, 140);
        addOptional("gofish:soul_salmon", "영혼 연어", ShopCategory.FISHING, 150);
        addOptional("gofish:obsidian_halibut", "흑요석 넙치", ShopCategory.FISHING, 180);
        addOptional("gofish:endfish", "엔드 물고기", ShopCategory.FISHING, 160);
        addOptional("gofish:ender_eel", "엔더 장어", ShopCategory.FISHING, 210);
        addOptional("gofish:lunarfish", "달빛 물고기", ShopCategory.FISHING, 220);
        addOptional("gofish:starry_salmon", "별빛 연어", ShopCategory.FISHING, 240);
        addOptional("gofish:nebula_swordfish", "성운 황새치", ShopCategory.FISHING, 350);
        addOptional("gofish:galaxy_starfish", "은하 불가사리", ShopCategory.FISHING, 420);
        addOptional("gofish:golden_fish", "황금 물고기", ShopCategory.FISHING, 500);
        addOptional("gofish:dragonfish", "드래곤 피쉬", ShopCategory.FISHING, 600);
    }

    public void loadOrInitMarket() {
        registerModdedCatalog();
        Map<String, MarketPriceState> staged = db.executeInTransaction(conn -> {
            Map<String, MarketPriceState> loaded = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT item_id, current_price, previous_price, cycle_volume, is_specialty FROM shop_market_state");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    loaded.put(rs.getString("item_id"), new MarketPriceState(
                            rs.getLong("current_price"),
                            rs.getLong("previous_price"),
                            rs.getLong("cycle_volume"),
                            rs.getInt("is_specialty") == 1
                    ));
                }
            }

            long now = Instant.now().getEpochSecond();
            Map<String, MarketPriceState> activeStates = new LinkedHashMap<>();

            for (ShopItemDef def : catalog) {
                MarketPriceState state = loaded.get(def.id());
                if (state == null) {
                    state = new MarketPriceState(def.basePrice(), def.basePrice(), 0L, false);
                    try (PreparedStatement ins = conn.prepareStatement("""
                            INSERT INTO shop_market_state
                            (item_id, current_price, previous_price, cycle_volume, is_specialty, updated_at)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """)) {
                        ins.setString(1, def.id());
                        ins.setLong(2, state.currentPrice());
                        ins.setLong(3, state.previousPrice());
                        ins.setLong(4, state.cycleVolume());
                        ins.setInt(5, 0);
                        ins.setLong(6, now);
                        ins.executeUpdate();
                    }
                } else {
                    // Clamp existing DB prices if catalog basePrice changed after a rebalance
                    long clampedCur = Math.max(def.minPrice(), Math.min(def.maxPrice(), state.currentPrice()));
                    long clampedPrev = Math.max(def.minPrice(), Math.min(def.maxPrice(), state.previousPrice()));
                    if (clampedCur != state.currentPrice() || clampedPrev != state.previousPrice()) {
                        state = new MarketPriceState(clampedCur, clampedPrev, state.cycleVolume(), state.specialty());
                        try (PreparedStatement upd = conn.prepareStatement("""
                                UPDATE shop_market_state
                                SET current_price = ?, previous_price = ?, updated_at = ?
                                WHERE item_id = ?
                                """)) {
                            upd.setLong(1, clampedCur);
                            upd.setLong(2, clampedPrev);
                            upd.setLong(3, now);
                            upd.setString(4, def.id());
                            upd.executeUpdate();
                        }
                    }
                }
                activeStates.put(def.id(), state);
            }

            // Ensure every shop category tab has exactly 1 active specialty (handles upgrades from legacy specialtyCount)
            Map<ShopCategory, Integer> specCountByCat = new LinkedHashMap<>();
            for (ShopItemDef def : catalog) {
                MarketPriceState st = activeStates.get(def.id());
                if (st != null && st.specialty()) {
                    specCountByCat.merge(def.category(), 1, Integer::sum);
                }
            }
            boolean validPerCategory = true;
            for (ShopCategory cat : ShopCategory.values()) {
                if (getItemsByCategory(cat).isEmpty()) continue;
                if (specCountByCat.getOrDefault(cat, 0) != 1) {
                    validPerCategory = false;
                    break;
                }
            }
            if (!validPerCategory && !catalog.isEmpty()) {
                for (ShopItemDef def : catalog) {
                    MarketPriceState prev = activeStates.get(def.id());
                    if (prev != null && prev.specialty()) {
                        activeStates.put(def.id(), new MarketPriceState(
                                prev.currentPrice(), prev.previousPrice(), prev.cycleVolume(), false));
                    }
                }
                try (PreparedStatement clearPs = conn.prepareStatement(
                        "UPDATE shop_market_state SET is_specialty = 0 WHERE is_specialty = 1")) {
                    clearPs.executeUpdate();
                }
                pickInitialSpecialties(conn, activeStates, now);
            }
            return activeStates;
        });

        marketStates.clear();
        marketStates.putAll(staged);
        loadSellAllPrefs();
        SmpCoreMod.LOGGER.info("Dynamic shop initialized with {} items.", catalog.size());
    }

    private void loadSellAllPrefs() {
        sellAllIncludeHotbar.clear();
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT uuid FROM shop_sellall_prefs WHERE include_hotbar = 1");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    sellAllIncludeHotbar.add(UUID.fromString(rs.getString("uuid")));
                }
            }
            return null;
        });
    }

    public boolean isSellAllHotbarProtected(UUID uuid) {
        return !sellAllIncludeHotbar.contains(uuid);
    }

    public boolean toggleSellAllHotbarProtection(UUID uuid) {
        boolean nowIncludeHotbar;
        if (sellAllIncludeHotbar.contains(uuid)) {
            sellAllIncludeHotbar.remove(uuid);
            nowIncludeHotbar = false;
        } else {
            sellAllIncludeHotbar.add(uuid);
            nowIncludeHotbar = true;
        }
        db.execute(conn -> {
            if (nowIncludeHotbar) {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO shop_sellall_prefs (uuid, include_hotbar) VALUES (?, 1)
                        ON CONFLICT(uuid) DO UPDATE SET include_hotbar = 1
                        """)) {
                    ps.setString(1, uuid.toString());
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM shop_sellall_prefs WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    ps.executeUpdate();
                }
            }
            return null;
        });
        return !nowIncludeHotbar; // returns whether hotbar protection is now ON
    }

    public List<BuildingBlockOffer> getBuildingBlockOffers() {
        long sand = Math.max(1L, config.shopSandStackPrice);
        long gravel = Math.max(1L, config.shopGravelStackPrice);
        long redSand = Math.max(1L, config.shopRedSandStackPrice);
        long powder = Math.max(1L, config.shopConcretePowderStackPrice);
        return List.of(
                // Row 1: natural gravity blocks (centered at slots 11, 13, 15)
                new BuildingBlockOffer(Items.SAND, "모래", sand, 11),
                new BuildingBlockOffer(Items.GRAVEL, "자갈", gravel, 13),
                new BuildingBlockOffer(Items.RED_SAND, "붉은 모래", redSand, 15),
                // Row 2: Concrete Powder 8 colors (18..21, 23..26)
                new BuildingBlockOffer(Items.CONCRETE_POWDER.white(), "하얀색 콘크리트 가루", powder, 18),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.orange(), "주황색 콘크리트 가루", powder, 19),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.magenta(), "자홍색 콘크리트 가루", powder, 20),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.lightBlue(), "하늘색 콘크리트 가루", powder, 21),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.yellow(), "노란색 콘크리트 가루", powder, 23),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.lime(), "연두색 콘크리트 가루", powder, 24),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.pink(), "분홍색 콘크리트 가루", powder, 25),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.gray(), "회색 콘크리트 가루", powder, 26),
                // Row 3: Concrete Powder 8 colors (27..30, 32..35)
                new BuildingBlockOffer(Items.CONCRETE_POWDER.lightGray(), "회백색 콘크리트 가루", powder, 27),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.cyan(), "청록색 콘크리트 가루", powder, 28),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.purple(), "보라색 콘크리트 가루", powder, 29),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.blue(), "파란색 콘크리트 가루", powder, 30),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.brown(), "갈색 콘크리트 가루", powder, 32),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.green(), "초록색 콘크리트 가루", powder, 33),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.red(), "빨간색 콘크리트 가루", powder, 34),
                new BuildingBlockOffer(Items.CONCRETE_POWDER.black(), "검은색 콘크리트 가루", powder, 35)
        );
    }

    public int countAvailableStacksForItem(ServerPlayer player, Item item) {
        Inventory inv = player.getInventory();
        ItemStack template = new ItemStack(item);
        int maxStack = template.getMaxStackSize();
        int capacityItems = 0;
        int mainSize = Math.min(Inventory.INVENTORY_SIZE, inv.getContainerSize());
        for (int i = 0; i < mainSize; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) {
                capacityItems += maxStack;
            } else if (ItemStack.isSameItemSameComponents(s, template) && s.getCount() < maxStack) {
                capacityItems += (maxStack - s.getCount());
            }
        }
        return capacityItems / maxStack;
    }

    public BuyBlockResult buyBuildingBlockStacks(ServerPlayer player, BuildingBlockOffer offer, int requestedStacks) {
        int stacks = Math.max(1, requestedStacks);
        int available = countAvailableStacksForItem(player, offer.item());
        if (available < stacks) {
            return new BuyBlockResult(BuyBlockStatus.INSUFFICIENT_SPACE, 0, 0L, available);
        }
        long totalCost;
        try {
            totalCost = Math.multiplyExact(offer.stackPrice(), stacks);
        } catch (ArithmeticException e) {
            return new BuyBlockResult(BuyBlockStatus.INSUFFICIENT_FUNDS, 0, Long.MAX_VALUE, available);
        }
        String itemKey = BuiltInRegistries.ITEM.getKey(offer.item()).getPath();
        boolean paid = economy.withdraw(
                player.getUUID(),
                player.getName().getString(),
                totalCost,
                "SHOP_BUY_BLOCK:" + itemKey + "x" + (stacks * 64)
        );
        if (!paid) {
            return new BuyBlockResult(BuyBlockStatus.INSUFFICIENT_FUNDS, 0, totalCost, available);
        }
        for (int i = 0; i < stacks; i++) {
            ItemStack stack = new ItemStack(offer.item(), 64);
            com.zero624.smpcore.item.SpecialItems.giveOrDrop(player, stack);
        }
        return new BuyBlockResult(BuyBlockStatus.SUCCESS, stacks, totalCost, available - stacks);
    }

    /**
     * Pick exactly one random specialty item per shop category tab.
     */
    private List<String> pickSpecialtyIds() {
        Map<ShopCategory, List<ShopItemDef>> byCategory = new LinkedHashMap<>();
        for (ShopItemDef def : catalog) {
            byCategory.computeIfAbsent(def.category(), k -> new ArrayList<>()).add(def);
        }

        List<String> picked = new ArrayList<>();
        for (ShopCategory cat : ShopCategory.values()) {
            List<ShopItemDef> items = byCategory.get(cat);
            if (items != null && !items.isEmpty()) {
                picked.add(items.get(random.nextInt(items.size())).id());
            }
        }
        return picked;
    }

    private void pickInitialSpecialties(java.sql.Connection conn, Map<String, MarketPriceState> activeStates, long now) throws java.sql.SQLException {
        List<String> specialtyIds = pickSpecialtyIds();
        for (String id : specialtyIds) {
            MarketPriceState prev = activeStates.get(id);
            if (prev == null) continue;
            MarketPriceState updated = new MarketPriceState(prev.currentPrice(), prev.previousPrice(), prev.cycleVolume(), true);
            activeStates.put(id, updated);
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE shop_market_state SET is_specialty = 1, updated_at = ? WHERE item_id = ?")) {
                ps.setLong(1, now);
                ps.setString(2, id);
                ps.executeUpdate();
            }
        }
    }

    public void tick(MinecraftServer server) {
        ticksUntilNextCycle--;
        if (ticksUntilNextCycle <= 0) {
            ticksUntilNextCycle = cycleTicks();
            refreshMarket(server);
        }
    }

    public long getSecondsUntilNextCycle() {
        return Math.max(0L, ticksUntilNextCycle / 20L);
    }

    public void refreshMarket(MinecraftServer server) {
        List<String> specialtyIds = pickSpecialtyIds();

        Map<String, MarketPriceState> staged = db.executeInTransaction(conn -> {
            long now = Instant.now().getEpochSecond();
            Map<String, MarketPriceState> nextMap = new LinkedHashMap<>();

            // Prune stale shop_volume_history entries older than 24 hours so the table stays bounded
            try (PreparedStatement prune = conn.prepareStatement(
                    "DELETE FROM shop_volume_history WHERE cycle_timestamp < ?")) {
                prune.setLong(1, now - 86_400L);
                prune.executeUpdate();
            }

            double capGold = Math.max(1.0, config.volumePressureCapGold);
            double maxDrop = Math.clamp(config.maxVolumePressureDrop, 0.0, 0.50);
            java.util.Set<String> specialtySet = new java.util.HashSet<>(specialtyIds);

            try (PreparedStatement hist = conn.prepareStatement("""
                    INSERT INTO shop_volume_history (item_id, category, volume, avg_price, cycle_timestamp)
                    VALUES (?, ?, ?, ?, ?)
                    """);
                 PreparedStatement upd = conn.prepareStatement("""
                    UPDATE shop_market_state
                    SET current_price = ?, previous_price = ?, cycle_volume = 0, is_specialty = ?, updated_at = ?
                    WHERE item_id = ?
                    """)) {
                boolean hasHistoryBatch = false;
                for (ShopItemDef def : catalog) {
                    MarketPriceState oldState = marketStates.getOrDefault(
                            def.id(),
                            new MarketPriceState(def.basePrice(), def.basePrice(), 0L, false)
                    );

                    // Record cycle volume history for Phase 4 Stock System
                    if (oldState.cycleVolume() > 0) {
                        hist.setString(1, def.id());
                        hist.setString(2, def.category().name());
                        hist.setLong(3, oldState.cycleVolume());
                        hist.setLong(4, oldState.effectivePrice(config.specialtyMultiplier));
                        hist.setLong(5, now);
                        hist.addBatch();
                        hasHistoryBatch = true;
                    }

                    // Mean reversion + value-based volume supply pressure + random market fluctuation
                    double reverted = oldState.currentPrice() * 0.70 + def.basePrice() * 0.30;
                    double goldSoldAtBase = (double) oldState.cycleVolume() * def.basePrice();
                    double pressureDrop = Math.min(maxDrop, (goldSoldAtBase / capGold) * maxDrop);
                    double volumeFactor = 1.0 - pressureDrop;
                    double noise = 1.0 + ((random.nextDouble() * 2.0) - 1.0) * config.maxRandomFluctuation;
                    long rawNext = Math.round(reverted * volumeFactor * noise);
                    long nextPrice = Math.max(def.minPrice(), Math.min(def.maxPrice(), rawNext));

                    boolean isSpec = specialtySet.contains(def.id());
                    MarketPriceState nextState = new MarketPriceState(nextPrice, oldState.currentPrice(), 0L, isSpec);
                    nextMap.put(def.id(), nextState);

                    upd.setLong(1, nextState.currentPrice());
                    upd.setLong(2, nextState.previousPrice());
                    upd.setInt(3, isSpec ? 1 : 0);
                    upd.setLong(4, now);
                    upd.setString(5, def.id());
                    upd.addBatch();
                }
                if (hasHistoryBatch) {
                    hist.executeBatch();
                }
                upd.executeBatch();
            }
            return nextMap;
        });

        // Apply staged updates only AFTER SQLite commit succeeds
        marketStates.putAll(staged);
        ticksUntilNextCycle = cycleTicks();
        marketVersion.incrementAndGet();

        if (server != null) {
            StringBuilder specNames = new StringBuilder();
            for (int i = 0; i < specialtyIds.size(); i++) {
                ShopItemDef def = byId.get(specialtyIds.get(i));
                if (def != null) {
                    if (i > 0) specNames.append(", ");
                    long price = getEffectivePrice(def);
                    specNames.append(def.displayName()).append("(").append(config.formatMoney(price)).append(")");
                }
            }
            Component msg = Component.literal("★ [시세 상점] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("시세가 갱신되었습니다! ").withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal(String.format("★ 특산물(%.1f배): ", config.specialtyMultiplier)).withStyle(ChatFormatting.AQUA))
                    .append(Component.literal(specNames.toString()).withStyle(ChatFormatting.WHITE));
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if (!NotificationPrefService.isMuted(sp.getUUID(), NotificationPrefService.MARKET_REFRESH)) {
                    sp.sendSystemMessage(msg);
                }
            }
        }
    }

    public List<ShopItemDef> getItemsByCategory(ShopCategory category) {
        return catalog.stream().filter(d -> d.category() == category).toList();
    }

    public List<ShopItemDef> getSpecialties() {
        return catalog.stream()
                .filter(d -> getState(d).specialty())
                .sorted(Comparator.comparing(ShopItemDef::category))
                .toList();
    }

    public ShopItemDef getByItem(Item item) {
        return byItem.get(item);
    }

    public MarketPriceState getState(ShopItemDef def) {
        return marketStates.getOrDefault(def.id(), new MarketPriceState(def.basePrice(), def.basePrice(), 0L, false));
    }

    public long getEffectivePrice(ShopItemDef def) {
        long base = getState(def).effectivePrice(config.specialtyMultiplier);
        double buffMult = (SmpCoreMod.getServerGoals() != null)
                ? SmpCoreMod.getServerGoals().getShopPriceMultiplier()
                : 1.0;
        return Math.max(1L, Math.round(base * buffMult));
    }

    public double getGuildShopBonusRate(ServerPlayer player) {
        if (player == null || SmpCoreMod.getGuilds() == null) {
            return 0.0;
        }
        return Math.max(0.0, SmpCoreMod.getGuilds().getShopBonusRate(player.getUUID()));
    }

    public long applyGuildShopBonusExact(long baseTotal, ServerPlayer player) {
        if (baseTotal <= 0L) return baseTotal;
        double guildBonus = getGuildShopBonusRate(player);
        if (guildBonus <= 0.0) return baseTotal;
        long extra = Math.round(baseTotal * guildBonus);
        return Math.addExact(baseTotal, extra);
    }

    public long applyGuildShopBonusClamped(long baseTotal, ServerPlayer player) {
        try {
            return applyGuildShopBonusExact(baseTotal, player);
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }

    public long getEffectivePrice(ShopItemDef def, ServerPlayer player) {
        return Math.max(1L, applyGuildShopBonusClamped(getEffectivePrice(def), player));
    }

    public int countInInventory(ServerPlayer player, Item item) {
        Inventory inv = player.getInventory();
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.is(item) && !stack.isEnchanted()) {
                total += stack.getCount();
            }
        }
        return total;
    }

    public SellResult sellItem(ServerPlayer player, ShopItemDef def, int maxToSell) {
        if (maxToSell <= 0) {
            return new SellResult(0, 0L);
        }

        Inventory inv = player.getInventory();
        int remaining = maxToSell;
        int toRemoveTotal = 0;
        long unitPrice = getEffectivePrice(def);
        long baseEarned = 0L;
        List<int[]> plan = new ArrayList<>(); // [slotIndex, takeCount]

        for (int i = 0; i < inv.getContainerSize() && remaining > 0; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.is(def.item()) && !stack.isEnchanted()) {
                int take = Math.min(stack.getCount(), remaining);
                CropGrade grade = CropGrade.fromStack(stack);
                long stackUnit = Math.max(1L, Math.round(unitPrice * grade.priceMultiplier()));
                try {
                    baseEarned = Math.addExact(baseEarned, Math.multiplyExact(stackUnit, take));
                } catch (ArithmeticException e) {
                    player.sendSystemMessage(Component.literal("[상점] 계좌 잔액 한도 초과로 판매할 수 없습니다.")
                            .withStyle(ChatFormatting.RED));
                    return new SellResult(0, 0L);
                }
                plan.add(new int[]{i, take});
                toRemoveTotal += take;
                remaining -= take;
            }
        }

        if (toRemoveTotal <= 0) {
            return new SellResult(0, 0L);
        }

        long earned;
        try {
            earned = applyGuildShopBonusExact(baseEarned, player);
        } catch (ArithmeticException e) {
            player.sendSystemMessage(Component.literal("[상점] 계좌 잔액 한도 초과로 판매할 수 없습니다.")
                    .withStyle(ChatFormatting.RED));
            return new SellResult(0, 0L);
        }

        // Deposit BEFORE mutating inventory so items are never lost if deposit fails
        try {
            economy.deposit(player.getUUID(), player.getName().getString(), earned, "SHOP_SELL:" + def.id() + "x" + toRemoveTotal);
        } catch (RuntimeException e) {
            SmpCoreMod.LOGGER.error("Shop sellItem deposit failed for {}", player.getName().getString(), e);
            player.sendSystemMessage(Component.literal("[상점] 입금에 실패하여 아이템을 보존했습니다. (잔액 한도 초과 또는 오류)")
                    .withStyle(ChatFormatting.RED));
            return new SellResult(0, 0L);
        }

        for (int[] step : plan) {
            inv.getItem(step[0]).shrink(step[1]);
        }
        incrementVolume(def.id(), toRemoveTotal);
        notifySaleHooks(player, toRemoveTotal, earned);
        return new SellResult(toRemoveTotal, earned);
    }

    private void notifySaleHooks(ServerPlayer player, int itemsSold, long goldEarned) {
        if (SmpCoreMod.getQuests() != null) {
            SmpCoreMod.getQuests().onShopSold(player, itemsSold, goldEarned);
        }
        if (SmpCoreMod.getServerGoals() != null) {
            SmpCoreMod.getServerGoals().onPlayerShopGoldEarned(player, goldEarned);
        }
        if (goldEarned > 0L && SmpCoreMod.getGuilds() != null) {
            SmpCoreMod.getGuilds().distributeActivityBonus(
                    player.level().getServer(),
                    player.getUUID(),
                    player.getName().getString(),
                    null,
                    goldEarned,
                    com.zero624.smpcore.guild.GuildService.BonusSource.SHOP
            );
            SmpCoreMod.getGuilds().onShopSoldForGuild(player, goldEarned);
        }
    }

    public SellResult estimateInventorySellAll(ServerPlayer player) {
        return estimateInventorySellAll(player, !isSellAllHotbarProtected(player.getUUID()));
    }

    public SellResult estimateInventorySellAll(ServerPlayer player, boolean includeHotbar) {
        Inventory inv = player.getInventory();
        int startSlot = includeHotbar ? 0 : Inventory.SELECTION_SIZE;
        int endSlot = includeHotbar ? inv.getContainerSize() : Math.min(Inventory.INVENTORY_SIZE, inv.getContainerSize());
        int totalItems = 0;
        long totalEarned = 0L;
        for (int i = startSlot; i < endSlot; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty() || stack.isEnchanted()) {
                continue;
            }
            ShopItemDef def = byItem.get(stack.getItem());
            if (def != null) {
                int count = stack.getCount();
                CropGrade grade = CropGrade.fromStack(stack);
                long stackUnit = Math.max(1L, Math.round(getEffectivePrice(def) * grade.priceMultiplier()));
                try {
                    totalEarned = Math.addExact(totalEarned, Math.multiplyExact(stackUnit, count));
                } catch (ArithmeticException e) {
                    totalEarned = Long.MAX_VALUE;
                }
                totalItems += count;
            }
        }
        return new SellResult(totalItems, applyGuildShopBonusClamped(totalEarned, player));
    }

    public SellResult sellAllFromInventory(ServerPlayer player) {
        return sellAllFromInventory(player, !isSellAllHotbarProtected(player.getUUID()));
    }

    public SellResult sellAllFromInventory(ServerPlayer player, boolean includeHotbar) {
        Inventory inv = player.getInventory();
        int startSlot = includeHotbar ? 0 : Inventory.SELECTION_SIZE;
        int endSlot = includeHotbar ? inv.getContainerSize() : Math.min(Inventory.INVENTORY_SIZE, inv.getContainerSize());
        Map<ShopItemDef, Integer> soldMap = new LinkedHashMap<>();
        List<Integer> slotsToClear = new ArrayList<>();
        long baseEarned = 0L;

        for (int i = startSlot; i < endSlot; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty() || stack.isEnchanted()) {
                continue;
            }
            ShopItemDef def = byItem.get(stack.getItem());
            if (def != null) {
                int count = stack.getCount();
                CropGrade grade = CropGrade.fromStack(stack);
                long stackUnit = Math.max(1L, Math.round(getEffectivePrice(def) * grade.priceMultiplier()));
                try {
                    baseEarned = Math.addExact(baseEarned, Math.multiplyExact(stackUnit, count));
                } catch (ArithmeticException e) {
                    player.sendSystemMessage(Component.literal("[상점] 계좌 잔액 한도 초과로 일괄 판매할 수 없습니다.")
                            .withStyle(ChatFormatting.RED));
                    return new SellResult(0, 0L);
                }
                slotsToClear.add(i);
                soldMap.merge(def, count, Integer::sum);
            }
        }

        if (soldMap.isEmpty()) {
            return new SellResult(0, 0L);
        }

        long totalEarned;
        try {
            totalEarned = applyGuildShopBonusExact(baseEarned, player);
        } catch (ArithmeticException e) {
            player.sendSystemMessage(Component.literal("[상점] 계좌 잔액 한도 초과로 일괄 판매할 수 없습니다.")
                    .withStyle(ChatFormatting.RED));
            return new SellResult(0, 0L);
        }

        int totalItems = 0;
        for (int count : soldMap.values()) {
            totalItems += count;
        }

        // Deposit BEFORE mutating inventory or volumes
        try {
            economy.deposit(player.getUUID(), player.getName().getString(), totalEarned, "SHOP_SELL_ALL:x" + totalItems);
        } catch (RuntimeException e) {
            SmpCoreMod.LOGGER.error("Shop sellAll deposit failed for {}", player.getName().getString(), e);
            player.sendSystemMessage(Component.literal("[상점] 입금에 실패하여 아이템을 보존했습니다. (잔액 한도 초과 또는 오류)")
                    .withStyle(ChatFormatting.RED));
            return new SellResult(0, 0L);
        }

        for (int slot : slotsToClear) {
            inv.getItem(slot).setCount(0);
        }
        incrementVolumes(soldMap);
        notifySaleHooks(player, totalItems, totalEarned);
        return new SellResult(totalItems, totalEarned);
    }

    public long estimateContainerValue(net.minecraft.world.Container container) {
        return estimateContainerValue(container, null);
    }

    public long estimateContainerValue(net.minecraft.world.Container container, ServerPlayer player) {
        long total = 0L;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.isEmpty() || stack.isEnchanted()) continue;
            ShopItemDef def = byItem.get(stack.getItem());
            if (def != null) {
                CropGrade grade = CropGrade.fromStack(stack);
                long unit = Math.max(1L, Math.round(getEffectivePrice(def) * grade.priceMultiplier()));
                try {
                    total = Math.addExact(total, Math.multiplyExact(unit, stack.getCount()));
                } catch (ArithmeticException e) {
                    return Long.MAX_VALUE;
                }
            }
        }
        return applyGuildShopBonusClamped(total, player);
    }

    public SellResult sellFromContainer(ServerPlayer player, net.minecraft.world.Container container) {
        Map<ShopItemDef, Integer> soldMap = new LinkedHashMap<>();
        List<Integer> slotsToClear = new ArrayList<>();
        long baseEarned = 0L;

        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.isEmpty() || stack.isEnchanted()) continue;
            ShopItemDef def = byItem.get(stack.getItem());
            if (def != null) {
                int count = stack.getCount();
                CropGrade grade = CropGrade.fromStack(stack);
                long unit = Math.max(1L, Math.round(getEffectivePrice(def) * grade.priceMultiplier()));
                try {
                    baseEarned = Math.addExact(baseEarned, Math.multiplyExact(unit, count));
                } catch (ArithmeticException e) {
                    player.sendSystemMessage(Component.literal("[상점] 계좌 잔액 한도 초과로 판매할 수 없습니다.")
                            .withStyle(ChatFormatting.RED));
                    return new SellResult(0, 0L);
                }
                slotsToClear.add(i);
                soldMap.merge(def, count, Integer::sum);
            }
        }

        if (soldMap.isEmpty()) {
            return new SellResult(0, 0L);
        }

        long totalEarned;
        try {
            totalEarned = applyGuildShopBonusExact(baseEarned, player);
        } catch (ArithmeticException e) {
            player.sendSystemMessage(Component.literal("[상점] 계좌 잔액 한도 초과로 판매할 수 없습니다.")
                    .withStyle(ChatFormatting.RED));
            return new SellResult(0, 0L);
        }

        int totalItems = 0;
        for (int count : soldMap.values()) {
            totalItems += count;
        }

        // Deposit BEFORE removing container items or incrementing volumes
        try {
            economy.deposit(player.getUUID(), player.getName().getString(), totalEarned, "SHOP_SELL_BOX:x" + totalItems);
        } catch (RuntimeException e) {
            SmpCoreMod.LOGGER.error("Shop sellFromContainer deposit failed for {}", player.getName().getString(), e);
            player.sendSystemMessage(Component.literal("[상점] 입금에 실패하여 아이템을 보존했습니다. (잔액 한도 초과 또는 오류)")
                    .withStyle(ChatFormatting.RED));
            return new SellResult(0, 0L);
        }

        for (int slot : slotsToClear) {
            container.setItem(slot, ItemStack.EMPTY);
        }
        incrementVolumes(soldMap);
        notifySaleHooks(player, totalItems, totalEarned);
        return new SellResult(totalItems, totalEarned);
    }

    private void incrementVolume(String itemId, int amount) {
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE shop_market_state SET cycle_volume = cycle_volume + ? WHERE item_id = ?")) {
                ps.setLong(1, amount);
                ps.setString(2, itemId);
                ps.executeUpdate();
            }
            return null;
        });
        marketStates.computeIfPresent(itemId, (k, v) ->
                new MarketPriceState(v.currentPrice(), v.previousPrice(), v.cycleVolume() + amount, v.specialty())
        );
    }

    private void incrementVolumes(Map<ShopItemDef, Integer> soldMap) {
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE shop_market_state SET cycle_volume = cycle_volume + ? WHERE item_id = ?")) {
                for (Map.Entry<ShopItemDef, Integer> entry : soldMap.entrySet()) {
                    ps.setLong(1, entry.getValue());
                    ps.setString(2, entry.getKey().id());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        });
        for (Map.Entry<ShopItemDef, Integer> entry : soldMap.entrySet()) {
            String itemId = entry.getKey().id();
            int amount = entry.getValue();
            marketStates.computeIfPresent(itemId, (k, v) ->
                    new MarketPriceState(v.currentPrice(), v.previousPrice(), v.cycleVolume() + amount, v.specialty())
            );
        }
    }
}
