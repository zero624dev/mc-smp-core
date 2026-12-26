package com.zero624.smpcore.quest;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.SoundHelper;
import com.zero624.smpcore.util.XpHelper;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.piglin.AbstractPiglin;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class QuestService {
    public static final int SLOTS_PER_TYPE = 3;
    private static final ZoneId SERVER_ZONE = ZoneId.of("Asia/Seoul");

    public static class PlayerQuestSlot {
        public final QuestSlotType slotType;
        public final int slotIndex;
        public final QuestDef def;
        public long progress;
        public final long target;
        public final long rewardGold;
        public final int rewardXp;
        public boolean claimed;
        public final long expiresAt;
        public boolean rerolled;
        public boolean dirty;

        public PlayerQuestSlot(QuestSlotType slotType, int slotIndex, QuestDef def, long progress, long target,
                               long rewardGold, int rewardXp, boolean claimed, long expiresAt, boolean rerolled) {
            this.slotType = slotType;
            this.slotIndex = slotIndex;
            this.def = def;
            this.progress = progress;
            this.target = target;
            this.rewardGold = rewardGold;
            this.rewardXp = rewardXp;
            this.claimed = claimed;
            this.expiresAt = expiresAt;
            this.rerolled = rerolled;
            this.dirty = false;
        }

        public boolean isCompleted() {
            return progress >= target;
        }

        public boolean isClaimable() {
            return isCompleted() && !claimed;
        }
    }

    private record DimPos(String dim, BlockPos pos) {}

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;
    private final Random random = new Random();

    private final Map<UUID, Map<String, PlayerQuestSlot>> cache = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> lastXpTotals = new HashMap<>();
    private final Set<DimPos> recentlyPlacedBlocks = ConcurrentHashMap.newKeySet();
    private long tickCounter = 0L;

    public QuestService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
    }

    private static String slotKey(QuestSlotType type, int index) {
        return type.name() + ":" + index;
    }

    private long nextShortExpiry(long now) {
        int minMin = Math.max(15, config.questShortMinMinutes);
        int maxMin = Math.max(minMin, config.questShortMaxMinutes);
        int mins = minMin + (maxMin > minMin ? random.nextInt(maxMin - minMin + 1) : 0);
        return now + mins * 60L;
    }

    private long nextDailyExpiry(long now) {
        LocalDate tomorrow = Instant.ofEpochSecond(now).atZone(SERVER_ZONE).toLocalDate().plusDays(1);
        return tomorrow.atStartOfDay(SERVER_ZONE).toEpochSecond();
    }

    public String currentDayKey() {
        return LocalDate.now(SERVER_ZONE).toString();
    }

    public void syncXpBaseline(ServerPlayer player) {
        if (player != null) {
            lastXpTotals.put(player.getUUID(), XpHelper.getTotalXpPoints(player));
        }
    }

    public void onPlayerJoin(ServerPlayer player) {
        lastXpTotals.put(player.getUUID(), XpHelper.getTotalXpPoints(player));
        ensurePlayerQuests(player.getUUID());
    }

    public void onPlayerDisconnect(UUID uuid) {
        flushPlayer(uuid);
        cache.remove(uuid);
        lastXpTotals.remove(uuid);
    }

    private record DirtySlotEntry(UUID uuid, PlayerQuestSlot slot) {}

    private static final String UPSERT_SLOT_SQL = """
            INSERT INTO player_quests
            (uuid, slot_type, slot_index, quest_id, progress, target, reward_gold, reward_xp, claimed, expires_at, rerolled)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(uuid, slot_type, slot_index) DO UPDATE SET
                quest_id = excluded.quest_id,
                progress = excluded.progress,
                target = excluded.target,
                reward_gold = excluded.reward_gold,
                reward_xp = excluded.reward_xp,
                claimed = excluded.claimed,
                expires_at = excluded.expires_at,
                rerolled = excluded.rerolled
            """;

    public void flushAll() {
        List<DirtySlotEntry> dirtyEntries = new ArrayList<>();
        for (Map.Entry<UUID, Map<String, PlayerQuestSlot>> entry : cache.entrySet()) {
            UUID uuid = entry.getKey();
            for (PlayerQuestSlot s : entry.getValue().values()) {
                if (s.dirty) {
                    dirtyEntries.add(new DirtySlotEntry(uuid, s));
                }
            }
        }
        if (dirtyEntries.isEmpty()) return;

        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(UPSERT_SLOT_SQL)) {
                for (DirtySlotEntry d : dirtyEntries) {
                    bindSlotParams(ps, d.uuid(), d.slot());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            db.runAfterCommit(() -> {
                for (DirtySlotEntry d : dirtyEntries) {
                    d.slot().dirty = false;
                }
            });
            return null;
        });
    }

    public void flushPlayer(UUID uuid) {
        Map<String, PlayerQuestSlot> map = cache.get(uuid);
        if (map == null) return;
        List<PlayerQuestSlot> dirtySlots = new ArrayList<>();
        for (PlayerQuestSlot s : map.values()) {
            if (s.dirty) dirtySlots.add(s);
        }
        if (dirtySlots.isEmpty()) return;
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(UPSERT_SLOT_SQL)) {
                for (PlayerQuestSlot s : dirtySlots) {
                    bindSlotParams(ps, uuid, s);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            db.runAfterCommit(() -> {
                for (PlayerQuestSlot s : dirtySlots) {
                    s.dirty = false;
                }
            });
            return null;
        });
    }

    public List<PlayerQuestSlot> getQuestsFor(UUID uuid, QuestSlotType type) {
        Map<String, PlayerQuestSlot> map = ensurePlayerQuests(uuid);
        List<PlayerQuestSlot> out = new ArrayList<>(SLOTS_PER_TYPE);
        for (int i = 0; i < SLOTS_PER_TYPE; i++) {
            PlayerQuestSlot slot = map.get(slotKey(type, i));
            if (slot != null) out.add(slot);
        }
        return out;
    }

    public int countClaimable(UUID uuid) {
        Map<String, PlayerQuestSlot> map = ensurePlayerQuests(uuid);
        int count = 0;
        for (PlayerQuestSlot s : map.values()) {
            if (s.isClaimable()) count++;
        }
        return count;
    }

    public Map<String, PlayerQuestSlot> ensurePlayerQuests(UUID uuid) {
        long now = Instant.now().getEpochSecond();
        Map<String, PlayerQuestSlot> map = cache.computeIfAbsent(uuid, this::loadFromDb);

        boolean needShortRefresh = false;
        boolean needDailyRefresh = false;
        for (int i = 0; i < SLOTS_PER_TYPE; i++) {
            PlayerQuestSlot s = map.get(slotKey(QuestSlotType.SHORT, i));
            if (s == null || now >= s.expiresAt) {
                needShortRefresh = true;
                break;
            }
        }
        for (int i = 0; i < SLOTS_PER_TYPE; i++) {
            PlayerQuestSlot s = map.get(slotKey(QuestSlotType.DAILY, i));
            if (s == null || now >= s.expiresAt) {
                needDailyRefresh = true;
                break;
            }
        }

        if (needShortRefresh || needDailyRefresh) {
            final boolean doShort = needShortRefresh;
            final boolean doDaily = needDailyRefresh;
            db.executeInTransaction(conn -> {
                if (doShort) {
                    long exp = nextShortExpiry(now);
                    rollFreshBatchInTx(conn, uuid, map, QuestSlotType.SHORT, exp);
                }
                if (doDaily) {
                    long exp = nextDailyExpiry(now);
                    rollFreshBatchInTx(conn, uuid, map, QuestSlotType.DAILY, exp);
                }
                return null;
            });
        }
        return map;
    }

    private Map<String, PlayerQuestSlot> loadFromDb(UUID uuid) {
        Map<String, PlayerQuestSlot> map = new ConcurrentHashMap<>();
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT slot_type, slot_index, quest_id, progress, target, reward_gold, reward_xp, claimed, expires_at, rerolled
                    FROM player_quests WHERE uuid = ?
                    """)) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        QuestSlotType type = "DAILY".equalsIgnoreCase(rs.getString("slot_type"))
                                ? QuestSlotType.DAILY : QuestSlotType.SHORT;
                        int idx = rs.getInt("slot_index");
                        QuestDef def = QuestDef.byId(rs.getString("quest_id"));
                        if (def == null) continue;
                        PlayerQuestSlot slot = new PlayerQuestSlot(
                                type, idx, def,
                                rs.getLong("progress"),
                                rs.getLong("target"),
                                rs.getLong("reward_gold"),
                                rs.getInt("reward_xp"),
                                rs.getInt("claimed") == 1,
                                rs.getLong("expires_at"),
                                rs.getInt("rerolled") == 1
                        );
                        map.put(slotKey(type, idx), slot);
                    }
                }
            }
            return null;
        });
        return map;
    }

    private void rollFreshBatchInTx(Connection conn, UUID uuid, Map<String, PlayerQuestSlot> map,
                                    QuestSlotType type, long expiresAt) throws SQLException {
        List<QuestDef> pool = new ArrayList<>(QuestDef.poolFor(type));
        Collections.shuffle(pool, random);

        // Avoid repeating same QuestAction across the 3 slots
        Set<QuestAction> usedActions = new HashSet<>();
        List<QuestDef> picked = new ArrayList<>(SLOTS_PER_TYPE);
        for (QuestDef d : pool) {
            if (picked.size() >= SLOTS_PER_TYPE) break;
            if (usedActions.add(d.action())) {
                picked.add(d);
            }
        }
        for (int i = 0; i < picked.size(); i++) {
            QuestDef def = picked.get(i);
            PlayerQuestSlot slot = new PlayerQuestSlot(
                    type, i, def, 0L, def.target(), def.rewardGold(), def.rewardXp(), false, expiresAt, false);
            upsertSlotInTx(conn, uuid, slot);
            map.put(slotKey(type, i), slot);
        }
    }

    private static void bindSlotParams(PreparedStatement ps, UUID uuid, PlayerQuestSlot s) throws SQLException {
        ps.setString(1, uuid.toString());
        ps.setString(2, s.slotType.name());
        ps.setInt(3, s.slotIndex);
        ps.setString(4, s.def.id());
        ps.setLong(5, s.progress);
        ps.setLong(6, s.target);
        ps.setLong(7, s.rewardGold);
        ps.setInt(8, s.rewardXp);
        ps.setInt(9, s.claimed ? 1 : 0);
        ps.setLong(10, s.expiresAt);
        ps.setInt(11, s.rerolled ? 1 : 0);
    }

    private void upsertSlotInTx(Connection conn, UUID uuid, PlayerQuestSlot s) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SLOT_SQL)) {
            bindSlotParams(ps, uuid, s);
            ps.executeUpdate();
        }
    }

    public record ClaimResult(boolean success, long goldPaid, int xpPaid, boolean dailyBonusTriggered, long dailyBonusGold) {}

    public ClaimResult claimReward(ServerPlayer player, QuestSlotType type, int slotIndex, String expectedQuestId) {
        UUID uuid = player.getUUID();
        Map<String, PlayerQuestSlot> map = ensurePlayerQuests(uuid);
        PlayerQuestSlot slot = map.get(slotKey(type, slotIndex));
        if (slot == null || !slot.isClaimable()) {
            return new ClaimResult(false, 0L, 0, false, 0L);
        }
        if (expectedQuestId != null && !expectedQuestId.equals(slot.def.id())) {
            return new ClaimResult(false, 0L, 0, false, 0L);
        }

        double buffMult = (SmpCoreMod.getServerGoals() != null)
                ? SmpCoreMod.getServerGoals().getQuestRewardMultiplier()
                : 1.0;
        long finalGold = Math.round(slot.rewardGold * buffMult);
        int finalXp = slot.rewardXp;

        boolean triggerDailyBonus = false;
        long bonusGold = 0L;
        if (type == QuestSlotType.DAILY && config.questDailyAllClearBonus > 0L) {
            boolean allDailyDone = true;
            for (int i = 0; i < SLOTS_PER_TYPE; i++) {
                PlayerQuestSlot d = map.get(slotKey(QuestSlotType.DAILY, i));
                if (d == null) { allDailyDone = false; break; }
                if (i == slotIndex) continue;
                if (!d.claimed) { allDailyDone = false; break; }
            }
            if (allDailyDone) {
                String dayKey = currentDayKey();
                if (!hasClaimedDailyBonus(uuid, dayKey)) {
                    triggerDailyBonus = true;
                    bonusGold = config.questDailyAllClearBonus;
                }
            }
        }

        final boolean payBonus = triggerDailyBonus;
        final long payBonusAmt = bonusGold;
        final String dayKey = currentDayKey();

        try {
            db.executeInTransaction(conn -> {
                PlayerQuestSlot claimedSnapshot = new PlayerQuestSlot(
                        slot.slotType, slot.slotIndex, slot.def, slot.progress, slot.target,
                        slot.rewardGold, slot.rewardXp, true, slot.expiresAt, slot.rerolled);
                upsertSlotInTx(conn, uuid, claimedSnapshot);
                if (finalGold > 0L) {
                    economy.depositInTx(conn, uuid, player.getName().getString(), finalGold, "QUEST_REWARD:" + slot.def.id());
                }
                if (payBonus && payBonusAmt > 0L) {
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO player_quest_daily_bonus (uuid, day_key, claimed_at)
                            VALUES (?, ?, ?)
                            ON CONFLICT(uuid) DO UPDATE SET day_key = excluded.day_key, claimed_at = excluded.claimed_at
                            """)) {
                        ps.setString(1, uuid.toString());
                        ps.setString(2, dayKey);
                        ps.setLong(3, Instant.now().getEpochSecond());
                        ps.executeUpdate();
                    }
                    economy.depositInTx(conn, uuid, player.getName().getString(), payBonusAmt, "QUEST_DAILY_ALL_CLEAR:" + dayKey);
                }
                db.runAfterCommit(() -> {
                    slot.claimed = true;
                    slot.dirty = false;
                });
                return null;
            });
        } catch (ArithmeticException e) {
            player.sendSystemMessage(Component.literal("[퀘스트] 계좌 잔액 한도 초과로 보상을 수령할 수 없습니다.")
                    .withStyle(ChatFormatting.RED));
            return new ClaimResult(false, 0L, 0, false, 0L);
        }

        if (finalXp > 0) {
            player.giveExperiencePoints(finalXp);
            // Prevent quest XP reward from counting toward XP quests or ACT_XP server goals
            syncXpBaseline(player);
            if (SmpCoreMod.getServerGoals() != null) {
                SmpCoreMod.getServerGoals().syncXpBaseline(player);
            }
        }
        long totalQuestGold = finalGold + (triggerDailyBonus ? bonusGold : 0L);
        if (SmpCoreMod.getGuilds() != null) {
            if (totalQuestGold > 0L) {
                SmpCoreMod.getGuilds().distributeActivityBonus(
                        player.level().getServer(),
                        player.getUUID(),
                        player.getName().getString(),
                        null,
                        totalQuestGold,
                        com.zero624.smpcore.guild.GuildService.BonusSource.QUEST
                );
            }
            SmpCoreMod.getGuilds().onQuestClaimedForGuild(player, slot.slotType, triggerDailyBonus);
        }
        return new ClaimResult(true, finalGold, finalXp, triggerDailyBonus, bonusGold);
    }

    public record QuestProfileSummary(int dailyClaimed, int shortClaimed, boolean dailyAllClearedToday) {}

    public QuestProfileSummary getProfileSummary(UUID uuid) {
        long now = Instant.now().getEpochSecond();
        String today = currentDayKey();
        boolean allClearedToday = hasClaimedDailyBonus(uuid, today);

        Map<String, PlayerQuestSlot> cached = cache.get(uuid);
        if (cached != null) {
            int dailyClaimed = 0;
            int shortClaimed = 0;
            for (PlayerQuestSlot s : cached.values()) {
                if (s.expiresAt > now && s.claimed) {
                    if (s.slotType == QuestSlotType.DAILY) dailyClaimed++;
                    else if (s.slotType == QuestSlotType.SHORT) shortClaimed++;
                }
            }
            return new QuestProfileSummary(dailyClaimed, shortClaimed, allClearedToday);
        }

        return db.execute(conn -> {
            int dailyClaimed = 0;
            int shortClaimed = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT slot_type, claimed, expires_at FROM player_quests WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        if (rs.getLong("expires_at") > now && rs.getInt("claimed") == 1) {
                            String st = rs.getString("slot_type");
                            if (QuestSlotType.DAILY.name().equals(st)) dailyClaimed++;
                            else if (QuestSlotType.SHORT.name().equals(st)) shortClaimed++;
                        }
                    }
                }
            }
            return new QuestProfileSummary(dailyClaimed, shortClaimed, allClearedToday);
        });
    }

    private boolean hasClaimedDailyBonus(UUID uuid, String dayKey) {
        return db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT day_key FROM player_quest_daily_bonus WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() && dayKey.equals(rs.getString("day_key"));
                }
            }
        });
    }

    public enum RerollStatus { SUCCESS, ALREADY_COMPLETED, ALREADY_REROLLED, INSUFFICIENT_FUNDS, EXPIRED_STALE }

    public RerollStatus rerollQuest(ServerPlayer player, QuestSlotType type, int slotIndex, String expectedQuestId) {
        UUID uuid = player.getUUID();
        Map<String, PlayerQuestSlot> map = ensurePlayerQuests(uuid);
        PlayerQuestSlot current = map.get(slotKey(type, slotIndex));
        if (current == null || current.isCompleted() || current.claimed) {
            return RerollStatus.ALREADY_COMPLETED;
        }
        if (expectedQuestId != null && !expectedQuestId.equals(current.def.id())) {
            return RerollStatus.EXPIRED_STALE;
        }
        if (current.rerolled) {
            return RerollStatus.ALREADY_REROLLED;
        }
        long cost = (type == QuestSlotType.SHORT) ? config.questShortRerollCost : config.questDailyRerollCost;

        Set<String> activeIds = new HashSet<>();
        Set<QuestAction> activeActions = new HashSet<>();
        for (int i = 0; i < SLOTS_PER_TYPE; i++) {
            PlayerQuestSlot s = map.get(slotKey(type, i));
            if (s != null) {
                activeIds.add(s.def.id());
                if (i != slotIndex) activeActions.add(s.def.action());
            }
        }
        List<QuestDef> candidates = new ArrayList<>();
        for (QuestDef d : QuestDef.poolFor(type)) {
            if (!activeIds.contains(d.id()) && !activeActions.contains(d.action())) {
                candidates.add(d);
            }
        }
        if (candidates.isEmpty()) {
            candidates.addAll(QuestDef.poolFor(type));
        }
        QuestDef replacement = candidates.get(random.nextInt(candidates.size()));

        return db.executeInTransaction(conn -> {
            if (cost > 0L) {
                boolean paid = economy.withdrawInTx(conn, uuid, player.getName().getString(), cost,
                        "QUEST_REROLL:" + type.name());
                if (!paid) return RerollStatus.INSUFFICIENT_FUNDS;
            }
            PlayerQuestSlot next = new PlayerQuestSlot(
                    type, slotIndex, replacement, 0L, replacement.target(),
                    replacement.rewardGold(), replacement.rewardXp(), false, current.expiresAt, true);
            upsertSlotInTx(conn, uuid, next);
            db.runAfterCommit(() -> map.put(slotKey(type, slotIndex), next));
            return RerollStatus.SUCCESS;
        });
    }

    public void registerEvents() {
        // Track player-placed blocks to prevent place-and-break ore/log quest exploits
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (level.isClientSide() || !(player instanceof ServerPlayer sp) || sp.isCreative()) {
                return InteractionResult.PASS;
            }
            ItemStack held = sp.getItemInHand(hand);
            if (held.getItem() instanceof BlockItem) {
                if (recentlyPlacedBlocks.size() > 8000) {
                    recentlyPlacedBlocks.clear();
                }
                BlockPos clickedPos = hitResult.getBlockPos();
                BlockPos placePos = level.getBlockState(clickedPos).canBeReplaced()
                        ? clickedPos
                        : clickedPos.relative(hitResult.getDirection());
                recentlyPlacedBlocks.add(new DimPos(level.dimension().identifier().toString(), placePos.immutable()));
            }
            return InteractionResult.PASS;
        });

        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (!(player instanceof ServerPlayer sp) || sp.isCreative() || sp.isSpectator()) return;
            DimPos dp = new DimPos(level.dimension().identifier().toString(), pos);
            boolean playerPlaced = recentlyPlacedBlocks.remove(dp);

            if (!playerPlaced) {
                if (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)) {
                    recordProgress(sp, QuestAction.MINE_COAL, 1L);
                    recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
                } else if (state.is(BlockTags.IRON_ORES)) {
                    recordProgress(sp, QuestAction.MINE_IRON, 1L);
                    recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
                } else if (state.is(BlockTags.COPPER_ORES)) {
                    recordProgress(sp, QuestAction.MINE_COPPER, 1L);
                    recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
                } else if (state.is(BlockTags.GOLD_ORES)) {
                    recordProgress(sp, QuestAction.MINE_GOLD, 1L);
                    recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
                } else if (state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DEEPSLATE_REDSTONE_ORE)
                        || state.is(Blocks.LAPIS_ORE) || state.is(Blocks.DEEPSLATE_LAPIS_ORE)) {
                    recordProgress(sp, QuestAction.MINE_REDSTONE_LAPIS, 1L);
                    recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
                } else if (state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)) {
                    recordProgress(sp, QuestAction.MINE_DIAMOND, 1L);
                    recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
                } else if (state.is(Blocks.NETHER_QUARTZ_ORE)) {
                    recordProgress(sp, QuestAction.MINE_QUARTZ, 1L);
                    recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
                } else if (state.is(Blocks.EMERALD_ORE) || state.is(Blocks.DEEPSLATE_EMERALD_ORE)
                        || state.is(Blocks.ANCIENT_DEBRIS)) {
                    recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
                } else if (state.is(BlockTags.BASE_STONE_OVERWORLD)) {
                    recordProgress(sp, QuestAction.MINE_STONE, 1L);
                } else if (state.is(BlockTags.LOGS)) {
                    recordProgress(sp, QuestAction.CHOP_LOGS, 1L);
                }
            }

            onMatureCropBroken(sp, state);
        });

        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, entity, killed, src) -> {
            if (!(entity instanceof ServerPlayer sp) || sp.isCreative() || sp.isSpectator()) return;
            if (killed instanceof LivingEntity living && living instanceof Enemy) {
                recordProgress(sp, QuestAction.KILL_ANY_HOSTILE, 1L);
            }
            String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(killed.getType()).toString();
            if (killed instanceof Zombie) {
                recordProgress(sp, QuestAction.KILL_ZOMBIE, 1L);
                recordProgress(sp, QuestAction.KILL_UNDEAD, 1L);
                if ("minecraft:zombified_piglin".equals(entityId)) {
                    recordProgress(sp, QuestAction.KILL_NETHER_MOB, 1L);
                }
            } else if (killed instanceof WitherSkeleton) {
                recordProgress(sp, QuestAction.KILL_SKELETON, 1L);
                recordProgress(sp, QuestAction.KILL_UNDEAD, 1L);
                recordProgress(sp, QuestAction.KILL_NETHER_MOB, 1L);
            } else if (killed instanceof AbstractSkeleton) {
                recordProgress(sp, QuestAction.KILL_SKELETON, 1L);
                recordProgress(sp, QuestAction.KILL_UNDEAD, 1L);
            } else if (killed instanceof Creeper) {
                recordProgress(sp, QuestAction.KILL_CREEPER, 1L);
            } else if (killed instanceof Spider) {
                recordProgress(sp, QuestAction.KILL_SPIDER, 1L);
            } else if (killed instanceof Enderman) {
                recordProgress(sp, QuestAction.KILL_ENDERMAN, 1L);
            } else if (killed instanceof Blaze) {
                recordProgress(sp, QuestAction.KILL_BLAZE, 1L);
                recordProgress(sp, QuestAction.KILL_NETHER_MOB, 1L);
            } else if (killed instanceof Ghast || killed instanceof AbstractPiglin
                    || "minecraft:magma_cube".equals(entityId)
                    || "minecraft:hoglin".equals(entityId)
                    || "minecraft:zoglin".equals(entityId)) {
                recordProgress(sp, QuestAction.KILL_NETHER_MOB, 1L);
            }
        });
    }

    public void onMatureCropBroken(ServerPlayer sp, BlockState state) {
        if (state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state)) {
            recordProgress(sp, QuestAction.HARVEST_ANY_CROP, 1L);
            if (state.is(Blocks.WHEAT)) {
                recordProgress(sp, QuestAction.HARVEST_WHEAT, 1L);
            } else if (state.is(Blocks.CARROTS) || state.is(Blocks.POTATOES) || state.is(Blocks.BEETROOTS)) {
                recordProgress(sp, QuestAction.HARVEST_ROOT_CROPS, 1L);
            }
        } else if (state.getBlock() instanceof NetherWartBlock && state.getValue(NetherWartBlock.AGE) >= 3) {
            recordProgress(sp, QuestAction.HARVEST_ANY_CROP, 1L);
            recordProgress(sp, QuestAction.HARVEST_NETHER_COCOA, 1L);
        } else if (state.getBlock() instanceof CocoaBlock && state.getValue(CocoaBlock.AGE) >= 2) {
            recordProgress(sp, QuestAction.HARVEST_ANY_CROP, 1L);
            recordProgress(sp, QuestAction.HARVEST_NETHER_COCOA, 1L);
        }
    }

    public void onAutoSmeltOreBroken(ServerLevel level, BlockPos pos, ServerPlayer sp, BlockState state) {
        DimPos dp = new DimPos(level.dimension().identifier().toString(), pos);
        if (recentlyPlacedBlocks.remove(dp)) {
            return; // Block place-and-break ore exploit with Silk Touch + Auto Smelt
        }
        if (state.is(BlockTags.IRON_ORES)) {
            recordProgress(sp, QuestAction.MINE_IRON, 1L);
            recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
        } else if (state.is(BlockTags.GOLD_ORES)) {
            recordProgress(sp, QuestAction.MINE_GOLD, 1L);
            recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
        } else if (state.is(BlockTags.COPPER_ORES)) {
            recordProgress(sp, QuestAction.MINE_COPPER, 1L);
            recordProgress(sp, QuestAction.MINE_ANY_ORE, 1L);
        }
    }

    public void onGradedCropHarvested(ServerPlayer sp) {
        recordProgress(sp, QuestAction.HARVEST_GRADED_CROP, 1L);
    }

    public void onFishCaught(ServerPlayer sp) {
        recordProgress(sp, QuestAction.FISH_CATCH, 1L);
    }

    public void onShopSold(ServerPlayer sp, int itemCount, long goldEarned) {
        if (itemCount > 0) recordProgress(sp, QuestAction.SHOP_SELL_ITEMS, itemCount);
        if (goldEarned > 0L) recordProgress(sp, QuestAction.SHOP_EARN_GOLD, goldEarned);
    }

    public void onStockTraded(ServerPlayer sp) {
        recordProgress(sp, QuestAction.STOCK_TRADE, 1L);
    }

    public void onChallengeParticipated(ServerPlayer sp) {
        recordProgress(sp, QuestAction.CHALLENGE_PARTICIPATE, 1L);
    }

    public void onServerGoalContributed(ServerPlayer sp) {
        recordProgress(sp, QuestAction.GOAL_CONTRIBUTE, 1L);
    }

    public void onEnchantAttempted(ServerPlayer sp) {
        recordProgress(sp, QuestAction.ENCHANT_ATTEMPT, 1L);
    }

    public void tick(MinecraftServer server) {
        tickCounter++;
        // Check XP quests every 20 ticks (staggered offset 7)
        if (tickCounter % 20 == 7) {
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if (sp.isCreative() || sp.isSpectator() || !sp.isAlive()) continue;
                int curXp = XpHelper.getTotalXpPoints(sp);
                Integer prev = lastXpTotals.put(sp.getUUID(), curXp);
                if (prev != null && curXp > prev) {
                    recordProgress(sp, QuestAction.GAIN_XP, curXp - prev);
                }
            }
        }
        // Flush dirty quest progress to SQLite every 5 seconds in a single batched transaction (staggered offset 17)
        if (tickCounter % 100 == 17) {
            flushAll();
        }
    }

    private void recordProgress(ServerPlayer player, QuestAction action, long delta) {
        if (player == null || delta <= 0L || player.isCreative() || player.isSpectator()) return;
        if (SmpCoreMod.getGuilds() != null) {
            SmpCoreMod.getGuilds().onDailyMissionProgress(player, action, delta);
        }
        Map<String, PlayerQuestSlot> map = ensurePlayerQuests(player.getUUID());
        for (PlayerQuestSlot slot : map.values()) {
            if (slot.claimed || slot.isCompleted()) continue;
            if (slot.def.action() != action) continue;

            long before = slot.progress;
            slot.progress = Math.min(slot.target, slot.progress + delta);
            if (slot.progress != before) {
                slot.dirty = true;
                if (slot.isCompleted()) {
                    flushPlayer(player.getUUID());
                    SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.3f);
                    Component claimBtn = Component.literal("[/quest 보상 수령]")
                            .withStyle(style -> style
                                    .withColor(ChatFormatting.GREEN)
                                    .withBold(true)
                                    .withClickEvent(new ClickEvent.RunCommand("/quest"))
                                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 퀘스트 창을 엽니다"))));
                    player.sendSystemMessage(Component.literal("✦ [퀘스트 완료!] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal("[" + slot.slotType.label() + "] " + slot.def.title() + " 달성! ")
                                    .withStyle(ChatFormatting.YELLOW))
                            .append(claimBtn));
                }
            }
        }
    }
}
