package com.zero624.smpcore.enchant;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.util.SoundHelper;
import com.zero624.smpcore.util.XpHelper;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.BrushItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.FoodOnAStickItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.HitResult;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Direct stored-XP Mending system:
 * - Single-click Sneak + Right-Click in mid-air (main hand, skipping native right-click weapons/tools)
 * - /mend & /mend all commands and /menu GUI shortcut
 * Uses raw XP points via XpHelper (never spawns XP orbs, safe for XP_VACUUM challenge).
 */
public final class XpMendingHandler {
    private static final Map<UUID, Integer> LAST_NON_AIR_INTERACT_TICK = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_MEND_MS = new ConcurrentHashMap<>();

    public record MendSummary(
            int itemsRepaired,
            int totalDurabilityRestored,
            int totalXpSpent,
            boolean partial,
            String singleItemName
    ) {}

    public record MendPreview(
            int repairableItems,
            int totalMissingDurability,
            int fullXpCost,
            boolean heldRepairable,
            int heldMissingDurability,
            int heldFullXpCost
    ) {}

    private record RepairStep(int durabilityRestored, int xpSpent, boolean fullyRepaired) {}

    private XpMendingHandler() {}

    public static void register() {
        // Track block & entity right-clicks so mid-air Sneak+Right-Click never triggers on block/entity interactions
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (!level.isClientSide() && player instanceof ServerPlayer sp && sp.level().getServer() != null) {
                LAST_NON_AIR_INTERACT_TICK.put(sp.getUUID(), sp.level().getServer().getTickCount());
            }
            return InteractionResult.PASS;
        });

        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (!level.isClientSide() && player instanceof ServerPlayer sp && sp.level().getServer() != null) {
                LAST_NON_AIR_INTERACT_TICK.put(sp.getUUID(), sp.level().getServer().getTickCount());
            }
            return InteractionResult.PASS;
        });

        // Single-click Sneak + Right-Click in mid-air to mend held Mending tool
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (level.isClientSide() || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            if (hand != InteractionHand.MAIN_HAND || !sp.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }
            if (!sp.isAlive() || sp.isRemoved() || sp.isSpectator()) {
                return InteractionResult.PASS;
            }
            SmpConfig config = SmpCoreMod.getConfig();
            if (config == null || !config.xpMendingEnabled) {
                return InteractionResult.PASS;
            }

            // Enforce true mid-air only (ignore block/entity interactions and crosshair hitting a block)
            if (sp.level().getServer() != null) {
                int tick = sp.level().getServer().getTickCount();
                if (LAST_NON_AIR_INTERACT_TICK.getOrDefault(sp.getUUID(), -1) == tick) {
                    return InteractionResult.PASS;
                }
            }
            HitResult hit = sp.pick(sp.blockInteractionRange(), 0.0f, false);
            if (hit.getType() != HitResult.Type.MISS) {
                return InteractionResult.PASS;
            }

            ItemStack held = sp.getMainHandItem();
            if (!isRepairableMendingItem(sp, held)) {
                return InteractionResult.PASS;
            }
            if (isNativeRightClickItem(sp, held)) {
                return InteractionResult.PASS;
            }
            if (hasConflictingOffhandAction(sp)) {
                return InteractionResult.PASS;
            }

            long now = System.currentTimeMillis();
            int cooldownMs = Math.max(0, config.xpMendCooldownMs);
            if (cooldownMs > 0 && now - LAST_MEND_MS.getOrDefault(sp.getUUID(), 0L) < cooldownMs) {
                return InteractionResult.PASS;
            }
            LAST_MEND_MS.put(sp.getUUID(), now);

            MendSummary summary = mendSingleStack(sp, held, config);
            if (summary.itemsRepaired() <= 0) {
                int currentXp = XpHelper.getTotalXpPoints(sp);
                SoundHelper.play(sp, SoundEvents.VILLAGER_NO, 0.5f, 1.0f);
                sp.sendOverlayMessage(Component.literal("[수선] 경험치가 부족합니다! (보유: " + formatInt(currentXp) + " XP)")
                        .withStyle(ChatFormatting.RED));
                return InteractionResult.FAIL;
            }

            SoundHelper.play(sp, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.25f);
            sp.inventoryMenu.broadcastChanges();
            if (summary.partial()) {
                sp.sendOverlayMessage(Component.literal("[수선] " + summary.singleItemName()
                                + " 내구도 +" + formatInt(summary.totalDurabilityRestored())
                                + " 부분 복구 (-" + formatInt(summary.totalXpSpent()) + " XP | 경험치 부족)")
                        .withStyle(ChatFormatting.YELLOW));
            } else {
                sp.sendOverlayMessage(Component.literal("[수선] " + summary.singleItemName()
                                + " 내구도 +" + formatInt(summary.totalDurabilityRestored())
                                + " 복구 (-" + formatInt(summary.totalXpSpent()) + " XP)")
                        .withStyle(ChatFormatting.GREEN));
            }
            return InteractionResult.SUCCESS;
        });
    }

    public static void onPlayerDisconnect(UUID uuid) {
        LAST_NON_AIR_INTERACT_TICK.remove(uuid);
        LAST_MEND_MS.remove(uuid);
    }

    public static double getDurabilityPerXp(SmpConfig config) {
        return config == null ? 1.5 : Math.max(0.1, config.xpMendDurabilityPerXp);
    }

    public static String formatRate(double rate) {
        DecimalFormat df = new DecimalFormat("0.##");
        return df.format(rate);
    }

    public static int xpNeededForDamage(int damage, double durabilityPerXp) {
        if (damage <= 0) return 0;
        return Math.max(1, (int) Math.ceil(damage / durabilityPerXp));
    }

    public static boolean isRepairableMendingItem(ServerPlayer player, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (!stack.isDamageableItem() || !stack.isDamaged()) return false;
        return hasMendingEnchant(player, stack);
    }

    public static boolean hasMendingEnchant(ServerPlayer player, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        var enchRegistry = player.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        return enchRegistry.get(Enchantments.MENDING)
                .map(holder -> EnchantmentHelper.getItemEnchantmentLevel(holder, stack) > 0)
                .orElse(false);
    }

    /**
     * Skip weapons/tools with native right-click actions in mid-air so crouch-shooting,
     * crouch-fishing, crouch-blocking, and trident throwing continue to work normally.
     */
    public static boolean isNativeRightClickItem(ServerPlayer player, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.getUseDuration(player) > 0) {
            return true;
        }
        Item item = stack.getItem();
        return item instanceof BowItem
                || item instanceof CrossbowItem
                || item instanceof TridentItem
                || item instanceof FishingRodItem
                || item instanceof ShieldItem
                || item instanceof BrushItem
                || item instanceof FoodOnAStickItem;
    }

    private static boolean hasConflictingOffhandAction(ServerPlayer player) {
        ItemStack offhand = player.getOffhandItem();
        if (offhand.isEmpty()) return false;
        if (offhand.getUseDuration(player) > 0) {
            return true;
        }
        Item item = offhand.getItem();
        if (item instanceof ShieldItem || item instanceof FishingRodItem) {
            return true;
        }
        return offhand.is(Items.FIREWORK_ROCKET) && player.isFallFlying();
    }

    public static MendPreview preview(ServerPlayer player, SmpConfig config) {
        double rate = getDurabilityPerXp(config);
        Inventory inv = player.getInventory();
        int repairableItems = 0;
        int totalMissing = 0;
        int totalXp = 0;

        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (isRepairableMendingItem(player, stack)) {
                int dmg = stack.getDamageValue();
                repairableItems++;
                totalMissing += dmg;
                totalXp += xpNeededForDamage(dmg, rate);
            }
        }

        ItemStack held = resolveHeldTarget(player, true);
        boolean heldRepairable = !held.isEmpty();
        int heldMissing = heldRepairable ? held.getDamageValue() : 0;
        int heldXp = heldRepairable ? xpNeededForDamage(heldMissing, rate) : 0;

        return new MendPreview(repairableItems, totalMissing, totalXp, heldRepairable, heldMissing, heldXp);
    }

    public static boolean mendHeldWithFeedback(ServerPlayer player, SmpConfig config) {
        if (config == null || !config.xpMendingEnabled) {
            player.sendSystemMessage(Component.literal("[수선] 경험치 수선 기능이 현재 비활성화되어 있습니다.")
                    .withStyle(ChatFormatting.RED));
            return false;
        }
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) {
            return false;
        }

        ItemStack target = resolveHeldTarget(player, true);
        if (target.isEmpty()) {
            ItemStack main = player.getMainHandItem();
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            if (!main.isEmpty() && main.isDamageableItem() && main.isDamaged() && !hasMendingEnchant(player, main)) {
                player.sendSystemMessage(Component.literal("[수선] 손에 든 장비에 '수선(Mending)' 인챈트가 없습니다.")
                        .withStyle(ChatFormatting.RED));
            } else {
                player.sendSystemMessage(Component.literal("[수선] 손에 든 수선 가능 장비가 없습니다. (전체 수선: /mend all)")
                        .withStyle(ChatFormatting.YELLOW));
            }
            return false;
        }

        MendSummary summary = mendSingleStack(player, target, config);
        if (summary.itemsRepaired() <= 0) {
            int currentXp = XpHelper.getTotalXpPoints(player);
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            player.sendSystemMessage(Component.literal("[수선] 경험치가 부족합니다! (보유: " + formatInt(currentXp) + " XP)")
                    .withStyle(ChatFormatting.RED));
            return false;
        }

        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.25f);
        player.inventoryMenu.broadcastChanges();
        if (summary.partial()) {
            player.sendSystemMessage(Component.literal("[수선] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(summary.singleItemName() + " 내구도 +" + formatInt(summary.totalDurabilityRestored())
                                    + " 부분 복구 ")
                            .withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal("(-" + formatInt(summary.totalXpSpent()) + " XP | 경험치 부족)")
                            .withStyle(ChatFormatting.GRAY)));
        } else {
            player.sendSystemMessage(Component.literal("[수선] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(summary.singleItemName() + " 내구도 +" + formatInt(summary.totalDurabilityRestored())
                                    + " 복구 완료! ")
                            .withStyle(ChatFormatting.GREEN))
                    .append(Component.literal("(-" + formatInt(summary.totalXpSpent()) + " XP)")
                            .withStyle(ChatFormatting.AQUA)));
        }
        return true;
    }

    public static boolean mendAllWithFeedback(ServerPlayer player, SmpConfig config) {
        if (config == null || !config.xpMendingEnabled) {
            player.sendSystemMessage(Component.literal("[수선] 경험치 수선 기능이 현재 비활성화되어 있습니다.")
                    .withStyle(ChatFormatting.RED));
            return false;
        }
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) {
            return false;
        }

        List<ItemStack> targets = collectRepairableInventoryItems(player);
        if (targets.isEmpty()) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            player.sendSystemMessage(Component.literal("[수선] 인벤토리(장착 장비 포함)에 수선할 손상된 '수선' 장비가 없습니다.")
                    .withStyle(ChatFormatting.YELLOW));
            return false;
        }

        MendSummary summary = mendStacks(player, targets, config);
        if (summary.itemsRepaired() <= 0) {
            int currentXp = XpHelper.getTotalXpPoints(player);
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            player.sendSystemMessage(Component.literal("[수선] 경험치가 부족합니다! (보유: " + formatInt(currentXp) + " XP)")
                    .withStyle(ChatFormatting.RED));
            return false;
        }

        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.25f);
        player.inventoryMenu.broadcastChanges();
        if (summary.partial()) {
            player.sendSystemMessage(Component.literal("[수선] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("장비 " + summary.itemsRepaired() + "개 내구도 +"
                                    + formatInt(summary.totalDurabilityRestored()) + " 부분 복구 ")
                            .withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal("(-" + formatInt(summary.totalXpSpent()) + " XP | 경험치 부족)")
                            .withStyle(ChatFormatting.GRAY)));
        } else {
            player.sendSystemMessage(Component.literal("[수선] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("장비 " + summary.itemsRepaired() + "개 내구도 +"
                                    + formatInt(summary.totalDurabilityRestored()) + " 전체 복구 완료! ")
                            .withStyle(ChatFormatting.GREEN))
                    .append(Component.literal("(-" + formatInt(summary.totalXpSpent()) + " XP)")
                            .withStyle(ChatFormatting.AQUA)));
        }
        return true;
    }

    private static ItemStack resolveHeldTarget(ServerPlayer player, boolean checkOffhandFallback) {
        ItemStack main = player.getMainHandItem();
        if (isRepairableMendingItem(player, main)) {
            return main;
        }
        if (checkOffhandFallback) {
            ItemStack off = player.getOffhandItem();
            if (isRepairableMendingItem(player, off)) {
                return off;
            }
        }
        return ItemStack.EMPTY;
    }

    private static List<ItemStack> collectRepairableInventoryItems(ServerPlayer player) {
        Inventory inv = player.getInventory();
        List<ItemStack> targets = new ArrayList<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (isRepairableMendingItem(player, stack)) {
                targets.add(stack);
            }
        }
        // Prioritize most damaged items first (lowest remaining durability ratio)
        targets.sort(Comparator.comparingDouble(stack -> {
            int max = Math.max(1, stack.getMaxDamage());
            return (double) (max - stack.getDamageValue()) / max;
        }));
        return targets;
    }

    private static MendSummary mendSingleStack(ServerPlayer player, ItemStack stack, SmpConfig config) {
        return mendStacks(player, List.of(stack), config);
    }

    private static MendSummary mendStacks(ServerPlayer player, List<ItemStack> targets, SmpConfig config) {
        double rate = getDurabilityPerXp(config);
        int availableXp = XpHelper.getTotalXpPoints(player);
        if (availableXp <= 0) {
            return new MendSummary(0, 0, 0, true, "");
        }

        int remainingXp = availableXp;
        int itemsRepaired = 0;
        int totalDurability = 0;
        int totalXpSpent = 0;
        boolean anyUnfinished = false;
        String firstItemName = "";

        for (ItemStack stack : targets) {
            if (!isRepairableMendingItem(player, stack)) continue;
            if (remainingXp <= 0) {
                anyUnfinished = true;
                break;
            }
            RepairStep step = computeAndApplyRepair(stack, remainingXp, rate);
            if (step.durabilityRestored() <= 0 || step.xpSpent() <= 0) {
                anyUnfinished = true;
                break;
            }
            if (firstItemName.isEmpty()) {
                firstItemName = stack.getHoverName().getString();
            }
            itemsRepaired++;
            totalDurability += step.durabilityRestored();
            totalXpSpent += step.xpSpent();
            remainingXp -= step.xpSpent();
            if (!step.fullyRepaired()) {
                anyUnfinished = true;
            }
        }

        if (totalXpSpent > 0) {
            XpHelper.consumeXpPoints(player, totalXpSpent);
        }

        return new MendSummary(itemsRepaired, totalDurability, totalXpSpent, anyUnfinished, firstItemName);
    }

    private static RepairStep computeAndApplyRepair(ItemStack stack, int availableXp, double rate) {
        int damage = stack.getDamageValue();
        if (damage <= 0 || availableXp <= 0) {
            return new RepairStep(0, 0, damage <= 0);
        }
        int fullXp = xpNeededForDamage(damage, rate);
        if (availableXp >= fullXp) {
            stack.setDamageValue(0);
            return new RepairStep(damage, fullXp, true);
        }
        int canRepair = Math.min(damage, (int) Math.floor(availableXp * rate));
        if (canRepair <= 0) {
            return new RepairStep(0, 0, false);
        }
        int xpToSpend = Math.min(availableXp, Math.max(1, (int) Math.ceil(canRepair / rate)));
        stack.setDamageValue(Math.max(0, damage - canRepair));
        return new RepairStep(canRepair, xpToSpend, stack.getDamageValue() == 0);
    }

    private static String formatInt(int value) {
        return String.format("%,d", value);
    }
}
