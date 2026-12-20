package com.zero624.smpcore.item;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.SoundHelper;
import com.zero624.smpcore.util.XpHelper;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class SpecialItemHandlers {
    private record SavedDeathState(ItemStack[] items, int totalXp) {}

    private static final Map<UUID, SavedDeathState> SAVED_STATES = new ConcurrentHashMap<>();

    private SpecialItemHandlers() {}

    public static void registerUseItem(EconomyService economy, SmpConfig config) {
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (level.isClientSide() || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            ItemStack held = sp.getItemInHand(hand);
            String type = SpecialItems.getItemType(held);
            if (type.isEmpty()) {
                return InteractionResult.PASS;
            }

            if (SpecialItems.TYPE_CASH_CHECK.equals(type)) {
                long amount = SpecialItems.getCheckAmount(held);
                if (amount <= 0) {
                    return InteractionResult.FAIL;
                }
                held.shrink(1);
                economy.deposit(sp.getUUID(), sp.getName().getString(), amount, "CASH_CHECK_DEPOSIT");
                SoundHelper.play(sp, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.3f);
                sp.sendSystemMessage(Component.literal("[수표] ")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                        .append(Component.literal(config.formatMoney(amount) + "이(가) 계좌에 입금되었습니다!")
                                .withStyle(ChatFormatting.WHITE)));
                return InteractionResult.SUCCESS;
            }

            if (SpecialItems.TYPE_TP_TICKET.equals(type)) {
                sp.sendSystemMessage(Component.literal("[TP 안내] 이제 TP권 대신 경험치(XP)를 사용합니다! ")
                        .withStyle(ChatFormatting.AQUA)
                        .append(Component.literal("/tpuse [차원] <x> <y> <z> | /tpa <닉네임>")
                                .withStyle(ChatFormatting.YELLOW)));
                return InteractionResult.SUCCESS;
            }

            return InteractionResult.PASS;
        });
    }

    /**
     * Register AFTER ChallengeService.registerEvents() so Random Death challenge #21 cancels death first
     * without consuming the player's Keep-Inventory Ticket.
     */
    public static void registerKeepInvTicket() {
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayer sp)) return true;
            if (sp.isCreative() || sp.isSpectator()) return true;

            if (SpecialItems.consumeType(sp, SpecialItems.TYPE_KEEP_INV_TICKET)) {
                Inventory inv = sp.getInventory();
                ItemStack[] snapshot = new ItemStack[inv.getContainerSize()];
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    snapshot[i] = inv.getItem(i).copy();
                    inv.setItem(i, ItemStack.EMPTY);
                }
                int savedXp = XpHelper.getTotalXpPoints(sp);
                // Clear XP before vanilla die() so no XP orbs drop on the ground (no duplication)
                XpHelper.setTotalXpPoints(sp, 0);

                SAVED_STATES.put(sp.getUUID(), new SavedDeathState(snapshot, savedXp));
                sp.sendSystemMessage(Component.literal("[인벤세이브권] ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal("부적이 발동하여 모든 아이템과 경험치가 안전하게 보호됩니다! (-1장)")
                                .withStyle(ChatFormatting.GREEN)));
            }
            return true;
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (alive) return;
            SavedDeathState saved = SAVED_STATES.remove(newPlayer.getUUID());
            if (saved == null) return;

            Inventory inv = newPlayer.getInventory();
            ItemStack[] items = saved.items();
            for (int i = 0; i < items.length && i < inv.getContainerSize(); i++) {
                ItemStack stack = items[i];
                if (stack != null && !stack.isEmpty()) {
                    if (inv.getItem(i).isEmpty()) {
                        inv.setItem(i, stack);
                    } else {
                        SpecialItems.giveOrDrop(newPlayer, stack);
                    }
                }
            }
            if (saved.totalXp() > 0) {
                XpHelper.setTotalXpPoints(newPlayer, saved.totalXp());
            }
            SoundHelper.play(newPlayer, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.2f);
            newPlayer.sendSystemMessage(Component.literal("[인벤세이브권] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("보호된 모든 아이템과 경험치(" + saved.totalXp() + "XP)를 복구했습니다!")
                            .withStyle(ChatFormatting.GREEN)));
        });
    }
}
