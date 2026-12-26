package com.zero624.smpcore.codex;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class CodexService {
    public record MilestoneDef(String key, int percent, long rewardGold, String label) {}

    public static final List<MilestoneDef> MILESTONES = List.of(
            new MilestoneDef("milestone_25", 25, 2000L, "초급 수집 보상"),
            new MilestoneDef("milestone_50", 50, 5000L, "중급 수집 보상"),
            new MilestoneDef("milestone_100", 100, 15000L, "도감 완성 보상")
    );

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;

    private final List<CodexEntryDef> entries = new ArrayList<>();
    private final Map<Item, CodexEntryDef> byItem = new HashMap<>();
    private final Map<String, CodexEntryDef> byEntityId = new HashMap<>();

    private record InvScanState(Inventory inv, int timesChanged) {}

    private final Map<UUID, Set<String>> unlockedCache = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> claimedCache = new ConcurrentHashMap<>();
    private final Map<UUID, InvScanState> lastInvScan = new ConcurrentHashMap<>();

    public CodexService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
        registerDefaultEntries();
    }

    private void registerDefaultEntries() {
        // 농작물 (10)
        addItem("crop_wheat", "밀", CodexCategory.CROPS, Items.WHEAT, 80, 15);
        addItem("crop_carrot", "당근", CodexCategory.CROPS, Items.CARROT, 80, 15);
        addItem("crop_potato", "감자", CodexCategory.CROPS, Items.POTATO, 80, 15);
        addItem("crop_beetroot", "비트", CodexCategory.CROPS, Items.BEETROOT, 100, 20);
        addItem("crop_pumpkin", "호박", CodexCategory.CROPS, Items.PUMPKIN, 100, 20);
        addItem("crop_melon", "수박", CodexCategory.CROPS, Items.MELON_SLICE, 100, 20);
        addItem("crop_cocoa", "코코아 콩", CodexCategory.CROPS, Items.COCOA_BEANS, 120, 25);
        addItem("crop_nether_wart", "네더 사마귀", CodexCategory.CROPS, Items.NETHER_WART, 180, 35);
        addItem("crop_glow_berries", "발광 열매", CodexCategory.CROPS, Items.GLOW_BERRIES, 150, 30);
        addItem("crop_chorus_fruit", "후렴과", CodexCategory.CROPS, Items.CHORUS_FRUIT, 250, 50);

        // 어종 & 해양 (8)
        addItem("fish_cod", "생대구", CodexCategory.FISH, Items.COD, 100, 20);
        addItem("fish_salmon", "생연어", CodexCategory.FISH, Items.SALMON, 120, 25);
        addItem("fish_tropical", "열대어", CodexCategory.FISH, Items.TROPICAL_FISH, 200, 40);
        addItem("fish_puffer", "복어", CodexCategory.FISH, Items.PUFFERFISH, 180, 35);
        addItem("fish_nautilus", "앵무조개 껍데기", CodexCategory.FISH, Items.NAUTILUS_SHELL, 350, 60);
        addItem("fish_heart", "바다의 심장", CodexCategory.FISH, Items.HEART_OF_THE_SEA, 500, 100);
        addItem("fish_prismarine", "프리즈머린 조각", CodexCategory.FISH, Items.PRISMARINE_SHARD, 220, 40);
        addItem("fish_glow_ink", "발광 먹물 주머니", CodexCategory.FISH, Items.GLOW_INK_SAC, 160, 30);

        // 광물 & 보석 (9)
        addItem("ore_coal", "석탄", CodexCategory.MINERALS, Items.COAL, 80, 15);
        addItem("ore_copper", "구리 주괴", CodexCategory.MINERALS, Items.COPPER_INGOT, 100, 20);
        addItem("ore_iron", "철 주괴", CodexCategory.MINERALS, Items.IRON_INGOT, 120, 25);
        addItem("ore_gold", "금 주괴", CodexCategory.MINERALS, Items.GOLD_INGOT, 160, 30);
        addItem("ore_redstone", "레드스톤", CodexCategory.MINERALS, Items.REDSTONE, 120, 25);
        addItem("ore_lapis", "청금석", CodexCategory.MINERALS, Items.LAPIS_LAZULI, 140, 25);
        addItem("ore_diamond", "다이아몬드", CodexCategory.MINERALS, Items.DIAMOND, 300, 60);
        addItem("ore_emerald", "에메랄드", CodexCategory.MINERALS, Items.EMERALD, 220, 45);
        addItem("ore_netherite", "네더라이트 주괴", CodexCategory.MINERALS, Items.NETHERITE_INGOT, 800, 150);

        // 몬스터 사냥 (9)
        addEntity("mob_zombie", "좀비", CodexCategory.MONSTERS, Items.ROTTEN_FLESH, "minecraft:zombie", 100, 20);
        addEntity("mob_skeleton", "스켈레톤", CodexCategory.MONSTERS, Items.BONE, "minecraft:skeleton", 100, 20);
        addEntity("mob_creeper", "크리퍼", CodexCategory.MONSTERS, Items.GUNPOWDER, "minecraft:creeper", 140, 30);
        addEntity("mob_spider", "거미", CodexCategory.MONSTERS, Items.STRING, "minecraft:spider", 100, 20);
        addEntity("mob_enderman", "엔더맨", CodexCategory.MONSTERS, Items.ENDER_PEARL, "minecraft:enderman", 220, 45);
        addEntity("mob_blaze", "블레이즈", CodexCategory.MONSTERS, Items.BLAZE_ROD, "minecraft:blaze", 260, 55);
        addEntity("mob_witch", "마녀", CodexCategory.MONSTERS, Items.GLOWSTONE_DUST, "minecraft:witch", 240, 50);
        addEntity("mob_phantom", "팬텀", CodexCategory.MONSTERS, Items.PHANTOM_MEMBRANE, "minecraft:phantom", 220, 45);
        addEntity("mob_warden", "워든", CodexCategory.MONSTERS, Items.ECHO_SHARD, "minecraft:warden", 1500, 300);
    }

    private void addItem(String id, String name, CodexCategory cat, Item item, long gold, int xp) {
        CodexEntryDef def = CodexEntryDef.ofItem(id, name, cat, item, gold, xp);
        entries.add(def);
        byItem.put(item, def);
    }

    private void addOptionalItem(String id, String name, CodexCategory cat, String itemId, long gold, int xp) {
        BuiltInRegistries.ITEM.getOptional(Identifier.parse(itemId)).ifPresent(item -> {
            if (!byItem.containsKey(item)) {
                addItem(id, name, cat, item, gold, xp);
            }
        });
    }

    public void registerModdedEntries() {
        // Gone Fishing! rare fish codex entries
        addOptionalItem("gofish_rainy_bass", "빗물 농어", CodexCategory.FISH, "gofish:rainy_bass", 180, 35);
        addOptionalItem("gofish_thundering_bass", "뇌우 농어", CodexCategory.FISH, "gofish:thundering_bass", 280, 50);
        addOptionalItem("gofish_blizzard_bass", "눈보라 농어", CodexCategory.FISH, "gofish:blizzard_bass", 280, 50);
        addOptionalItem("gofish_basalt_bass", "현무암 농어", CodexCategory.FISH, "gofish:basalt_bass", 260, 45);
        addOptionalItem("gofish_magma_cod", "마그마 대구", CodexCategory.FISH, "gofish:magma_cod", 300, 55);
        addOptionalItem("gofish_soul_salmon", "영혼 연어", CodexCategory.FISH, "gofish:soul_salmon", 320, 60);
        addOptionalItem("gofish_ender_eel", "엔더 장어", CodexCategory.FISH, "gofish:ender_eel", 400, 75);
        addOptionalItem("gofish_lunarfish", "달빛 물고기", CodexCategory.FISH, "gofish:lunarfish", 420, 80);
        addOptionalItem("gofish_nebula_swordfish", "성운 황새치", CodexCategory.FISH, "gofish:nebula_swordfish", 650, 120);
        addOptionalItem("gofish_galaxy_starfish", "은하 불가사리", CodexCategory.FISH, "gofish:galaxy_starfish", 800, 150);
        addOptionalItem("gofish_golden_fish", "황금 물고기", CodexCategory.FISH, "gofish:golden_fish", 1000, 200);
        addOptionalItem("gofish_dragonfish", "드래곤 피쉬", CodexCategory.FISH, "gofish:dragonfish", 1200, 250);
    }

    private void addEntity(String id, String name, CodexCategory cat, Item icon, String entityId, long gold, int xp) {
        CodexEntryDef def = CodexEntryDef.ofEntity(id, name, cat, icon, entityId, gold, xp);
        entries.add(def);
        byEntityId.put(entityId, def);
    }

    public void registerEvents() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            UUID id = handler.getPlayer().getUUID();
            unlockedCache.remove(id);
            claimedCache.remove(id);
            lastInvScan.remove(id);
        });

        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, entity, killed, src) -> {
            if (entity instanceof ServerPlayer sp) {
                if (sp.isCreative() || sp.isSpectator()) return;
                String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(killed.getType()).toString();
                CodexEntryDef def = byEntityId.get(entityId);
                if (def != null) {
                    tryUnlock(sp, def);
                }
            }
        });
    }

    public void tick(MinecraftServer server) {
        // Scan player inventories every 40 ticks (2 seconds, staggered offset 13) for new codex items; skip unchanged inventories in O(1)
        if (server.getTickCount() % 40 != 13) return;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp.isCreative() || sp.isSpectator() || !sp.isAlive()) continue;
            UUID id = sp.getUUID();
            Inventory inv = sp.getInventory();
            int curChanges = inv.getTimesChanged();
            InvScanState prev = lastInvScan.get(id);
            if (prev != null && prev.inv() == inv && prev.timesChanged() == curChanges) {
                continue;
            }
            Set<String> unlocked = getUnlocked(id);
            if (unlocked.size() < entries.size()) {
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack stack = inv.getItem(i);
                    if (stack.isEmpty()) continue;
                    CodexEntryDef def = byItem.get(stack.getItem());
                    if (def != null && !unlocked.contains(def.id())) {
                        tryUnlock(sp, def);
                    }
                }
            }
            lastInvScan.put(id, new InvScanState(inv, inv.getTimesChanged()));
        }
    }

    public void tryUnlock(ServerPlayer player, CodexEntryDef def) {
        Set<String> unlocked = getUnlocked(player.getUUID());
        if (unlocked.contains(def.id())) {
            return;
        }

        // Single atomic transaction: insert codex entry + deposit gold reward (never desyncs cache or loses reward)
        boolean inserted;
        try {
            inserted = db.executeInTransaction(conn -> {
                long now = Instant.now().getEpochSecond();
                boolean newlyInserted;
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT OR IGNORE INTO codex_entries (uuid, entry_id, category, obtained_at)
                        VALUES (?, ?, ?, ?)
                        """)) {
                    ps.setString(1, player.getUUID().toString());
                    ps.setString(2, def.id());
                    ps.setString(3, def.category().name());
                    ps.setLong(4, now);
                    newlyInserted = ps.executeUpdate() > 0;
                }
                if (newlyInserted && def.rewardGold() > 0) {
                    economy.depositInTx(conn, player.getUUID(), player.getName().getString(), def.rewardGold(), "CODEX_UNLOCK:" + def.id());
                }
                return newlyInserted;
            });
        } catch (RuntimeException e) {
            SmpCoreMod.LOGGER.error("Failed to unlock codex entry {} for {}", def.id(), player.getName().getString(), e);
            return;
        }

        int beforePct = getCompletionPercent(player.getUUID());

        // Update cache only after DB commit succeeds
        unlocked.add(def.id());
        if (!inserted) {
            return;
        }

        player.giveExperiencePoints(def.rewardXp());
        if (SmpCoreMod.getGuilds() != null) {
            SmpCoreMod.getGuilds().onCodexUnlocked(player);
        }
        SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.3f);

        int pct = getCompletionPercent(player.getUUID());
        player.sendSystemMessage(Component.literal("✦ [도감 등록!] ")
                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                .append(Component.literal(def.displayName() + " ").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
                .append(Component.literal("최초 등록! +" + config.formatMoney(def.rewardGold()) + " / +" + def.rewardXp() + "XP ")
                        .withStyle(ChatFormatting.GREEN))
                .append(Component.literal("(전체 달성률 " + pct + "%)").withStyle(ChatFormatting.GRAY)));

        // Notify if a new milestone just became claimable
        Set<String> claimed = getClaimedMilestones(player.getUUID());
        for (MilestoneDef m : MILESTONES) {
            if (beforePct < m.percent() && pct >= m.percent() && !claimed.contains(m.key())) {
                Component claimBtn = Component.literal("[/codex 보상 수령]")
                        .withStyle(style -> style
                                .withColor(ChatFormatting.GREEN)
                                .withBold(true)
                                .withClickEvent(new ClickEvent.RunCommand("/codex"))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 도감을 열고 보상을 수령합니다"))));
                player.sendSystemMessage(Component.literal("✦ [도감 마일스톤 도달!] ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal(m.percent() + "% 달성 보상(" + config.formatMoney(m.rewardGold()) + ")을 수령할 수 있습니다! ")
                                .withStyle(ChatFormatting.YELLOW))
                        .append(claimBtn));
            }
        }
    }

    public Set<String> getUnlocked(UUID uuid) {
        return unlockedCache.computeIfAbsent(uuid, id -> db.execute(conn -> {
            Set<String> set = ConcurrentHashMap.newKeySet();
            try (PreparedStatement ps = conn.prepareStatement("SELECT entry_id FROM codex_entries WHERE uuid = ?")) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        set.add(rs.getString("entry_id"));
                    }
                }
            }
            return set;
        }));
    }

    public Set<String> getClaimedMilestones(UUID uuid) {
        return claimedCache.computeIfAbsent(uuid, id -> db.execute(conn -> {
            Set<String> set = ConcurrentHashMap.newKeySet();
            try (PreparedStatement ps = conn.prepareStatement("SELECT milestone_key FROM codex_milestones WHERE uuid = ?")) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        set.add(rs.getString("milestone_key"));
                    }
                }
            }
            return set;
        }));
    }

    public boolean claimMilestone(ServerPlayer player, MilestoneDef milestone) {
        int pct = getCompletionPercent(player.getUUID());
        if (pct < milestone.percent()) return false;

        // Single atomic transaction: record milestone claim + deposit reward
        boolean inserted;
        try {
            inserted = db.executeInTransaction(conn -> {
                long now = Instant.now().getEpochSecond();
                boolean newlyClaimed;
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT OR IGNORE INTO codex_milestones (uuid, milestone_key, claimed_at)
                        VALUES (?, ?, ?)
                        """)) {
                    ps.setString(1, player.getUUID().toString());
                    ps.setString(2, milestone.key());
                    ps.setLong(3, now);
                    newlyClaimed = ps.executeUpdate() > 0;
                }
                if (newlyClaimed && milestone.rewardGold() > 0) {
                    economy.depositInTx(conn, player.getUUID(), player.getName().getString(), milestone.rewardGold(), "CODEX_MILESTONE:" + milestone.key());
                }
                if (newlyClaimed) {
                    db.runAfterCommit(() -> claimedCache.computeIfPresent(player.getUUID(), (k, set) -> {
                        set.add(milestone.key());
                        return set;
                    }));
                }
                return newlyClaimed;
            });
        } catch (RuntimeException e) {
            SmpCoreMod.LOGGER.error("Failed to claim codex milestone {} for {}", milestone.key(), player.getName().getString(), e);
            player.sendSystemMessage(Component.literal("[도감] 마일스톤 보상 수령에 실패했습니다. (잔액 한도 초과 또는 오류)")
                    .withStyle(ChatFormatting.RED));
            return false;
        }

        if (!inserted) return false;

        SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 1.0f, 1.0f);
        player.sendSystemMessage(Component.literal("✦ [도감 마일스톤 달성!] ")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal(milestone.percent() + "% 보상 수령 (" + milestone.label() + "): +"
                        + config.formatMoney(milestone.rewardGold()))
                        .withStyle(ChatFormatting.YELLOW)));

        if (milestone.percent() == 100 && player.level().getServer() != null) {
            player.level().getServer().getPlayerList().broadcastSystemMessage(
                    Component.literal("[도감] " + player.getName().getString() + "님이 도감 100%를 달성했습니다! ★")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
                    false
            );
        }
        return true;
    }

    public int getActiveUnlockedCount(UUID uuid) {
        Set<String> unlocked = getUnlocked(uuid);
        int count = 0;
        for (CodexEntryDef def : entries) {
            if (unlocked.contains(def.id())) {
                count++;
            }
        }
        return count;
    }

    public int getCompletionPercent(UUID uuid) {
        if (entries.isEmpty()) return 0;
        int pct = (int) Math.floor((getActiveUnlockedCount(uuid) * 100.0) / entries.size());
        return Math.max(0, Math.min(100, pct));
    }

    public List<CodexEntryDef> getByCategory(CodexCategory category) {
        return entries.stream().filter(e -> e.category() == category).toList();
    }

    public int countClaimableMilestones(UUID uuid) {
        int pct = getCompletionPercent(uuid);
        Set<String> claimed = getClaimedMilestones(uuid);
        int count = 0;
        for (MilestoneDef m : MILESTONES) {
            if (pct >= m.percent() && !claimed.contains(m.key())) {
                count++;
            }
        }
        return count;
    }

    public record CodexProfileSummary(int unlockedCount, int totalEntries, int completionPercent, int claimedMilestones) {}

    public CodexProfileSummary getProfileSummary(UUID uuid) {
        Set<String> unlocked = unlockedCache.get(uuid);
        if (unlocked == null) {
            unlocked = db.execute(conn -> {
                Set<String> set = new HashSet<>();
                try (PreparedStatement ps = conn.prepareStatement("SELECT entry_id FROM codex_entries WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) set.add(rs.getString("entry_id"));
                    }
                }
                return set;
            });
        }
        int activeCount = 0;
        for (CodexEntryDef def : entries) {
            if (unlocked.contains(def.id())) activeCount++;
        }
        int total = entries.size();
        int pct = total > 0 ? Math.max(0, Math.min(100, (int) Math.floor((activeCount * 100.0) / total))) : 0;

        Set<String> claimed = claimedCache.get(uuid);
        int claimedCount;
        if (claimed != null) {
            claimedCount = claimed.size();
        } else {
            claimedCount = db.execute(conn -> {
                try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM codex_milestones WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next() ? rs.getInt(1) : 0;
                    }
                }
            });
        }
        return new CodexProfileSummary(activeCount, total, pct, claimedCount);
    }

    public int getTotalEntries() {
        return entries.size();
    }
}
