package com.zero624.smpcore.claim;

import com.zero624.smpcore.challenge.ChallengeService;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public class ClaimMovementHandler {
    private static final long WARN_COOLDOWN_MS = 850L;
    private static final int BORDER_RENDER_INTERVAL_TICKS = 8;
    private static final int BORDER_PREVIEW_DEFAULT_TICKS = 20 * 60; // 60s
    private static final int BORDER_AUTO_PREVIEW_TICKS = 20 * 20;    // 20s after claiming
    private static final int EJECT_SEARCH_CHUNK_RADIUS = 6;
    private static final double WALK_PUSHBACK_MAX_DIST_SQ = 20.0 * 20.0;

    private static final DustParticleOptions PARTICLE_OWN = new DustParticleOptions(0x33FF55, 1.15f);
    private static final DustParticleOptions PARTICLE_MEMBER = new DustParticleOptions(0x33DDFF, 1.15f);
    private static final DustParticleOptions PARTICLE_GUEST = new DustParticleOptions(0xFFAA22, 1.15f);
    private static final DustParticleOptions PARTICLE_BLOCKED = new DustParticleOptions(0xFF3333, 1.25f);
    private static final DustParticleOptions PARTICLE_WILDERNESS = new DustParticleOptions(0xFFEE66, 0.95f);

    private static final class PlayerTrackState {
        String lastDim = null;
        int lastChunkX = Integer.MIN_VALUE;
        int lastChunkZ = Integer.MIN_VALUE;
        boolean wasFallFlying = false;

        String safeDim = null;
        double safeX = 0.0;
        double safeY = 0.0;
        double safeZ = 0.0;
        boolean hasSafePos = false;

        UUID lastNotifiedOwner = null;
        long lastWarnMs = 0L;
        long borderPreviewUntilTick = 0L;

        boolean hasSafePosIn(String dim) {
            return hasSafePos && Objects.equals(safeDim, dim);
        }

        void recordSafePos(String dim, double x, double y, double z) {
            this.safeDim = dim;
            this.safeX = x;
            this.safeY = y;
            this.safeZ = z;
            this.hasSafePos = true;
        }
    }

    private final ClaimService claimService;
    private final ChallengeService challengeService;
    private final Map<UUID, PlayerTrackState> states = new HashMap<>();

    public ClaimMovementHandler(ClaimService claimService, ChallengeService challengeService) {
        this.claimService = claimService;
        this.challengeService = challengeService;
    }

    public void onPlayerJoin(ServerPlayer player) {
        if (player == null || player.isSpectator()) return;
        PlayerTrackState st = states.computeIfAbsent(player.getUUID(), k -> new PlayerTrackState());
        ServerLevel level = player.level();
        String dim = level.dimension().identifier().toString();
        int cx = player.blockPosition().getX() >> 4;
        int cz = player.blockPosition().getZ() >> 4;
        st.lastDim = dim;
        st.lastChunkX = cx;
        st.lastChunkZ = cz;
        st.wasFallFlying = player.isFallFlying();

        ClaimService.ChunkClaim claim = claimService.getClaim(dim, cx, cz);
        if (claim == null || claimService.canEnter(claim, player.getUUID())) {
            st.recordSafePos(dim, player.getX(), player.getY(), player.getZ());
            st.lastNotifiedOwner = claim != null ? claim.ownerUuid() : null;
        } else if (!player.isFallFlying()) {
            ejectPlayer(player, claim, st, true);
        }
    }

    public void onPlayerDisconnect(UUID uuid) {
        states.remove(uuid);
    }

    public boolean isBorderPreviewActive(ServerPlayer player) {
        if (player == null || player.level().getServer() == null) return false;
        PlayerTrackState st = states.get(player.getUUID());
        return st != null && st.borderPreviewUntilTick > player.level().getServer().getTickCount();
    }

    public boolean toggleBorderPreview(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        if (server == null) return false;
        long now = server.getTickCount();
        PlayerTrackState st = states.computeIfAbsent(player.getUUID(), k -> new PlayerTrackState());
        if (st.borderPreviewUntilTick > now) {
            st.borderPreviewUntilTick = 0L;
            return false;
        }
        st.borderPreviewUntilTick = now + BORDER_PREVIEW_DEFAULT_TICKS;
        renderBordersForPlayer(player);
        return true;
    }

    public void enableBriefBorderPreview(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        if (server == null) return;
        long now = server.getTickCount();
        PlayerTrackState st = states.computeIfAbsent(player.getUUID(), k -> new PlayerTrackState());
        st.borderPreviewUntilTick = Math.max(st.borderPreviewUntilTick, now + BORDER_AUTO_PREVIEW_TICKS);
        renderBordersForPlayer(player);
    }

    /**
     * Immediately ejects any unauthorized non-flying online players inside a newly claimed chunk.
     */
    public void ejectUnauthorizedInChunk(MinecraftServer server, String dimension, int chunkX, int chunkZ) {
        if (server == null) return;
        ClaimService.ChunkClaim claim = claimService.getClaim(dimension, chunkX, chunkZ);
        if (claim == null) return;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (!sp.isAlive() || sp.isRemoved() || sp.isSpectator() || sp.isFallFlying()) continue;
            if (!sp.level().dimension().identifier().toString().equals(dimension)) continue;
            int px = sp.blockPosition().getX() >> 4;
            int pz = sp.blockPosition().getZ() >> 4;
            if (px == chunkX && pz == chunkZ && !claimService.canEnter(claim, sp.getUUID())) {
                PlayerTrackState st = states.computeIfAbsent(sp.getUUID(), k -> new PlayerTrackState());
                ejectPlayer(sp, claim, st, true);
            }
        }
    }

    /**
     * Immediately ejects any unauthorized non-flying online players inside any chunk owned by ownerUuid
     * (called when removing someone from Allowed or switching from Public to Private).
     */
    public void ejectUnauthorizedForOwner(MinecraftServer server, UUID ownerUuid) {
        if (server == null) return;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (!sp.isAlive() || sp.isRemoved() || sp.isSpectator() || sp.isFallFlying()) continue;
            String dim = sp.level().dimension().identifier().toString();
            int px = sp.blockPosition().getX() >> 4;
            int pz = sp.blockPosition().getZ() >> 4;
            ClaimService.ChunkClaim claim = claimService.getClaim(dim, px, pz);
            if (claim != null && claim.ownerUuid().equals(ownerUuid) && !claimService.canEnter(claim, sp.getUUID())) {
                PlayerTrackState st = states.computeIfAbsent(sp.getUUID(), k -> new PlayerTrackState());
                ejectPlayer(sp, claim, st, true);
            }
        }
    }

    /**
     * Ultra-fast per-tick check.
     * Fast path: staying in the same chunk without landing does zero HashMap claim lookups (~5 ns).
     */
    public void tick(MinecraftServer server) {
        long tickCount = server.getTickCount();
        boolean renderBordersThisTick = (tickCount % BORDER_RENDER_INTERVAL_TICKS == 0);

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isAlive() || player.isRemoved() || player.isSpectator()) continue;

            UUID uuid = player.getUUID();
            PlayerTrackState st = states.computeIfAbsent(uuid, k -> new PlayerTrackState());

            ServerLevel level = player.level();
            String dim = level.dimension().identifier().toString();
            int cx = player.blockPosition().getX() >> 4;
            int cz = player.blockPosition().getZ() >> 4;
            boolean flying = player.isFallFlying();
            boolean justLanded = st.wasFallFlying && !flying;
            boolean dimChanged = !dim.equals(st.lastDim);
            boolean chunkChanged = dimChanged || cx != st.lastChunkX || cz != st.lastChunkZ;

            if (renderBordersThisTick && st.borderPreviewUntilTick > tickCount) {
                renderBordersForPlayer(player);
            }

            if (!chunkChanged && !justLanded) {
                st.wasFallFlying = flying;
                if (!flying && isGroundedOrMounted(player)) {
                    st.recordSafePos(dim, player.getX(), player.getY(), player.getZ());
                }
                continue;
            }

            // Slow path: chunk boundary crossed, dimension changed, or Elytra just touched down
            st.wasFallFlying = flying;

            if (flying) {
                // Elytra flyovers are allowed freely; update tracked chunk without kicking out
                st.lastDim = dim;
                st.lastChunkX = cx;
                st.lastChunkZ = cz;
                continue;
            }

            ClaimService.ChunkClaim claim = claimService.getClaim(dim, cx, cz);
            if (claim == null || claimService.canEnter(claim, uuid)) {
                st.lastDim = dim;
                st.lastChunkX = cx;
                st.lastChunkZ = cz;
                if (isGroundedOrMounted(player)) {
                    st.recordSafePos(dim, player.getX(), player.getY(), player.getZ());
                }
                notifyTerritoryTransition(player, claim, st);
            } else {
                ejectPlayer(player, claim, st, justLanded || dimChanged);
            }
        }
    }

    private static boolean isGroundedOrMounted(ServerPlayer player) {
        if (player.onGround() || player.isInWater()) return true;
        Entity vehicle = player.getRootVehicle();
        return vehicle != player && (vehicle.onGround() || vehicle.isInWater());
    }

    private void notifyTerritoryTransition(ServerPlayer player, ClaimService.ChunkClaim claim, PlayerTrackState st) {
        UUID newOwner = (claim != null) ? claim.ownerUuid() : null;
        if (Objects.equals(st.lastNotifiedOwner, newOwner)) {
            return;
        }
        UUID prevOwner = st.lastNotifiedOwner;
        st.lastNotifiedOwner = newOwner;

        if (newOwner != null) {
            if (newOwner.equals(player.getUUID())) {
                player.sendOverlayMessage(Component.literal("✦ 내 영토")
                        .withStyle(ChatFormatting.GREEN));
            } else {
                ClaimAccessLevel access = claimService.getAccessLevel(claim, player.getUUID());
                if (access == ClaimAccessLevel.MEMBER) {
                    player.sendOverlayMessage(Component.literal("✦ " + claim.ownerName() + "님의 영토 (멤버)")
                            .withStyle(ChatFormatting.AQUA));
                } else {
                    player.sendOverlayMessage(Component.literal("✦ " + claim.ownerName() + "님의 영토 (손님 — 구경 전용)")
                            .withStyle(ChatFormatting.YELLOW));
                }
            }
        } else if (prevOwner != null) {
            player.sendOverlayMessage(Component.literal("✦ 야생 구역")
                    .withStyle(ChatFormatting.GRAY));
        }
    }

    private void ejectPlayer(ServerPlayer player, ClaimService.ChunkClaim claim, PlayerTrackState st, boolean preferEdgeSearch) {
        ServerLevel level = player.level();
        String dim = level.dimension().identifier().toString();
        UUID uuid = player.getUUID();

        // Spawn a brief red particle barrier right where they tried to enter
        spawnEntryDenyParticles(player);

        // 1) Normal walking/riding across border -> smooth pushback to lastSafePos just outside the chunk
        if (!preferEdgeSearch
                && st.hasSafePosIn(dim)
                && claimService.canEnterBlockPos(dim, st.safeX, st.safeZ, uuid)) {
            double dx = player.getX() - st.safeX;
            double dz = player.getZ() - st.safeZ;
            if (dx * dx + dz * dz <= WALK_PUSHBACK_MAX_DIST_SQ) {
                teleportWithMount(player, level, st.safeX, st.safeY, st.safeZ);
                syncStateAfterTeleport(player, st);
                sendBlockedWarning(player, claim, st, false);
                return;
            }
        }

        // 2) Landed from Elytra, teleported in, logged in inside claim, or claimed underneath -> search outward for closest safe unclaimed spot
        int cx = player.blockPosition().getX() >> 4;
        int cz = player.blockPosition().getZ() >> 4;
        Vec3 safeSpot = findNearestSafeUnclaimedSpot(level, dim, cx, cz, player.getX(), player.getY(), player.getZ(), uuid);
        if (safeSpot != null) {
            teleportWithMount(player, level, safeSpot.x, safeSpot.y, safeSpot.z);
            syncStateAfterTeleport(player, st);
            sendBlockedWarning(player, claim, st, false);
            return;
        }

        // 3) No solid unclaimed ground within radius (e.g., isolated floating claimed End farm over void):
        //    3a) Return to lastSafePos in the SAME dimension (e.g., End bridge/island they flew/walked from)
        if (st.hasSafePosIn(dim) && claimService.canEnterBlockPos(dim, st.safeX, st.safeZ, uuid)) {
            teleportWithMount(player, level, st.safeX, st.safeY, st.safeZ);
            syncStateAfterTeleport(player, st);
            sendBlockedWarning(player, claim, st, false);
            return;
        }

        //    3b) If wearing an unbroken Elytra (e.g., landed on an isolated End farm) with open headroom, gently relaunch into glide
        var chestItem = player.getItemBySlot(EquipmentSlot.CHEST);
        if (chestItem.is(Items.ELYTRA) && !chestItem.nextDamageWillBreak()) {
            BlockPos aboveHead = player.blockPosition().above(2);
            BlockPos aboveHead2 = player.blockPosition().above(3);
            boolean hasHeadroom = level.getBlockState(aboveHead).getCollisionShape(level, aboveHead).isEmpty()
                    && level.getBlockState(aboveHead2).getCollisionShape(level, aboveHead2).isEmpty();
            if (hasHeadroom) {
                if (player.isPassenger()) {
                    player.stopRiding();
                }
                double launchY = player.getY() + 2.0;
                player.resetFallDistance();
                player.teleportTo(level, player.getX(), launchY, player.getZ(), Set.of(), player.getYRot(), -20.0f, false);
                player.setDeltaMovement(new Vec3(0.0, 0.55, 0.0));
                player.syncVelocity = true;
                player.startFallFlying();
                st.lastDim = dim;
                st.lastChunkX = cx;
                st.lastChunkZ = cz;
                st.wasFallFlying = true;
                sendBlockedWarning(player, claim, st, true);
                return;
            }
        }

        //    3c) Absolute last resort: End spawn platform (stays in End) or Overworld spawn
        if (level.dimension() == Level.END) {
            teleportWithMount(player, level, 100.5, 50.0, 0.5);
            syncStateAfterTeleport(player, st);
            sendBlockedWarning(player, claim, st, false);
            return;
        }

        MinecraftServer server = level.getServer();
        if (server != null) {
            ServerLevel overworld = server.overworld();
            BlockPos spawn = overworld.getRespawnData().pos();
            if (player.isPassenger()) {
                player.stopRiding();
            }
            player.resetFallDistance();
            player.teleportTo(overworld, spawn.getX() + 0.5, spawn.getY() + 0.5, spawn.getZ() + 0.5,
                    Set.of(), player.getYRot(), player.getXRot(), false);
            syncStateAfterTeleport(player, st);
            sendBlockedWarning(player, claim, st, false);
        }
    }

    private void teleportWithMount(ServerPlayer player, ServerLevel level, double x, double y, double z) {
        Entity root = player.getRootVehicle();
        if (root != player) {
            if (root instanceof AbstractMinecart) {
                player.stopRiding();
                player.resetFallDistance();
                player.setDeltaMovement(Vec3.ZERO);
                player.syncVelocity = true;
                player.teleportTo(level, x, y, z, Set.of(), player.getYRot(), player.getXRot(), false);
            } else {
                root.resetFallDistance();
                root.setDeltaMovement(Vec3.ZERO);
                root.syncVelocity = true;
                root.teleportTo(level, x, y, z, Set.of(), root.getYRot(), root.getXRot(), false);
                player.resetFallDistance();
            }
        } else {
            player.resetFallDistance();
            player.setDeltaMovement(Vec3.ZERO);
            player.syncVelocity = true;
            player.teleportTo(level, x, y, z, Set.of(), player.getYRot(), player.getXRot(), false);
        }
    }

    private void syncStateAfterTeleport(ServerPlayer player, PlayerTrackState st) {
        String dim = player.level().dimension().identifier().toString();
        int cx = player.blockPosition().getX() >> 4;
        int cz = player.blockPosition().getZ() >> 4;
        st.lastDim = dim;
        st.lastChunkX = cx;
        st.lastChunkZ = cz;
        st.wasFallFlying = player.isFallFlying();
        st.recordSafePos(dim, player.getX(), player.getY(), player.getZ());
    }

    private void sendBlockedWarning(ServerPlayer player, ClaimService.ChunkClaim claim, PlayerTrackState st, boolean elytraRelaunch) {
        long now = System.currentTimeMillis();
        if (now - st.lastWarnMs < WARN_COOLDOWN_MS) return;
        st.lastWarnMs = now;

        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 0.9f);
        Component msg = elytraRelaunch
                ? Component.literal("⛔ " + claim.ownerName() + "님의 영토에는 착륙할 수 없습니다! (겉날개 재비행)")
                        .withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
                : Component.literal("⛔ " + claim.ownerName() + "님의 영토에는 출입할 수 없습니다.")
                        .withStyle(ChatFormatting.RED, ChatFormatting.BOLD);

        player.sendOverlayMessage(msg);
    }

    /**
     * Searches expanding rings of chunks around (originCx, originCz) for the closest safe solid standing spot
     * inside an allowed/unclaimed chunk. Handles Overworld, Nether (avoids bedrock roof unless already on roof),
     * and End (skips void columns cleanly).
     */
    private Vec3 findNearestSafeUnclaimedSpot(
            ServerLevel level,
            String dim,
            int originCx,
            int originCz,
            double px,
            double py,
            double pz,
            UUID uuid
    ) {
        boolean hasCeiling = level.dimensionType().hasCeiling();
        int playerY = (int) Math.floor(py);

        for (int r = 1; r <= EJECT_SEARCH_CHUNK_RADIUS; r++) {
            List<int[]> ringChunks = new ArrayList<>(r * 8);
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int cx = originCx + dx;
                    int cz = originCz + dz;
                    if (!claimService.canEnterAt(dim, cx, cz, uuid)) continue;
                    ringChunks.add(new int[]{cx, cz});
                }
            }
            if (ringChunks.isEmpty()) continue;

            // Sort candidate chunks by closest distance to player's exact position
            ringChunks.sort(Comparator.comparingDouble(c -> {
                double midX = (c[0] << 4) + 8.0;
                double midZ = (c[1] << 4) + 8.0;
                double ddx = midX - px;
                double ddz = midZ - pz;
                return ddx * ddx + ddz * ddz;
            }));

            for (int[] c : ringChunks) {
                int minX = c[0] << 4;
                int minZ = c[1] << 4;
                int targetX = clamp((int) Math.floor(px), minX + 1, minX + 14);
                int targetZ = clamp((int) Math.floor(pz), minZ + 1, minZ + 14);

                // Try closest edge point first, then small local offsets within the same chunk
                int[][] offsets = {
                        {0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1},
                        {3, 0}, {-3, 0}, {0, 3}, {0, -3},
                        {2, 2}, {-2, -2}, {2, -2}, {-2, 2}
                };
                for (int[] off : offsets) {
                    int bx = clamp(targetX + off[0], minX, minX + 15);
                    int bz = clamp(targetZ + off[1], minZ, minZ + 15);
                    Vec3 spot = findSafeYInColumn(level, bx, bz, playerY, hasCeiling);
                    if (spot != null) {
                        return spot;
                    }
                }
            }
        }
        return null;
    }

    private Vec3 findSafeYInColumn(ServerLevel level, int x, int z, int playerY, boolean hasCeiling) {
        int minY = level.getMinY() + 1;
        int maxY = level.getMaxY() - 2;

        if (hasCeiling) {
            // Nether: if player is below the bedrock ceiling (Y < 126), stay strictly below roof (<= 124)
            boolean onRoof = playerY >= 127;
            int searchMax = onRoof ? maxY : Math.min(maxY, 124);
            int searchMin = onRoof ? 127 : minY;
            int startY = clamp(playerY, searchMin, searchMax);
            for (int dy = 0; dy <= 32; dy++) {
                int up = startY + dy;
                if (up <= searchMax && isSafeStandSpot(level, x, up, z)) {
                    return new Vec3(x + 0.5, up, z + 0.5);
                }
                if (dy > 0) {
                    int down = startY - dy;
                    if (down >= searchMin && isSafeStandSpot(level, x, down, z)) {
                        return new Vec3(x + 0.5, down, z + 0.5);
                    }
                }
            }
            return null;
        }

        // Overworld / End: first check near player's current Y (handles caves & indoor floors smoothly)
        int clampedY = clamp(playerY, minY, maxY);
        for (int dy = 0; dy <= 8; dy++) {
            int up = clampedY + dy;
            if (up <= maxY && isSafeStandSpot(level, x, up, z)) {
                return new Vec3(x + 0.5, up, z + 0.5);
            }
            if (dy > 0) {
                int down = clampedY - dy;
                if (down >= minY && isSafeStandSpot(level, x, down, z)) {
                    return new Vec3(x + 0.5, down, z + 0.5);
                }
            }
        }

        // Fall back to surface heightmap (in the End, over void this returns minY and isSafeStandSpot returns false)
        int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (surfaceY > minY && surfaceY <= maxY && isSafeStandSpot(level, x, surfaceY, z)) {
            return new Vec3(x + 0.5, surfaceY, z + 0.5);
        }
        return null;
    }

    private boolean isSafeStandSpot(ServerLevel level, int x, int y, int z) {
        BlockPos belowPos = new BlockPos(x, y - 1, z);
        BlockPos feetPos = new BlockPos(x, y, z);
        BlockPos headPos = new BlockPos(x, y + 1, z);

        BlockState below = level.getBlockState(belowPos);
        if (below.getCollisionShape(level, belowPos).isEmpty()) return false;
        if (!below.getFluidState().isEmpty()) return false;
        if (below.is(Blocks.LAVA) || below.is(Blocks.MAGMA_BLOCK) || below.is(Blocks.CACTUS)
                || below.is(Blocks.CAMPFIRE) || below.is(Blocks.SOUL_CAMPFIRE)
                || below.is(Blocks.FIRE) || below.is(Blocks.SOUL_FIRE)
                || below.is(Blocks.SWEET_BERRY_BUSH) || below.is(Blocks.POWDER_SNOW)) {
            return false;
        }

        BlockState feet = level.getBlockState(feetPos);
        BlockState head = level.getBlockState(headPos);
        if (!feet.getCollisionShape(level, feetPos).isEmpty() || !head.getCollisionShape(level, headPos).isEmpty()) {
            return false;
        }
        if (!feet.getFluidState().isEmpty() || !head.getFluidState().isEmpty()) {
            return false;
        }
        if (feet.is(Blocks.FIRE) || feet.is(Blocks.SOUL_FIRE) || feet.is(Blocks.NETHER_PORTAL)
                || feet.is(Blocks.END_PORTAL) || feet.is(Blocks.POWDER_SNOW) || feet.is(Blocks.SWEET_BERRY_BUSH)) {
            return false;
        }
        return true;
    }

    private void spawnEntryDenyParticles(ServerPlayer player) {
        ServerLevel level = player.level();
        Vec3 look = player.getLookAngle();
        double baseX = player.getX() + look.x * 1.1;
        double baseY = player.getY() + 1.0;
        double baseZ = player.getZ() + look.z * 1.1;
        level.sendParticles(player, PARTICLE_BLOCKED, false, false, baseX, baseY, baseZ, 8, 0.35, 0.45, 0.35, 0.0);
    }

    /**
     * Renders player-only colored dust outlines around nearby chunks with smart perimeter merging
     * (adjacent chunks with the same owner don't clutter the interior with redundant lines).
     */
    private void renderBordersForPlayer(ServerPlayer player) {
        ServerLevel level = player.level();
        String dim = level.dimension().identifier().toString();
        UUID uuid = player.getUUID();
        int pcx = player.blockPosition().getX() >> 4;
        int pcz = player.blockPosition().getZ() >> 4;
        double yLow = player.getY() + 0.4;
        double yHigh = player.getY() + 2.0;

        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int cx = pcx + dx;
                int cz = pcz + dz;
                ClaimService.ChunkClaim claim = claimService.getClaim(dim, cx, cz);

                DustParticleOptions particle;
                UUID ownerKey;
                if (claim != null) {
                    ownerKey = claim.ownerUuid();
                    if (claim.ownerUuid().equals(uuid)) {
                        particle = PARTICLE_OWN;
                    } else {
                        ClaimAccessLevel access = claimService.getAccessLevel(claim, uuid);
                        particle = switch (access) {
                            case MEMBER -> PARTICLE_MEMBER;
                            case GUEST -> PARTICLE_GUEST;
                            case BLOCKED -> PARTICLE_BLOCKED;
                        };
                    }
                } else if (dx == 0 && dz == 0) {
                    // Show soft yellow outline of the current unclaimed chunk so the player can see 16x16 alignment
                    ownerKey = null;
                    particle = PARTICLE_WILDERNESS;
                } else {
                    continue;
                }

                int minX = cx << 4;
                int minZ = cz << 4;
                int maxX = minX + 16;
                int maxZ = minZ + 16;

                // Draw each of the 4 edges only when the neighbor chunk has a different owner (smart merge)
                if (claim == null || !sameOwner(claimService.getClaim(dim, cx, cz - 1), ownerKey)) {
                    drawEdgeX(level, player, particle, minX, maxX, minZ + 0.05, yLow, yHigh);
                }
                if (claim == null || !sameOwner(claimService.getClaim(dim, cx, cz + 1), ownerKey)) {
                    drawEdgeX(level, player, particle, minX, maxX, maxZ - 0.05, yLow, yHigh);
                }
                if (claim == null || !sameOwner(claimService.getClaim(dim, cx - 1, cz), ownerKey)) {
                    drawEdgeZ(level, player, particle, minX + 0.05, minZ, maxZ, yLow, yHigh);
                }
                if (claim == null || !sameOwner(claimService.getClaim(dim, cx + 1, cz), ownerKey)) {
                    drawEdgeZ(level, player, particle, maxX - 0.05, minZ, maxZ, yLow, yHigh);
                }
            }
        }
    }

    private static boolean sameOwner(ClaimService.ChunkClaim neighbor, UUID ownerUuid) {
        return neighbor != null && neighbor.ownerUuid().equals(ownerUuid);
    }

    private static void drawEdgeX(ServerLevel level, ServerPlayer player, DustParticleOptions particle,
                                  int minX, int maxX, double z, double yLow, double yHigh) {
        for (int x = minX; x <= maxX; x += 2) {
            level.sendParticles(player, particle, false, false, x, yLow, z, 1, 0, 0, 0, 0);
            level.sendParticles(player, particle, false, false, x, yHigh, z, 1, 0, 0, 0, 0);
        }
    }

    private static void drawEdgeZ(ServerLevel level, ServerPlayer player, DustParticleOptions particle,
                                  double x, int minZ, int maxZ, double yLow, double yHigh) {
        for (int z = minZ; z <= maxZ; z += 2) {
            level.sendParticles(player, particle, false, false, x, yLow, z, 1, 0, 0, 0, 0);
            level.sendParticles(player, particle, false, false, x, yHigh, z, 1, 0, 0, 0, 0);
        }
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
