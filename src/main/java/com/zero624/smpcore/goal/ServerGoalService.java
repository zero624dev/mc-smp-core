package com.zero624.smpcore.goal;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.challenge.ChallengeService;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.shop.DynamicShopService;
import com.zero624.smpcore.util.SoundHelper;
import com.zero624.smpcore.util.XpHelper;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class ServerGoalService {
    public enum Phase { ACTIVE, COOLDOWN }

    public record ContributorEntry(UUID uuid, String name, long amount) {}

    public enum SkipVoteStatus { VOTED, UNVOTED, SKIPPED, NOT_ACTIVE, COOLDOWN, PROGRESS_TOO_HIGH }
    public record SkipVoteResult(SkipVoteStatus status, int currentVotes, int requiredVotes, long cooldownSecs) {}

    private static final long TOP1_REWARD = 15_000L;
    private static final long TOP2_REWARD = 10_000L;
    private static final long TOP3_REWARD = 6_000L;
    private static final long PARTICIPATION_REWARD = 1_500L;

    private final DatabaseManager db;
    private final EconomyService economy;
    private final DynamicShopService shop;
    private final SmpConfig config;
    private final Random random = new Random();

    private long goalSeq = 1L;
    private ServerGoalType currentGoal = ServerGoalType.GOLD_MONUMENT;
    private long targetAmount = ServerGoalType.GOLD_MONUMENT.target();
    private long currentAmount = 0L;
    private Phase phase = Phase.ACTIVE;
    private long nextChangeAt = 0L;
    private ServerBuffType activeBuff = null;
    private long buffExpiresAt = 0L;

    private record DimPos(String dim, BlockPos pos) {}

    private static final class ContributorRecord {
        final UUID uuid;
        String name;
        long amount;
        long updatedAt;

        ContributorRecord(UUID uuid, String name, long amount, long updatedAt) {
            this.uuid = uuid;
            this.name = name;
            this.amount = amount;
            this.updatedAt = updatedAt;
        }
    }

    private static final class PendingContribution {
        String name;
        long delta;
        long updatedAt;

        PendingContribution(String name, long delta, long updatedAt) {
            this.name = name;
            this.delta = delta;
            this.updatedAt = updatedAt;
        }
    }

    private final Set<UUID> mutedPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> skipVotes = ConcurrentHashMap.newKeySet();
    private long lastSkipAtEpoch = 0L;
    private final Map<UUID, Integer> lastXpTotals = new HashMap<>();
    private final Set<DimPos> recentlyPlacedBlocks = ConcurrentHashMap.newKeySet();
    private final Map<UUID, ContributorRecord> contributionsCache = new HashMap<>();
    private final Map<UUID, PendingContribution> pendingContributions = new HashMap<>();
    private final AtomicLong stateVersion = new AtomicLong(0);
    private ServerBossEvent bossBar;
    private long tickCounter = 0L;
    private boolean dirty = false;
    private boolean bossBarDirty = false;

    public ServerGoalService(DatabaseManager db, EconomyService economy, DynamicShopService shop, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.shop = shop;
        this.config = config;
        this.bossBar = new ServerBossEvent(UUID.randomUUID(), Component.empty(), BossEvent.BossBarColor.BLUE, BossEvent.BossBarOverlay.PROGRESS);
        this.bossBar.setVisible(false);
    }

    public long getStateVersion() { return stateVersion.get(); }
    public Phase getPhase() { return phase; }
    public ServerGoalType getCurrentGoal() { return currentGoal; }
    public long getTargetAmount() { return targetAmount; }
    public long getCurrentAmount() { return currentAmount; }
    public long getGoalSeq() { return goalSeq; }

    public ServerBuffType getActiveBuff() {
        if (activeBuff == null) return null;
        if (Instant.now().getEpochSecond() >= buffExpiresAt) {
            activeBuff = null;
            buffExpiresAt = 0L;
            return null;
        }
        return activeBuff;
    }

    public long getBuffSecondsRemaining() {
        if (getActiveBuff() == null) return 0L;
        return Math.max(0L, buffExpiresAt - Instant.now().getEpochSecond());
    }

    public long getCooldownSecondsRemaining() {
        if (phase != Phase.COOLDOWN) return 0L;
        return Math.max(0L, nextChangeAt - Instant.now().getEpochSecond());
    }

    public boolean isBuffActive(ServerBuffType type) {
        return getActiveBuff() == type;
    }

    public double getShopPriceMultiplier() {
        return isBuffActive(ServerBuffType.SHOP_BONUS) ? 1.20 : 1.0;
    }

    public double getFarmLuckMultiplier() {
        return isBuffActive(ServerBuffType.FARM_LUCK) ? 1.50 : 1.0;
    }

    public double getChallengeRewardMultiplier() {
        return isBuffActive(ServerBuffType.CHALLENGE_BONUS) ? 1.50 : 1.0;
    }

    public double getQuestRewardMultiplier() {
        return isBuffActive(ServerBuffType.QUEST_BONUS) ? 1.30 : 1.0;
    }

    public void loadOrInit() {
        loadMutedPlayers();
        contributionsCache.clear();
        pendingContributions.clear();
        db.executeInTransaction(conn -> {
            boolean found = false;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT goal_seq, goal_id, target_amount, current_amount, phase, next_change_at, active_buff_type, buff_expires_at " +
                            "FROM server_goal_state WHERE id = 1");
                 ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    found = true;
                    this.goalSeq = rs.getLong("goal_seq");
                    ServerGoalType loaded = ServerGoalType.byId(rs.getString("goal_id"));
                    this.currentGoal = loaded != null ? loaded : ServerGoalType.GOLD_MONUMENT;
                    this.targetAmount = Math.max(1L, rs.getLong("target_amount"));
                    this.currentAmount = Math.max(0L, rs.getLong("current_amount"));
                    this.phase = "COOLDOWN".equalsIgnoreCase(rs.getString("phase")) ? Phase.COOLDOWN : Phase.ACTIVE;
                    this.nextChangeAt = rs.getLong("next_change_at");
                    this.activeBuff = ServerBuffType.byName(rs.getString("active_buff_type"));
                    this.buffExpiresAt = rs.getLong("buff_expires_at");
                    if (this.activeBuff != null && Instant.now().getEpochSecond() >= this.buffExpiresAt) {
                        this.activeBuff = null;
                        this.buffExpiresAt = 0L;
                    }
                }
            }
            if (found) {
                try (PreparedStatement cps = conn.prepareStatement("""
                        SELECT uuid, name, amount, updated_at FROM server_goal_contributions
                        WHERE goal_seq = ? AND amount > 0
                        """)) {
                    cps.setLong(1, this.goalSeq);
                    try (ResultSet crs = cps.executeQuery()) {
                        while (crs.next()) {
                            UUID uid = UUID.fromString(crs.getString("uuid"));
                            contributionsCache.put(uid, new ContributorRecord(
                                    uid,
                                    crs.getString("name"),
                                    crs.getLong("amount"),
                                    crs.getLong("updated_at")
                            ));
                        }
                    }
                }
                return null;
            }
            // Initial fresh start: pick a random goal immediately
            ServerGoalType first = pickNextGoal(null);
            this.goalSeq = 1L;
            this.currentGoal = first;
            this.targetAmount = first.target();
            this.currentAmount = 0L;
            this.phase = Phase.ACTIVE;
            this.nextChangeAt = 0L;
            this.activeBuff = null;
            this.buffExpiresAt = 0L;
            persistStateInTx(conn);
            return null;
        });
        updateBossBarText();
        bossBarDirty = false;
        SmpCoreMod.LOGGER.info("Server Goal initialized: phase={}, goal={}, {}/{}",
                phase, currentGoal.id(), currentAmount, targetAmount);
    }

    private void loadMutedPlayers() {
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT uuid FROM server_goal_muted");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    mutedPlayers.add(UUID.fromString(rs.getString("uuid")));
                }
            }
            return null;
        });
    }

    public boolean isMuted(UUID uuid) {
        return mutedPlayers.contains(uuid);
    }

    public boolean toggleMute(ServerPlayer player) {
        UUID id = player.getUUID();
        boolean nowMuted;
        if (mutedPlayers.remove(id)) {
            nowMuted = false;
            if (phase == Phase.ACTIVE) bossBar.addPlayer(player);
        } else {
            mutedPlayers.add(id);
            nowMuted = true;
            bossBar.removePlayer(player);
        }
        db.execute(conn -> {
            if (nowMuted) {
                try (PreparedStatement ps = conn.prepareStatement("INSERT OR IGNORE INTO server_goal_muted (uuid) VALUES (?)")) {
                    ps.setString(1, id.toString());
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM server_goal_muted WHERE uuid = ?")) {
                    ps.setString(1, id.toString());
                    ps.executeUpdate();
                }
            }
            return null;
        });
        return nowMuted;
    }

    public void syncXpBaseline(ServerPlayer player) {
        if (player != null) {
            lastXpTotals.put(player.getUUID(), XpHelper.getTotalXpPoints(player));
        }
    }

    public void onPlayerJoin(ServerPlayer player) {
        lastXpTotals.put(player.getUUID(), XpHelper.getTotalXpPoints(player));
        if (config.serverGoalEnabled && phase == Phase.ACTIVE && !isMuted(player.getUUID())) {
            bossBar.addPlayer(player);
        }
    }

    public void onPlayerDisconnect(ServerPlayer player) {
        lastXpTotals.remove(player.getUUID());
        bossBar.removePlayer(player);
        if (skipVotes.remove(player.getUUID())) {
            stateVersion.incrementAndGet();
        }
    }

    public int getSkipVoteCount() {
        return skipVotes.size();
    }

    public boolean hasVotedSkip(UUID uuid) {
        return skipVotes.contains(uuid);
    }

    public int getRequiredSkipVotes(MinecraftServer server) {
        if (server == null) return 1;
        int eligible = 0;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (!sp.isSpectator()) eligible++;
        }
        if (eligible <= 1) return 1;
        if (eligible == 2) return 2;
        return (eligible / 2) + 1;
    }

    public long getSkipCooldownSecondsRemaining() {
        int cdMin = Math.max(0, config.serverGoalSkipCooldownMinutes);
        if (cdMin <= 0 || lastSkipAtEpoch <= 0L) return 0L;
        long endsAt = lastSkipAtEpoch + (cdMin * 60L);
        return Math.max(0L, endsAt - Instant.now().getEpochSecond());
    }

    public boolean isSkipBlockedByProgress() {
        return targetAmount > 0L && (currentAmount * 2L) >= targetAmount;
    }

    public SkipVoteResult voteSkip(ServerPlayer player, MinecraftServer server) {
        if (!config.serverGoalEnabled || phase != Phase.ACTIVE) {
            return new SkipVoteResult(SkipVoteStatus.NOT_ACTIVE, 0, 0, 0L);
        }
        int required = getRequiredSkipVotes(server);
        if (isSkipBlockedByProgress()) {
            return new SkipVoteResult(SkipVoteStatus.PROGRESS_TOO_HIGH, skipVotes.size(), required, 0L);
        }
        long cdLeft = getSkipCooldownSecondsRemaining();
        if (cdLeft > 0L) {
            return new SkipVoteResult(SkipVoteStatus.COOLDOWN, skipVotes.size(), required, cdLeft);
        }

        UUID uid = player.getUUID();
        if (skipVotes.remove(uid)) {
            stateVersion.incrementAndGet();
            return new SkipVoteResult(SkipVoteStatus.UNVOTED, skipVotes.size(), required, 0L);
        }

        skipVotes.add(uid);
        int count = skipVotes.size();
        stateVersion.incrementAndGet();

        if (count >= required) {
            executeSkip(server, false);
            return new SkipVoteResult(SkipVoteStatus.SKIPPED, count, required, 0L);
        }

        if (server != null) {
            Component voteBtn = Component.literal("[✔ 건너뛰기 투표 (/goal skip)]")
                    .withStyle(style -> style
                            .withColor(ChatFormatting.YELLOW)
                            .withBold(true)
                            .withClickEvent(new ClickEvent.RunCommand("/goal skip"))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 현재 공동 목표 건너뛰기에 투표합니다"))));
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("[공동 목표] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal(player.getName().getString() + "님이 「" + currentGoal.title()
                                    + "」 건너뛰기에 투표했습니다! ")
                                    .withStyle(ChatFormatting.WHITE))
                            .append(Component.literal("(" + count + "/" + required + "명) ")
                                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                            .append(voteBtn),
                    false
            );
        }
        return new SkipVoteResult(SkipVoteStatus.VOTED, count, required, 0L);
    }

    public boolean forceSkip(MinecraftServer server) {
        if (!config.serverGoalEnabled || phase != Phase.ACTIVE) {
            return false;
        }
        executeSkip(server, true);
        return true;
    }

    private void executeSkip(MinecraftServer server, boolean forcedByAdmin) {
        ServerGoalType skippedGoal = this.currentGoal;
        List<ContributorEntry> donorsToRefund = (skippedGoal.mode() == ServerGoalType.Mode.GOLD_DONATION)
                ? getTopContributors(10000)
                : List.of();

        skipVotes.clear();
        if (!forcedByAdmin) {
            lastSkipAtEpoch = Instant.now().getEpochSecond();
        }

        // Refund all gold donations atomically if a GOLD_DONATION goal is skipped
        long totalRefunded = 0L;
        if (!donorsToRefund.isEmpty()) {
            List<ContributorEntry> refunded = new ArrayList<>();
            db.executeInTransaction(conn -> {
                for (ContributorEntry e : donorsToRefund) {
                    if (e.amount() <= 0L) continue;
                    try {
                        economy.depositInTx(conn, e.uuid(), e.name(), e.amount(),
                                "SERVER_GOAL_SKIP_REFUND:" + skippedGoal.id());
                        refunded.add(e);
                        boolean online = server != null && server.getPlayerList().getPlayer(e.uuid()) != null;
                        if (!online && SmpCoreMod.getNotices() != null) {
                            SmpCoreMod.getNotices().addNoticeInTx(conn, e.uuid(),
                                    "공동 목표 「" + skippedGoal.title() + "」가 건너뛰기되어 기부하신 "
                                            + config.formatMoney(e.amount()) + "이(가) 전액 환불되었습니다.");
                        }
                    } catch (ArithmeticException ex) {
                        SmpCoreMod.LOGGER.error("Failed to refund skipped goal donation to {} ({})", e.name(), e.uuid(), ex);
                    }
                }
                return null;
            });
            for (ContributorEntry e : refunded) {
                totalRefunded += e.amount();
                if (server != null) {
                    ServerPlayer online = server.getPlayerList().getPlayer(e.uuid());
                    if (online != null) {
                        online.sendSystemMessage(Component.literal("[공동 목표] ")
                                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                .append(Component.literal("「" + skippedGoal.title() + "」 건너뛰기로 기부하신 "
                                        + config.formatMoney(e.amount()) + "이(가) 환불되었습니다.")
                                        .withStyle(ChatFormatting.GREEN)));
                    }
                }
            }
        }

        if (server != null) {
            String reason = forcedByAdmin ? "관리자 명령으로" : "투표 통과로";
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("[공동 목표] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal(reason + " 「" + skippedGoal.title()
                                    + "」 목표를 건너뛰고 새 목표를 시작합니다!")
                                    .withStyle(ChatFormatting.YELLOW)),
                    false
            );
            if (totalRefunded > 0L) {
                server.getPlayerList().broadcastSystemMessage(
                        Component.literal("  기부된 총 " + config.formatMoney(totalRefunded) + "은(는) 모든 기부자에게 전액 환불되었습니다.")
                                .withStyle(ChatFormatting.GREEN),
                        false
                );
            }
        }

        startNewGoal(server, pickNextGoal(skippedGoal));
    }

    public void registerEvents() {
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
            if (!config.serverGoalEnabled || phase != Phase.ACTIVE) return;
            if (currentGoal == ServerGoalType.ACT_MINE && !playerPlaced && isMiningBlock(state)) {
                recordActivityProgress(sp, 1L, sp.level().getServer());
            } else if (currentGoal == ServerGoalType.ACT_CROPS && !playerPlaced && isMatureCrop(state)) {
                recordActivityProgress(sp, 1L, sp.level().getServer());
            }
        });

        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, entity, killed, src) -> {
            if (!(entity instanceof ServerPlayer sp) || sp.isCreative() || sp.isSpectator()) return;
            if (!config.serverGoalEnabled || phase != Phase.ACTIVE) return;
            if (currentGoal == ServerGoalType.ACT_MOBS && killed instanceof Enemy) {
                recordActivityProgress(sp, 1L, sp.level().getServer());
            }
        });
    }

    public void onPlayerAutoSmeltMine(ServerLevel level, BlockPos pos, ServerPlayer player, BlockState state) {
        if (player == null || player.isCreative() || player.isSpectator()) return;
        DimPos dp = new DimPos(level.dimension().identifier().toString(), pos);
        boolean playerPlaced = recentlyPlacedBlocks.remove(dp);
        if (!config.serverGoalEnabled || phase != Phase.ACTIVE || playerPlaced) return;
        if (currentGoal == ServerGoalType.ACT_MINE && isMiningBlock(state)) {
            recordActivityProgress(player, 1L, player.level().getServer());
        }
    }

    public void onPlayerFishCatch(ServerPlayer player) {
        if (!config.serverGoalEnabled || phase != Phase.ACTIVE) return;
        if (currentGoal == ServerGoalType.ACT_FISH) {
            recordActivityProgress(player, 1L, player.level().getServer());
        }
    }

    public void onPlayerAutoReplantHarvest(ServerPlayer player) {
        if (!config.serverGoalEnabled || phase != Phase.ACTIVE) return;
        if (currentGoal == ServerGoalType.ACT_CROPS) {
            recordActivityProgress(player, 1L, player.level().getServer());
        }
    }

    public void onPlayerShopGoldEarned(ServerPlayer player, long gold) {
        if (!config.serverGoalEnabled || phase != Phase.ACTIVE || gold <= 0L) return;
        if (currentGoal == ServerGoalType.ACT_SHOP_GOLD) {
            recordActivityProgress(player, gold, player.level().getServer());
        }
    }

    public void tick(MinecraftServer server) {
        if (!config.serverGoalEnabled) return;
        tickCounter++;
        long now = Instant.now().getEpochSecond();

        // Expire buff announcement
        if (activeBuff != null && now >= buffExpiresAt) {
            ServerBuffType ended = activeBuff;
            activeBuff = null;
            buffExpiresAt = 0L;
            dirty = true;
            stateVersion.incrementAndGet();
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("[공동 목표] ")
                            .withStyle(ChatFormatting.GOLD)
                            .append(Component.literal("서버 버프 「" + ended.title() + "」 시간이 종료되었습니다.")
                                    .withStyle(ChatFormatting.GRAY)),
                    false
            );
        }

        // Check cooldown completion -> start next goal automatically
        if (phase == Phase.COOLDOWN && now >= nextChangeAt) {
            startNewGoal(server, pickNextGoal(currentGoal));
        }

        // Auto-hide Server Goal BossBar while a Stunt Challenge (PREP or ACTIVE) is running & flush throttled BossBar text
        if (tickCounter % 10 == 5 && phase == Phase.ACTIVE) {
            if (bossBarDirty) {
                updateBossBarText();
                bossBarDirty = false;
            } else {
                boolean shouldShow = !isChallengeRunning();
                if (bossBar.isVisible() != shouldShow) {
                    bossBar.setVisible(shouldShow);
                }
            }
        }

        // Track XP activity every 20 ticks (staggered offset 11)
        if (phase == Phase.ACTIVE && currentGoal == ServerGoalType.ACT_XP && tickCounter % 20 == 11) {
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if (sp.isCreative() || sp.isSpectator() || !sp.isAlive()) continue;
                int curXp = XpHelper.getTotalXpPoints(sp);
                Integer prev = lastXpTotals.put(sp.getUUID(), curXp);
                if (prev != null && curXp > prev) {
                    recordActivityProgress(sp, curXp - prev, server);
                    if (phase != Phase.ACTIVE) break;
                }
            }
        }

        // Periodic batched DB flush every 5 seconds (staggered offset 43)
        if (tickCounter % 100 == 43 && (dirty || !pendingContributions.isEmpty())) {
            flushState();
        }
    }

    public long donateGold(ServerPlayer player, long amount) {
        if (!config.serverGoalEnabled || phase != Phase.ACTIVE || currentGoal.mode() != ServerGoalType.Mode.GOLD_DONATION) {
            return 0L;
        }
        if (amount <= 0L) return 0L;
        long remaining = Math.max(0L, targetAmount - currentAmount);
        long actual = Math.min(amount, remaining);
        if (actual <= 0L) return 0L;

        boolean paid = economy.withdraw(player.getUUID(), player.getName().getString(), actual,
                "SERVER_GOAL_DONATE:" + currentGoal.id());
        if (!paid) return 0L;

        addContribution(player, actual, player.level().getServer(), true);
        return actual;
    }

    public long submitContainerItems(ServerPlayer player, Container container) {
        if (!config.serverGoalEnabled || phase != Phase.ACTIVE || currentGoal.mode() != ServerGoalType.Mode.ITEM_SUBMIT) {
            return 0L;
        }
        long remaining = Math.max(0L, targetAmount - currentAmount);
        if (remaining <= 0L) return 0L;

        long submitted = 0L;
        for (int i = 0; i < container.getContainerSize() && remaining > 0L; i++) {
            ItemStack stack = container.getItem(i);
            if (!currentGoal.acceptsItem(stack, shop)) continue;
            int take = (int) Math.min(stack.getCount(), remaining);
            stack.shrink(take);
            submitted += take;
            remaining -= take;
        }
        if (submitted > 0L) {
            addContribution(player, submitted, player.level().getServer(), true);
        }
        return submitted;
    }

    private void recordActivityProgress(ServerPlayer player, long delta, MinecraftServer server) {
        if (delta <= 0L || phase != Phase.ACTIVE) return;
        long remaining = Math.max(0L, targetAmount - currentAmount);
        long actual = Math.min(delta, remaining);
        if (actual <= 0L) return;
        addContribution(player, actual, server, false);
    }

    private void addContribution(ServerPlayer player, long delta, MinecraftServer server, boolean flushImmediately) {
        currentAmount = Math.min(targetAmount, currentAmount + delta);
        dirty = true;
        bossBarDirty = true;
        stateVersion.incrementAndGet();

        long now = Instant.now().getEpochSecond();
        UUID uid = player.getUUID();
        String name = player.getName().getString();

        ContributorRecord cached = contributionsCache.get(uid);
        if (cached == null) {
            contributionsCache.put(uid, new ContributorRecord(uid, name, delta, now));
        } else {
            cached.name = name;
            cached.amount += delta;
            cached.updatedAt = now;
        }

        PendingContribution pending = pendingContributions.get(uid);
        if (pending == null) {
            pendingContributions.put(uid, new PendingContribution(name, delta, now));
        } else {
            pending.name = name;
            pending.delta += delta;
            pending.updatedAt = now;
        }

        if (SmpCoreMod.getQuests() != null) {
            SmpCoreMod.getQuests().onServerGoalContributed(player);
        }

        if (currentAmount >= targetAmount) {
            completeGoal(server);
            return;
        }

        if (flushImmediately) {
            flushState();
            updateBossBarText();
            bossBarDirty = false;
        }
    }

    public void forceComplete(MinecraftServer server) {
        if (phase == Phase.ACTIVE) {
            currentAmount = targetAmount;
            completeGoal(server);
        }
    }

    private void completeGoal(MinecraftServer server) {
        List<ContributorEntry> topAll = getTopContributors(1000);
        ServerBuffType[] buffs = ServerBuffType.values();
        ServerBuffType chosenBuff = buffs[random.nextInt(buffs.length)];

        long now = Instant.now().getEpochSecond();
        int minMin = Math.max(10, config.serverGoalCooldownMinMinutes);
        int maxMin = Math.max(minMin, config.serverGoalCooldownMaxMinutes);
        int cooldownMinutes = minMin + (maxMin > minMin ? random.nextInt(maxMin - minMin + 1) : 0);
        int buffMinutes = Math.max(5, config.serverGoalBuffDurationMinutes);

        ServerGoalType finishedGoal = this.currentGoal;
        this.skipVotes.clear();
        this.phase = Phase.COOLDOWN;
        this.nextChangeAt = now + (cooldownMinutes * 60L);
        this.activeBuff = chosenBuff;
        this.buffExpiresAt = now + (buffMinutes * 60L);
        this.dirty = false;
        this.bossBarDirty = false;
        stateVersion.incrementAndGet();

        // Persist pending contributions, final state & pay out contributor rewards atomically
        List<Map.Entry<UUID, PendingContribution>> toFlush = new ArrayList<>(pendingContributions.entrySet());
        db.executeInTransaction(conn -> {
            persistPendingContributionsInTx(conn, this.goalSeq, toFlush);
            persistStateInTx(conn);
            for (int i = 0; i < topAll.size(); i++) {
                ContributorEntry e = topAll.get(i);
                long reward = PARTICIPATION_REWARD;
                if (i == 0) reward += TOP1_REWARD;
                else if (i == 1) reward += TOP2_REWARD;
                else if (i == 2) reward += TOP3_REWARD;
                try {
                    economy.depositInTx(conn, e.uuid(), e.name(), reward,
                            "SERVER_GOAL_REWARD:" + finishedGoal.id() + ":rank" + (i + 1));
                } catch (ArithmeticException ex) {
                    SmpCoreMod.LOGGER.error("Failed to deposit server goal reward (balance overflow) to {} ({})", e.name(), e.uuid(), ex);
                }
            }
            db.runAfterCommit(pendingContributions::clear);
            return null;
        });

        bossBar.setVisible(false);
        bossBar.removeAllPlayers();

        if (server != null) {
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("============================================").withStyle(ChatFormatting.GOLD), false);
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("★ [서버 공동 목표 달성!] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal(finishedGoal.title() + " 100% 완료!")
                                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)), false);
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("✦ 서버 전체 보상 버프 (" + buffMinutes + "분): ")
                            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                            .append(Component.literal(chosenBuff.title() + " — " + chosenBuff.description())
                                    .withStyle(chosenBuff.color(), ChatFormatting.BOLD)), false);

            int shown = Math.min(3, topAll.size());
            for (int i = 0; i < shown; i++) {
                ContributorEntry e = topAll.get(i);
                long bonus = (i == 0 ? TOP1_REWARD : (i == 1 ? TOP2_REWARD : TOP3_REWARD)) + PARTICIPATION_REWARD;
                server.getPlayerList().broadcastSystemMessage(
                        Component.literal("  " + (i + 1) + "위 공헌자: ")
                                .withStyle(ChatFormatting.YELLOW)
                                .append(Component.literal(e.name()).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
                                .append(Component.literal(String.format(" (%,d%s / +%s)",
                                        e.amount(), finishedGoal.unit(), config.formatMoney(bonus)))
                                        .withStyle(ChatFormatting.GREEN)), false);
            }
            if (topAll.size() > 3) {
                server.getPlayerList().broadcastSystemMessage(
                        Component.literal("  그 외 모든 참여자 " + (topAll.size() - 3) + "명에게 참여 보너스 +"
                                + config.formatMoney(PARTICIPATION_REWARD) + " 지급!").withStyle(ChatFormatting.GRAY), false);
            }
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("  다음 공동 목표는 약 " + (cooldownMinutes / 60) + "시간 " + (cooldownMinutes % 60) + "분 후 시작됩니다.")
                            .withStyle(ChatFormatting.DARK_GRAY), false);
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("============================================").withStyle(ChatFormatting.GOLD), false);

            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                SoundHelper.play(sp, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE.value(), 0.8f, 1.0f);
            }
        }
    }

    public void startNewGoal(MinecraftServer server, ServerGoalType next) {
        if (next == null) next = pickNextGoal(currentGoal);
        // Flush any remaining contributions from the previous goal before incrementing goalSeq
        if (!pendingContributions.isEmpty()) {
            flushState();
        }
        this.goalSeq++;
        this.currentGoal = next;
        this.targetAmount = next.target();
        this.currentAmount = 0L;
        this.phase = Phase.ACTIVE;
        this.nextChangeAt = 0L;
        this.skipVotes.clear();
        this.contributionsCache.clear();
        this.pendingContributions.clear();
        this.dirty = true;
        this.bossBarDirty = false;
        stateVersion.incrementAndGet();
        flushState();

        updateBossBarText();
        if (server != null) {
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                lastXpTotals.put(sp.getUUID(), XpHelper.getTotalXpPoints(sp));
                if (!isMuted(sp.getUUID())) {
                    bossBar.addPlayer(sp);
                }
                SoundHelper.play(sp, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.1f);
            }
            Component openBtn = Component.literal("[/goal 목표 확인]")
                    .withStyle(style -> style
                            .withColor(ChatFormatting.GREEN)
                            .withBold(true)
                            .withClickEvent(new ClickEvent.RunCommand("/goal"))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 서버 공동 목표 창을 엽니다"))));
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("★ [새 서버 공동 목표 시작!] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal(next.title() + " ")
                                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                            .append(Component.literal(String.format("(목표: %,d%s) ", next.target(), next.unit()))
                                    .withStyle(ChatFormatting.AQUA))
                            .append(openBtn), false);
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("  " + next.description()).withStyle(ChatFormatting.GRAY), false);
        }
    }

    private ServerGoalType pickNextGoal(ServerGoalType avoid) {
        ServerGoalType[] all = ServerGoalType.values();
        List<ServerGoalType> pool = new ArrayList<>();
        for (ServerGoalType t : all) {
            if (t != avoid) pool.add(t);
        }
        return pool.get(random.nextInt(pool.size()));
    }

    public List<ContributorEntry> getTopContributors(int limit) {
        if (contributionsCache.isEmpty() || limit <= 0) {
            return List.of();
        }
        List<ContributorRecord> sorted = new ArrayList<>(contributionsCache.values());
        sorted.sort((a, b) -> {
            int cmp = Long.compare(b.amount, a.amount);
            return cmp != 0 ? cmp : Long.compare(a.updatedAt, b.updatedAt);
        });
        int count = Math.min(limit, sorted.size());
        List<ContributorEntry> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ContributorRecord r = sorted.get(i);
            if (r.amount > 0L) {
                list.add(new ContributorEntry(r.uuid, r.name, r.amount));
            }
        }
        return list;
    }

    public long getPlayerContribution(UUID uuid) {
        ContributorRecord rec = contributionsCache.get(uuid);
        return rec != null ? rec.amount : 0L;
    }

    public int getPlayerParticipatedGoalsCount(UUID uuid) {
        int dbCount = db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM server_goal_contributions WHERE uuid = ? AND amount > 0")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
        // Include current goal if player contributed in memory and hasn't flushed to DB yet
        if (pendingContributions.containsKey(uuid)) {
            boolean alreadyInDb = db.execute(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT 1 FROM server_goal_contributions WHERE goal_seq = ? AND uuid = ? AND amount > 0")) {
                    ps.setLong(1, this.goalSeq);
                    ps.setString(2, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next();
                    }
                }
            });
            if (!alreadyInDb) {
                dbCount++;
            }
        }
        return dbCount;
    }

    public void flushState() {
        if (!dirty && pendingContributions.isEmpty()) {
            return;
        }
        List<Map.Entry<UUID, PendingContribution>> toFlush = new ArrayList<>(pendingContributions.entrySet());
        long seq = this.goalSeq;
        db.executeInTransaction(conn -> {
            persistPendingContributionsInTx(conn, seq, toFlush);
            persistStateInTx(conn);
            db.runAfterCommit(() -> {
                pendingContributions.clear();
                dirty = false;
            });
            return null;
        });
    }

    private void persistPendingContributionsInTx(
            java.sql.Connection conn,
            long seq,
            List<Map.Entry<UUID, PendingContribution>> entries
    ) throws java.sql.SQLException {
        if (entries.isEmpty()) return;
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO server_goal_contributions (goal_seq, uuid, name, amount, updated_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(goal_seq, uuid) DO UPDATE SET
                    name = excluded.name,
                    amount = server_goal_contributions.amount + excluded.amount,
                    updated_at = excluded.updated_at
                """)) {
            for (Map.Entry<UUID, PendingContribution> entry : entries) {
                PendingContribution p = entry.getValue();
                if (p.delta <= 0L) continue;
                ps.setLong(1, seq);
                ps.setString(2, entry.getKey().toString());
                ps.setString(3, p.name);
                ps.setLong(4, p.delta);
                ps.setLong(5, p.updatedAt);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void persistStateInTx(java.sql.Connection conn) throws java.sql.SQLException {
        long now = Instant.now().getEpochSecond();
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO server_goal_state
                (id, goal_seq, goal_id, target_amount, current_amount, phase, next_change_at, active_buff_type, buff_expires_at, updated_at)
                VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    goal_seq = excluded.goal_seq,
                    goal_id = excluded.goal_id,
                    target_amount = excluded.target_amount,
                    current_amount = excluded.current_amount,
                    phase = excluded.phase,
                    next_change_at = excluded.next_change_at,
                    active_buff_type = excluded.active_buff_type,
                    buff_expires_at = excluded.buff_expires_at,
                    updated_at = excluded.updated_at
                """)) {
            ps.setLong(1, goalSeq);
            ps.setString(2, currentGoal.id());
            ps.setLong(3, targetAmount);
            ps.setLong(4, currentAmount);
            ps.setString(5, phase.name());
            ps.setLong(6, nextChangeAt);
            ps.setString(7, activeBuff != null ? activeBuff.name() : null);
            ps.setLong(8, buffExpiresAt);
            ps.setLong(9, now);
            ps.executeUpdate();
        }
    }

    private boolean isChallengeRunning() {
        ChallengeService challenges = SmpCoreMod.getChallenges();
        return challenges != null && challenges.getPhase() != ChallengeService.Phase.IDLE;
    }

    private void updateBossBarText() {
        if (phase != Phase.ACTIVE) {
            bossBar.setVisible(false);
            return;
        }
        float pct = targetAmount > 0 ? Math.max(0f, Math.min(1f, (float) currentAmount / (float) targetAmount)) : 0f;
        int pctInt = Math.round(pct * 100f);
        bossBar.setName(Component.literal(String.format("★ [공동 목표] %s — %,d / %,d%s (%d%%) [/goal]",
                currentGoal.title(), currentAmount, targetAmount, currentGoal.unit(), pctInt))
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        bossBar.setProgress(pct);
        bossBar.setVisible(!isChallengeRunning());
    }

    private static boolean isMiningBlock(BlockState state) {
        return state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.BASE_STONE_NETHER)
                || state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)
                || state.is(BlockTags.IRON_ORES)
                || state.is(BlockTags.COPPER_ORES)
                || state.is(BlockTags.GOLD_ORES)
                || state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DEEPSLATE_REDSTONE_ORE)
                || state.is(Blocks.LAPIS_ORE) || state.is(Blocks.DEEPSLATE_LAPIS_ORE)
                || state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)
                || state.is(Blocks.EMERALD_ORE) || state.is(Blocks.DEEPSLATE_EMERALD_ORE)
                || state.is(Blocks.NETHER_QUARTZ_ORE)
                || state.is(Blocks.ANCIENT_DEBRIS);
    }

    private static boolean isMatureCrop(BlockState state) {
        if (state.getBlock() instanceof CropBlock crop) return crop.isMaxAge(state);
        if (state.getBlock() instanceof NetherWartBlock) return state.getValue(NetherWartBlock.AGE) >= 3;
        if (state.getBlock() instanceof CocoaBlock) return state.getValue(CocoaBlock.AGE) >= 2;
        return state.is(Blocks.PUMPKIN) || state.is(Blocks.MELON);
    }
}
