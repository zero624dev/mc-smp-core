package com.zero624.smpcore.challenge;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

public class ChallengeService {
    public enum Phase { IDLE, PREP, ACTIVE }

    public record RankingEntry(UUID uuid, String name, int totalPoints, int weeklyPoints, int wins) {}

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;
    private final Random random = new Random();

    private Phase phase = Phase.IDLE;
    private ChallengeType currentType = null;
    private long phaseTicksRemaining = 0;
    private long ticksUntilNextAuto = 0;

    private final Deque<ChallengeType> recentHistory = new ArrayDeque<>(3);
    private final Set<UUID> mutedPlayers = new HashSet<>();
    private final Map<UUID, Double> scores = new HashMap<>();
    private final Map<UUID, String> participantNames = new HashMap<>();

    // Per-run state for specific challenges & anti-abuse
    private boolean altitudeHighest = true;
    private Item targetTreasureItem = Items.CAKE;
    private String targetDeathCauseKey = "cactus";
    private String targetDeathCauseLabel = "선인장";
    private BlockPos kothCenter = BlockPos.ZERO;
    private int speedrunFinishOrder = 0;

    private final Set<BlockPos> playerPlacedBlocks = new HashSet<>();
    private final Map<UUID, Vec3> lastPos = new HashMap<>();
    private final Map<UUID, String> lastDim = new HashMap<>();
    private final Map<UUID, Double> glideAccum = new HashMap<>();
    private final Map<UUID, Double> fallStartY = new HashMap<>();
    private final Map<UUID, Vec3> horseJumpStart = new HashMap<>();
    private final Map<UUID, Integer> lastXpTotal = new HashMap<>();
    private final Map<UUID, Integer> lastFishCount = new HashMap<>();
    private final Map<UUID, Integer> stationaryTicks = new HashMap<>();
    private final Map<UUID, Set<String>> killedMobTypes = new HashMap<>();

    private final Map<UUID, ServerBossEvent> playerBossBars = new HashMap<>();

    private static final List<Item> TREASURE_POOL = List.of(
            Items.CAKE, Items.CLOCK, Items.COMPASS, Items.SPYGLASS, Items.GOLDEN_APPLE,
            Items.ANVIL, Items.JUKEBOX, Items.BOOKSHELF, Items.TNT, Items.DAYLIGHT_DETECTOR
    );

    public ChallengeService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
        resetAutoTimer();
        loadMutedPlayers();
    }

    public void registerEvents() {
        // Track player-placed blocks to prevent break-place abuse in mining/logging challenges
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (phase == Phase.ACTIVE && !world.isClientSide()) {
                playerPlacedBlocks.add(hitResult.getBlockPos().relative(hitResult.getDirection()));
            }
            return InteractionResult.PASS;
        });

        // Mining & Logging challenges
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (phase != Phase.ACTIVE || !(player instanceof ServerPlayer sp)) return;
            if (playerPlacedBlocks.remove(pos)) return;

            if (currentType == ChallengeType.COAL_MINER
                    && (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE))) {
                addScore(sp, 1.0);
            } else if (currentType == ChallengeType.LUMBERJACK_MARATHON && state.is(BlockTags.LOGS)) {
                addScore(sp, 1.0);
            }
        });

        // Combat challenges
        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, entity, killedEntity, damageSource) -> {
            if (phase != Phase.ACTIVE || !(entity instanceof ServerPlayer sp)) return;
            if (!(killedEntity instanceof Monster)) return;

            switch (currentType) {
                case MONSTER_CODEX -> {
                    String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(killedEntity.getType()).toString();
                    Set<String> set = killedMobTypes.computeIfAbsent(sp.getUUID(), k -> new HashSet<>());
                    if (set.add(typeId)) {
                        setScore(sp, set.size());
                    }
                }
                case LONG_RANGE_SNIPER -> {
                    if (damageSource.is(DamageTypes.ARROW)) {
                        double dist = sp.position().distanceTo(killedEntity.position());
                        setMaxScore(sp, Math.round(dist * 10.0) / 10.0);
                    }
                }
                case BARE_HANDS_BRAWLER -> {
                    if (sp.getMainHandItem().isEmpty()) {
                        addScore(sp, 1.0);
                    }
                }
                case CREEPER_HUNTER -> {
                    if (killedEntity instanceof Creeper) {
                        addScore(sp, 1.0);
                    }
                }
                default -> {}
            }
        });

        // Damage tracking (No Damage Survival & Max Fall Survive)
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (phase != Phase.ACTIVE || !(entity instanceof ServerPlayer sp)) return;
            if (damageTaken <= 0.0f) return;

            if (currentType == ChallengeType.NO_DAMAGE_SURVIVAL) {
                scores.remove(sp.getUUID());
            } else if (currentType == ChallengeType.MAX_FALL_SURVIVE
                    && source.is(DamageTypes.FALL)
                    && sp.isAlive()
                    && sp.getHealth() > 0) {
                setMaxScore(sp, Math.round(damageTaken * 10.0) / 10.0);
            }
        });

        // Death challenge (#21) with temporary inventory save!
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, damageSource, damageAmount) -> {
            if (phase != Phase.ACTIVE || currentType != ChallengeType.RANDOM_DEATH) return true;
            if (!(entity instanceof ServerPlayer sp)) return true;

            if (matchesTargetDeathCause(damageSource)) {
                if (!scores.containsKey(sp.getUUID())) {
                    speedrunFinishOrder++;
                    double pts = Math.max(1.0, 100.0 - speedrunFinishOrder);
                    setScore(sp, pts);
                    sp.sendSystemMessage(Component.literal("[챌린지] 조건 사망 성공! (" + speedrunFinishOrder + "위) 인벤토리가 안전하게 보호되었습니다.")
                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
                }
                // Temporary keepInventory: cancel actual death, restore health and send to personal respawn (bed/anchor) if set
                sp.setHealth(sp.getMaxHealth());
                sp.removeAllEffects();
                MinecraftServer srv = sp.level().getServer();
                ServerLevel targetLevel = srv.overworld();
                BlockPos targetPos = targetLevel.getRespawnData().pos();
                float targetYaw = 0f;
                ServerPlayer.RespawnConfig rc = sp.getRespawnConfig();
                if (rc != null) {
                    ServerLevel respawnLevel = srv.getLevel(rc.respawnData().dimension());
                    if (respawnLevel != null) {
                        targetLevel = respawnLevel;
                        targetPos = rc.respawnData().pos();
                        targetYaw = rc.respawnData().yaw();
                    }
                }
                sp.teleportTo(targetLevel, targetPos.getX() + 0.5, targetPos.getY() + 1.0, targetPos.getZ() + 0.5, Set.of(), targetYaw, 0f, false);
                return false;
            }
            return true;
        });

        // Animal breeding (#23) & Villager trade interaction (#24)
        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (phase != Phase.ACTIVE || world.isClientSide() || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            ItemStack held = sp.getItemInHand(hand);
            if (currentType == ChallengeType.ANIMAL_MATCHMAKER && entity instanceof Animal animal && animal.isFood(held)) {
                addScore(sp, 1.0);
            } else if (currentType == ChallengeType.VILLAGER_FLEX && entity instanceof Villager) {
                addScore(sp, 1.0);
            }
            return InteractionResult.PASS;
        });
    }

    public void tick(MinecraftServer server) {
        if (phase == Phase.IDLE) {
            if (server.getPlayerList().getPlayerCount() >= config.challengeMinPlayers) {
                ticksUntilNextAuto--;
                if (ticksUntilNextAuto <= 0) {
                    startRandomChallenge(server);
                }
            }
            return;
        }

        phaseTicksRemaining--;

        if (phase == Phase.PREP) {
            if (server.getTickCount() % 20 == 0) {
                long secs = Math.max(0, phaseTicksRemaining / 20);
                float progress = Math.clamp((float) phaseTicksRemaining / (config.challengePrepSeconds * 20f), 0f, 1f);
                Component title = Component.literal("[챌린지 예고] " + currentType.title() + " - " + secs + "초 후 시작!")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD);
                updatePrepBossBars(server, title, progress);
            }
            if (phaseTicksRemaining <= 0) {
                beginActivePhase(server);
            }
            return;
        }

        // ACTIVE phase
        if (server.getTickCount() % 5 == 0) {
            tickActiveChallenge(server);
        }
        if (server.getTickCount() % 20 == 0) {
            updateActiveBossBar(server);
        }
        if (phaseTicksRemaining <= 0) {
            finishChallenge(server);
        }
    }

    private void tickActiveChallenge(MinecraftServer server) {
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp.isSpectator()) continue;
            UUID id = sp.getUUID();
            Vec3 pos = sp.position();
            String dim = sp.level().dimension().identifier().toString();

            Vec3 prev = lastPos.put(id, pos);
            String prevDim = lastDim.put(id, dim);

            // Anti-teleport check for movement challenges
            boolean teleported = (prev != null && prevDim != null && (!dim.equals(prevDim) || pos.distanceTo(prev) > 35.0));
            if (teleported && currentType.antiTeleport()) {
                glideAccum.remove(id);
                horseJumpStart.remove(id);
                continue;
            }

            switch (currentType) {
                case ALTITUDE_EXTREME -> {
                    double y = Math.round(pos.y * 10.0) / 10.0;
                    setScore(sp, altitudeHighest ? y : -y);
                }
                case WATER_MLG -> {
                    if (!sp.onGround() && !sp.isInWater() && sp.getDeltaMovement().y < -0.2) {
                        fallStartY.merge(id, pos.y, Math::max);
                    } else if (sp.isInWater() && fallStartY.containsKey(id)) {
                        double drop = fallStartY.remove(id) - pos.y;
                        if (drop >= 5.0) {
                            setMaxScore(sp, Math.round(drop * 10.0) / 10.0);
                        }
                    } else if (sp.onGround()) {
                        fallStartY.remove(id);
                    }
                }
                case NONSTOP_GLIDE -> {
                    if (sp.isFallFlying() && prev != null) {
                        double horiz = Math.hypot(pos.x - prev.x, pos.z - prev.z);
                        double total = glideAccum.merge(id, horiz, Double::sum);
                        setMaxScore(sp, Math.round(total * 10.0) / 10.0);
                    } else {
                        glideAccum.remove(id);
                    }
                }
                case LOW_ALTITUDE_FLIGHT -> {
                    if (sp.isFallFlying() && prev != null) {
                        int groundY = sp.level().getHeight(Heightmap.Types.MOTION_BLOCKING, sp.getBlockX(), sp.getBlockZ());
                        if (pos.y - groundY <= 5.5) {
                            double horiz = Math.hypot(pos.x - prev.x, pos.z - prev.z);
                            addScore(sp, Math.round(horiz * 10.0) / 10.0);
                        }
                    }
                }
                case BOAT_SPRINT -> {
                    if (sp.level().dimension() == Level.OVERWORLD && sp.getVehicle() instanceof Boat && prev != null) {
                        double horiz = Math.hypot(pos.x - prev.x, pos.z - prev.z);
                        addScore(sp, Math.round(horiz * 10.0) / 10.0);
                    }
                }
                case HORSE_LONG_JUMP -> {
                    if (sp.getVehicle() instanceof AbstractHorse horse) {
                        if (!horse.onGround()) {
                            horseJumpStart.putIfAbsent(id, pos);
                        } else if (horseJumpStart.containsKey(id)) {
                            Vec3 start = horseJumpStart.remove(id);
                            double dist = Math.hypot(pos.x - start.x, pos.z - start.z);
                            if (dist >= 2.0) {
                                setMaxScore(sp, Math.round(dist * 10.0) / 10.0);
                            }
                        }
                    } else {
                        horseJumpStart.remove(id);
                    }
                }
                case XP_VACUUM -> {
                    int xp = sp.totalExperience;
                    Integer prevXp = lastXpTotal.put(id, xp);
                    if (prevXp != null && xp > prevXp) {
                        addScore(sp, xp - prevXp);
                    }
                }
                case MASTER_ANGLER -> {
                    int fish = countFishItems(sp);
                    Integer prevFish = lastFishCount.put(id, fish);
                    if (prevFish != null && fish > prevFish) {
                        addScore(sp, fish - prevFish);
                    }
                }
                case TREASURE_SPEEDRUN -> {
                    if (!scores.containsKey(id) && sp.getInventory().countItem(targetTreasureItem) > 0) {
                        speedrunFinishOrder++;
                        setScore(sp, Math.max(1.0, 100.0 - speedrunFinishOrder));
                        server.getPlayerList().broadcastSystemMessage(
                                Component.literal("[챌린지] " + sp.getName().getString() + "님이 보물찾기 " + speedrunFinishOrder + "위 달성!")
                                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD),
                                false
                        );
                    }
                }
                case KING_OF_THE_HILL -> {
                    if (sp.level().dimension() == Level.OVERWORLD) {
                        double dist = Math.hypot(pos.x - kothCenter.getX(), pos.z - kothCenter.getZ());
                        if (dist <= 15.0) {
                            addScore(sp, 0.25); // 5 ticks = 0.25s
                        }
                    }
                }
                case NO_DAMAGE_SURVIVAL -> {
                    double moved = (prev != null) ? pos.distanceTo(prev) : 1.0;
                    if (moved < 0.05) {
                        int st = stationaryTicks.merge(id, 5, Integer::sum);
                        if (st >= 200) { // 10 seconds stationary
                            scores.remove(id);
                            stationaryTicks.put(id, 0);
                        }
                    } else {
                        stationaryTicks.put(id, 0);
                        addScore(sp, 0.25);
                    }
                }
                case LOW_HP_SURVIVAL -> {
                    if (sp.isAlive() && sp.getHealth() <= 4.0f) {
                        addScore(sp, 0.25);
                    }
                }
                case BREATH_HOLDING -> {
                    boolean hasBuff = sp.hasEffect(MobEffects.WATER_BREATHING) || sp.hasEffect(MobEffects.CONDUIT_POWER);
                    boolean hasTurtle = sp.getItemBySlot(EquipmentSlot.HEAD).is(Items.TURTLE_HELMET);
                    if (sp.isUnderWater() && !hasBuff && !hasTurtle) {
                        addScore(sp, 0.25);
                    }
                }
                case NIGHT_OUTDOOR_WALK -> {
                    if (sp.level().canSeeSky(sp.blockPosition()) && prev != null) {
                        double horiz = Math.hypot(pos.x - prev.x, pos.z - prev.z);
                        if (horiz > 0.05) {
                            addScore(sp, Math.round(horiz * 10.0) / 10.0);
                        }
                    }
                }
                default -> {}
            }
        }
    }

    public boolean startRandomChallenge(MinecraftServer server) {
        List<ChallengeType> candidates = new ArrayList<>();
        for (ChallengeType t : ChallengeType.values()) {
            if (!recentHistory.contains(t)) {
                candidates.add(t);
            }
        }
        ChallengeType picked = candidates.get(random.nextInt(candidates.size()));
        return startChallenge(server, picked, false);
    }

    public boolean startChallenge(MinecraftServer server, ChallengeType type, boolean skipPrep) {
        if (phase != Phase.IDLE) {
            return false;
        }
        this.currentType = type;
        this.scores.clear();
        this.participantNames.clear();
        this.playerPlacedBlocks.clear();
        this.lastPos.clear();
        this.lastDim.clear();
        this.glideAccum.clear();
        this.fallStartY.clear();
        this.horseJumpStart.clear();
        this.lastXpTotal.clear();
        this.lastFishCount.clear();
        this.stationaryTicks.clear();
        this.killedMobTypes.clear();
        this.speedrunFinishOrder = 0;

        while (recentHistory.size() >= 3) {
            recentHistory.pollFirst();
        }
        recentHistory.addLast(type);

        // Prepare type-specific targets
        this.altitudeHighest = random.nextBoolean();
        this.targetTreasureItem = TREASURE_POOL.get(random.nextInt(TREASURE_POOL.size()));
        pickRandomDeathCause();
        pickKothCenter(server);

        cleanupBossBar();

        if (skipPrep) {
            beginActivePhase(server);
        } else {
            this.phase = Phase.PREP;
            this.phaseTicksRemaining = config.challengePrepSeconds * 20L;
            broadcastToUnmuted(server, Component.literal("==========================================").withStyle(ChatFormatting.GOLD));
            broadcastToUnmuted(server, Component.literal("[랜덤 스턴트 챌린지 예고] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(type.title() + " (" + type.theme() + ")").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)));
            broadcastToUnmuted(server, Component.literal("규칙: " + buildDetailedRule()).withStyle(ChatFormatting.WHITE));
            broadcastToUnmuted(server, Component.literal(config.challengePrepSeconds + "초 후 시작됩니다! (알림 끄기: /challenge mute)")
                    .withStyle(ChatFormatting.GRAY));
            broadcastToUnmuted(server, Component.literal("==========================================").withStyle(ChatFormatting.GOLD));
            updatePrepBossBars(server,
                    Component.literal("[챌린지 예고] " + type.title() + " - " + config.challengePrepSeconds + "초 후 시작!")
                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD),
                    1.0f);
        }
        return true;
    }

    private void beginActivePhase(MinecraftServer server) {
        this.phase = Phase.ACTIVE;
        this.phaseTicksRemaining = currentType.durationMinutes() * 60L * 20L;
        for (ServerBossEvent bar : playerBossBars.values()) {
            bar.setColor(BossEvent.BossBarColor.GREEN);
        }
        // Snapshot initial XP/fish counts so only newly gained amounts count
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            lastXpTotal.put(sp.getUUID(), sp.totalExperience);
            lastFishCount.put(sp.getUUID(), countFishItems(sp));
            lastPos.put(sp.getUUID(), sp.position());
            lastDim.put(sp.getUUID(), sp.level().dimension().identifier().toString());
        }
        broadcastToUnmuted(server, Component.literal("[챌린지 시작!] ")
                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                .append(Component.literal(currentType.title() + " — " + buildDetailedRule()).withStyle(ChatFormatting.WHITE)));
        updateActiveBossBar(server);
    }

    public void forceStop(MinecraftServer server) {
        if (phase == Phase.IDLE) return;
        cleanupBossBar();
        phase = Phase.IDLE;
        currentType = null;
        resetAutoTimer();
        server.getPlayerList().broadcastSystemMessage(
                Component.literal("[챌린지] 관리자에 의해 진행 중인 챌린지가 중단되었습니다.").withStyle(ChatFormatting.RED),
                false
        );
    }

    private void finishChallenge(MinecraftServer server) {
        List<Map.Entry<UUID, Double>> sorted = scores.entrySet().stream()
                .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed())
                .toList();

        double bonusMult = sorted.size() >= 10 ? 1.5 : 1.0;

        broadcastToUnmuted(server, Component.literal("===== [ 챌린지 종료: " + currentType.title() + " ] =====")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));

        if (sorted.isEmpty()) {
            broadcastToUnmuted(server, Component.literal("참여 기록이 없어 보상이 지급되지 않았습니다.").withStyle(ChatFormatting.GRAY));
        } else {
            int rank = 0;
            double prevRawVal = Double.NaN;
            for (int i = 0; i < sorted.size(); i++) {
                UUID uuid = sorted.get(i).getKey();
                double rawVal = sorted.get(i).getValue();
                if (i == 0 || Double.compare(rawVal, prevRawVal) != 0) {
                    rank = i + 1;
                    prevRawVal = rawVal;
                }
                double displayVal = (currentType == ChallengeType.ALTITUDE_EXTREME && !altitudeHighest) ? -rawVal : rawVal;
                String name = participantNames.getOrDefault(uuid, "Player");

                long rewardGold;
                int rewardPts;
                if (rank == 1) {
                    rewardGold = Math.round(1000 * bonusMult);
                    rewardPts = 3;
                } else if (rank == 2) {
                    rewardGold = Math.round(600 * bonusMult);
                    rewardPts = 2;
                } else if (rank == 3) {
                    rewardGold = Math.round(300 * bonusMult);
                    rewardPts = 1;
                } else {
                    rewardGold = Math.round(50 * bonusMult);
                    rewardPts = 0;
                }

                economy.deposit(uuid, name, rewardGold, "CHALLENGE_REWARD:" + currentType.id() + ":rank" + rank);
                if (rewardPts > 0) {
                    addChallengePoints(uuid, name, rewardPts, rank == 1);
                }

                if (rank <= 3) {
                    int displayRank = rank;
                    broadcastToUnmuted(server, Component.literal(displayRank + "위. ")
                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
                            .append(Component.literal(name + " ").withStyle(ChatFormatting.WHITE))
                            .append(Component.literal(String.format("(%.1f%s) ", displayVal, currentType.unit())).withStyle(ChatFormatting.AQUA))
                            .append(Component.literal("→ +" + config.formatMoney(rewardGold) + " / +" + rewardPts + "pt")
                                    .withStyle(ChatFormatting.GREEN)));
                }
            }
        }

        cleanupBossBar();
        phase = Phase.IDLE;
        currentType = null;
        resetAutoTimer();
    }

    private void updatePrepBossBars(MinecraftServer server, Component title, float progress) {
        Set<UUID> onlineIds = new HashSet<>();
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            UUID id = sp.getUUID();
            onlineIds.add(id);
            if (mutedPlayers.contains(id)) {
                removePlayerBossBar(id);
                continue;
            }
            ServerBossEvent bar = playerBossBars.computeIfAbsent(id, k -> {
                ServerBossEvent created = new ServerBossEvent(
                        UUID.randomUUID(), title, BossEvent.BossBarColor.YELLOW, BossEvent.BossBarOverlay.PROGRESS
                );
                created.addPlayer(sp);
                return created;
            });
            bar.setColor(BossEvent.BossBarColor.YELLOW);
            bar.setName(title);
            bar.setProgress(progress);
            bar.addPlayer(sp);
        }
        playerBossBars.keySet().removeIf(id -> {
            if (!onlineIds.contains(id)) {
                playerBossBars.get(id).removeAllPlayers();
                return true;
            }
            return false;
        });
    }

    private void updateActiveBossBar(MinecraftServer server) {
        if (currentType == null) return;
        long secs = Math.max(0, phaseTicksRemaining / 20);
        float totalTicks = currentType.durationMinutes() * 60f * 20f;
        float progress = Math.clamp(phaseTicksRemaining / totalTicks, 0f, 1f);

        List<Map.Entry<UUID, Double>> top3 = getCurrentTopScores(3);
        Component top3Overlay;
        if (top3.isEmpty()) {
            top3Overlay = Component.literal("TOP 3: 기록 대기 중").withStyle(ChatFormatting.GRAY);
        } else {
            var builder = Component.empty();
            ChatFormatting[] rankColors = {ChatFormatting.GOLD, ChatFormatting.YELLOW, ChatFormatting.AQUA};
            for (int i = 0; i < top3.size(); i++) {
                if (i > 0) {
                    builder.append(Component.literal("  |  ").withStyle(ChatFormatting.DARK_GRAY));
                }
                UUID uid = top3.get(i).getKey();
                double val = formatDisplayScore(top3.get(i).getValue());
                builder.append(Component.literal((i + 1) + "위 ")
                        .withStyle(rankColors[i], ChatFormatting.BOLD))
                        .append(Component.literal(participantNames.getOrDefault(uid, "?"))
                                .withStyle(ChatFormatting.WHITE))
                        .append(Component.literal(String.format("(%.1f%s)", val, currentType.unit()))
                                .withStyle(ChatFormatting.GRAY));
            }
            top3Overlay = builder;
        }

        Set<UUID> onlineIds = new HashSet<>();
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            UUID id = sp.getUUID();
            onlineIds.add(id);
            if (mutedPlayers.contains(id)) {
                removePlayerBossBar(id);
                continue;
            }

            String myScoreStr = scores.containsKey(id)
                    ? String.format("%.1f%s", formatDisplayScore(scores.get(id)), currentType.unit())
                    : "-";

            // Compact BossBar: title + remaining time + player's own score
            Component title = Component.literal(String.format("[%s] %d:%02d | 내 기록: %s",
                    currentType.title(), secs / 60, secs % 60, myScoreStr))
                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD);

            ServerBossEvent bar = playerBossBars.computeIfAbsent(id, k -> {
                ServerBossEvent created = new ServerBossEvent(
                        UUID.randomUUID(), title, BossEvent.BossBarColor.GREEN, BossEvent.BossBarOverlay.PROGRESS
                );
                created.addPlayer(sp);
                return created;
            });
            bar.setColor(BossEvent.BossBarColor.GREEN);
            bar.setName(title);
            bar.setProgress(progress);
            bar.addPlayer(sp);

            // Live TOP 3 in ActionBar (above hotbar) so BossBar stays short & clean
            sp.sendOverlayMessage(top3Overlay);
        }

        playerBossBars.keySet().removeIf(id -> {
            if (!onlineIds.contains(id)) {
                playerBossBars.get(id).removeAllPlayers();
                return true;
            }
            return false;
        });
    }

    private void removePlayerBossBar(UUID id) {
        ServerBossEvent bar = playerBossBars.remove(id);
        if (bar != null) {
            bar.removeAllPlayers();
        }
    }

    private void cleanupBossBar() {
        for (ServerBossEvent bar : playerBossBars.values()) {
            bar.removeAllPlayers();
        }
        playerBossBars.clear();
    }

    public List<Map.Entry<UUID, Double>> getCurrentTopScores(int limit) {
        return scores.entrySet().stream()
                .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed())
                .limit(limit)
                .toList();
    }

    public String getParticipantName(UUID uuid) {
        return participantNames.getOrDefault(uuid, "Player");
    }

    public double formatDisplayScore(double rawVal) {
        return (currentType == ChallengeType.ALTITUDE_EXTREME && !altitudeHighest) ? -rawVal : rawVal;
    }

    public boolean hasPlayerScore(UUID uuid) {
        return scores.containsKey(uuid);
    }

    private void addScore(ServerPlayer sp, double delta) {
        participantNames.put(sp.getUUID(), sp.getName().getString());
        scores.merge(sp.getUUID(), delta, Double::sum);
    }

    private void setScore(ServerPlayer sp, double value) {
        participantNames.put(sp.getUUID(), sp.getName().getString());
        scores.put(sp.getUUID(), value);
    }

    private void setMaxScore(ServerPlayer sp, double value) {
        participantNames.put(sp.getUUID(), sp.getName().getString());
        scores.merge(sp.getUUID(), value, Math::max);
    }

    private int countFishItems(ServerPlayer sp) {
        var inv = sp.getInventory();
        return inv.countItem(Items.COD) + inv.countItem(Items.SALMON)
                + inv.countItem(Items.TROPICAL_FISH) + inv.countItem(Items.PUFFERFISH);
    }

    private void pickRandomDeathCause() {
        String[][] causes = {
                {"cactus", "선인장(Cactus)"},
                {"fall", "낙하 대미지(Fall)"},
                {"berry", "달콤한 열매 덤불(Sweet Berry Bush)"},
                {"anvil", "떨어지는 모루(Falling Anvil)"},
                {"drown", "익사(Drowning)"}
        };
        String[] picked = causes[random.nextInt(causes.length)];
        this.targetDeathCauseKey = picked[0];
        this.targetDeathCauseLabel = picked[1];
    }

    private boolean matchesTargetDeathCause(DamageSource src) {
        return switch (targetDeathCauseKey) {
            case "cactus" -> src.is(DamageTypes.CACTUS);
            case "fall" -> src.is(DamageTypes.FALL);
            case "berry" -> src.is(DamageTypes.SWEET_BERRY_BUSH);
            case "anvil" -> src.is(DamageTypes.FALLING_ANVIL);
            case "drown" -> src.is(DamageTypes.DROWN);
            default -> false;
        };
    }

    private void pickKothCenter(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        BlockPos base = overworld.getRespawnData().pos();
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (!players.isEmpty()) {
            double avgX = players.stream().mapToDouble(ServerPlayer::getX).average().orElse(base.getX());
            double avgZ = players.stream().mapToDouble(ServerPlayer::getZ).average().orElse(base.getZ());
            base = BlockPos.containing(avgX, 64, avgZ);
        }
        double angle = random.nextDouble() * Math.PI * 2.0;
        int dist = 500 + random.nextInt(1000);
        int x = base.getX() + (int) Math.round(Math.cos(angle) * dist);
        int z = base.getZ() + (int) Math.round(Math.sin(angle) * dist);
        this.kothCenter = new BlockPos(x, 64, z);
    }

    public String buildDetailedRule() {
        if (currentType == null) return "";
        return switch (currentType) {
            case ALTITUDE_EXTREME -> altitudeHighest
                    ? "종료 시점 기준 가장 높은 Y좌표에 도달하세요!"
                    : "종료 시점 기준 가장 낮은 Y좌표에 도달하세요!";
            case TREASURE_SPEEDRUN -> "지정 아이템 [" + targetTreasureItem.getName(new ItemStack(targetTreasureItem)).getString() + "] 을(를) 가장 먼저 획득하세요!";
            case RANDOM_DEATH -> "지정 사인 [" + targetDeathCauseLabel + "] 으로 가장 먼저 사망하세요! (인벤토리 보호)";
            case KING_OF_THE_HILL -> String.format("오버월드 좌표 (X: %d, Z: %d) 반경 15블록 안에서 가장 오래 버티세요!", kothCenter.getX(), kothCenter.getZ());
            default -> currentType.description();
        };
    }

    public boolean toggleMute(ServerPlayer player) {
        UUID id = player.getUUID();
        boolean nowMuted;
        if (mutedPlayers.contains(id)) {
            mutedPlayers.remove(id);
            nowMuted = false;
        } else {
            mutedPlayers.add(id);
            nowMuted = true;
            removePlayerBossBar(id);
        }

        db.execute(conn -> {
            long now = Instant.now().getEpochSecond();
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO challenge_points (uuid, name, total_points, weekly_points, wins, muted, updated_at)
                    VALUES (?, ?, 0, 0, 0, ?, ?)
                    ON CONFLICT(uuid) DO UPDATE SET muted = excluded.muted, name = excluded.name, updated_at = excluded.updated_at
                    """)) {
                ps.setString(1, id.toString());
                ps.setString(2, player.getName().getString());
                ps.setInt(3, nowMuted ? 1 : 0);
                ps.setLong(4, now);
                ps.executeUpdate();
            }
            return null;
        });
        return nowMuted;
    }

    public List<RankingEntry> getTopRankings(int limit) {
        return db.execute(conn -> {
            List<RankingEntry> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT uuid, name, total_points, weekly_points, wins FROM challenge_points ORDER BY total_points DESC LIMIT ?")) {
                ps.setInt(1, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new RankingEntry(
                                UUID.fromString(rs.getString("uuid")),
                                rs.getString("name"),
                                rs.getInt("total_points"),
                                rs.getInt("weekly_points"),
                                rs.getInt("wins")
                        ));
                    }
                }
            }
            return list;
        });
    }

    private void addChallengePoints(UUID uuid, String name, int pts, boolean win) {
        db.execute(conn -> {
            long now = Instant.now().getEpochSecond();
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO challenge_points (uuid, name, total_points, weekly_points, wins, muted, updated_at)
                    VALUES (?, ?, ?, ?, ?, 0, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        name = excluded.name,
                        total_points = total_points + excluded.total_points,
                        weekly_points = weekly_points + excluded.weekly_points,
                        wins = wins + excluded.wins,
                        updated_at = excluded.updated_at
                    """)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, name);
                ps.setInt(3, pts);
                ps.setInt(4, pts);
                ps.setInt(5, win ? 1 : 0);
                ps.setLong(6, now);
                ps.executeUpdate();
            }
            return null;
        });
    }

    private void loadMutedPlayers() {
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT uuid FROM challenge_points WHERE muted = 1");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    mutedPlayers.add(UUID.fromString(rs.getString("uuid")));
                }
            }
            return null;
        });
    }

    private void broadcastToUnmuted(MinecraftServer server, Component msg) {
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (!mutedPlayers.contains(sp.getUUID())) {
                sp.sendSystemMessage(msg);
            }
        }
    }

    private void resetAutoTimer() {
        int min = Math.max(5, config.challengeMinIntervalMinutes);
        int max = Math.max(min, config.challengeMaxIntervalMinutes);
        int pickedMinutes = min + random.nextInt(Math.max(1, max - min + 1));
        this.ticksUntilNextAuto = pickedMinutes * 60L * 20L;
    }

    public Phase getPhase() { return phase; }
    public ChallengeType getCurrentType() { return currentType; }
    public long getSecondsRemaining() { return Math.max(0L, phaseTicksRemaining / 20L); }
    public double getPlayerScore(UUID uuid) { return scores.getOrDefault(uuid, 0.0); }
}
