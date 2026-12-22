package com.zero624.smpcore.challenge;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.XpHelper;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.BlankFormat;
import net.minecraft.network.chat.numbers.FixedFormat;
import net.minecraft.network.protocol.game.ClientboundResetScorePacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    private record DimBlockPos(String dim, BlockPos pos) {}
    private record PreFallSnapshot(float effectiveHp, int totemUsedCount) {}

    private final Set<DimBlockPos> playerPlacedBlocks = new HashSet<>();
    private final Map<UUID, Vec3> lastPos = new HashMap<>();
    private final Map<UUID, ResourceKey<Level>> lastDim = new HashMap<>();
    private final Map<UUID, Double> glideAccum = new HashMap<>();
    private final Map<UUID, Double> fallStartY = new HashMap<>();
    private final Map<UUID, Vec3> horseJumpStart = new HashMap<>();
    private final Map<UUID, Integer> lastXpTotal = new HashMap<>();
    private final Map<UUID, Integer> stationaryTicks = new HashMap<>();
    private final Map<UUID, Set<String>> killedMobTypes = new HashMap<>();
    private final Map<UUID, PreFallSnapshot> preFallSnapshots = new HashMap<>();
    private final Set<UUID> altitudeMoved = new HashSet<>();

    private final Map<UUID, ServerBossEvent> playerBossBars = new HashMap<>();
    private final Map<UUID, ServerPlayer> bossBarOwners = new HashMap<>();

    // Per-player packet-only Scoreboard Sidebar for live challenge rankings (never pollutes scoreboard.dat or ActionBar)
    private static final String SIDEBAR_OBJ_NAME = "smpcore_ch";
    private final Scoreboard dummyScoreboard = new Scoreboard();
    private final Objective sidebarObjective = new Objective(
            dummyScoreboard,
            SIDEBAR_OBJ_NAME,
            ObjectiveCriteria.DUMMY,
            Component.literal("★ 챌린지 순위 ★").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
            ObjectiveCriteria.RenderType.INTEGER,
            false,
            BlankFormat.INSTANCE
    );
    private final Map<UUID, ServerGamePacketListenerImpl> sidebarConnections = new HashMap<>();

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
        // Clean up BossBars & per-player tracking on disconnect (and prevent ALTITUDE_EXTREME disconnect-freeze)
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            UUID id = handler.getPlayer().getUUID();
            removePlayerBossBar(id);
            lastPos.remove(id);
            lastDim.remove(id);
            glideAccum.remove(id);
            fallStartY.remove(id);
            horseJumpStart.remove(id);
            lastXpTotal.remove(id);
            stationaryTicks.remove(id);
            preFallSnapshots.remove(id);
            if (phase == Phase.ACTIVE && currentType == ChallengeType.ALTITUDE_EXTREME) {
                scores.remove(id);
            }
        });

        // Track player-placed coal ores / logs during COAL_MINER & LUMBERJACK_MARATHON (PREP + ACTIVE)
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (phase != Phase.IDLE && !world.isClientSide() && player instanceof ServerPlayer sp && !sp.isCreative()
                    && (currentType == ChallengeType.COAL_MINER || currentType == ChallengeType.LUMBERJACK_MARATHON)) {
                ItemStack held = sp.getItemInHand(hand);
                if (!held.isEmpty() && held.getItem() instanceof BlockItem blockItem) {
                    Block block = blockItem.getBlock();
                    boolean relevant = (currentType == ChallengeType.COAL_MINER
                            && (block == Blocks.COAL_ORE || block == Blocks.DEEPSLATE_COAL_ORE))
                            || (currentType == ChallengeType.LUMBERJACK_MARATHON
                            && block.defaultBlockState().is(BlockTags.LOGS));
                    if (relevant) {
                        String dim = world.dimension().identifier().toString();
                        BlockPos hitPos = hitResult.getBlockPos();
                        BlockPos placePos = world.getBlockState(hitPos).canBeReplaced()
                                ? hitPos.immutable()
                                : hitPos.relative(hitResult.getDirection()).immutable();
                        if (world.getBlockState(placePos).canBeReplaced()) {
                            playerPlacedBlocks.add(new DimBlockPos(dim, placePos));
                        }
                    }
                }
            }
            return InteractionResult.PASS;
        });

        // Mining & Logging challenges
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (phase != Phase.ACTIVE || !(player instanceof ServerPlayer sp)) return;
            if (sp.isCreative() || sp.isSpectator()) return;
            String dim = world.dimension().identifier().toString();
            if (playerPlacedBlocks.remove(new DimBlockPos(dim, pos))) return;

            if (currentType == ChallengeType.COAL_MINER
                    && (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE))) {
                addScore(sp, 1.0);
            } else if (currentType == ChallengeType.LUMBERJACK_MARATHON && state.is(BlockTags.LOGS)) {
                addScore(sp, 1.0);
            }
        });

        // Disable PVP inside King of the Hill zone + record pre-fall HP/totem state for MAX_FALL_SURVIVE
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (phase == Phase.ACTIVE && entity instanceof ServerPlayer victim) {
                if (currentType == ChallengeType.KING_OF_THE_HILL
                        && source.getEntity() instanceof ServerPlayer attacker
                        && !victim.equals(attacker)) {
                    if (victim.level().dimension() == Level.OVERWORLD) {
                        double dist = Math.hypot(victim.getX() - kothCenter.getX(), victim.getZ() - kothCenter.getZ());
                        if (dist <= 15.0) {
                            attacker.sendOverlayMessage(Component.literal("[챌린지] 점령지(KOTH) 반경 내에서는 PVP가 비활성화됩니다!")
                                    .withStyle(ChatFormatting.YELLOW));
                            return false;
                        }
                    }
                } else if (currentType == ChallengeType.MAX_FALL_SURVIVE
                        && source.is(DamageTypes.FALL)
                        && victim.isAlive()
                        && !victim.isCreative()
                        && !victim.isSpectator()) {
                    float effHp = victim.getHealth() + victim.getAbsorptionAmount();
                    int totemCount = victim.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
                    preFallSnapshots.put(victim.getUUID(), new PreFallSnapshot(effHp, totemCount));
                }
            }
            return true;
        });

        // Combat challenges (supports all hostile Enemy mobs, including Phantom/Ghast/Shulker/Slime)
        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, entity, killedEntity, damageSource) -> {
            if (phase != Phase.ACTIVE || !(entity instanceof ServerPlayer sp)) return;
            if (sp.isCreative() || sp.isSpectator() || !sp.isAlive()) return;
            if (!(killedEntity instanceof Enemy)) return;

            switch (currentType) {
                case MONSTER_CODEX -> {
                    String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(killedEntity.getType()).toString();
                    Set<String> set = killedMobTypes.computeIfAbsent(sp.getUUID(), k -> new HashSet<>());
                    if (set.add(typeId)) {
                        setScore(sp, set.size());
                    }
                }
                case LONG_RANGE_SNIPER -> {
                    if (damageSource.is(DamageTypes.ARROW) && sp.level() == world) {
                        double dist = sp.position().distanceTo(killedEntity.position());
                        setMaxScore(sp, Math.round(dist * 10.0) / 10.0);
                    }
                }
                case BARE_HANDS_BRAWLER -> {
                    if (sp.getMainHandItem().isEmpty()
                            && damageSource.is(DamageTypes.PLAYER_ATTACK)
                            && damageSource.getDirectEntity() == sp) {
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

        // Damage tracking (No Damage Survival & Max Fall Survive — post-mitigation HP lost, excluding Totem pops)
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (phase != Phase.ACTIVE || !(entity instanceof ServerPlayer sp)) return;
            if (sp.isCreative() || sp.isSpectator()) return;
            PreFallSnapshot preFall = source.is(DamageTypes.FALL) ? preFallSnapshots.remove(sp.getUUID()) : null;
            if (damageTaken <= 0.0f) return;

            if (currentType == ChallengeType.NO_DAMAGE_SURVIVAL) {
                scores.remove(sp.getUUID());
            } else if (currentType == ChallengeType.MAX_FALL_SURVIVE
                    && source.is(DamageTypes.FALL)
                    && sp.isAlive()
                    && sp.getHealth() > 0
                    && preFall != null) {
                int totemAfter = sp.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
                if (totemAfter > preFall.totemUsedCount()) {
                    return; // Disallow Totem-of-Undying fall survival
                }
                float afterEffHp = sp.getHealth() + sp.getAbsorptionAmount();
                float actualLost = preFall.effectiveHp() - afterEffHp;
                if (actualLost > 0.0f) {
                    setMaxScore(sp, Math.round(actualLost * 10.0) / 10.0);
                }
            }
        });

        // Ensure lethal one-shot deaths also reset NO_DAMAGE_SURVIVAL (Fabric skips AFTER_DAMAGE when dying)
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> {
            if (phase != Phase.ACTIVE || !(entity instanceof ServerPlayer sp)) return;
            preFallSnapshots.remove(sp.getUUID());
            fallStartY.remove(sp.getUUID());
            glideAccum.remove(sp.getUUID());
            horseJumpStart.remove(sp.getUUID());
            if (currentType == ChallengeType.NO_DAMAGE_SURVIVAL) {
                scores.remove(sp.getUUID());
            }
        });

        // Death challenge (#21) with temporary inventory save (1x per player on first qualifying death)
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, damageSource, damageAmount) -> {
            if (phase != Phase.ACTIVE || currentType != ChallengeType.RANDOM_DEATH) return true;
            if (!(entity instanceof ServerPlayer sp)) return true;
            if (sp.isCreative() || sp.isSpectator()) return true;

            if (matchesTargetDeathCause(damageSource) && !scores.containsKey(sp.getUUID())) {
                speedrunFinishOrder++;
                double pts = Math.max(1.0, 100.0 - speedrunFinishOrder);
                setScore(sp, pts);
                sp.sendSystemMessage(Component.literal("[챌린지] 조건 사망 성공! (" + speedrunFinishOrder + "위) 인벤토리가 안전하게 보호되었습니다.")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));

                // Temporary keepInventory: cancel actual death, restore health/state, and teleport to safe respawn point
                sp.setHealth(sp.getMaxHealth());
                sp.removeAllEffects();
                sp.clearFire();
                sp.resetFallDistance();
                sp.setAirSupply(sp.getMaxAirSupply());
                MinecraftServer srv = sp.level().getServer();
                ServerLevel targetLevel = srv.overworld();
                BlockPos targetPos = targetLevel.getRespawnData().pos();
                float targetYaw = 0f;
                ServerPlayer.RespawnConfig rc = sp.getRespawnConfig();
                if (rc != null) {
                    ServerLevel respawnLevel = srv.getLevel(rc.respawnData().dimension());
                    BlockPos candidatePos = rc.respawnData().pos();
                    if (respawnLevel != null) {
                        BlockState candidateState = respawnLevel.getBlockState(candidatePos);
                        boolean validBed = candidateState.is(BlockTags.BEDS);
                        boolean validAnchor = candidateState.is(Blocks.RESPAWN_ANCHOR)
                                && candidateState.hasProperty(RespawnAnchorBlock.CHARGE)
                                && candidateState.getValue(RespawnAnchorBlock.CHARGE) > 0;
                        if (validBed || validAnchor) {
                            targetLevel = respawnLevel;
                            targetPos = candidatePos;
                            targetYaw = rc.respawnData().yaw();
                        }
                    }
                }
                BlockPos safePos = findSafeRespawnPos(targetLevel, targetPos);
                sp.teleportTo(targetLevel, safePos.getX() + 0.5, safePos.getY(), safePos.getZ() + 0.5, Set.of(), targetYaw, 0f, false);
                return false;
            }
            return true;
        });
    }

    private static BlockPos findSafeRespawnPos(ServerLevel level, BlockPos origin) {
        int[][] offsets = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {1, 1, 0}, {-1, 1, 0}, {0, 1, 1}, {0, 1, -1}, {0, 2, 0}};
        for (int[] off : offsets) {
            BlockPos p = origin.offset(off[0], off[1], off[2]);
            if (p.getY() <= level.getMinY()) continue;
            if (level.getBlockState(p).getCollisionShape(level, p).isEmpty()
                    && level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()) {
                return p;
            }
        }
        return new BlockPos(origin.getX(), Math.max(origin.getY() + 1, level.getMinY() + 1), origin.getZ());
    }

    /** Called from AnimalLoveMixin when an animal actually enters love mode due to a player. */
    public void onAnimalBred(ServerPlayer sp) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.ANIMAL_MATCHMAKER) return;
        if (sp == null || sp.isCreative() || sp.isSpectator() || !sp.isAlive()) return;
        addScore(sp, 1.0);
    }

    /** Called from FishingHookMixin when a player actually catches an item with a fishing rod. */
    public void onPlayerFishCatch(ServerPlayer sp) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.MASTER_ANGLER) return;
        if (sp == null || sp.isCreative() || sp.isSpectator()) return;
        addScore(sp, 1.0);
    }

    /** Called from MerchantResultSlotMixin when a player completes a villager trade. */
    public void onVillagerTrade(ServerPlayer sp, int emeraldsSpent) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.VILLAGER_FLEX) return;
        if (sp == null || sp.isCreative() || sp.isSpectator()) return;
        addScore(sp, Math.max(1, emeraldsSpent));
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
                float prepTotalTicks = Math.max(1, config.challengePrepSeconds) * 20f;
                float progress = Math.clamp((float) phaseTicksRemaining / prepTotalTicks, 0f, 1f);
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

    private static boolean needsTickPolling(ChallengeType type) {
        return switch (type) {
            case ALTITUDE_EXTREME, WATER_MLG, NONSTOP_GLIDE, LOW_ALTITUDE_FLIGHT,
                 BOAT_SPRINT, HORSE_LONG_JUMP, XP_VACUUM, TREASURE_SPEEDRUN,
                 KING_OF_THE_HILL, NO_DAMAGE_SURVIVAL, LOW_HP_SURVIVAL,
                 BREATH_HOLDING, NIGHT_OUTDOOR_WALK -> true;
            default -> false;
        };
    }

    private void tickActiveChallenge(MinecraftServer server) {
        if (currentType == null || !needsTickPolling(currentType)) {
            return;
        }
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp.isSpectator() || sp.isCreative() || !sp.isAlive() || sp.isRemoved()) continue;
            UUID id = sp.getUUID();
            Vec3 pos = sp.position();
            ResourceKey<Level> dim = sp.level().dimension();

            Vec3 prev = lastPos.put(id, pos);
            ResourceKey<Level> prevDim = lastDim.put(id, dim);

            // Anti-teleport check for movement challenges
            boolean teleported = (prev != null && prevDim != null && (dim != prevDim || pos.distanceTo(prev) > 35.0));
            if (teleported && currentType.antiTeleport()) {
                glideAccum.remove(id);
                fallStartY.remove(id);
                horseJumpStart.remove(id);
                continue;
            }

            switch (currentType) {
                case ALTITUDE_EXTREME -> {
                    if (prev != null && pos.distanceTo(prev) > 0.05) {
                        altitudeMoved.add(id);
                    }
                    if (altitudeMoved.contains(id)) {
                        double y = Math.round(pos.y * 10.0) / 10.0;
                        setScore(sp, altitudeHighest ? y : -y);
                    }
                }
                case WATER_MLG -> {
                    if (sp.isFallFlying() || sp.onClimbable() || sp.hasEffect(MobEffects.SLOW_FALLING) || sp.isInLava()) {
                        fallStartY.remove(id);
                    } else if (!sp.onGround() && !sp.isInWater() && sp.getDeltaMovement().y < -0.2) {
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
                        if (isWithinBlocksAboveSolidGround(sp, 5)) {
                            double horiz = Math.hypot(pos.x - prev.x, pos.z - prev.z);
                            addScore(sp, Math.round(horiz * 10.0) / 10.0);
                        }
                    }
                }
                case BOAT_SPRINT -> {
                    if (sp.level().dimension() == Level.OVERWORLD && sp.getVehicle() instanceof AbstractBoat && prev != null) {
                        double horiz = Math.hypot(pos.x - prev.x, pos.z - prev.z);
                        addScore(sp, Math.round(horiz * 10.0) / 10.0);
                    }
                }
                case HORSE_LONG_JUMP -> {
                    if (sp.getVehicle() instanceof AbstractHorse horse) {
                        if (horse.isInWater() || horse.isInLava()) {
                            horseJumpStart.remove(id);
                        } else if (!horse.onGround()) {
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
                    int xp = XpHelper.getTotalXpPoints(sp);
                    Integer prevXp = lastXpTotal.put(id, xp);
                    if (prevXp != null && xp > prevXp) {
                        addScore(sp, xp - prevXp);
                    }
                }
                case TREASURE_SPEEDRUN -> {
                    if (!scores.containsKey(id) && sp.getInventory().countItem(targetTreasureItem) > 0) {
                        speedrunFinishOrder++;
                        setScore(sp, Math.max(1.0, 100.0 - speedrunFinishOrder));
                        broadcastToUnmuted(server,
                                Component.literal("[챌린지] " + sp.getName().getString() + "님이 보물찾기 " + speedrunFinishOrder + "위 달성!")
                                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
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
                    if (sp.getHealth() <= 4.0f) {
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

    /** Checks if there is a non-air solid/liquid block directly beneath the player within maxBlocks (works in Nether & caves). */
    private static boolean isWithinBlocksAboveSolidGround(ServerPlayer sp, int maxBlocks) {
        BlockPos start = sp.blockPosition();
        ServerLevel level = sp.level();
        for (int dy = 1; dy <= maxBlocks + 1; dy++) {
            BlockPos check = start.below(dy);
            if (check.getY() < level.getMinY()) return false;
            BlockState st = level.getBlockState(check);
            if (!st.getCollisionShape(level, check).isEmpty() || !st.getFluidState().isEmpty()) {
                return (sp.getY() - (check.getY() + 1.0)) <= 5.5;
            }
        }
        return false;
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

    private void clearRunState() {
        this.scores.clear();
        this.participantNames.clear();
        this.playerPlacedBlocks.clear();
        this.lastPos.clear();
        this.lastDim.clear();
        this.glideAccum.clear();
        this.fallStartY.clear();
        this.horseJumpStart.clear();
        this.lastXpTotal.clear();
        this.stationaryTicks.clear();
        this.killedMobTypes.clear();
        this.preFallSnapshots.clear();
        this.altitudeMoved.clear();
        this.speedrunFinishOrder = 0;
    }

    public boolean startChallenge(MinecraftServer server, ChallengeType type, boolean skipPrep) {
        if (phase != Phase.IDLE) {
            return false;
        }
        this.currentType = type;
        clearRunState();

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
        // Snapshot initial XP & positions so only newly gained amounts count
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            lastXpTotal.put(sp.getUUID(), XpHelper.getTotalXpPoints(sp));
            lastPos.put(sp.getUUID(), sp.position());
            lastDim.put(sp.getUUID(), sp.level().dimension());
        }
        broadcastToUnmuted(server, Component.literal("[챌린지 시작!] ")
                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                .append(Component.literal(currentType.title() + " — " + buildDetailedRule()).withStyle(ChatFormatting.WHITE)));
        updateActiveBossBar(server);
    }

    public void forceStop(MinecraftServer server) {
        if (phase == Phase.IDLE) return;
        cleanupBossBar();
        clearRunState();
        phase = Phase.IDLE;
        currentType = null;
        resetAutoTimer();
        server.getPlayerList().broadcastSystemMessage(
                Component.literal("[챌린지] 관리자에 의해 진행 중인 챌린지가 중단되었습니다.").withStyle(ChatFormatting.RED),
                false
        );
    }

    private void finishChallenge(MinecraftServer server) {
        // Snapshot results and transition to IDLE BEFORE payouts so an exception can never cause an infinite payout loop
        ChallengeType finishedType = this.currentType;
        boolean finishedAltHighest = this.altitudeHighest;
        List<Map.Entry<UUID, Double>> sorted = this.scores.entrySet().stream()
                .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed())
                .toList();
        Map<UUID, String> namesSnapshot = new HashMap<>(this.participantNames);

        cleanupBossBar();
        clearRunState();
        phase = Phase.IDLE;
        currentType = null;
        resetAutoTimer();

        if (finishedType == null) return;

        double serverGoalMult = (SmpCoreMod.getServerGoals() != null)
                ? SmpCoreMod.getServerGoals().getChallengeRewardMultiplier()
                : 1.0;
        double bonusMult = (sorted.size() >= 10 ? 1.5 : 1.0) * serverGoalMult;

        if (SmpCoreMod.getQuests() != null) {
            for (var entry : sorted) {
                ServerPlayer sp = server.getPlayerList().getPlayer(entry.getKey());
                if (sp != null) {
                    SmpCoreMod.getQuests().onChallengeParticipated(sp);
                }
            }
        }

        broadcastToUnmuted(server, Component.literal("===== [ 챌린지 종료: " + finishedType.title() + " ] =====")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));

        if (sorted.isEmpty()) {
            broadcastToUnmuted(server, Component.literal("참여 기록이 없어 보상이 지급되지 않았습니다.").withStyle(ChatFormatting.GRAY));
            return;
        }

        // Group tied scores and split the pooled slot rewards evenly across tied players (prevents tie-farming)
        record ChallengePayout(UUID uuid, String name, long gold) {}
        List<ChallengePayout> guildBonusPayouts = new ArrayList<>();
        List<Component> podiumMessages = new ArrayList<>();
        db.executeInTransaction(conn -> {
            long now = Instant.now().getEpochSecond();
            int i = 0;
            while (i < sorted.size()) {
                double rawVal = sorted.get(i).getValue();
                int groupStart = i;
                while (i < sorted.size() && Double.compare(sorted.get(i).getValue(), rawVal) == 0) {
                    i++;
                }
                int groupSize = i - groupStart;
                int rank = groupStart + 1;

                long baseGoldPool = 0L;
                int basePtsPool = 0;
                for (int k = groupStart; k < i; k++) {
                    int slotRank = k + 1;
                    if (slotRank == 1) {
                        baseGoldPool += 1000L;
                        basePtsPool += 3;
                    } else if (slotRank == 2) {
                        baseGoldPool += 600L;
                        basePtsPool += 2;
                    } else if (slotRank == 3) {
                        baseGoldPool += 300L;
                        basePtsPool += 1;
                    } else {
                        baseGoldPool += 50L;
                    }
                }

                long rewardGold = Math.max(Math.round(50 * bonusMult), Math.round((baseGoldPool * bonusMult) / groupSize));
                int rewardPts = basePtsPool / groupSize;
                boolean countsAsWin = (rank == 1 && rewardPts > 0);
                double displayVal = (finishedType == ChallengeType.ALTITUDE_EXTREME && !finishedAltHighest) ? -rawVal : rawVal;

                for (int k = groupStart; k < i; k++) {
                    UUID uuid = sorted.get(k).getKey();
                    String name = namesSnapshot.getOrDefault(uuid, "Player");

                    try {
                        economy.depositInTx(conn, uuid, name, rewardGold, "CHALLENGE_REWARD:" + finishedType.id() + ":rank" + rank);
                        guildBonusPayouts.add(new ChallengePayout(uuid, name, rewardGold));
                    } catch (ArithmeticException e) {
                        SmpCoreMod.LOGGER.error("Failed to deposit challenge reward (balance overflow) to {} ({})", name, uuid, e);
                    }
                    if (rewardPts > 0) {
                        addChallengePointsInTx(conn, uuid, name, rewardPts, countsAsWin, now);
                    }

                    if (rank <= 3) {
                        podiumMessages.add(Component.literal(rank + "위. ")
                                .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
                                .append(Component.literal(name + " ").withStyle(ChatFormatting.WHITE))
                                .append(Component.literal(String.format("(%.1f%s) ", displayVal, finishedType.unit())).withStyle(ChatFormatting.AQUA))
                                .append(Component.literal("→ +" + config.formatMoney(rewardGold) + " / +" + rewardPts + "pt")
                                        .withStyle(ChatFormatting.GREEN)));
                    }
                }
            }
            return null;
        });

        for (Component line : podiumMessages) {
            broadcastToUnmuted(server, line);
        }

        if (SmpCoreMod.getGuilds() != null) {
            for (ChallengePayout p : guildBonusPayouts) {
                SmpCoreMod.getGuilds().distributeActivityBonus(
                        server,
                        p.uuid(),
                        p.name(),
                        null,
                        p.gold(),
                        com.zero624.smpcore.guild.GuildService.BonusSource.CHALLENGE
                );
            }
        }
    }

    private ServerBossEvent getOrRefreshBossBar(ServerPlayer sp, Component title, BossEvent.BossBarColor color, float progress) {
        UUID id = sp.getUUID();
        ServerBossEvent bar = playerBossBars.get(id);
        ServerPlayer prevOwner = bossBarOwners.get(id);
        if (bar == null) {
            bar = new ServerBossEvent(UUID.randomUUID(), title, color, BossEvent.BossBarOverlay.PROGRESS);
            playerBossBars.put(id, bar);
            bossBarOwners.put(id, sp);
            bar.addPlayer(sp);
        } else if (prevOwner != sp) {
            // Player entity changed (respawn / End exit / fast reconnect): remove stale entity to prevent leak & duplicate packets
            if (prevOwner != null) {
                bar.removePlayer(prevOwner);
            }
            bossBarOwners.put(id, sp);
            bar.addPlayer(sp);
        }
        bar.setColor(color);
        bar.setName(title);
        bar.setProgress(progress);
        return bar;
    }

    private void updatePrepBossBars(MinecraftServer server, Component title, float progress) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        for (ServerPlayer sp : players) {
            UUID id = sp.getUUID();
            if (mutedPlayers.contains(id)) {
                removePlayerBossBar(id);
                continue;
            }
            getOrRefreshBossBar(sp, title, BossEvent.BossBarColor.YELLOW, progress);
        }
        pruneStaleBossBars(server, players.size());
    }

    private void updateActiveBossBar(MinecraftServer server) {
        if (currentType == null) return;
        long secs = Math.max(0, phaseTicksRemaining / 20);
        float totalTicks = currentType.durationMinutes() * 60f * 20f;
        float progress = Math.clamp(phaseTicksRemaining / totalTicks, 0f, 1f);

        List<Map.Entry<UUID, Double>> top3 = getCurrentTopScores(3);

        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        for (ServerPlayer sp : players) {
            UUID id = sp.getUUID();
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

            getOrRefreshBossBar(sp, title, BossEvent.BossBarColor.GREEN, progress);

            // Live TOP 3 + own score on per-player Scoreboard Sidebar (keeps ActionBar free for other messages!)
            updatePlayerSidebar(sp, top3, myScoreStr);
        }

        pruneStaleBossBars(server, players.size());
    }

    private void updatePlayerSidebar(ServerPlayer sp, List<Map.Entry<UUID, Double>> top3, String myScoreStr) {
        if (sp == null || sp.connection == null || !sp.connection.isAcceptingMessages() || currentType == null) return;
        UUID id = sp.getUUID();
        ServerGamePacketListenerImpl conn = sp.connection;
        ServerGamePacketListenerImpl prevConn = sidebarConnections.get(id);
        if (prevConn != conn) {
            sidebarConnections.put(id, conn);
            // Track by connection (not ServerPlayer): respawn & End-portal exit create a new ServerPlayer
            // while keeping the same client scoreboard. Send a defensive REMOVE (no-op if absent) before ADD.
            conn.send(new ClientboundSetObjectivePacket(sidebarObjective, ClientboundSetObjectivePacket.METHOD_REMOVE));
            conn.send(new ClientboundSetObjectivePacket(sidebarObjective, ClientboundSetObjectivePacket.METHOD_ADD));
            conn.send(new ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, sidebarObjective));
        }

        // Top divider
        sendSidebarLine(sp, "ch_0", 10,
                Component.literal("──────────────").withStyle(ChatFormatting.DARK_GRAY),
                BlankFormat.INSTANCE);

        if (top3.isEmpty()) {
            sendSidebarLine(sp, "ch_1", 9,
                    Component.literal("기록 대기 중...").withStyle(ChatFormatting.GRAY),
                    BlankFormat.INSTANCE);
            sp.connection.send(new ClientboundResetScorePacket("ch_2", SIDEBAR_OBJ_NAME));
            sp.connection.send(new ClientboundResetScorePacket("ch_3", SIDEBAR_OBJ_NAME));
        } else {
            ChatFormatting[] rankColors = {ChatFormatting.GOLD, ChatFormatting.YELLOW, ChatFormatting.AQUA};
            for (int i = 0; i < 3; i++) {
                String key = "ch_" + (i + 1);
                if (i < top3.size()) {
                    UUID uid = top3.get(i).getKey();
                    double val = formatDisplayScore(top3.get(i).getValue());
                    String name = participantNames.getOrDefault(uid, "?");
                    Component left = Component.literal((i + 1) + "위 ")
                            .withStyle(rankColors[i], ChatFormatting.BOLD)
                            .append(Component.literal(name).withStyle(ChatFormatting.WHITE));
                    Component right = Component.literal(String.format("%.1f%s", val, currentType.unit()))
                            .withStyle(ChatFormatting.AQUA);
                    sendSidebarLine(sp, key, 9 - i, left, new FixedFormat(right));
                } else {
                    sp.connection.send(new ClientboundResetScorePacket(key, SIDEBAR_OBJ_NAME));
                }
            }
        }

        // Bottom divider + player's own score
        sendSidebarLine(sp, "ch_4", 6,
                Component.literal("──────────────").withStyle(ChatFormatting.DARK_GRAY),
                BlankFormat.INSTANCE);
        sendSidebarLine(sp, "ch_5", 5,
                Component.literal("내 기록").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD),
                new FixedFormat(Component.literal(myScoreStr).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)));
    }

    private void sendSidebarLine(ServerPlayer sp, String key, int score, Component display, net.minecraft.network.chat.numbers.NumberFormat format) {
        sp.connection.send(new ClientboundSetScorePacket(
                key,
                SIDEBAR_OBJ_NAME,
                score,
                Optional.of(display),
                Optional.of(format)
        ));
    }

    private void removePlayerSidebar(UUID id) {
        ServerGamePacketListenerImpl conn = sidebarConnections.remove(id);
        if (conn != null && conn.isAcceptingMessages()) {
            conn.send(new ClientboundSetObjectivePacket(sidebarObjective, ClientboundSetObjectivePacket.METHOD_REMOVE));
        }
    }

    private void cleanupSidebars() {
        for (ServerGamePacketListenerImpl conn : sidebarConnections.values()) {
            if (conn != null && conn.isAcceptingMessages()) {
                conn.send(new ClientboundSetObjectivePacket(sidebarObjective, ClientboundSetObjectivePacket.METHOD_REMOVE));
            }
        }
        sidebarConnections.clear();
    }

    private void pruneStaleBossBars(MinecraftServer server, int onlineCount) {
        if (playerBossBars.size() <= onlineCount && sidebarConnections.size() <= onlineCount) return;
        var playerList = server.getPlayerList();
        playerBossBars.keySet().removeIf(id -> {
            if (playerList.getPlayer(id) == null) {
                playerBossBars.get(id).removeAllPlayers();
                bossBarOwners.remove(id);
                return true;
            }
            return false;
        });
        sidebarConnections.keySet().removeIf(id -> playerList.getPlayer(id) == null);
    }

    private void removePlayerBossBar(UUID id) {
        bossBarOwners.remove(id);
        ServerBossEvent bar = playerBossBars.remove(id);
        if (bar != null) {
            bar.removeAllPlayers();
        }
        removePlayerSidebar(id);
    }

    private void cleanupBossBar() {
        for (ServerBossEvent bar : playerBossBars.values()) {
            bar.removeAllPlayers();
        }
        playerBossBars.clear();
        bossBarOwners.clear();
        cleanupSidebars();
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
        List<ServerPlayer> overworldPlayers = server.getPlayerList().getPlayers().stream()
                .filter(sp -> sp.level().dimension() == Level.OVERWORLD)
                .toList();
        if (!overworldPlayers.isEmpty()) {
            double avgX = overworldPlayers.stream().mapToDouble(ServerPlayer::getX).average().orElse(base.getX());
            double avgZ = overworldPlayers.stream().mapToDouble(ServerPlayer::getZ).average().orElse(base.getZ());
            base = BlockPos.containing(avgX, 64, avgZ);
        }
        double angle = random.nextDouble() * Math.PI * 2.0;
        int dist = 500 + random.nextInt(1000);
        int x = base.getX() + (int) Math.round(Math.cos(angle) * dist);
        int z = base.getZ() + (int) Math.round(Math.sin(angle) * dist);
        BlockPos clamped = overworld.getWorldBorder().clampToBounds(x, 64, z);
        this.kothCenter = new BlockPos(clamped.getX(), 64, clamped.getZ());
    }

    public String buildDetailedRule() {
        if (currentType == null) return "";
        return switch (currentType) {
            case ALTITUDE_EXTREME -> altitudeHighest
                    ? "종료 시점 기준 가장 높은 Y좌표에 도달하세요!"
                    : "종료 시점 기준 가장 낮은 Y좌표에 도달하세요!";
            case TREASURE_SPEEDRUN -> (phase == Phase.PREP)
                    ? "챌린지 시작 시 지정 보물 아이템이 공개됩니다! 가장 먼저 획득해 인벤토리에 넣으세요!"
                    : "지정 아이템 [" + targetTreasureItem.getName(new ItemStack(targetTreasureItem)).getString() + "] 을(를) 가장 먼저 획득하세요!";
            case RANDOM_DEATH -> "지정 사인 [" + targetDeathCauseLabel + "] 으로 가장 먼저 사망하세요! (최초 1회 인벤토리 보호)";
            case KING_OF_THE_HILL -> String.format("오버월드 좌표 (X: %d, Z: %d) 반경 15블록 안에서 가장 오래 버티세요! (반경 내 PVP 비활성화)", kothCenter.getX(), kothCenter.getZ());
            default -> currentType.description();
        };
    }

    public boolean isMuted(UUID uuid) {
        return mutedPlayers.contains(uuid);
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
                    "SELECT uuid, name, total_points, weekly_points, wins FROM challenge_points WHERE total_points > 0 ORDER BY total_points DESC LIMIT ?")) {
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

    private void addChallengePointsInTx(Connection conn, UUID uuid, String name, int pts, boolean win, long now) throws SQLException {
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
