package com.zero624.smpcore.claim;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public class ClaimService {
    public record ChunkClaim(
            String dimension,
            int chunkX,
            int chunkZ,
            UUID ownerUuid,
            String ownerName,
            long paidPrice,
            long claimedAt
    ) {
        public long packedChunk() {
            return ChunkPos.pack(chunkX, chunkZ);
        }
    }

    public record DimChunk(String dimension, int chunkX, int chunkZ) {}

    public record ResolvedPlayer(UUID uuid, String name) {}

    public record AllowedEntry(UUID uuid, String name, ClaimAccessLevel level) {}

    public enum ClaimActionStatus {
        SUCCESS,
        DISABLED,
        ALREADY_CLAIMED_BY_SELF,
        ALREADY_CLAIMED_BY_OTHER,
        LIMIT_REACHED,
        INSUFFICIENT_FUNDS,
        NOT_CLAIMED,
        NOT_OWNER
    }

    public record ClaimActionResult(
            ClaimActionStatus status,
            ChunkClaim claim,
            long goldDelta
    ) {}

    public record UnclaimAllResult(int removedCount, long totalRefund) {}

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;

    // O(1) spatial index: dimension -> (packedChunkPos -> ChunkClaim)
    private final Map<String, Long2ObjectOpenHashMap<ChunkClaim>> claimsByDim = new HashMap<>();
    // Per-owner index for O(1) counts, per-dimension summaries, and fast unclaimAll
    private final Map<UUID, Set<DimChunk>> ownerChunks = new HashMap<>();
    // Per-owner global access list: ownerUuid -> (targetUuid -> AllowedEntry[GUEST|MEMBER])
    private final Map<UUID, Map<UUID, AllowedEntry>> allowedByOwner = new HashMap<>();
    // Owners with Public Access enabled (grants GUEST Lv.2 to strangers)
    private final Set<UUID> publicOwners = new HashSet<>();
    // Opt-in temporary admin bypass (always OFF by default; OPs do NOT bypass automatically)
    private final Set<UUID> adminBypass = new HashSet<>();

    public ClaimService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
    }

    public void loadAll() {
        claimsByDim.clear();
        ownerChunks.clear();
        allowedByOwner.clear();
        publicOwners.clear();

        int claimCount = db.execute(conn -> {
            int loaded = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT dimension, chunk_x, chunk_z, owner_uuid, owner_name, paid_price, claimed_at FROM land_claims");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String dim = rs.getString("dimension");
                    int cx = rs.getInt("chunk_x");
                    int cz = rs.getInt("chunk_z");
                    UUID ownerUuid = UUID.fromString(rs.getString("owner_uuid"));
                    String ownerName = rs.getString("owner_name");
                    long paidPrice = rs.getLong("paid_price");
                    long claimedAt = rs.getLong("claimed_at");
                    ChunkClaim claim = new ChunkClaim(dim, cx, cz, ownerUuid, ownerName, paidPrice, claimedAt);
                    indexClaimInMemory(claim);
                    loaded++;
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT owner_uuid, allowed_uuid, allowed_name, level FROM land_claim_allowed");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID ownerUuid = UUID.fromString(rs.getString("owner_uuid"));
                    UUID allowedUuid = UUID.fromString(rs.getString("allowed_uuid"));
                    String allowedName = rs.getString("allowed_name");
                    ClaimAccessLevel lvl = ClaimAccessLevel.fromLevel(rs.getInt("level"));
                    if (lvl == ClaimAccessLevel.BLOCKED) continue;
                    allowedByOwner
                            .computeIfAbsent(ownerUuid, k -> new LinkedHashMap<>())
                            .put(allowedUuid, new AllowedEntry(allowedUuid, allowedName, lvl));
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT owner_uuid, public_access FROM land_claim_settings WHERE public_access = 1");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    publicOwners.add(UUID.fromString(rs.getString("owner_uuid")));
                }
            }
            return loaded;
        });

        SmpCoreMod.LOGGER.info("Loaded {} land claims into memory ({} public owners).", claimCount, publicOwners.size());
    }

    private void indexClaimInMemory(ChunkClaim claim) {
        claimsByDim
                .computeIfAbsent(claim.dimension(), k -> new Long2ObjectOpenHashMap<>())
                .put(claim.packedChunk(), claim);
        ownerChunks
                .computeIfAbsent(claim.ownerUuid(), k -> new HashSet<>())
                .add(new DimChunk(claim.dimension(), claim.chunkX(), claim.chunkZ()));
    }

    private void removeClaimFromMemory(ChunkClaim claim) {
        Long2ObjectOpenHashMap<ChunkClaim> map = claimsByDim.get(claim.dimension());
        if (map != null) {
            map.remove(claim.packedChunk());
            if (map.isEmpty()) {
                claimsByDim.remove(claim.dimension());
            }
        }
        Set<DimChunk> owned = ownerChunks.get(claim.ownerUuid());
        if (owned != null) {
            owned.remove(new DimChunk(claim.dimension(), claim.chunkX(), claim.chunkZ()));
            if (owned.isEmpty()) {
                ownerChunks.remove(claim.ownerUuid());
            }
        }
    }

    /**
     * O(1) lookup of a chunk claim.
     */
    public ChunkClaim getClaim(String dimension, int chunkX, int chunkZ) {
        Long2ObjectOpenHashMap<ChunkClaim> map = claimsByDim.get(dimension);
        if (map == null) return null;
        return map.get(ChunkPos.pack(chunkX, chunkZ));
    }

    /**
     * O(1) 3-tier access level resolution.
     * OPs do NOT automatically bypass (only opt-in /claim admin bypass or spectator).
     * Public Mode grants GUEST (Lv.2) to strangers; explicit per-player overrides take priority.
     */
    public ClaimAccessLevel getAccessLevel(ChunkClaim claim, UUID playerUuid) {
        if (claim == null) return ClaimAccessLevel.MEMBER;
        if (claim.ownerUuid().equals(playerUuid)) return ClaimAccessLevel.MEMBER;
        if (adminBypass.contains(playerUuid)) return ClaimAccessLevel.MEMBER;

        Map<UUID, AllowedEntry> allowed = allowedByOwner.get(claim.ownerUuid());
        if (allowed != null) {
            AllowedEntry entry = allowed.get(playerUuid);
            if (entry != null) {
                return entry.level();
            }
        }
        if (publicOwners.contains(claim.ownerUuid())) {
            return ClaimAccessLevel.GUEST;
        }
        return ClaimAccessLevel.BLOCKED;
    }

    public boolean canEnter(ChunkClaim claim, UUID playerUuid) {
        return getAccessLevel(claim, playerUuid).canEnter();
    }

    public boolean canInteract(ChunkClaim claim, UUID playerUuid) {
        return getAccessLevel(claim, playerUuid).canInteract();
    }

    public boolean canInteractBlock(ServerLevel level, BlockPos pos, ServerPlayer player) {
        if (player == null || player.isSpectator()) return true;
        ChunkClaim claim = getClaim(level.dimension().identifier().toString(), pos.getX() >> 4, pos.getZ() >> 4);
        return canInteract(claim, player.getUUID());
    }

    public boolean canEnterAt(String dimension, int chunkX, int chunkZ, UUID playerUuid) {
        return canEnter(getClaim(dimension, chunkX, chunkZ), playerUuid);
    }

    public boolean canEnterBlockPos(String dimension, double x, double z, UUID playerUuid) {
        int cx = ((int) Math.floor(x)) >> 4;
        int cz = ((int) Math.floor(z)) >> 4;
        return canEnterAt(dimension, cx, cz, playerUuid);
    }

    public boolean isAdminBypassing(UUID uuid) {
        return adminBypass.contains(uuid);
    }

    public boolean toggleAdminBypass(UUID uuid) {
        if (adminBypass.contains(uuid)) {
            adminBypass.remove(uuid);
            return false;
        }
        adminBypass.add(uuid);
        return true;
    }

    public void onPlayerDisconnect(UUID uuid) {
        adminBypass.remove(uuid);
    }

    public void syncPlayerName(UUID uuid, String name) {
        if (uuid == null || name == null || name.isEmpty()) return;

        boolean needsDbUpdate = false;
        Set<DimChunk> owned = ownerChunks.get(uuid);
        if (owned != null && !owned.isEmpty()) {
            for (DimChunk dc : owned) {
                ChunkClaim existing = getClaim(dc.dimension(), dc.chunkX(), dc.chunkZ());
                if (existing != null && !name.equals(existing.ownerName())) {
                    needsDbUpdate = true;
                    break;
                }
            }
        }
        if (!needsDbUpdate) {
            for (Map<UUID, AllowedEntry> allowed : allowedByOwner.values()) {
                AllowedEntry stored = allowed.get(uuid);
                if (stored != null && !name.equals(stored.name())) {
                    needsDbUpdate = true;
                    break;
                }
            }
        }
        if (!needsDbUpdate) return;

        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE land_claims SET owner_name = ? WHERE owner_uuid = ?")) {
                ps.setString(1, name);
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE land_claim_allowed SET allowed_name = ? WHERE allowed_uuid = ?")) {
                ps.setString(1, name);
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> {
                Set<DimChunk> myChunks = ownerChunks.get(uuid);
                if (myChunks != null) {
                    for (DimChunk dc : myChunks) {
                        ChunkClaim old = getClaim(dc.dimension(), dc.chunkX(), dc.chunkZ());
                        if (old != null) {
                            ChunkClaim updated = new ChunkClaim(
                                    old.dimension(), old.chunkX(), old.chunkZ(),
                                    old.ownerUuid(), name, old.paidPrice(), old.claimedAt());
                            Long2ObjectOpenHashMap<ChunkClaim> dimMap = claimsByDim.get(dc.dimension());
                            if (dimMap != null) {
                                dimMap.put(updated.packedChunk(), updated);
                            }
                        }
                    }
                }
                for (Map<UUID, AllowedEntry> allowed : allowedByOwner.values()) {
                    AllowedEntry old = allowed.get(uuid);
                    if (old != null) {
                        allowed.put(uuid, new AllowedEntry(uuid, name, old.level()));
                    }
                }
            });
            return null;
        });
    }

    public int getOwnedChunkCount(UUID ownerUuid) {
        Set<DimChunk> set = ownerChunks.get(ownerUuid);
        return set == null ? 0 : set.size();
    }

    public Map<String, Integer> getOwnedCountsByDimension(UUID ownerUuid) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Set<DimChunk> set = ownerChunks.get(ownerUuid);
        if (set == null) return counts;
        for (DimChunk dc : set) {
            counts.merge(dc.dimension(), 1, Integer::sum);
        }
        return counts;
    }

    public long computeRefundFor(ChunkClaim claim) {
        if (claim == null || claim.paidPrice() <= 0L) return 0L;
        double rate = Math.max(0.0, Math.min(1.0, config.claimRefundRate));
        return Math.round(claim.paidPrice() * rate);
    }

    public long estimateTotalRefund(UUID ownerUuid) {
        Set<DimChunk> set = ownerChunks.get(ownerUuid);
        if (set == null || set.isEmpty()) return 0L;
        long total = 0L;
        for (DimChunk dc : set) {
            ChunkClaim c = getClaim(dc.dimension(), dc.chunkX(), dc.chunkZ());
            if (c != null) {
                total += computeRefundFor(c);
            }
        }
        return total;
    }

    public long getClaimPrice() {
        return Math.max(0L, config.claimChunkPrice);
    }

    public boolean isPublicAccess(UUID ownerUuid) {
        return publicOwners.contains(ownerUuid);
    }

    public Map<UUID, AllowedEntry> getAllowedEntries(UUID ownerUuid) {
        Map<UUID, AllowedEntry> map = allowedByOwner.get(ownerUuid);
        if (map == null || map.isEmpty()) return Collections.emptyMap();
        return Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }

    public int countByLevel(UUID ownerUuid, ClaimAccessLevel level) {
        Map<UUID, AllowedEntry> map = allowedByOwner.get(ownerUuid);
        if (map == null || map.isEmpty()) return 0;
        int count = 0;
        for (AllowedEntry e : map.values()) {
            if (e.level() == level) count++;
        }
        return count;
    }

    public ClaimActionResult claimChunk(ServerPlayer player, String dimension, int chunkX, int chunkZ) {
        if (!config.claimEnabled) {
            return new ClaimActionResult(ClaimActionStatus.DISABLED, null, 0L);
        }
        UUID uuid = player.getUUID();
        String name = player.getName().getString();

        ChunkClaim existing = getClaim(dimension, chunkX, chunkZ);
        if (existing != null) {
            if (existing.ownerUuid().equals(uuid)) {
                return new ClaimActionResult(ClaimActionStatus.ALREADY_CLAIMED_BY_SELF, existing, 0L);
            }
            return new ClaimActionResult(ClaimActionStatus.ALREADY_CLAIMED_BY_OTHER, existing, 0L);
        }

        if (config.claimMaxChunksPerPlayer > 0 && getOwnedChunkCount(uuid) >= config.claimMaxChunksPerPlayer) {
            return new ClaimActionResult(ClaimActionStatus.LIMIT_REACHED, null, 0L);
        }

        long price = getClaimPrice();
        long now = Instant.now().getEpochSecond();
        ChunkClaim newClaim = new ChunkClaim(dimension, chunkX, chunkZ, uuid, name, price, now);

        return db.executeInTransaction(conn -> {
            if (price > 0L) {
                boolean paid = economy.withdrawInTx(conn, uuid, name, price,
                        "LAND_CLAIM:" + dimension + ":" + chunkX + "," + chunkZ);
                if (!paid) {
                    return new ClaimActionResult(ClaimActionStatus.INSUFFICIENT_FUNDS, null, 0L);
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO land_claims (dimension, chunk_x, chunk_z, owner_uuid, owner_name, paid_price, claimed_at) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, dimension);
                ps.setInt(2, chunkX);
                ps.setInt(3, chunkZ);
                ps.setString(4, uuid.toString());
                ps.setString(5, name);
                ps.setLong(6, price);
                ps.setLong(7, now);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> indexClaimInMemory(newClaim));
            return new ClaimActionResult(ClaimActionStatus.SUCCESS, newClaim, -price);
        });
    }

    public ClaimActionResult unclaimChunk(ServerPlayer player, String dimension, int chunkX, int chunkZ) {
        UUID uuid = player.getUUID();
        String name = player.getName().getString();
        ChunkClaim existing = getClaim(dimension, chunkX, chunkZ);
        if (existing == null) {
            return new ClaimActionResult(ClaimActionStatus.NOT_CLAIMED, null, 0L);
        }
        if (!existing.ownerUuid().equals(uuid)) {
            return new ClaimActionResult(ClaimActionStatus.NOT_OWNER, existing, 0L);
        }

        long refund = computeRefundFor(existing);
        return db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM land_claims WHERE dimension = ? AND chunk_x = ? AND chunk_z = ?")) {
                ps.setString(1, dimension);
                ps.setInt(2, chunkX);
                ps.setInt(3, chunkZ);
                ps.executeUpdate();
            }
            if (refund > 0L) {
                economy.depositInTx(conn, uuid, name, refund,
                        "LAND_UNCLAIM_REFUND:" + dimension + ":" + chunkX + "," + chunkZ);
            }
            db.runAfterCommit(() -> removeClaimFromMemory(existing));
            return new ClaimActionResult(ClaimActionStatus.SUCCESS, existing, refund);
        });
    }

    public UnclaimAllResult unclaimAll(ServerPlayer player) {
        UUID uuid = player.getUUID();
        String name = player.getName().getString();
        Set<DimChunk> owned = ownerChunks.get(uuid);
        if (owned == null || owned.isEmpty()) {
            return new UnclaimAllResult(0, 0L);
        }

        List<ChunkClaim> toRemove = new ArrayList<>(owned.size());
        long totalRefund = 0L;
        for (DimChunk dc : owned) {
            ChunkClaim c = getClaim(dc.dimension(), dc.chunkX(), dc.chunkZ());
            if (c != null) {
                toRemove.add(c);
                totalRefund += computeRefundFor(c);
            }
        }
        if (toRemove.isEmpty()) {
            return new UnclaimAllResult(0, 0L);
        }

        final long finalRefund = totalRefund;
        final int count = toRemove.size();
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM land_claims WHERE owner_uuid = ?")) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            }
            if (finalRefund > 0L) {
                economy.depositInTx(conn, uuid, name, finalRefund,
                        "LAND_UNCLAIM_ALL_REFUND:" + count);
            }
            db.runAfterCommit(() -> {
                for (ChunkClaim c : toRemove) {
                    removeClaimFromMemory(c);
                }
            });
            return null;
        });

        return new UnclaimAllResult(count, finalRefund);
    }

    /**
     * OP moderation tool: forcibly removes a claim without modifying economy.
     */
    public ChunkClaim adminUnclaimChunk(String dimension, int chunkX, int chunkZ) {
        ChunkClaim existing = getClaim(dimension, chunkX, chunkZ);
        if (existing == null) return null;

        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM land_claims WHERE dimension = ? AND chunk_x = ? AND chunk_z = ?")) {
                ps.setString(1, dimension);
                ps.setInt(2, chunkX);
                ps.setInt(3, chunkZ);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> removeClaimFromMemory(existing));
            return null;
        });
        return existing;
    }

    /**
     * Grants or updates a player's explicit access level (GUEST or MEMBER).
     * Returns true if added or changed, false if already at the same level or self.
     */
    public boolean setPlayerAccess(UUID ownerUuid, UUID targetUuid, String targetName, ClaimAccessLevel level) {
        if (ownerUuid.equals(targetUuid)) return false;
        if (level == ClaimAccessLevel.BLOCKED) {
            return disallowPlayer(ownerUuid, targetUuid);
        }
        Map<UUID, AllowedEntry> existingMap = allowedByOwner.get(ownerUuid);
        if (existingMap != null) {
            AllowedEntry prev = existingMap.get(targetUuid);
            if (prev != null && prev.level() == level) {
                return false;
            }
        }

        long now = Instant.now().getEpochSecond();
        AllowedEntry newEntry = new AllowedEntry(targetUuid, targetName, level);
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT OR REPLACE INTO land_claim_allowed (owner_uuid, allowed_uuid, allowed_name, level, added_at) " +
                            "VALUES (?, ?, ?, ?, ?)")) {
                ps.setString(1, ownerUuid.toString());
                ps.setString(2, targetUuid.toString());
                ps.setString(3, targetName);
                ps.setInt(4, level.level());
                ps.setLong(5, now);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> allowedByOwner
                    .computeIfAbsent(ownerUuid, k -> new LinkedHashMap<>())
                    .put(targetUuid, newEntry));
            return null;
        });
        return true;
    }

    public boolean disallowPlayer(UUID ownerUuid, UUID targetUuid) {
        Map<UUID, AllowedEntry> existing = allowedByOwner.get(ownerUuid);
        if (existing == null || !existing.containsKey(targetUuid)) {
            return false;
        }

        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM land_claim_allowed WHERE owner_uuid = ? AND allowed_uuid = ?")) {
                ps.setString(1, ownerUuid.toString());
                ps.setString(2, targetUuid.toString());
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> {
                Map<UUID, AllowedEntry> map = allowedByOwner.get(ownerUuid);
                if (map != null) {
                    map.remove(targetUuid);
                    if (map.isEmpty()) {
                        allowedByOwner.remove(ownerUuid);
                    }
                }
            });
            return null;
        });
        return true;
    }

    public boolean togglePublicAccess(UUID ownerUuid) {
        boolean nowPublic = !publicOwners.contains(ownerUuid);
        long now = Instant.now().getEpochSecond();
        db.executeInTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO land_claim_settings (owner_uuid, public_access, updated_at) VALUES (?, ?, ?) " +
                            "ON CONFLICT(owner_uuid) DO UPDATE SET public_access = excluded.public_access, updated_at = excluded.updated_at")) {
                ps.setString(1, ownerUuid.toString());
                ps.setInt(2, nowPublic ? 1 : 0);
                ps.setLong(3, now);
                ps.executeUpdate();
            }
            db.runAfterCommit(() -> {
                if (nowPublic) {
                    publicOwners.add(ownerUuid);
                } else {
                    publicOwners.remove(ownerUuid);
                }
            });
            return null;
        });
        return nowPublic;
    }

    /**
     * Resolves a player by username (checks online players first, then SQLite accounts table for offline players).
     */
    public Optional<ResolvedPlayer> resolvePlayerByName(MinecraftServer server, String inputName) {
        if (inputName == null || inputName.isBlank()) return Optional.empty();
        if (server != null) {
            for (ServerPlayer online : server.getPlayerList().getPlayers()) {
                if (online.getName().getString().equalsIgnoreCase(inputName)) {
                    return Optional.of(new ResolvedPlayer(online.getUUID(), online.getName().getString()));
                }
            }
        }
        return db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT uuid, name FROM accounts WHERE LOWER(name) = LOWER(?) LIMIT 1")) {
                ps.setString(1, inputName);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return Optional.of(new ResolvedPlayer(
                                UUID.fromString(rs.getString("uuid")),
                                rs.getString("name")
                        ));
                    }
                }
            }
            return Optional.empty();
        });
    }

    public static String formatDimensionName(String dimensionId) {
        if (dimensionId == null) return "알 수 없음";
        return switch (dimensionId) {
            case "minecraft:overworld" -> "오버월드";
            case "minecraft:the_nether" -> "네더";
            case "minecraft:the_end" -> "엔드";
            default -> {
                int colon = dimensionId.indexOf(':');
                yield colon >= 0 ? dimensionId.substring(colon + 1) : dimensionId;
            }
        };
    }
}
