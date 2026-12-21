package com.zero624.smpcore.claim;

import com.zero624.smpcore.challenge.ChallengeService;
import com.zero624.smpcore.util.SoundHelper;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Purely event-driven interaction protection for Guest (Lv.2) and Blocked (Lv.1) players.
 * Zero per-tick cost and zero environmental/redstone interference.
 */
public class ClaimProtectionHandler {
    private static final long WARN_COOLDOWN_MS = 850L;

    private final ClaimService claimService;
    private final ChallengeService challengeService;
    private final Map<UUID, Long> lastWarnMs = new HashMap<>();

    public ClaimProtectionHandler(ClaimService claimService, ChallengeService challengeService) {
        this.claimService = claimService;
        this.challengeService = challengeService;
    }

    public void onPlayerDisconnect(UUID uuid) {
        lastWarnMs.remove(uuid);
    }

    public void registerEvents() {
        // 1. Block breaking (blocks Guest & Blocked players)
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
            if (!(level instanceof ServerLevel sl) || !(player instanceof ServerPlayer sp) || sp.isSpectator()) {
                return true;
            }
            ClaimService.ChunkClaim claim = claimService.getClaim(
                    sl.dimension().identifier().toString(), pos.getX() >> 4, pos.getZ() >> 4);
            if (claim != null && !claimService.canInteract(claim, sp.getUUID())) {
                warn(sp, "⛔ " + claim.ownerName() + "님의 영토에서는 블록을 부술 수 없습니다. (손님 권한)");
                return false;
            }
            return true;
        });

        // 2. Block right-clicking / block placement / buckets / containers / furniture
        //    Guests (Lv.2) may open non-iron doors, trapdoors, and fence gates when not sneaking;
        //    everything else (chests, buttons, levers, placing blocks, buckets, modded furniture, etc.) is blocked.
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (level.isClientSide() || !(player instanceof ServerPlayer sp) || sp.isSpectator()) {
                return InteractionResult.PASS;
            }
            String dim = level.dimension().identifier().toString();
            BlockPos clickedPos = hitResult.getBlockPos();
            ClaimService.ChunkClaim clickedClaim = claimService.getClaim(
                    dim, clickedPos.getX() >> 4, clickedPos.getZ() >> 4);

            if (clickedClaim != null) {
                ClaimAccessLevel access = claimService.getAccessLevel(clickedClaim, sp.getUUID());
                if (!access.canInteract()) {
                    BlockState clickedState = level.getBlockState(clickedPos);
                    if (access == ClaimAccessLevel.GUEST
                            && !sp.isShiftKeyDown()
                            && isGuestAllowedDoorOrGate(clickedState)) {
                        return InteractionResult.PASS;
                    }
                    warn(sp, "⛔ " + clickedClaim.ownerName() + "님의 영토에서는 상호작용할 수 없습니다. (손님 권한)");
                    return InteractionResult.FAIL;
                }
            }

            // Also prevent placing blocks / pouring buckets from an adjacent unclaimed chunk into a claimed chunk
            BlockPos placePos = clickedPos.relative(hitResult.getDirection());
            if ((placePos.getX() >> 4) != (clickedPos.getX() >> 4) || (placePos.getZ() >> 4) != (clickedPos.getZ() >> 4)) {
                ClaimService.ChunkClaim placeClaim = claimService.getClaim(
                        dim, placePos.getX() >> 4, placePos.getZ() >> 4);
                if (placeClaim != null
                        && !claimService.canInteract(placeClaim, sp.getUUID())
                        && !sp.getItemInHand(hand).isEmpty()) {
                    warn(sp, "⛔ " + placeClaim.ownerName() + "님의 영토 안에는 설치·사용할 수 없습니다.");
                    return InteractionResult.FAIL;
                }
            }

            return InteractionResult.PASS;
        });

        // 3. Entity right-clicking (blocks Villager trading, item frames, armor stands, animals, boats, etc.)
        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (level.isClientSide() || !(player instanceof ServerPlayer sp) || sp.isSpectator()) {
                return InteractionResult.PASS;
            }
            BlockPos pos = entity.blockPosition();
            ClaimService.ChunkClaim claim = claimService.getClaim(
                    level.dimension().identifier().toString(), pos.getX() >> 4, pos.getZ() >> 4);
            if (claim != null && !claimService.canInteract(claim, sp.getUUID())) {
                warn(sp, "⛔ " + claim.ownerName() + "님의 영토에서는 거래·엔티티 상호작용을 할 수 없습니다. (손님 권한)");
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });

        // 4. Direct melee attacks on entities (includes item frames, armor stands, boats, minecarts, mobs, players)
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (level.isClientSide() || !(player instanceof ServerPlayer sp) || sp.isSpectator()) {
                return InteractionResult.PASS;
            }
            BlockPos pos = entity.blockPosition();
            ClaimService.ChunkClaim claim = claimService.getClaim(
                    level.dimension().identifier().toString(), pos.getX() >> 4, pos.getZ() >> 4);
            if (claim != null && !claimService.canInteract(claim, sp.getUUID())) {
                if (canGuestDamageEntity(entity)) {
                    return InteractionResult.PASS;
                }
                if (entity.hasCustomName()) {
                    warn(sp, "⛔ " + claim.ownerName() + "님의 영토에서는 이름표가 붙은 몹을 공격할 수 없습니다.");
                } else {
                    warn(sp, "⛔ " + claim.ownerName() + "님의 영토에서는 적대적 몹 외에 공격할 수 없습니다. (손님 권한)");
                }
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });

        // 5. All living entity damage (catches bows, crossbows, tridents, sweeping edge, splash potions, etc.)
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!(source.getEntity() instanceof ServerPlayer attacker) || attacker.isSpectator()) {
                return true;
            }
            if (entity == attacker) {
                return true;
            }
            BlockPos pos = entity.blockPosition();
            ClaimService.ChunkClaim claim = claimService.getClaim(
                    entity.level().dimension().identifier().toString(), pos.getX() >> 4, pos.getZ() >> 4);
            if (claim != null && !claimService.canInteract(claim, attacker.getUUID())) {
                if (canGuestDamageEntity(entity)) {
                    return true;
                }
                if (entity.hasCustomName()) {
                    warn(attacker, "⛔ " + claim.ownerName() + "님의 영토에서는 이름표가 붙은 몹을 공격할 수 없습니다.");
                } else {
                    warn(attacker, "⛔ " + claim.ownerName() + "님의 영토에서는 적대적 몹 외에 공격할 수 없습니다. (손님 권한)");
                }
                return false;
            }
            return true;
        });
    }

    private static boolean isGuestAllowedDoorOrGate(BlockState state) {
        if (state.is(Blocks.IRON_DOOR) || state.is(Blocks.IRON_TRAPDOOR)) {
            return false;
        }
        return state.is(BlockTags.DOORS)
                || state.is(BlockTags.TRAPDOORS)
                || state.is(BlockTags.FENCE_GATES);
    }

    /**
     * Guests may only fight back against unnamed hostile mobs (protects named farm zombies/endermites,
     * villagers, passive animals, pets, players, armor stands, item frames, etc.).
     */
    private static boolean canGuestDamageEntity(Entity target) {
        return target instanceof Enemy && !target.hasCustomName();
    }

    private void warn(ServerPlayer player, String message) {
        long now = System.currentTimeMillis();
        Long prev = lastWarnMs.get(player.getUUID());
        if (prev != null && now - prev < WARN_COOLDOWN_MS) {
            return;
        }
        lastWarnMs.put(player.getUUID(), now);

        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.55f, 1.0f);
        player.sendOverlayMessage(Component.literal(message).withStyle(ChatFormatting.RED));
    }
}
