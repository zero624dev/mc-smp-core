package com.zero624.smpcore.challenge;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.farming.CropGrade;
import com.zero624.smpcore.util.SoundHelper;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.numbers.BlankFormat;
import net.minecraft.network.chat.numbers.FixedFormat;
import net.minecraft.network.protocol.game.ClientboundResetScorePacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PlaceOnFluidBlockItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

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
import java.util.concurrent.ConcurrentHashMap;

public class ChallengeService {
    public enum Phase { IDLE, PREP, ACTIVE }
    public enum RlglState { GREEN, WARNING, RED }

    public record RankingEntry(UUID uuid, String name, int totalPoints, int weeklyPoints, int wins) {}
    private record DimBlockPos(String dim, BlockPos pos) {}
    private record PreFallSnapshot(float effectiveHp, int totemUsedCount) {}
    private record ReturnPoint(UUID uuid, String sessionId, String worldId, double x, double y, double z, float yaw, float pitch) {}
    private record PullPair(UUID caster, UUID target) {}
    private record SymbolTrack(long boughtQty, long boughtCost, long realizedGross) {
        SymbolTrack addBuy(long qty, long cost) { return new SymbolTrack(boughtQty + qty, boughtCost + cost, realizedGross); }
        SymbolTrack addSell(long qty, long gross) {
            long sold = Math.min(boughtQty, qty);
            if (sold <= 0) return this;
            long effectiveGross = sold == qty ? gross : Math.round((double) gross * sold / qty);
            return new SymbolTrack(boughtQty - sold, boughtCost, realizedGross + effectiveGross);
        }
    }

    public static final String BOMB_TAG_KEY = "smpcore_bomb_tag";

    private static final int RLGL_GRACE_TICKS = 6;
    private static final int RLGL_PENALTY_COOLDOWN_TICKS = 40;
    private static final int BIOME_TP_LOCK_TICKS = 200; // 10 seconds
    private static final int LOW_HP_CHECK_INTERVAL_TICKS = 200; // 10 seconds
    private static final double LOW_HP_MIN_MOVE_DIST = 5.0;
    private static final int HOT_POTATO_STEAL_COOLDOWN_TICKS = 30; // 1.5 seconds
    private static final int FISHING_PAIR_COOLDOWN_TICKS = 100; // 5 seconds
    private static final int FISHING_CONSECUTIVE_LIMIT = 3;

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;
    private final Random random = new Random();

    private Phase phase = Phase.IDLE;
    private ChallengeType currentType = null;
    private String sessionId = "";
    private long phaseTicksRemaining = 0;
    private long activeElapsedTicks = 0;
    private long ticksUntilNextAuto = 0;

    private final Deque<ChallengeType> recentHistory = new ArrayDeque<>(3);
    private final Set<UUID> mutedPlayers = new HashSet<>();
    private final Map<UUID, Double> scores = new HashMap<>();
    private final Map<UUID, String> participantNames = new HashMap<>();

    // Gathering session state
    private final Set<UUID> gatheringParticipants = ConcurrentHashMap.newKeySet();
    private final Set<UUID> gatheringLeftPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> pendingJoinRestoreTick = new ConcurrentHashMap<>();
    private UUID gatheringHostUuid = null;
    private String gatheringHostName = null;
    private String gatheringWorldId = null;
    private double gatheringX = 0.0;
    private double gatheringY = 0.0;
    private double gatheringZ = 0.0;

    // Per-run state
    private boolean altitudeHighest = true;
    private Item targetTreasureItem = Items.CAKE;
    private String targetDeathCauseKey = "cactus";
    private String targetDeathCauseLabel = "선인장";
    private int speedrunFinishOrder = 0;

    private final Set<DimBlockPos> playerPlacedBlocks = new HashSet<>();
    private final Map<UUID, Vec3> lastPos = new HashMap<>();
    private final Map<UUID, ResourceKey<Level>> lastDim = new HashMap<>();
    private final Map<UUID, Double> fallStartY = new HashMap<>();
    private final Map<UUID, Set<String>> killedMobTypes = new HashMap<>();
    private final Map<UUID, PreFallSnapshot> preFallSnapshots = new HashMap<>();
    private final Set<UUID> altitudeMoved = new HashSet<>();

    // Reworked LOW_HP_SURVIVAL (anti-AFK: 10s check window, must move >= 5 blocks horizontally)
    private final Map<UUID, Vec3> lowHpWindowAnchor = new HashMap<>();
    private final Map<UUID, Integer> lowHpWindowTicks = new HashMap<>();
    private final Set<UUID> lowHpWindowActive = new HashSet<>();

    // RED_LIGHT_GREEN_LIGHT
    private RlglState rlglState = RlglState.GREEN;
    private int rlglStateTicksLeft = 160;
    private int rlglRedElapsed = 0;
    private final Map<UUID, Float> lastYaw = new HashMap<>();
    private final Map<UUID, Float> lastPitch = new HashMap<>();
    private final Map<UUID, Long> rlglPenaltyCooldownUntil = new HashMap<>();

    // BIOME_EXPLORER
    private final Map<UUID, Set<Identifier>> visitedBiomes = new HashMap<>();
    private final Map<UUID, Long> biomeLockUntilTick = new HashMap<>();

    // GLUTTONY_FEAST
    private final Map<UUID, Set<String>> eatenFoodIds = new HashMap<>();

    // DAMAGE_COLLECTOR
    private final Map<UUID, Set<String>> collectedDamageTypes = new HashMap<>();

    // REVERSE_HOT_POTATO
    private UUID hotPotatoHolder = null;
    private long hotPotatoLastStealTick = -1000L;
    private final Map<UUID, Integer> hotPotatoHeldTicks = new HashMap<>();

    // HUMAN_FISHING
    private final Map<PullPair, Long> fishingPairCooldownUntil = new HashMap<>();
    private final Map<UUID, UUID> fishingLastTarget = new HashMap<>();
    private final Map<UUID, Integer> fishingConsecutiveCount = new HashMap<>();

    // STOCK_LOSS_KING
    private final Map<UUID, Map<String, SymbolTrack>> stockTracks = new HashMap<>();

    // Per-player BossBar & Sidebar
    private final Map<UUID, ServerBossEvent> playerBossBars = new HashMap<>();
    private final Map<UUID, ServerPlayer> bossBarOwners = new HashMap<>();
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

    public static boolean isBombTag(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return false;
        return cd.copyTag().getBooleanOr(BOMB_TAG_KEY, false);
    }

    private static ItemStack createBombItem() {
        ItemStack stack = new ItemStack(Items.TNT);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("💣 폭탄! (끝까지 지켜라!)")
                .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        CompoundTag tag = new CompoundTag();
        tag.putBoolean(BOMB_TAG_KEY, true);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    public static void stripBombItems(ServerPlayer sp) {
        if (sp == null) return;
        Inventory inv = sp.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (isBombTag(inv.getItem(i))) {
                inv.setItem(i, ItemStack.EMPTY);
            }
        }
        if (sp.containerMenu != null && isBombTag(sp.containerMenu.getCarried())) {
            sp.containerMenu.setCarried(ItemStack.EMPTY);
        }
    }

    private void giveBombItem(ServerPlayer sp) {
        if (sp == null) return;
        stripBombItems(sp);
        ItemStack bomb = createBombItem();
        // Only add physical indicator TNT if there is a free slot — never drop the player's own items on the ground!
        if (!sp.getInventory().add(bomb)) {
            sp.sendOverlayMessage(Component.literal("[챌린지] 💣 인벤토리가 가득 차 폭탄 아이템 표시가 생략되었습니다 (폭탄 보유 중!)")
                    .withStyle(ChatFormatting.RED));
        }
    }

    private static boolean isGrassTargetBlock(Block b) {
        return b == Blocks.SHORT_GRASS
                || b == Blocks.TALL_GRASS
                || b == Blocks.FERN
                || b == Blocks.LARGE_FERN
                || b == Blocks.DEAD_BUSH
                || b == Blocks.SHORT_DRY_GRASS
                || b == Blocks.TALL_DRY_GRASS;
    }

    public boolean isTouchGrassActive() {
        return phase == Phase.ACTIVE && currentType == ChallengeType.TOUCH_GRASS;
    }

    public void registerEvents() {
        // On join: check for leftover gathering return point from disconnect/crash & strip stray bomb TNT
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer sp = handler.getPlayer();
            UUID id = sp.getUUID();
            stripBombItems(sp);
            ReturnPoint rp = loadReturnPoint(id);
            if (rp != null) {
                boolean activeSameSession = (phase != Phase.IDLE
                        && currentType != null
                        && currentType.isGatheringType()
                        && sessionId.equals(rp.sessionId()));
                if (!activeSameSession) {
                    // Schedule restoration 1 tick later so client finishes login cleanly
                    pendingJoinRestoreTick.put(id, server.getTickCount() + 1L);
                } else {
                    gatheringParticipants.add(id);
                }
            }
        });

        // On disconnect: keep DB return point for crash/reconnect safety; transfer bomb if holder leaves
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ServerPlayer sp = handler.getPlayer();
            UUID id = sp.getUUID();
            removePlayerBossBar(id);
            lastPos.remove(id);
            lastDim.remove(id);
            lastYaw.remove(id);
            lastPitch.remove(id);
            fallStartY.remove(id);
            preFallSnapshots.remove(id);
            lowHpWindowAnchor.remove(id);
            lowHpWindowTicks.remove(id);
            lowHpWindowActive.remove(id);
            pendingJoinRestoreTick.remove(id);
            stripBombItems(sp);
            if (phase == Phase.ACTIVE && currentType == ChallengeType.ALTITUDE_EXTREME) {
                scores.remove(id);
            }
            if (phase == Phase.ACTIVE && currentType == ChallengeType.REVERSE_HOT_POTATO && id.equals(hotPotatoHolder)) {
                transferHotPotatoAway(server, sp, id);
            }
        });

        // Block placing/using bomb TNT anywhere + track player-placed grass & block bonemeal during TOUCH_GRASS
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            ItemStack held = sp.getItemInHand(hand);
            if (isBombTag(held)) {
                sp.sendOverlayMessage(Component.literal("[챌린지] 폭탄 아이템은 설치하거나 사용할 수 없습니다!")
                        .withStyle(ChatFormatting.RED));
                return InteractionResult.FAIL;
            }
            if (isGatheringParticipant(sp.getUUID())) {
                BlockState clicked = world.getBlockState(hitResult.getBlockPos());
                boolean allowedDoorInteract = !sp.isShiftKeyDown() && isGatheringInteractiveBlock(clicked);
                if (!allowedDoorInteract && isBlockPlacementItem(held)) {
                    sp.sendOverlayMessage(Component.literal("[챌린지] 집결형 챌린지 참가 중에는 블록을 설치할 수 없습니다!")
                            .withStyle(ChatFormatting.RED));
                    return InteractionResult.FAIL;
                }
            }
            if (phase == Phase.IDLE || currentType != ChallengeType.TOUCH_GRASS) {
                return InteractionResult.PASS;
            }
            if (phase == Phase.ACTIVE && held.is(Items.BONE_MEAL)) {
                sp.sendOverlayMessage(Component.literal("[챌린지] 풀 만지기 챌린지 중에는 뼛가루를 사용할 수 없습니다!")
                        .withStyle(ChatFormatting.YELLOW));
                return InteractionResult.FAIL;
            }
            if (!sp.isCreative() && !held.isEmpty() && held.getItem() instanceof BlockItem blockItem) {
                Block block = blockItem.getBlock();
                if (isGrassTargetBlock(block)) {
                    String dim = world.dimension().identifier().toString();
                    BlockPos hitPos = hitResult.getBlockPos();
                    BlockPos placePos = world.getBlockState(hitPos).canBeReplaced()
                            ? hitPos.immutable()
                            : hitPos.relative(hitResult.getDirection()).immutable();
                    if (world.getBlockState(placePos).canBeReplaced()) {
                        playerPlacedBlocks.add(new DimBlockPos(dim, placePos));
                        if (block == Blocks.TALL_GRASS || block == Blocks.LARGE_FERN) {
                            playerPlacedBlocks.add(new DimBlockPos(dim, placePos.above()));
                        }
                    }
                }
            }
            return InteractionResult.PASS;
        });

        // Block putting bomb TNT into ItemFrames, ArmorStands, Allays, etc.
        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (!world.isClientSide() && player instanceof ServerPlayer sp && isBombTag(sp.getItemInHand(hand))) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });

        // Block liquid/water-surface block placement (buckets, lily pads, etc.) while participating in gathering events
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (world.isClientSide() || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            if (!isGatheringParticipant(sp.getUUID())) {
                return InteractionResult.PASS;
            }
            ItemStack held = sp.getItemInHand(hand);
            if (held.getItem() instanceof PlaceOnFluidBlockItem
                    || (held.getItem() instanceof BucketItem && !held.is(Items.BUCKET))) {
                sp.sendOverlayMessage(Component.literal("[챌린지] 집결형 챌린지 참가 중에는 블록을 설치할 수 없습니다!")
                        .withStyle(ChatFormatting.RED));
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });

        // TOUCH_GRASS breaking handler (excludes player-placed & creative)
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (phase != Phase.ACTIVE || currentType != ChallengeType.TOUCH_GRASS) return;
            if (!(player instanceof ServerPlayer sp)) return;
            if (sp.isCreative() || sp.isSpectator()) return;
            if (com.zero624.smpcore.enchant.CustomEnchantHandler.isAreaMining()) return;
            String dim = world.dimension().identifier().toString();
            if (playerPlacedBlocks.remove(new DimBlockPos(dim, pos))) return;
            if (isGrassTargetBlock(state.getBlock())) {
                addScore(sp, 1.0);
            }
        });

        // REVERSE_HOT_POTATO bomb steal on player hit
        AttackEntityCallback.EVENT.register((player, world, hand, target, hitResult) -> {
            if (phase != Phase.ACTIVE || currentType != ChallengeType.REVERSE_HOT_POTATO) {
                return InteractionResult.PASS;
            }
            if (world.isClientSide() || !(player instanceof ServerPlayer attacker) || !(target instanceof ServerPlayer victim)) {
                return InteractionResult.PASS;
            }
            if (!victim.getUUID().equals(hotPotatoHolder) || attacker.getUUID().equals(hotPotatoHolder)) {
                return InteractionResult.PASS;
            }
            if (!gatheringParticipants.contains(attacker.getUUID())) {
                attacker.sendOverlayMessage(Component.literal("[챌린지] /challenge join 으로 참가해야 폭탄을 빼앗을 수 있습니다!")
                        .withStyle(ChatFormatting.YELLOW));
                return InteractionResult.FAIL;
            }
            if (activeElapsedTicks - hotPotatoLastStealTick < HOT_POTATO_STEAL_COOLDOWN_TICKS) {
                return InteractionResult.FAIL;
            }
            hotPotatoLastStealTick = activeElapsedTicks;
            hotPotatoHolder = attacker.getUUID();
            stripBombItems(victim);
            giveBombItem(attacker);

            Vec3 kb = victim.position().subtract(attacker.position()).normalize().scale(0.6);
            victim.push(kb.x, 0.25, kb.z);
            victim.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(victim));

            SoundHelper.play(attacker, SoundEvents.TNT_PRIMED, 0.9f, 1.2f);
            SoundHelper.play(victim, SoundEvents.ANVIL_LAND, 0.7f, 1.4f);
            broadcastToUnmuted(attacker.level().getServer(),
                    Component.literal("💣 [내 폭탄 내놔!] ")
                            .withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
                            .append(Component.literal(attacker.getName().getString()).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                            .append(Component.literal("님이 ").withStyle(ChatFormatting.WHITE))
                            .append(Component.literal(victim.getName().getString()).withStyle(ChatFormatting.GRAY))
                            .append(Component.literal("님의 폭탄을 빼앗았습니다!").withStyle(ChatFormatting.WHITE)));
            return InteractionResult.FAIL; // cancel damage
        });

        // Disable PVP among gathering arena participants + record pre-fall HP/totem state for MAX_FALL_SURVIVE
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (phase != Phase.IDLE && currentType != null && currentType.isGatheringType()
                    && entity instanceof ServerPlayer victim
                    && source.getEntity() instanceof ServerPlayer attacker
                    && !victim.equals(attacker)
                    && (gatheringParticipants.contains(victim.getUUID()) || gatheringParticipants.contains(attacker.getUUID()))) {
                return false;
            }
            if (phase == Phase.ACTIVE && currentType == ChallengeType.MAX_FALL_SURVIVE
                    && entity instanceof ServerPlayer victim
                    && source.is(DamageTypes.FALL)
                    && victim.isAlive()
                    && !victim.isCreative()
                    && !victim.isSpectator()) {
                float effHp = victim.getHealth() + victim.getAbsorptionAmount();
                int totemCount = victim.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
                preFallSnapshots.put(victim.getUUID(), new PreFallSnapshot(effHp, totemCount));
            }
            return true;
        });

        // Combat challenges (MONSTER_CODEX, LONG_RANGE_SNIPER, CREEPER_HUNTER)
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
                case CREEPER_HUNTER -> {
                    if (killedEntity instanceof Creeper) {
                        addScore(sp, 1.0);
                    }
                }
                default -> {}
            }
        });

        // Damage tracking: MAX_FALL_SURVIVE & DAMAGE_COLLECTOR
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (phase != Phase.ACTIVE || !(entity instanceof ServerPlayer sp)) return;
            if (sp.isCreative() || sp.isSpectator()) return;
            PreFallSnapshot preFall = source.is(DamageTypes.FALL) ? preFallSnapshots.remove(sp.getUUID()) : null;
            if (damageTaken <= 0.0f) return;

            if (currentType == ChallengeType.MAX_FALL_SURVIVE
                    && source.is(DamageTypes.FALL)
                    && sp.isAlive()
                    && sp.getHealth() > 0
                    && preFall != null) {
                int totemAfter = sp.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
                if (totemAfter > preFall.totemUsedCount()) {
                    return;
                }
                float afterEffHp = sp.getHealth() + sp.getAbsorptionAmount();
                float actualLost = preFall.effectiveHp() - afterEffHp;
                if (actualLost > 0.0f) {
                    setMaxScore(sp, Math.round(actualLost * 10.0) / 10.0);
                }
            } else if (currentType == ChallengeType.DAMAGE_COLLECTOR) {
                String key;
                if (source.getEntity() instanceof ServerPlayer attacker && !attacker.equals(sp)) {
                    key = "smpcore:player_attack";
                } else {
                    key = source.typeHolder().unwrapKey()
                            .map(rk -> rk.identifier().toString())
                            .orElse("unknown");
                }
                Set<String> set = collectedDamageTypes.computeIfAbsent(sp.getUUID(), k -> new HashSet<>());
                if (set.add(key)) {
                    setScore(sp, set.size());
                    sp.sendOverlayMessage(Component.literal("[맞아야 제맛] 새 피해 유형 수집! (" + set.size() + "종)")
                            .withStyle(ChatFormatting.GOLD));
                }
            }
        });

        // Death cleanup + DAMAGE_COLLECTOR lose half on death + HOT_POTATO transfer on death
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> {
            if (phase != Phase.ACTIVE || !(entity instanceof ServerPlayer sp)) return;
            UUID id = sp.getUUID();
            preFallSnapshots.remove(id);
            fallStartY.remove(id);
            if (currentType == ChallengeType.DAMAGE_COLLECTOR) {
                Set<String> set = collectedDamageTypes.get(id);
                if (set != null && !set.isEmpty()) {
                    List<String> keys = new ArrayList<>(set);
                    int removeCount = Math.max(1, keys.size() / 2);
                    for (int i = 0; i < removeCount && !keys.isEmpty(); i++) {
                        String removed = keys.remove(random.nextInt(keys.size()));
                        set.remove(removed);
                    }
                    if (set.isEmpty()) {
                        scores.remove(id);
                    } else {
                        setScore(sp, set.size());
                    }
                    sp.sendSystemMessage(Component.literal("[맞아야 제맛] 사망하여 수집한 피해 유형의 절반을 잃었습니다! (남은: " + set.size() + "종)")
                            .withStyle(ChatFormatting.RED));
                }
            } else if (currentType == ChallengeType.REVERSE_HOT_POTATO && id.equals(hotPotatoHolder)) {
                stripBombItems(sp);
                transferHotPotatoAway(sp.level().getServer(), sp, id);
            }
        });

        // Death challenge with temporary inventory save (1x per player on first qualifying death)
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
                virtualRespawn(sp);
                return false;
            }
            return true;
        });
    }

    private void virtualRespawn(ServerPlayer sp) {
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

    // ---- External & Mixin Callbacks ----

    /** Kept as no-op for legacy mixin compatibility. */
    public void onAnimalBred(ServerPlayer sp) {}

    /** Kept as no-op for legacy mixin compatibility. */
    public void onVillagerTrade(ServerPlayer sp, int emeraldsSpent) {}

    /** Called from FishingHookMixin when a player actually catches an item with a fishing rod. */
    public void onPlayerFishCatch(ServerPlayer sp) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.MASTER_ANGLER) return;
        if (sp == null || sp.isCreative() || sp.isSpectator()) return;
        addScore(sp, 1.0);
    }

    /** Called from FishingHookMixin when pulling a hooked entity (HUMAN_FISHING). */
    public void onHumanFishingPull(ServerPlayer caster, Entity target) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.HUMAN_FISHING) return;
        if (caster == null || target == null || caster.isCreative() || caster.isSpectator()) return;
        if (!gatheringParticipants.contains(caster.getUUID())) return;
        if (caster.equals(target)) return;

        double pts;
        if (target instanceof ServerPlayer tp) {
            if (!gatheringParticipants.contains(tp.getUUID())) return;
            pts = 3.0;
        } else if (target instanceof Mob) {
            pts = 1.0;
        } else {
            return;
        }

        UUID cid = caster.getUUID();
        UUID tid = target.getUUID();
        PullPair pair = new PullPair(cid, tid);
        Long cdUntil = fishingPairCooldownUntil.get(pair);
        if (cdUntil != null && activeElapsedTicks < cdUntil) {
            return;
        }
        fishingPairCooldownUntil.put(pair, activeElapsedTicks + FISHING_PAIR_COOLDOWN_TICKS);

        UUID prevTarget = fishingLastTarget.get(cid);
        if (tid.equals(prevTarget)) {
            int count = fishingConsecutiveCount.merge(cid, 1, Integer::sum);
            if (count > FISHING_CONSECUTIVE_LIMIT) {
                caster.sendOverlayMessage(Component.literal("[인간 낚시] 같은 대상 연속 3회 초과! 다른 대상을 낚으세요.")
                        .withStyle(ChatFormatting.YELLOW));
                return;
            }
        } else {
            fishingLastTarget.put(cid, tid);
            fishingConsecutiveCount.put(cid, 1);
        }

        addScore(caster, pts);
        SoundHelper.play(caster, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.5f, 1.4f);
        caster.sendOverlayMessage(Component.literal("[인간 낚시] +" + (int) pts + "점!")
                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
    }

    /** Called from CustomFarmingHandler when a graded bonus crop drops. */
    public void onCustomCropHarvest(ServerPlayer sp, CropGrade grade) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.GOLDEN_HARVEST) return;
        if (sp == null || sp.isCreative() || sp.isSpectator() || grade == null) return;
        if (grade == CropGrade.SPECIAL) {
            addScore(sp, 1.0);
        } else if (grade == CropGrade.GOLDEN) {
            addScore(sp, 3.0);
        }
    }

    /** Called from EnchantShopGui when an enhancement fails and Gold is burned. */
    public void onEnhanceFail(ServerPlayer sp, long costGold) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.ENHANCE_FAIL_KING) return;
        if (sp == null || sp.isCreative() || sp.isSpectator() || costGold <= 0L) return;
        addScore(sp, costGold);
    }

    /** Called from StockService after a successful stock buy. */
    public void onStockBuy(ServerPlayer sp, String symbol, long qty, long totalCost) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.STOCK_LOSS_KING) return;
        if (sp == null || qty <= 0L || totalCost <= 0L) return;
        participantNames.put(sp.getUUID(), sp.getName().getString());
        stockTracks.computeIfAbsent(sp.getUUID(), k -> new HashMap<>())
                .merge(symbol, new SymbolTrack(qty, totalCost, 0L), (a, b) -> a.addBuy(qty, totalCost));
        updateLiveStockLossScore(sp);
    }

    /** Called from StockService after a successful stock sell (gross is PRE-FEE trade value). */
    public void onStockSell(ServerPlayer sp, String symbol, long qty, long grossPreFee) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.STOCK_LOSS_KING) return;
        if (sp == null || qty <= 0L || grossPreFee < 0L) return;
        Map<String, SymbolTrack> map = stockTracks.get(sp.getUUID());
        if (map == null || !map.containsKey(symbol)) return;
        map.computeIfPresent(symbol, (s, t) -> t.addSell(qty, grossPreFee));
        updateLiveStockLossScore(sp);
    }

    /** Called from StockService when a 2:1 split or 1:N merge occurs. */
    public void onStockSplitOrMerge(String symbol, boolean isSplit2To1, long ratio, long mergeBeforePrice) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.STOCK_LOSS_KING) return;
        long safeRatio = Math.max(2L, ratio);
        for (Map<String, SymbolTrack> map : stockTracks.values()) {
            map.computeIfPresent(symbol, (s, t) -> {
                if (isSplit2To1) {
                    return new SymbolTrack(t.boughtQty() * safeRatio, t.boughtCost(), t.realizedGross());
                } else {
                    long remainder = t.boughtQty() % safeRatio;
                    long oddRefundGross = remainder * Math.max(0L, mergeBeforePrice);
                    return new SymbolTrack(t.boughtQty() / safeRatio, t.boughtCost(), t.realizedGross() + oddRefundGross);
                }
            });
        }
    }

    /** Called from StockService after every 5-minute price cycle to refresh live STOCK_LOSS_KING leaderboard. */
    public void onStockPricesUpdated(MinecraftServer server) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.STOCK_LOSS_KING) return;
        for (UUID uid : new ArrayList<>(stockTracks.keySet())) {
            Double pct = computeStockReturnPercent(uid);
            if (pct != null && pct < 0.0) {
                scores.put(uid, Math.round((-pct) * 10.0) / 10.0);
            } else {
                scores.remove(uid);
            }
        }
        if (server != null) {
            updateActiveBossBar(server);
        }
    }

    private void updateLiveStockLossScore(ServerPlayer sp) {
        Double pct = computeStockReturnPercent(sp.getUUID());
        if (pct != null && pct < 0.0) {
            setScore(sp, Math.round((-pct) * 10.0) / 10.0); // store positive loss magnitude for descending leaderboard
        } else {
            scores.remove(sp.getUUID());
        }
    }

    private Double computeStockReturnPercent(UUID uuid) {
        Map<String, SymbolTrack> map = stockTracks.get(uuid);
        if (map == null || map.isEmpty() || SmpCoreMod.getStocks() == null) return null;
        long totalCost = 0L;
        double totalVal = 0.0;
        for (Map.Entry<String, SymbolTrack> e : map.entrySet()) {
            SymbolTrack t = e.getValue();
            totalCost += t.boughtCost();
            totalVal += t.realizedGross();
            if (t.boughtQty() > 0) {
                long price = SmpCoreMod.getStocks().getCurrentPrice(e.getKey());
                totalVal += (double) t.boughtQty() * price;
            }
        }
        if (totalCost < Math.max(1L, config.stockLossMinInvestGold)) return null;
        return ((totalVal - totalCost) / totalCost) * 100.0;
    }

    /** Called from PlayerConsumeMixin so players can eat even at full hunger during GLUTTONY_FEAST. */
    public boolean isGluttonyActiveFor(ServerPlayer sp) {
        return phase == Phase.ACTIVE
                && currentType == ChallengeType.GLUTTONY_FEAST
                && sp != null && !sp.isCreative() && !sp.isSpectator();
    }

    /** Called from LivingEntityConsumeMixin when a player finishes eating a FoodProperties item. */
    public void onFoodConsumed(ServerPlayer sp, Item item, FoodProperties food) {
        if (phase != Phase.ACTIVE || currentType != ChallengeType.GLUTTONY_FEAST) return;
        if (sp == null || sp.isCreative() || sp.isSpectator() || food == null) return;
        if ("CALORIE".equalsIgnoreCase(config.gluttonyMode)) {
            double pts = Math.round((food.nutrition() + food.saturation()) * 10.0) / 10.0;
            addScore(sp, Math.max(1.0, pts));
        } else {
            String itemId = BuiltInRegistries.ITEM.getKey(item).toString();
            Set<String> set = eatenFoodIds.computeIfAbsent(sp.getUUID(), k -> new HashSet<>());
            double pts = set.add(itemId) ? 5.0 : 1.0;
            addScore(sp, pts);
        }
    }

    /** Called from ServerPlayerTeleportMixin (MovementGuard). */
    public void onPlayerTeleported(ServerPlayer sp) {
        if (phase != Phase.ACTIVE || sp == null || currentType == null) return;
        UUID id = sp.getUUID();
        if (currentType == ChallengeType.BIOME_EXPLORER) {
            biomeLockUntilTick.put(id, activeElapsedTicks + BIOME_TP_LOCK_TICKS);
        }
        if (currentType == ChallengeType.RED_LIGHT_GREEN_LIGHT) {
            lastPos.put(id, sp.position());
            lastDim.put(id, sp.level().dimension());
            lastYaw.put(id, sp.getYRot());
            lastPitch.put(id, sp.getXRot());
        }
    }

    // ---- Gathering Arena Join / Leave / Safety ----

    public boolean isGatheringParticipant(UUID uuid) {
        return phase != Phase.IDLE
                && currentType != null
                && currentType.isGatheringType()
                && gatheringParticipants.contains(uuid);
    }

    private static boolean isBlockPlacementItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        Item item = stack.getItem();
        return item instanceof BlockItem
                || (item instanceof BucketItem && !stack.is(Items.BUCKET))
                || stack.is(Items.FLINT_AND_STEEL)
                || stack.is(Items.FIRE_CHARGE);
    }

    private static boolean isGatheringInteractiveBlock(BlockState state) {
        Block b = state.getBlock();
        return b instanceof DoorBlock
                || b instanceof TrapDoorBlock
                || b instanceof FenceGateBlock
                || b instanceof ButtonBlock
                || b instanceof LeverBlock;
    }

    private void pickGatheringHostAndLocation(MinecraftServer server) {
        List<ServerPlayer> allPlayers = server.getPlayerList().getPlayers();
        List<ServerPlayer> survivalCandidates = new ArrayList<>();
        for (ServerPlayer sp : allPlayers) {
            if (sp.isAlive() && !sp.isSpectator() && !sp.isCreative()) {
                survivalCandidates.add(sp);
            }
        }
        ServerPlayer host = null;
        if (!survivalCandidates.isEmpty()) {
            host = survivalCandidates.get(random.nextInt(survivalCandidates.size()));
        } else if (!allPlayers.isEmpty()) {
            host = allPlayers.get(random.nextInt(allPlayers.size()));
        }

        if (host != null) {
            this.gatheringHostUuid = host.getUUID();
            this.gatheringHostName = host.getName().getString();
            this.gatheringWorldId = host.level().dimension().identifier().toString();
            BlockPos safePos = findSafeSurfacePos(host.level(), host.getX(), host.getY(), host.getZ());
            this.gatheringX = safePos.getX() + 0.5;
            this.gatheringY = safePos.getY();
            this.gatheringZ = safePos.getZ() + 0.5;

            if (host.isAlive() && !host.isSpectator() && !host.isCreative()) {
                UUID hostId = host.getUUID();
                if (pendingJoinRestoreTick.remove(hostId) != null) {
                    restorePlayerFromDb(server, host);
                } else {
                    ReturnPoint stale = loadReturnPoint(hostId);
                    if (stale != null && !sessionId.equals(stale.sessionId())) {
                        restorePlayerFromDb(server, host);
                    }
                }
                if (loadReturnPoint(hostId) == null) {
                    ReturnPoint rp = new ReturnPoint(
                            hostId, sessionId,
                            host.level().dimension().identifier().toString(),
                            host.getX(), host.getY(), host.getZ(),
                            host.getYRot(), host.getXRot()
                    );
                    saveReturnPoint(rp);
                }
                gatheringParticipants.add(hostId);
                participantNames.put(hostId, host.getName().getString());
                host.sendSystemMessage(Component.literal("[챌린지] 집결지 호스트로 지목되어 자동 참가되었습니다! (이탈: /challenge leave)")
                        .withStyle(ChatFormatting.GREEN));
            }
        } else {
            this.gatheringHostUuid = null;
            this.gatheringHostName = null;
            this.gatheringWorldId = config.gatheringArenaWorld;
            this.gatheringX = config.gatheringArenaX;
            this.gatheringY = config.gatheringArenaY;
            this.gatheringZ = config.gatheringArenaZ;
        }
    }

    private String formatGatheringLocation() {
        String dimLabel = switch (gatheringWorldId == null ? "" : gatheringWorldId) {
            case "minecraft:the_nether" -> "[네더] ";
            case "minecraft:the_end" -> "[엔드] ";
            default -> "";
        };
        String coords = String.format("%s(%d, %d, %d)", dimLabel,
                (int) Math.floor(gatheringX), (int) Math.floor(gatheringY), (int) Math.floor(gatheringZ));
        if (gatheringHostName != null) {
            return gatheringHostName + "님 위치 " + coords;
        }
        return coords;
    }

    public String joinGathering(ServerPlayer sp) {
        if (phase == Phase.IDLE || currentType == null || !currentType.isGatheringType()) {
            return "현재 집결형 챌린지가 진행 중이 아닙니다.";
        }
        if (!sp.isAlive() || sp.isSpectator() || sp.isCreative()) {
            return "생존(서바이벌) 상태에서만 집결형 챌린지에 참가할 수 있습니다.";
        }
        UUID id = sp.getUUID();
        if (gatheringParticipants.contains(id)) {
            return "이미 참가 중입니다!";
        }
        if (gatheringLeftPlayers.contains(id)) {
            return "이미 중도 이탈하여 재참가할 수 없습니다.";
        }
        MinecraftServer server = sp.level().getServer();
        ServerLevel targetLevel = resolveGatheringLevel(server);
        if (targetLevel == null) {
            return "집결 월드를 찾을 수 없습니다.";
        }

        // Drain any stale return point from a previous session before saving the new one
        if (pendingJoinRestoreTick.remove(id) != null) {
            restorePlayerFromDb(server, sp);
        } else {
            ReturnPoint stale = loadReturnPoint(id);
            if (stale != null && !sessionId.equals(stale.sessionId())) {
                restorePlayerFromDb(server, sp);
            }
        }

        // Do not overwrite an existing DB return point for the current session
        if (loadReturnPoint(id) == null) {
            sp.stopRiding();
            if (sp.isFallFlying()) sp.stopFallFlying();
            ReturnPoint rp = new ReturnPoint(
                    id, sessionId,
                    sp.level().dimension().identifier().toString(),
                    sp.getX(), sp.getY(), sp.getZ(),
                    sp.getYRot(), sp.getXRot()
            );
            saveReturnPoint(rp);
        }

        BlockPos safePos = findSafeSurfacePos(targetLevel, gatheringX, gatheringY, gatheringZ);
        sp.resetFallDistance();
        sp.teleportTo(targetLevel, safePos.getX() + 0.5, safePos.getY(), safePos.getZ() + 0.5,
                Set.of(), sp.getYRot(), sp.getXRot(), false);
        int graceTicks = Math.max(20, config.gatheringReturnGraceSeconds * 20);
        sp.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, graceTicks, 4, false, false, true));

        gatheringParticipants.add(id);
        participantNames.put(id, sp.getName().getString());
        SoundHelper.play(sp, SoundEvents.ENDERMAN_TELEPORT, 0.7f, 1.1f);
        return null;
    }

    private static BlockPos findSafeSurfacePos(ServerLevel level, double x, double preferredY, double z) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int py = (int) Math.floor(preferredY);
        BlockPos preferred = new BlockPos(bx, py, bz);
        if (py > level.getMinY() + 1 && isStandable(level, preferred)) {
            return preferred;
        }
        // Handle standing on bottom slabs, stairs, carpets, snow layers inside roofed buildings
        BlockPos above = preferred.above();
        if (py + 1 > level.getMinY() + 1 && isStandable(level, above)) {
            return above;
        }
        // Check surface heightmap first (prevents suffocating in hills or underground)
        int surfY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
        BlockPos surface = new BlockPos(bx, Math.max(level.getMinY() + 1, surfY), bz);
        if (isStandable(level, surface)) {
            return surface;
        }
        return findSafeRespawnPos(level, surface);
    }

    private static boolean isStandable(ServerLevel level, BlockPos pos) {
        BlockState feet = level.getBlockState(pos);
        BlockState head = level.getBlockState(pos.above());
        BlockState below = level.getBlockState(pos.below());
        return feet.getCollisionShape(level, pos).isEmpty()
                && head.getCollisionShape(level, pos.above()).isEmpty()
                && feet.getFluidState().isEmpty()
                && !below.getCollisionShape(level, pos.below()).isEmpty();
    }

    /** Called during SERVER_STOPPING to safely restore online gathering participants and strip stray bomb items. */
    public void onServerStopping(MinecraftServer server) {
        if (server == null) return;
        if (phase != Phase.IDLE && currentType != null && currentType.isGatheringType()) {
            restoreAllParticipants(server);
        } else {
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                stripBombItems(sp);
            }
        }
    }

    public String leaveGathering(ServerPlayer sp) {
        UUID id = sp.getUUID();
        if (!gatheringParticipants.contains(id)) {
            return "현재 집결형 챌린지에 참가 중이 아닙니다.";
        }
        gatheringParticipants.remove(id);
        gatheringLeftPlayers.add(id);
        stripBombItems(sp);
        restorePlayerFromDb(sp.level().getServer(), sp);
        if (phase == Phase.ACTIVE && currentType == ChallengeType.REVERSE_HOT_POTATO && id.equals(hotPotatoHolder)) {
            transferHotPotatoAway(sp.level().getServer(), sp, id);
        }
        return null;
    }

    private ServerLevel resolveGatheringLevel(MinecraftServer server) {
        if (server == null) return null;
        if (gatheringWorldId != null && !gatheringWorldId.isEmpty()) {
            try {
                Identifier rl = Identifier.parse(gatheringWorldId);
                ServerLevel lvl = server.getLevel(ResourceKey.create(Registries.DIMENSION, rl));
                if (lvl != null) return lvl;
            } catch (Exception ignored) {}
        }
        return resolveArenaLevel(server);
    }

    private ServerLevel resolveArenaLevel(MinecraftServer server) {
        if (server == null) return null;
        try {
            Identifier rl = Identifier.parse(config.gatheringArenaWorld);
            ServerLevel lvl = server.getLevel(ResourceKey.create(Registries.DIMENSION, rl));
            if (lvl != null) return lvl;
        } catch (Exception ignored) {}
        return server.overworld();
    }

    private void saveReturnPoint(ReturnPoint rp) {
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT OR IGNORE INTO challenge_return_points
                    (player_uuid, session_id, world_id, x, y, z, yaw, pitch, joined_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)) {
                ps.setString(1, rp.uuid().toString());
                ps.setString(2, rp.sessionId());
                ps.setString(3, rp.worldId());
                ps.setDouble(4, rp.x());
                ps.setDouble(5, rp.y());
                ps.setDouble(6, rp.z());
                ps.setFloat(7, rp.yaw());
                ps.setFloat(8, rp.pitch());
                ps.setLong(9, Instant.now().getEpochSecond());
                ps.executeUpdate();
            }
            return null;
        });
    }

    private ReturnPoint loadReturnPoint(UUID uuid) {
        return db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT session_id, world_id, x, y, z, yaw, pitch FROM challenge_return_points WHERE player_uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return new ReturnPoint(
                                uuid,
                                rs.getString("session_id"),
                                rs.getString("world_id"),
                                rs.getDouble("x"),
                                rs.getDouble("y"),
                                rs.getDouble("z"),
                                rs.getFloat("yaw"),
                                rs.getFloat("pitch")
                        );
                    }
                }
            }
            return null;
        });
    }

    private void deleteReturnPoint(UUID uuid) {
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM challenge_return_points WHERE player_uuid = ?")) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            }
            return null;
        });
    }

    private void restorePlayerFromDb(MinecraftServer server, ServerPlayer sp) {
        if (sp == null || server == null) return;
        ReturnPoint rp = loadReturnPoint(sp.getUUID());
        stripBombItems(sp);
        if (rp == null) return;
        ServerLevel targetLevel = server.overworld();
        try {
            Identifier rl = Identifier.parse(rp.worldId());
            ServerLevel lvl = server.getLevel(ResourceKey.create(Registries.DIMENSION, rl));
            if (lvl != null) targetLevel = lvl;
        } catch (Exception ignored) {}
        sp.stopRiding();
        sp.resetFallDistance();
        sp.teleportTo(targetLevel, rp.x(), rp.y(), rp.z(), Set.of(), rp.yaw(), rp.pitch(), false);
        int graceTicks = Math.max(20, config.gatheringReturnGraceSeconds * 20);
        sp.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, graceTicks, 4, false, false, true));
        deleteReturnPoint(sp.getUUID());
        sp.sendSystemMessage(Component.literal("[챌린지] 원래 위치로 안전하게 복귀했습니다.")
                .withStyle(ChatFormatting.GREEN));
    }

    private void restoreAllParticipants(MinecraftServer server) {
        for (UUID id : new ArrayList<>(gatheringParticipants)) {
            ServerPlayer sp = server.getPlayerList().getPlayer(id);
            if (sp != null) {
                restorePlayerFromDb(server, sp);
            }
        }
        // Also strip stray bomb items from all online players
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            stripBombItems(sp);
        }
        gatheringParticipants.clear();
        gatheringLeftPlayers.clear();
    }

    private void transferHotPotatoAway(MinecraftServer server, ServerPlayer from, UUID oldId) {
        List<ServerPlayer> candidates = new ArrayList<>();
        for (UUID id : gatheringParticipants) {
            if (id.equals(oldId)) continue;
            ServerPlayer sp = server.getPlayerList().getPlayer(id);
            if (sp != null && sp.isAlive() && !sp.isRemoved()) {
                candidates.add(sp);
            }
        }
        if (candidates.isEmpty()) {
            hotPotatoHolder = null;
            return;
        }
        ServerPlayer next;
        if (from != null) {
            next = candidates.stream()
                    .min(Comparator.comparingDouble(p -> p.distanceToSqr(from)))
                    .orElse(candidates.get(random.nextInt(candidates.size())));
        } else {
            next = candidates.get(random.nextInt(candidates.size()));
        }
        hotPotatoHolder = next.getUUID();
        hotPotatoLastStealTick = activeElapsedTicks;
        giveBombItem(next);
        broadcastToUnmuted(server, Component.literal("💣 [내 폭탄 내놔!] 폭탄이 "
                + next.getName().getString() + "님에게 이관되었습니다!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
    }

    // ---- Main Tick ----

    public void tick(MinecraftServer server) {
        // Process deferred join restores for players who disconnected/crashed during a gathering challenge
        if (!pendingJoinRestoreTick.isEmpty()) {
            long nowTick = server.getTickCount();
            for (var entry : new ArrayList<>(pendingJoinRestoreTick.entrySet())) {
                if (nowTick >= entry.getValue()) {
                    pendingJoinRestoreTick.remove(entry.getKey());
                    ServerPlayer sp = server.getPlayerList().getPlayer(entry.getKey());
                    if (sp != null) {
                        restorePlayerFromDb(server, sp);
                    }
                }
            }
        }

        if (phase == Phase.IDLE) {
            if (server.getPlayerList().getPlayerCount() >= config.challengeMinPlayers) {
                ticksUntilNextAuto--;
                if (ticksUntilNextAuto <= 0) {
                    if (!startRandomChallenge(server)) {
                        resetAutoTimer();
                    }
                }
            }
            return;
        }

        phaseTicksRemaining--;

        // Arena leash for gathering challenges (every 10 ticks)
        if (currentType != null && currentType.isGatheringType() && server.getTickCount() % 10 == 0) {
            enforceArenaLeash(server);
        }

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
        activeElapsedTicks++;

        // Per-tick challenges (RED_LIGHT_GREEN_LIGHT & REVERSE_HOT_POTATO)
        if (currentType == ChallengeType.RED_LIGHT_GREEN_LIGHT) {
            tickRedLightGreenLight(server);
        } else if (currentType == ChallengeType.REVERSE_HOT_POTATO) {
            tickHotPotato(server);
        }

        // 5-tick polling challenges
        if (server.getTickCount() % 5 == 0) {
            tickActiveChallenge5(server);
        }

        // 20-tick polling challenges (BIOME_EXPLORER & MOB_TRAIN)
        if (server.getTickCount() % 20 == 0) {
            tickActiveChallenge20(server);
            updateActiveBossBar(server);
        }

        if (phaseTicksRemaining <= 0) {
            finishChallenge(server);
        }
    }

    private void enforceArenaLeash(MinecraftServer server) {
        double radius = Math.max(10.0, config.gatheringArenaRadius);
        double maxDistSq = radius * radius;
        ServerLevel targetLevel = resolveGatheringLevel(server);
        if (targetLevel == null) return;
        for (UUID id : new ArrayList<>(gatheringParticipants)) {
            ServerPlayer sp = server.getPlayerList().getPlayer(id);
            if (sp == null || !sp.isAlive() || sp.isCreative() || sp.isSpectator()) continue;
            if (sp.level() != targetLevel) {
                BlockPos safePos = findSafeSurfacePos(targetLevel, gatheringX, gatheringY, gatheringZ);
                sp.teleportTo(targetLevel, safePos.getX() + 0.5, safePos.getY(), safePos.getZ() + 0.5,
                        Set.of(), sp.getYRot(), sp.getXRot(), false);
                continue;
            }
            double dx = sp.getX() - gatheringX;
            double dz = sp.getZ() - gatheringZ;
            double distSq = dx * dx + dz * dz;
            if (distSq > maxDistSq) {
                double dist = Math.sqrt(distSq);
                double nx = gatheringX + (dx / dist) * (radius - 2.0);
                double nz = gatheringZ + (dz / dist) * (radius - 2.0);
                BlockPos safeBound = findSafeSurfacePos(targetLevel, nx, sp.getY(), nz);
                sp.teleportTo(targetLevel, safeBound.getX() + 0.5, safeBound.getY(), safeBound.getZ() + 0.5,
                        Set.of(), sp.getYRot(), sp.getXRot(), false);
                SoundHelper.play(sp, SoundEvents.NOTE_BLOCK_BASS.value(), 0.7f, 0.7f);
                sp.sendOverlayMessage(Component.literal("[챌린지] 집결 구역을 벗어날 수 없습니다! (이탈: /challenge leave)")
                        .withStyle(ChatFormatting.RED));
            }
        }
    }

    private void tickRedLightGreenLight(MinecraftServer server) {
        rlglStateTicksLeft--;
        if (rlglState == RlglState.WARNING) {
            if (rlglStateTicksLeft == 29 || rlglStateTicksLeft == 19 || rlglStateTicksLeft == 9) {
                for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                    if (!mutedPlayers.contains(sp.getUUID())) {
                        SoundHelper.play(sp, SoundEvents.NOTE_BLOCK_PLING.value(), 0.8f, 1.3f);
                    }
                }
            }
        }
        if (rlglState == RlglState.RED) {
            rlglRedElapsed++;
        }

        boolean stateChanged = false;
        if (rlglStateTicksLeft <= 0) {
            stateChanged = true;
            switch (rlglState) {
                case GREEN -> {
                    rlglState = RlglState.WARNING;
                    rlglStateTicksLeft = 30; // 1.5s
                }
                case WARNING -> {
                    rlglState = RlglState.RED;
                    rlglStateTicksLeft = 60 + random.nextInt(41); // 3~5s
                    rlglRedElapsed = 0;
                    for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                        if (!mutedPlayers.contains(sp.getUUID())) {
                            SoundHelper.play(sp, SoundEvents.ANVIL_LAND, 0.6f, 0.8f);
                        }
                        lastPos.put(sp.getUUID(), sp.position());
                        lastYaw.put(sp.getUUID(), sp.getYRot());
                        lastPitch.put(sp.getUUID(), sp.getXRot());
                    }
                }
                case RED -> {
                    rlglState = RlglState.GREEN;
                    rlglStateTicksLeft = 120 + random.nextInt(121); // 6~12s
                }
            }
        }
        if (stateChanged) {
            updateActiveBossBar(server);
        }

        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp.isCreative() || sp.isSpectator() || !sp.isAlive() || sp.isRemoved()) continue;
            UUID id = sp.getUUID();
            Vec3 pos = sp.position();
            float yaw = sp.getYRot();
            float pitch = sp.getXRot();
            Vec3 prev = lastPos.put(id, pos);
            Float pyaw = lastYaw.put(id, yaw);
            Float ppitch = lastPitch.put(id, pitch);
            if (prev == null || pyaw == null || ppitch == null) continue;
            if (sp.isPassenger() || sp.isFallFlying()) continue;

            double horiz = Math.hypot(pos.x - prev.x, pos.z - prev.z);
            if (horiz > 3.0) continue; // ignore TP / big knockback

            if (rlglState == RlglState.GREEN) {
                if (horiz > 0.01) {
                    addScore(sp, horiz);
                }
            } else if (rlglState == RlglState.RED && rlglRedElapsed > RLGL_GRACE_TICKS) {
                double yawDelta = Math.abs(wrapAngleDiff(yaw - pyaw));
                double pitchDelta = Math.abs(pitch - ppitch);
                if (horiz > 0.05 || yawDelta > 5.0 || pitchDelta > 5.0) {
                    long cd = rlglPenaltyCooldownUntil.getOrDefault(id, 0L);
                    if (activeElapsedTicks >= cd) {
                        rlglPenaltyCooldownUntil.put(id, activeElapsedTicks + RLGL_PENALTY_COOLDOWN_TICKS);
                        double cur = scores.getOrDefault(id, 0.0);
                        if (cur > 0.0) {
                            setScore(sp, Math.round(cur * 0.5 * 10.0) / 10.0);
                        }
                        SoundHelper.play(sp, SoundEvents.VILLAGER_NO, 0.8f, 0.8f);
                        sp.sendOverlayMessage(Component.literal("[챌린지] ✘ 움직임 감지! 점수 50% 차감!")
                                .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
                    }
                }
            }
        }
    }

    private static double wrapAngleDiff(double diff) {
        diff = ((diff + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return diff;
    }

    private void tickHotPotato(MinecraftServer server) {
        if (hotPotatoHolder == null) {
            transferHotPotatoAway(server, null, null);
            if (hotPotatoHolder == null) return;
        }
        ServerPlayer holder = server.getPlayerList().getPlayer(hotPotatoHolder);
        if (holder == null || !holder.isAlive()) {
            transferHotPotatoAway(server, null, hotPotatoHolder);
            return;
        }
        int held = hotPotatoHeldTicks.merge(hotPotatoHolder, 1, Integer::sum);
        setScore(holder, Math.round((held / 20.0) * 10.0) / 10.0);

        if (activeElapsedTicks % 20 == 0) {
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if (!sp.getUUID().equals(hotPotatoHolder)) {
                    stripBombItems(sp);
                }
            }
            holder.addEffect(new MobEffectInstance(MobEffects.GLOWING, 30, 0, false, false, false));
            holder.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 30, 0, false, false, false));
            ServerLevel lvl = holder.level();
            lvl.sendParticles(ParticleTypes.SMOKE, holder.getX(), holder.getY() + 0.2, holder.getZ(), 5, 0.2, 0.1, 0.2, 0.02);
            lvl.sendParticles(ParticleTypes.FLAME, holder.getX(), holder.getY() + 0.2, holder.getZ(), 3, 0.2, 0.1, 0.2, 0.02);
        }

        int soundInterval = (phaseTicksRemaining <= 300L) ? 5 : 20; // accelerate in last 15s
        if (activeElapsedTicks % soundInterval == 0) {
            SoundHelper.play(holder, SoundEvents.NOTE_BLOCK_HAT.value(), 0.8f, phaseTicksRemaining <= 300L ? 1.8f : 1.0f);
        }
    }

    private void tickActiveChallenge5(MinecraftServer server) {
        if (currentType == null) return;
        if (currentType == ChallengeType.GLUTTONY_FEAST) {
            // Keep vanilla clients below 20/20 hunger (19/20 preserves sprinting + natural regen while allowing smooth eating)
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if (!sp.isCreative() && !sp.isSpectator() && sp.isAlive() && sp.getFoodData().getFoodLevel() >= 20) {
                    sp.getFoodData().setFoodLevel(19);
                }
            }
            return;
        }
        if (currentType != ChallengeType.ALTITUDE_EXTREME
                && currentType != ChallengeType.WATER_MLG
                && currentType != ChallengeType.BOAT_SPRINT
                && currentType != ChallengeType.TREASURE_SPEEDRUN
                && currentType != ChallengeType.LOW_HP_SURVIVAL) {
            return;
        }
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp.isSpectator() || sp.isCreative() || !sp.isAlive() || sp.isRemoved()) continue;
            UUID id = sp.getUUID();
            Vec3 pos = sp.position();
            ResourceKey<Level> dim = sp.level().dimension();

            Vec3 prev = lastPos.put(id, pos);
            ResourceKey<Level> prevDim = lastDim.put(id, dim);
            boolean teleported = (prev != null && prevDim != null && (dim != prevDim || pos.distanceTo(prev) > 35.0));
            if (teleported && currentType.antiTeleport()) {
                fallStartY.remove(id);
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
                case BOAT_SPRINT -> {
                    if (sp.level().dimension() == Level.OVERWORLD && sp.getVehicle() instanceof AbstractBoat && prev != null) {
                        double horiz = Math.hypot(pos.x - prev.x, pos.z - prev.z);
                        addScore(sp, Math.round(horiz * 10.0) / 10.0);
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
                case LOW_HP_SURVIVAL -> {
                    // Anti-AFK (and anti-reconnect-reset): must move >= 5.0 blocks horizontally from anchor; re-verified every 10s
                    Vec3 anchor = lowHpWindowAnchor.get(id);
                    if (anchor == null) {
                        lowHpWindowAnchor.put(id, pos);
                        lowHpWindowTicks.put(id, 0);
                        lowHpWindowActive.remove(id);
                    } else {
                        double distNow = Math.hypot(pos.x - anchor.x, pos.z - anchor.z);
                        if (distNow >= LOW_HP_MIN_MOVE_DIST) {
                            lowHpWindowActive.add(id);
                        }
                        int wt = lowHpWindowTicks.merge(id, 5, Integer::sum);
                        if (wt >= LOW_HP_CHECK_INTERVAL_TICKS) {
                            if (distNow >= LOW_HP_MIN_MOVE_DIST) {
                                lowHpWindowActive.add(id);
                            } else {
                                lowHpWindowActive.remove(id);
                            }
                            lowHpWindowAnchor.put(id, pos);
                            lowHpWindowTicks.put(id, 0);
                        }
                    }
                    if (sp.getHealth() <= 4.0f && lowHpWindowActive.contains(id)) {
                        addScore(sp, 0.25);
                    }
                }
                default -> {}
            }
        }
    }

    private void tickActiveChallenge20(MinecraftServer server) {
        if (currentType == ChallengeType.BIOME_EXPLORER) {
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if (sp.isCreative() || sp.isSpectator() || !sp.isAlive() || sp.isRemoved()) continue;
                if (sp.isFallFlying()) continue;
                UUID id = sp.getUUID();
                long lockUntil = biomeLockUntilTick.getOrDefault(id, 0L);
                if (activeElapsedTicks < lockUntil) continue;
                Identifier biomeId = sp.level().getBiome(sp.blockPosition()).unwrapKey()
                        .map(ResourceKey::identifier).orElse(null);
                if (biomeId == null) continue;
                Set<Identifier> set = visitedBiomes.computeIfAbsent(id, k -> new HashSet<>());
                if (set.add(biomeId) && set.size() > 1) {
                    setScore(sp, set.size() - 1);
                    sp.sendOverlayMessage(Component.literal("[전국 팔도 유람] 새 바이옴 발견! (" + (set.size() - 1) + "종)")
                            .withStyle(ChatFormatting.AQUA));
                }
            }
        } else if (currentType == ChallengeType.MOB_TRAIN) {
            int maxPerType = Math.max(1, config.mobTrainMaxPerType);
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if (sp.isCreative() || sp.isSpectator() || !sp.isAlive() || sp.isRemoved()) continue;
                AABB box = sp.getBoundingBox().inflate(15.0);
                List<Mob> mobs = sp.level().getEntitiesOfClass(Mob.class, box, mob ->
                        mob.isAlive()
                                && mob.getTarget() == sp
                                && !mob.isPassenger()
                                && !mob.hasCustomName()
                                && Math.abs(mob.getY() - sp.getY()) <= 4.0
                                && mob.getSensing().hasLineOfSight(sp)
                );
                Map<String, Integer> perType = new HashMap<>();
                int count = 0;
                for (Mob mob : mobs) {
                    String typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString();
                    int c = perType.merge(typeKey, 1, Integer::sum);
                    if (c <= maxPerType) {
                        count++;
                    }
                }
                if (count > 0) {
                    setMaxScore(sp, count);
                }
            }
        }
    }

    // ---- Lifecycle ----

    public boolean startRandomChallenge(MinecraftServer server) {
        int online = server.getPlayerList().getPlayerCount();
        List<ChallengeType> candidates = new ArrayList<>();
        for (ChallengeType t : ChallengeType.values()) {
            if (!recentHistory.contains(t) && online >= t.minOnlinePlayers(config)) {
                candidates.add(t);
            }
        }
        if (candidates.isEmpty()) {
            for (ChallengeType t : ChallengeType.values()) {
                if (online >= t.minOnlinePlayers(config)) {
                    candidates.add(t);
                }
            }
        }
        if (candidates.isEmpty()) {
            return false;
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
        this.lastYaw.clear();
        this.lastPitch.clear();
        this.fallStartY.clear();
        this.killedMobTypes.clear();
        this.preFallSnapshots.clear();
        this.altitudeMoved.clear();
        this.lowHpWindowAnchor.clear();
        this.lowHpWindowTicks.clear();
        this.lowHpWindowActive.clear();
        this.rlglState = RlglState.GREEN;
        this.rlglStateTicksLeft = 160;
        this.rlglRedElapsed = 0;
        this.rlglPenaltyCooldownUntil.clear();
        this.visitedBiomes.clear();
        this.biomeLockUntilTick.clear();
        this.eatenFoodIds.clear();
        this.collectedDamageTypes.clear();
        this.hotPotatoHolder = null;
        this.hotPotatoLastStealTick = -1000L;
        this.hotPotatoHeldTicks.clear();
        this.fishingPairCooldownUntil.clear();
        this.fishingLastTarget.clear();
        this.fishingConsecutiveCount.clear();
        this.stockTracks.clear();
        this.speedrunFinishOrder = 0;
        this.activeElapsedTicks = 0L;
        this.gatheringHostUuid = null;
        this.gatheringHostName = null;
        this.gatheringWorldId = null;
        this.gatheringX = 0.0;
        this.gatheringY = 0.0;
        this.gatheringZ = 0.0;
    }

    public boolean startChallenge(MinecraftServer server, ChallengeType type, boolean skipPrep) {
        if (phase != Phase.IDLE) {
            return false;
        }
        this.currentType = type;
        this.sessionId = UUID.randomUUID().toString();
        clearRunState();
        gatheringParticipants.clear();
        gatheringLeftPlayers.clear();

        if (type.isGatheringType()) {
            pickGatheringHostAndLocation(server);
        }

        while (recentHistory.size() >= 3) {
            recentHistory.pollFirst();
        }
        recentHistory.addLast(type);

        this.altitudeHighest = random.nextBoolean();
        this.targetTreasureItem = TREASURE_POOL.get(random.nextInt(TREASURE_POOL.size()));
        pickRandomDeathCause();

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
            if (type.isGatheringType()) {
                Component joinBtn = Component.literal("[✔ /challenge join 참가하기]")
                        .withStyle(style -> style
                                .withColor(ChatFormatting.GREEN)
                                .withBold(true)
                                .withClickEvent(new ClickEvent.RunCommand("/challenge join"))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 집결 위치로 이동합니다"))));
                broadcastToUnmuted(server, Component.literal("집결형 챌린지! ").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                        .append(Component.literal("시작 위치: " + formatGatheringLocation() + " ").withStyle(ChatFormatting.YELLOW))
                        .append(joinBtn));
            }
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
        this.activeElapsedTicks = 0L;
        this.phaseTicksRemaining = currentType.durationMinutes() * 60L * 20L;

        // Snapshot positions, biomes, and RLGL angles
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            UUID id = sp.getUUID();
            lastPos.put(id, sp.position());
            lastDim.put(id, sp.level().dimension());
            lastYaw.put(id, sp.getYRot());
            lastPitch.put(id, sp.getXRot());
            if (currentType == ChallengeType.BIOME_EXPLORER) {
                Identifier b = sp.level().getBiome(sp.blockPosition()).unwrapKey()
                        .map(ResourceKey::identifier).orElse(null);
                if (b != null) {
                    visitedBiomes.computeIfAbsent(id, k -> new HashSet<>()).add(b);
                }
            }
            if (currentType == ChallengeType.LOW_HP_SURVIVAL) {
                lowHpWindowAnchor.put(id, sp.position());
                lowHpWindowTicks.put(id, 0);
            }
        }

        if (currentType == ChallengeType.REVERSE_HOT_POTATO) {
            transferHotPotatoAway(server, null, null);
        }

        broadcastToUnmuted(server, Component.literal("[챌린지 시작!] ")
                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                .append(Component.literal(currentType.title() + " — " + buildDetailedRule()).withStyle(ChatFormatting.WHITE)));
        if (currentType.isGatheringType()) {
            Component joinBtn = Component.literal("[✔ /challenge join 참가하기]")
                    .withStyle(style -> style
                            .withColor(ChatFormatting.GREEN)
                            .withBold(true)
                            .withClickEvent(new ClickEvent.RunCommand("/challenge join"))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 집결 위치로 이동합니다"))));
            broadcastToUnmuted(server, Component.literal("집결 위치: " + formatGatheringLocation() + " ")
                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                    .append(joinBtn));
        }
        updateActiveBossBar(server);
    }

    public void forceStop(MinecraftServer server) {
        if (phase == Phase.IDLE) return;
        boolean wasGathering = currentType != null && currentType.isGatheringType();
        cleanupBossBar();
        if (wasGathering) {
            restoreAllParticipants(server);
        } else {
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                stripBombItems(sp);
            }
        }
        clearRunState();
        phase = Phase.IDLE;
        currentType = null;
        sessionId = "";
        resetAutoTimer();
        server.getPlayerList().broadcastSystemMessage(
                Component.literal("[챌린지] 관리자에 의해 진행 중인 챌린지가 중단되었습니다.").withStyle(ChatFormatting.RED),
                false
        );
    }

    private void finishChallenge(MinecraftServer server) {
        ChallengeType finishedType = this.currentType;
        boolean finishedAltHighest = this.altitudeHighest;
        UUID finishedBombHolder = this.hotPotatoHolder;

        // Special final explosion visual for REVERSE_HOT_POTATO before restoring participants
        if (finishedType == ChallengeType.REVERSE_HOT_POTATO && finishedBombHolder != null) {
            ServerPlayer holder = server.getPlayerList().getPlayer(finishedBombHolder);
            if (holder != null) {
                ServerLevel lvl = holder.level();
                lvl.sendParticles(ParticleTypes.EXPLOSION_EMITTER, holder.getX(), holder.getY() + 1.0, holder.getZ(), 1, 0, 0, 0, 0);
                SoundHelper.play(holder, SoundEvents.GENERIC_EXPLODE.value(), 1.0f, 1.0f);
                broadcastToUnmuted(server, Component.literal("💥 펑!! 최종 폭탄 보유자 ")
                        .withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
                        .append(Component.literal(holder.getName().getString()).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                        .append(Component.literal("님 1등 확정!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)));
                stripBombItems(holder);
            }
        }

        // Compute final sorted rankings per challenge type
        List<Map.Entry<UUID, Double>> sorted;
        List<UUID> participationOnlyUuids = new ArrayList<>();
        boolean forceHolderFirst = false;
        if (finishedType == ChallengeType.REVERSE_HOT_POTATO && finishedBombHolder != null) {
            Set<UUID> allInvolved = new HashSet<>(gatheringParticipants);
            allInvolved.addAll(this.scores.keySet());
            allInvolved.add(finishedBombHolder);
            if (allInvolved.size() < 2) {
                sorted = List.of();
                participationOnlyUuids.addAll(allInvolved);
            } else {
                forceHolderFirst = true;
                List<Map.Entry<UUID, Double>> list = new ArrayList<>();
                double holderSecs = Math.round((hotPotatoHeldTicks.getOrDefault(finishedBombHolder, 0) / 20.0) * 10.0) / 10.0;
                list.add(Map.entry(finishedBombHolder, holderSecs));
                this.scores.entrySet().stream()
                        .filter(e -> !e.getKey().equals(finishedBombHolder))
                        .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed())
                        .forEach(list::add);
                sorted = list;
            }
        } else if (finishedType == ChallengeType.STOCK_LOSS_KING) {
            List<Map.Entry<UUID, Double>> list = new ArrayList<>();
            List<UUID> qualifiedAll = new ArrayList<>();
            for (UUID uid : stockTracks.keySet()) {
                Double pct = computeStockReturnPercent(uid);
                if (pct != null) {
                    qualifiedAll.add(uid);
                    if (pct < 0.0) {
                        list.add(Map.entry(uid, Math.round((-pct) * 10.0) / 10.0));
                    }
                }
            }
            list.sort(Map.Entry.<UUID, Double>comparingByValue().reversed());
            sorted = list;
            if (sorted.isEmpty() && !qualifiedAll.isEmpty()) {
                participationOnlyUuids.addAll(qualifiedAll);
            }
        } else {
            sorted = this.scores.entrySet().stream()
                    .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed())
                    .toList();
        }
        Map<UUID, String> namesSnapshot = new HashMap<>(this.participantNames);

        cleanupBossBar();
        if (finishedType != null && finishedType.isGatheringType()) {
            restoreAllParticipants(server);
        } else {
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                stripBombItems(sp);
            }
        }
        clearRunState();
        phase = Phase.IDLE;
        currentType = null;
        sessionId = "";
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
            for (UUID uid : participationOnlyUuids) {
                ServerPlayer sp = server.getPlayerList().getPlayer(uid);
                if (sp != null) {
                    SmpCoreMod.getQuests().onChallengeParticipated(sp);
                }
            }
        }

        broadcastToUnmuted(server, Component.literal("===== [ 챌린지 종료: " + finishedType.title() + " ] =====")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));

        if (sorted.isEmpty() && participationOnlyUuids.isEmpty()) {
            broadcastToUnmuted(server, Component.literal("유효 참여 기록이 없어 보상이 지급되지 않았습니다.").withStyle(ChatFormatting.GRAY));
            return;
        }

        if (sorted.isEmpty() && !participationOnlyUuids.isEmpty()) {
            long partGold = Math.max(400L, Math.round(400L * serverGoalMult));
            db.executeInTransaction(conn -> {
                for (UUID uid : participationOnlyUuids) {
                    String name = namesSnapshot.getOrDefault(uid, "Player");
                    try {
                        economy.depositInTx(conn, uid, name, partGold, "CHALLENGE_PARTICIPATION:" + finishedType.id());
                    } catch (ArithmeticException e) {
                        SmpCoreMod.LOGGER.error("Failed to deposit challenge participation reward to {} ({})", name, uid, e);
                    }
                }
                return null;
            });
            String reason = (finishedType == ChallengeType.STOCK_LOSS_KING)
                    ? "전원 수익 달성! 유효 투자자(" + participationOnlyUuids.size() + "명)에게 참가상 " + config.formatMoney(partGold) + " 지급!"
                    : "참가 인원 부족(2인 미만)으로 참가상 " + config.formatMoney(partGold) + "만 지급되었습니다.";
            broadcastToUnmuted(server, Component.literal(reason).withStyle(ChatFormatting.YELLOW));
            return;
        }

        final boolean holderGuaranteedFirst = forceHolderFirst;
        record ChallengePayout(UUID uuid, String name, long gold, int rank) {}
        List<ChallengePayout> guildBonusPayouts = new ArrayList<>();
        List<Component> podiumMessages = new ArrayList<>();
        db.executeInTransaction(conn -> {
            long now = Instant.now().getEpochSecond();
            int i = 0;
            while (i < sorted.size()) {
                double rawVal = sorted.get(i).getValue();
                int groupStart = i;
                if (holderGuaranteedFirst && i == 0) {
                    i = 1; // Final bomb holder is strictly solo 1st place (never tied with 2nd)
                } else {
                    while (i < sorted.size() && Double.compare(sorted.get(i).getValue(), rawVal) == 0) {
                        i++;
                    }
                }
                int groupSize = i - groupStart;
                int rank = groupStart + 1;

                long baseGoldPool = 0L;
                int basePtsPool = 0;
                for (int k = groupStart; k < i; k++) {
                    int slotRank = k + 1;
                    if (slotRank == 1) {
                        baseGoldPool += 4000L;
                        basePtsPool += 3;
                    } else if (slotRank == 2) {
                        baseGoldPool += 2500L;
                        basePtsPool += 2;
                    } else if (slotRank == 3) {
                        baseGoldPool += 1500L;
                        basePtsPool += 1;
                    } else {
                        baseGoldPool += 400L;
                    }
                }

                long rewardGold = Math.max(Math.round(400 * bonusMult), Math.round((baseGoldPool * bonusMult) / groupSize));
                int rewardPts = basePtsPool / groupSize;
                boolean countsAsWin = (rank == 1 && rewardPts > 0);
                double displayVal = (finishedType == ChallengeType.ALTITUDE_EXTREME && !finishedAltHighest) ? -rawVal
                        : (finishedType == ChallengeType.STOCK_LOSS_KING ? -rawVal : rawVal);

                for (int k = groupStart; k < i; k++) {
                    UUID uuid = sorted.get(k).getKey();
                    String name = namesSnapshot.getOrDefault(uuid, "Player");
                    try {
                        economy.depositInTx(conn, uuid, name, rewardGold, "CHALLENGE_REWARD:" + finishedType.id() + ":rank" + rank);
                        guildBonusPayouts.add(new ChallengePayout(uuid, name, rewardGold, rank));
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
                        server, p.uuid(), p.name(), null, p.gold(),
                        com.zero624.smpcore.guild.GuildService.BonusSource.CHALLENGE
                );
                SmpCoreMod.getGuilds().onChallengeCompleted(server, p.uuid(), p.rank());
            }
        }
    }

    // ---- BossBar & Sidebar ----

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
            if (prevOwner != null) bar.removePlayer(prevOwner);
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

        BossEvent.BossBarColor barColor = BossEvent.BossBarColor.GREEN;
        String extraPrefix = "";
        if (currentType == ChallengeType.RED_LIGHT_GREEN_LIGHT) {
            switch (rlglState) {
                case GREEN -> { barColor = BossEvent.BossBarColor.GREEN; extraPrefix = "🟢 이동! "; }
                case WARNING -> { barColor = BossEvent.BossBarColor.YELLOW; extraPrefix = "🟡 주의! "; }
                case RED -> { barColor = BossEvent.BossBarColor.RED; extraPrefix = "🔴 정지! "; }
            }
        }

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
            Component title = Component.literal(String.format("%s[%s] %d:%02d | 내 기록: %s",
                    extraPrefix, currentType.title(), secs / 60, secs % 60, myScoreStr))
                    .withStyle(barColor == BossEvent.BossBarColor.RED ? ChatFormatting.RED
                            : (barColor == BossEvent.BossBarColor.YELLOW ? ChatFormatting.YELLOW : ChatFormatting.GREEN),
                            ChatFormatting.BOLD);
            getOrRefreshBossBar(sp, title, barColor, progress);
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
            conn.send(new ClientboundSetObjectivePacket(sidebarObjective, ClientboundSetObjectivePacket.METHOD_REMOVE));
            conn.send(new ClientboundSetObjectivePacket(sidebarObjective, ClientboundSetObjectivePacket.METHOD_ADD));
            conn.send(new ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, sidebarObjective));
        }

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

        sendSidebarLine(sp, "ch_4", 6,
                Component.literal("──────────────").withStyle(ChatFormatting.DARK_GRAY),
                BlankFormat.INSTANCE);
        sendSidebarLine(sp, "ch_5", 5,
                Component.literal("내 기록").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD),
                new FixedFormat(Component.literal(myScoreStr).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)));
    }

    private void sendSidebarLine(ServerPlayer sp, String key, int score, Component display, net.minecraft.network.chat.numbers.NumberFormat format) {
        sp.connection.send(new ClientboundSetScorePacket(key, SIDEBAR_OBJ_NAME, score, Optional.of(display), Optional.of(format)));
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
        if (bar != null) bar.removeAllPlayers();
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

    // ---- Helpers & Persistence ----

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
        if (currentType == ChallengeType.ALTITUDE_EXTREME && !altitudeHighest) return -rawVal;
        if (currentType == ChallengeType.STOCK_LOSS_KING) return -rawVal;
        return rawVal;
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
            case GLUTTONY_FEAST -> "CALORIE".equalsIgnoreCase(config.gluttonyMode)
                    ? "배가 불러도 계속 먹을 수 있습니다! 가장 많은 칼로리(허기+포만감)를 섭취하세요!"
                    : "배가 불러도 계속 먹을 수 있습니다! 다양한 음식 섭취(+5) / 중복(+1)!";
            case STOCK_LOSS_KING -> "신규 매수분 최소 " + config.formatMoney(config.stockLossMinInvestGold)
                    + " 이상 투자자 중 가장 낮은 수익률(손실률 최대) 유저가 우승합니다!";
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

    public record PlayerChallengeProfile(int totalPoints, int weeklyPoints, int wins, int rank) {}

    public PlayerChallengeProfile getPlayerChallengeProfile(UUID uuid) {
        return db.execute(conn -> {
            int totalPoints = 0;
            int weeklyPoints = 0;
            int wins = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT total_points, weekly_points, wins FROM challenge_points WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        totalPoints = rs.getInt("total_points");
                        weeklyPoints = rs.getInt("weekly_points");
                        wins = rs.getInt("wins");
                    }
                }
            }
            int rank = 0;
            if (totalPoints > 0) {
                try (PreparedStatement rps = conn.prepareStatement(
                        "SELECT COUNT(*) + 1 FROM challenge_points WHERE total_points > ?")) {
                    rps.setInt(1, totalPoints);
                    try (ResultSet rrs = rps.executeQuery()) {
                        if (rrs.next()) rank = rrs.getInt(1);
                    }
                }
            }
            return new PlayerChallengeProfile(totalPoints, weeklyPoints, wins, rank);
        });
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
        if (server == null) return;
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
