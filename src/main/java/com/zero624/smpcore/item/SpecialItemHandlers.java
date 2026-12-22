package com.zero624.smpcore.item;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.farming.CropGrade;
import com.zero624.smpcore.util.SoundHelper;
import com.zero624.smpcore.util.XpHelper;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class SpecialItemHandlers {
    private record SavedSlot(int slot, ItemStack stack) {}
    private record SavedDeathState(List<SavedSlot> items, int totalXp) {}
    private record LoadResult(SavedDeathState state, boolean decodeError) {}

    private static DatabaseManager db;
    private static final Map<UUID, SavedDeathState> SAVED_STATES = new ConcurrentHashMap<>();
    private static final java.util.Set<UUID> PENDING_DEATH_VERIFY = ConcurrentHashMap.newKeySet();

    private SpecialItemHandlers() {}

    public static void tick(MinecraftServer server) {
        if (PENDING_DEATH_VERIFY.isEmpty()) return;
        for (UUID uuid : new ArrayList<>(PENDING_DEATH_VERIFY)) {
            ServerPlayer sp = server.getPlayerList().getPlayer(uuid);
            if (sp == null) {
                PENDING_DEATH_VERIFY.remove(uuid);
                continue;
            }
            if (!sp.isAlive() || sp.isDeadOrDying()) {
                // Death genuinely completed
                PENDING_DEATH_VERIFY.remove(uuid);
                continue;
            }
            // Another ALLOW_DEATH listener canceled death: restore inventory/XP and refund ticket
            PENDING_DEATH_VERIFY.remove(uuid);
            if (restorePendingKeepInv(sp)) {
                SpecialItems.giveOrDrop(sp, SpecialItems.createKeepInvTicket(1));
                sp.sendSystemMessage(Component.literal("[인벤세이브권] 사망이 취소되어 부적과 아이템이 즉시 복구되었습니다.")
                        .withStyle(ChatFormatting.YELLOW));
            }
        }
    }

    public static void registerUseItem(EconomyService economy, SmpConfig config) {
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (level.isClientSide() || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            ItemStack held = sp.getItemInHand(hand);
            if (CropGrade.fromStack(held) != CropGrade.NORMAL) {
                sp.sendOverlayMessage(Component.literal("[커스텀 농사] 특상품/황금 작물은 먹을 수 없습니다! (/shop 판매 전용)")
                        .withStyle(ChatFormatting.YELLOW));
                return InteractionResult.FAIL;
            }
            String type = SpecialItems.getItemType(held);
            if (type.isEmpty()) {
                return InteractionResult.PASS;
            }

            if (SpecialItems.TYPE_CASH_CHECK.equals(type)) {
                long amount = SpecialItems.getCheckAmount(held);
                if (amount <= 0) {
                    return InteractionResult.FAIL;
                }
                try {
                    economy.deposit(sp.getUUID(), sp.getName().getString(), amount, "CASH_CHECK_DEPOSIT");
                } catch (RuntimeException e) {
                    sp.sendSystemMessage(Component.literal("[수표] 계좌 입금에 실패했습니다. (잔액 한도 초과 또는 오류)")
                            .withStyle(ChatFormatting.RED));
                    return InteractionResult.FAIL;
                }
                held.shrink(1);
                SoundHelper.play(sp, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.3f);
                sp.sendSystemMessage(Component.literal("[수표] ")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                        .append(Component.literal(config.formatMoney(amount) + "이(가) 계좌에 입금되었습니다!")
                                .withStyle(ChatFormatting.WHITE)));
                return InteractionResult.SUCCESS;
            }

            return InteractionResult.PASS;
        });
    }

    /**
     * Register AFTER ChallengeService.registerEvents() so Random Death challenge #21 cancels death first
     * without consuming the player's Keep-Inventory Ticket.
     */
    public static void registerKeepInvTicket(DatabaseManager database) {
        db = database;

        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayer sp)) return true;
            if (sp.isCreative() || sp.isSpectator()) return true;
            if (Boolean.TRUE.equals(sp.level().getGameRules().get(GameRules.KEEP_INVENTORY))) return true;

            if (SpecialItems.consumeType(sp, SpecialItems.TYPE_KEEP_INV_TICKET)) {
                Inventory inv = sp.getInventory();
                List<SavedSlot> snapshot = new ArrayList<>();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack s = inv.getItem(i);
                    if (!s.isEmpty()) {
                        snapshot.add(new SavedSlot(i, s.copy()));
                        inv.setItem(i, ItemStack.EMPTY);
                    }
                }
                // Also preserve item held on GUI cursor (carried stack)
                if (sp.containerMenu != null && !sp.containerMenu.getCarried().isEmpty()) {
                    snapshot.add(new SavedSlot(-1, sp.containerMenu.getCarried().copy()));
                    sp.containerMenu.setCarried(ItemStack.EMPTY);
                }

                int savedXp = XpHelper.getTotalXpPoints(sp);
                // Clear XP before vanilla die() so no XP orbs drop on the ground (no duplication)
                XpHelper.setTotalXpPoints(sp, 0);

                SavedDeathState existing = SAVED_STATES.get(sp.getUUID());
                SavedDeathState state;
                if (existing != null) {
                    List<SavedSlot> merged = new ArrayList<>(existing.items());
                    merged.addAll(snapshot);
                    state = new SavedDeathState(merged, existing.totalXp() + savedXp);
                } else {
                    state = new SavedDeathState(snapshot, savedXp);
                }
                SAVED_STATES.put(sp.getUUID(), state);
                PENDING_DEATH_VERIFY.add(sp.getUUID());
                persistPendingKeepInv(sp.getUUID(), state, sp.level().registryAccess());

                sp.sendSystemMessage(Component.literal("[인벤세이브권] ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal("부적이 발동하여 모든 아이템과 경험치가 안전하게 보호됩니다! (-1장)")
                                .withStyle(ChatFormatting.GREEN)));
            }
            return true;
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (alive) return;
            restorePendingKeepInv(newPlayer);
        });

        // Recover persisted Keep-Inv snapshot if server crashed/restarted while player was on death screen
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer sp = handler.getPlayer();
            if (sp.isAlive()) {
                restorePendingKeepInv(sp);
            }
        });
    }

    /**
     * If a player died with a Keep-Inv Ticket active while holding items inside a custom GUI,
     * append those items to their saved death state so they are restored on respawn.
     */
    public static boolean appendToPendingKeepInv(ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty()) return false;
        UUID uuid = player.getUUID();
        SavedDeathState state = SAVED_STATES.get(uuid);
        if (state == null) {
            LoadResult loaded = loadPendingKeepInv(uuid, player.level().registryAccess());
            if (loaded.state() == null) return false;
            state = loaded.state();
            SAVED_STATES.put(uuid, state);
        }
        state.items().add(new SavedSlot(-1, stack.copy()));
        persistPendingKeepInv(uuid, state, player.level().registryAccess());
        return true;
    }

    private static boolean restorePendingKeepInv(ServerPlayer player) {
        UUID uuid = player.getUUID();
        PENDING_DEATH_VERIFY.remove(uuid);
        SavedDeathState saved = SAVED_STATES.remove(uuid);
        boolean decodeError = false;
        if (saved == null) {
            LoadResult loaded = loadPendingKeepInv(uuid, player.level().registryAccess());
            saved = loaded.state();
            decodeError = loaded.decodeError();
        }
        if (decodeError) {
            // Preserve DB row so a temporary mod/codec error doesn't permanently delete saved items
            return false;
        }
        deletePendingKeepInv(uuid);
        if (saved == null) return false;

        Inventory inv = player.getInventory();
        for (SavedSlot entry : saved.items()) {
            ItemStack stack = entry.stack();
            if (stack == null || stack.isEmpty()) continue;
            int slot = entry.slot();
            if (slot >= 0 && slot < inv.getContainerSize() && inv.getItem(slot).isEmpty()) {
                inv.setItem(slot, stack);
            } else {
                SpecialItems.giveOrDrop(player, stack);
            }
        }
        if (saved.totalXp() > 0) {
            int curXp = XpHelper.getTotalXpPoints(player);
            XpHelper.setTotalXpPoints(player, curXp + saved.totalXp());
            if (SmpCoreMod.getQuests() != null) {
                SmpCoreMod.getQuests().syncXpBaseline(player);
            }
            if (SmpCoreMod.getServerGoals() != null) {
                SmpCoreMod.getServerGoals().syncXpBaseline(player);
            }
        }
        SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.2f);
        player.sendSystemMessage(Component.literal("[인벤세이브권] ")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal("보호된 모든 아이템과 경험치(" + saved.totalXp() + "XP)를 복구했습니다!")
                        .withStyle(ChatFormatting.GREEN)));
        return true;
    }

    private static void persistPendingKeepInv(UUID uuid, SavedDeathState state, RegistryAccess registries) {
        if (db == null) return;
        try {
            String encoded = encodeSavedSlots(state.items(), registries);
            long now = Instant.now().getEpochSecond();
            db.execute(conn -> {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO pending_keep_inv (uuid, items_nbt, total_xp, created_at)
                        VALUES (?, ?, ?, ?)
                        ON CONFLICT(uuid) DO UPDATE SET
                            items_nbt = excluded.items_nbt,
                            total_xp = excluded.total_xp,
                            created_at = excluded.created_at
                        """)) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, encoded);
                    ps.setInt(3, state.totalXp());
                    ps.setLong(4, now);
                    ps.executeUpdate();
                }
                return null;
            });
        } catch (Exception e) {
            SmpCoreMod.LOGGER.error("Failed to persist pending Keep-Inv state for {}", uuid, e);
        }
    }

    private static LoadResult loadPendingKeepInv(UUID uuid, RegistryAccess registries) {
        if (db == null) return new LoadResult(null, false);
        return db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT items_nbt, total_xp FROM pending_keep_inv WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return new LoadResult(null, false);
                    String nbt = rs.getString("items_nbt");
                    int xp = rs.getInt("total_xp");
                    List<SavedSlot> items = decodeSavedSlots(nbt, registries);
                    return new LoadResult(new SavedDeathState(items, xp), false);
                }
            } catch (Exception e) {
                SmpCoreMod.LOGGER.error("Failed to load pending Keep-Inv state for {}", uuid, e);
                return new LoadResult(null, true);
            }
        });
    }

    private static void deletePendingKeepInv(UUID uuid) {
        if (db == null) return;
        db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM pending_keep_inv WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            }
            return null;
        });
    }

    private static String encodeSavedSlots(List<SavedSlot> slots, RegistryAccess registries) throws Exception {
        ListTag list = new ListTag();
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        for (SavedSlot entry : slots) {
            if (entry.stack().isEmpty()) continue;
            Tag encodedItem = ItemStack.CODEC.encodeStart(ops, entry.stack()).getOrThrow();
            CompoundTag elem = new CompoundTag();
            elem.putInt("slot", entry.slot());
            elem.put("item", encodedItem);
            list.add(elem);
        }
        CompoundTag wrapper = new CompoundTag();
        wrapper.put("entries", list);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        NbtIo.writeCompressed(wrapper, baos);
        return Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    private static List<SavedSlot> decodeSavedSlots(String base64, RegistryAccess registries) throws Exception {
        List<SavedSlot> out = new ArrayList<>();
        byte[] bytes = Base64.getDecoder().decode(base64);
        CompoundTag wrapper = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
        var listOpt = wrapper.getList("entries");
        if (listOpt.isEmpty()) return out;
        ListTag list = listOpt.get();
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        for (int i = 0; i < list.size(); i++) {
            var elemOpt = list.getCompound(i);
            if (elemOpt.isEmpty()) continue;
            CompoundTag elem = elemOpt.get();
            int slot = elem.getIntOr("slot", -1);
            Tag itemTag = elem.get("item");
            if (itemTag == null) continue;
            ItemStack decoded = ItemStack.CODEC.parse(ops, itemTag).result().orElse(ItemStack.EMPTY);
            if (!decoded.isEmpty()) {
                out.add(new SavedSlot(slot, decoded));
            }
        }
        return out;
    }
}
