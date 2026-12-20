package com.zero624.smpcore.shop;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

public class DynamicShopService {
    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;
    private final Random random = new Random();

    private final List<ShopItemDef> catalog = new ArrayList<>();
    private final Map<Item, ShopItemDef> byItem = new LinkedHashMap<>();
    private final Map<String, ShopItemDef> byId = new LinkedHashMap<>();
    private final Map<String, MarketPriceState> marketStates = new ConcurrentHashMap<>();

    private long ticksUntilNextCycle;

    public record SellResult(int itemsSold, long totalEarned) {}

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
        // 농사 (Farming) — base prices buffed 1.2x
        add(Items.WHEAT, "밀", ShopCategory.FARMING, 10);
        add(Items.CARROT, "당근", ShopCategory.FARMING, 7);
        add(Items.POTATO, "감자", ShopCategory.FARMING, 7);
        add(Items.BEETROOT, "비트", ShopCategory.FARMING, 11);
        add(Items.SUGAR_CANE, "사탕수수", ShopCategory.FARMING, 6);
        add(Items.MELON_SLICE, "수박 조각", ShopCategory.FARMING, 5);
        add(Items.PUMPKIN, "호박", ShopCategory.FARMING, 17);
        add(Items.NETHER_WART, "네더 사마귀", ShopCategory.FARMING, 19);
        add(Items.COCOA_BEANS, "코코아 콩", ShopCategory.FARMING, 12);
        add(Items.SWEET_BERRIES, "달콤한 열매", ShopCategory.FARMING, 8);

        // 낚시 (Fishing)
        add(Items.COD, "생대구", ShopCategory.FISHING, 18);
        add(Items.SALMON, "생연어", ShopCategory.FISHING, 28);
        add(Items.TROPICAL_FISH, "열대어", ShopCategory.FISHING, 85);
        add(Items.PUFFERFISH, "복어", ShopCategory.FISHING, 50);
        add(Items.NAUTILUS_SHELL, "앵무조개 껍데기", ShopCategory.FISHING, 180);
        add(Items.INK_SAC, "먹물 주머니", ShopCategory.FISHING, 22);

        // 광물 (Mining)
        add(Items.COAL, "석탄", ShopCategory.MINING, 12);
        add(Items.COPPER_INGOT, "구리 주괴", ShopCategory.MINING, 15);
        add(Items.IRON_INGOT, "철 주괴", ShopCategory.MINING, 30);
        add(Items.GOLD_INGOT, "금 주괴", ShopCategory.MINING, 48);
        add(Items.REDSTONE, "레드스톤", ShopCategory.MINING, 10);
        add(Items.LAPIS_LAZULI, "청금석", ShopCategory.MINING, 14);
        add(Items.DIAMOND, "다이아몬드", ShopCategory.MINING, 220);
        add(Items.EMERALD, "에메랄드", ShopCategory.MINING, 90);

        // 전리품 (Mob Drops)
        add(Items.ROTTEN_FLESH, "썩은 살점", ShopCategory.MOB_DROPS, 5);
        add(Items.BONE, "뼈", ShopCategory.MOB_DROPS, 10);
        add(Items.STRING, "실", ShopCategory.MOB_DROPS, 9);
        add(Items.GUNPOWDER, "화약", ShopCategory.MOB_DROPS, 20);
        add(Items.ENDER_PEARL, "엔더 진주", ShopCategory.MOB_DROPS, 45);
        add(Items.BLAZE_ROD, "블레이즈 막대", ShopCategory.MOB_DROPS, 65);
        add(Items.SLIME_BALL, "슬라임볼", ShopCategory.MOB_DROPS, 24);
        add(Items.PHANTOM_MEMBRANE, "팬텀 막", ShopCategory.MOB_DROPS, 55);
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
        db.executeInTransaction(conn -> {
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
            boolean anySpecialty = loaded.values().stream().anyMatch(MarketPriceState::specialty);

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
                }
                marketStates.put(def.id(), state);
            }

            if (!anySpecialty && !catalog.isEmpty()) {
                pickInitialSpecialties(conn, now);
            }
            return null;
        });

        SmpCoreMod.LOGGER.info("Dynamic shop initialized with {} items.", catalog.size());
    }

    private void pickInitialSpecialties(java.sql.Connection conn, long now) throws java.sql.SQLException {
        List<ShopItemDef> shuffled = new ArrayList<>(catalog);
        Collections.shuffle(shuffled, random);
        int count = Math.min(Math.max(1, config.specialtyCount), shuffled.size());
        for (int i = 0; i < count; i++) {
            ShopItemDef def = shuffled.get(i);
            MarketPriceState prev = marketStates.get(def.id());
            MarketPriceState updated = new MarketPriceState(prev.currentPrice(), prev.previousPrice(), prev.cycleVolume(), true);
            marketStates.put(def.id(), updated);
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE shop_market_state SET is_specialty = 1, updated_at = ? WHERE item_id = ?")) {
                ps.setLong(1, now);
                ps.setString(2, def.id());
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
        List<ShopItemDef> specialties = new ArrayList<>(catalog);
        Collections.shuffle(specialties, random);
        int specCount = Math.min(Math.max(1, config.specialtyCount), specialties.size());
        List<String> specialtyIds = specialties.subList(0, specCount).stream().map(ShopItemDef::id).toList();

        db.executeInTransaction(conn -> {
            long now = Instant.now().getEpochSecond();

            for (ShopItemDef def : catalog) {
                MarketPriceState oldState = marketStates.getOrDefault(
                        def.id(),
                        new MarketPriceState(def.basePrice(), def.basePrice(), 0L, false)
                );

                // Record cycle volume history for Phase 4 Stock System
                if (oldState.cycleVolume() > 0) {
                    try (PreparedStatement hist = conn.prepareStatement("""
                            INSERT INTO shop_volume_history (item_id, category, volume, avg_price, cycle_timestamp)
                            VALUES (?, ?, ?, ?, ?)
                            """)) {
                        hist.setString(1, def.id());
                        hist.setString(2, def.category().name());
                        hist.setLong(3, oldState.cycleVolume());
                        hist.setLong(4, oldState.effectivePrice(config.specialtyMultiplier));
                        hist.setLong(5, now);
                        hist.executeUpdate();
                    }
                }

                // Mean reversion + volume supply pressure + random market fluctuation
                double reverted = oldState.currentPrice() * 0.70 + def.basePrice() * 0.30;
                double volumeFactor = Math.max(0.75, 1.0 - (oldState.cycleVolume() * config.volumePressureFactor));
                double noise = 1.0 + ((random.nextDouble() * 2.0) - 1.0) * config.maxRandomFluctuation;
                long rawNext = Math.round(reverted * volumeFactor * noise);
                long nextPrice = Math.max(def.minPrice(), Math.min(def.maxPrice(), rawNext));

                boolean isSpec = specialtyIds.contains(def.id());
                MarketPriceState nextState = new MarketPriceState(nextPrice, oldState.currentPrice(), 0L, isSpec);
                marketStates.put(def.id(), nextState);

                try (PreparedStatement upd = conn.prepareStatement("""
                        UPDATE shop_market_state
                        SET current_price = ?, previous_price = ?, cycle_volume = 0, is_specialty = ?, updated_at = ?
                        WHERE item_id = ?
                        """)) {
                    upd.setLong(1, nextState.currentPrice());
                    upd.setLong(2, nextState.previousPrice());
                    upd.setInt(3, isSpec ? 1 : 0);
                    upd.setLong(4, now);
                    upd.setString(5, def.id());
                    upd.executeUpdate();
                }
            }
            return null;
        });

        ticksUntilNextCycle = cycleTicks();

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
            Component msg = Component.literal("[시세 상점] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("시세가 갱신되었습니다! ").withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal("★ 특산물(1.5배): ").withStyle(ChatFormatting.AQUA))
                    .append(Component.literal(specNames.toString()).withStyle(ChatFormatting.WHITE));
            server.getPlayerList().broadcastSystemMessage(msg, false);
        }
    }

    public List<ShopItemDef> getItemsByCategory(ShopCategory category) {
        return catalog.stream().filter(d -> d.category() == category).toList();
    }

    public List<ShopItemDef> getSpecialties() {
        return catalog.stream().filter(d -> getState(d).specialty()).toList();
    }

    public MarketPriceState getState(ShopItemDef def) {
        return marketStates.getOrDefault(def.id(), new MarketPriceState(def.basePrice(), def.basePrice(), 0L, false));
    }

    public long getEffectivePrice(ShopItemDef def) {
        return getState(def).effectivePrice(config.specialtyMultiplier);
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
        int removed = 0;
        long unitPrice = getEffectivePrice(def);
        long earned = 0L;

        for (int i = 0; i < inv.getContainerSize() && remaining > 0; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.is(def.item()) && !stack.isEnchanted()) {
                int take = Math.min(stack.getCount(), remaining);
                CropGrade grade = CropGrade.fromStack(stack);
                long stackUnit = Math.max(1L, Math.round(unitPrice * grade.priceMultiplier()));
                earned += stackUnit * take;
                stack.shrink(take);
                removed += take;
                remaining -= take;
            }
        }

        if (removed <= 0) {
            return new SellResult(0, 0L);
        }

        economy.deposit(player.getUUID(), player.getName().getString(), earned, "SHOP_SELL:" + def.id() + "x" + removed);
        incrementVolume(def.id(), removed);
        return new SellResult(removed, earned);
    }

    public SellResult sellAllFromInventory(ServerPlayer player) {
        Inventory inv = player.getInventory();
        Map<ShopItemDef, Integer> soldMap = new LinkedHashMap<>();
        long totalEarned = 0L;

        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty() || stack.isEnchanted()) {
                continue;
            }
            ShopItemDef def = byItem.get(stack.getItem());
            if (def != null) {
                int count = stack.getCount();
                CropGrade grade = CropGrade.fromStack(stack);
                long stackUnit = Math.max(1L, Math.round(getEffectivePrice(def) * grade.priceMultiplier()));
                totalEarned += stackUnit * count;
                stack.setCount(0);
                soldMap.merge(def, count, Integer::sum);
            }
        }

        if (soldMap.isEmpty()) {
            return new SellResult(0, 0L);
        }

        int totalItems = 0;
        for (Map.Entry<ShopItemDef, Integer> entry : soldMap.entrySet()) {
            ShopItemDef def = entry.getKey();
            int count = entry.getValue();
            totalItems += count;
            incrementVolume(def.id(), count);
        }

        economy.deposit(player.getUUID(), player.getName().getString(), totalEarned, "SHOP_SELL_ALL:x" + totalItems);
        return new SellResult(totalItems, totalEarned);
    }

    public long estimateContainerValue(net.minecraft.world.Container container) {
        long total = 0L;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.isEmpty() || stack.isEnchanted()) continue;
            ShopItemDef def = byItem.get(stack.getItem());
            if (def != null) {
                CropGrade grade = CropGrade.fromStack(stack);
                long unit = Math.max(1L, Math.round(getEffectivePrice(def) * grade.priceMultiplier()));
                total += unit * stack.getCount();
            }
        }
        return total;
    }

    public SellResult sellFromContainer(ServerPlayer player, net.minecraft.world.Container container) {
        Map<ShopItemDef, Integer> soldMap = new LinkedHashMap<>();
        long totalEarned = 0L;

        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.isEmpty() || stack.isEnchanted()) continue;
            ShopItemDef def = byItem.get(stack.getItem());
            if (def != null) {
                int count = stack.getCount();
                CropGrade grade = CropGrade.fromStack(stack);
                long unit = Math.max(1L, Math.round(getEffectivePrice(def) * grade.priceMultiplier()));
                totalEarned += unit * count;
                container.setItem(i, ItemStack.EMPTY);
                soldMap.merge(def, count, Integer::sum);
            }
        }

        if (soldMap.isEmpty()) {
            return new SellResult(0, 0L);
        }

        int totalItems = 0;
        for (Map.Entry<ShopItemDef, Integer> entry : soldMap.entrySet()) {
            totalItems += entry.getValue();
            incrementVolume(entry.getKey().id(), entry.getValue());
        }

        economy.deposit(player.getUUID(), player.getName().getString(), totalEarned, "SHOP_SELL_BOX:x" + totalItems);
        return new SellResult(totalItems, totalEarned);
    }

    private void incrementVolume(String itemId, int amount) {
        marketStates.computeIfPresent(itemId, (k, v) ->
                new MarketPriceState(v.currentPrice(), v.previousPrice(), v.cycleVolume() + amount, v.specialty())
        );
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE shop_market_state SET cycle_volume = cycle_volume + ? WHERE item_id = ?")) {
                ps.setLong(1, amount);
                ps.setString(2, itemId);
                ps.executeUpdate();
            }
            return null;
        });
    }
}
