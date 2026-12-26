package com.zero624.smpcore.enchant;

import com.zero624.smpcore.SmpCoreMod;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class EnchantSecurityHelper {
    private record ScanState(Inventory inv, int timesChanged, ItemStack carriedRef) {}

    private static final String APPROVED_TAG = "smpcore_approved_enchants";
    public static final String SPECIAL_BOOK_TAG = "smpcore_special_book";
    private static final Map<UUID, Long> LAST_NOTIFY_MS = new ConcurrentHashMap<>();
    private static final Map<UUID, ScanState> SCAN_STATES = new ConcurrentHashMap<>();

    public static void onPlayerDisconnect(UUID uuid) {
        SCAN_STATES.remove(uuid);
        LAST_NOTIFY_MS.remove(uuid);
    }

    // Structure-exclusive treasure enchants converted to levelless Special Upgrade Books
    public static final Set<String> TREASURE_WORLD_ENCHANTS = Set.of(
            "minecraft:soul_speed",
            "minecraft:swift_sneak",
            "minecraft:wind_burst"
    );

    public static ItemStack createSpecialBook(String enchantKey, int count) {
        String label = switch (enchantKey) {
            case "minecraft:soul_speed" -> "영혼 가속";
            case "minecraft:swift_sneak" -> "신속한 잠행";
            case "minecraft:wind_burst" -> "돌풍";
            default -> enchantKey;
        };
        ItemStack book = new ItemStack(Items.BOOK, count);
        book.set(DataComponents.CUSTOM_NAME, Component.literal("✦ [특수 강화서] " + label)
                .withStyle(style -> style.withColor(ChatFormatting.LIGHT_PURPLE).withBold(true).withItalic(false)));
        book.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("레벨 없는 특수 인챈트 강화 재료").withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false)),
                Component.literal("/enhance 강화소에서 1권 소모하여 레벨 +1 강화 (일반 100% / 초월 50%)")
                        .withStyle(style -> style.withColor(ChatFormatting.YELLOW).withItalic(false))
        )));
        book.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        CompoundTag tag = new CompoundTag();
        tag.putString(SPECIAL_BOOK_TAG, enchantKey);
        book.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return book;
    }

    public static int countSpecialBooks(ServerPlayer player, String enchantKey) {
        Inventory inv = player.getInventory();
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (isSpecialBook(s, enchantKey)) {
                total += s.getCount();
            }
        }
        return total;
    }

    public static boolean consumeSpecialBook(ServerPlayer player, String enchantKey) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (isSpecialBook(s, enchantKey)) {
                s.shrink(1);
                return true;
            }
        }
        return false;
    }

    public static boolean isAnySpecialBook(ItemStack stack) {
        if (stack.isEmpty() || !stack.is(Items.BOOK)) return false;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        return !data.copyTag().getStringOr(SPECIAL_BOOK_TAG, "").isEmpty();
    }

    public static boolean isSpecialBook(ItemStack stack, String enchantKey) {
        if (stack.isEmpty() || !stack.is(Items.BOOK)) return false;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        return enchantKey.equals(data.copyTag().getStringOr(SPECIAL_BOOK_TAG, ""));
    }

    private EnchantSecurityHelper() {}

    public static boolean isTreasureWorldEnchant(Holder<Enchantment> holder) {
        String key = holder.unwrapKey().map(k -> k.identifier().toString()).orElse("");
        return TREASURE_WORLD_ENCHANTS.contains(key);
    }

    public static void approveVanillaEnchant(ItemStack stack, Holder<Enchantment> holder, int level) {
        String key = holder.unwrapKey().map(k -> k.identifier().toString()).orElse(null);
        if (key == null) return;

        CustomData existing = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        CompoundTag root = existing.copyTag();
        CompoundTag approved = root.getCompound(APPROVED_TAG).orElseGet(CompoundTag::new);
        int prev = approved.getIntOr(key, 0);
        approved.putInt(key, Math.max(prev, level));
        root.put(APPROVED_TAG, approved);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
    }

    public static void revokeApprovedVanillaEnchant(ItemStack stack, Holder<Enchantment> holder) {
        if (stack.isEmpty()) return;
        String key = holder.unwrapKey().map(k -> k.identifier().toString()).orElse(null);
        if (key == null) return;

        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return;
        CompoundTag root = data.copyTag();
        var approvedOpt = root.getCompound(APPROVED_TAG);
        if (approvedOpt.isEmpty()) return;

        CompoundTag approved = approvedOpt.get();
        approved.remove(key);
        if (approved.isEmpty()) {
            root.remove(APPROVED_TAG);
        } else {
            root.put(APPROVED_TAG, approved);
        }
        if (root.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        }
    }

    public static void clearNonCurseApprovals(ItemStack stack) {
        if (stack.isEmpty()) return;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return;
        CompoundTag root = data.copyTag();
        var approvedOpt = root.getCompound(APPROVED_TAG);
        if (approvedOpt.isEmpty()) return;

        CompoundTag old = approvedOpt.get();
        CompoundTag kept = new CompoundTag();
        if (old.getIntOr("minecraft:binding_curse", 0) > 0) {
            kept.putInt("minecraft:binding_curse", old.getIntOr("minecraft:binding_curse", 1));
        }
        if (old.getIntOr("minecraft:vanishing_curse", 0) > 0) {
            kept.putInt("minecraft:vanishing_curse", old.getIntOr("minecraft:vanishing_curse", 1));
        }

        if (kept.isEmpty()) {
            root.remove(APPROVED_TAG);
        } else {
            root.put(APPROVED_TAG, kept);
        }

        if (root.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        }
    }

    public static boolean hasAddedOrUpgradedEnchants(ItemStack before, ItemStack after) {
        ItemEnchantments beforeEnch = EnchantmentHelper.getEnchantmentsForCrafting(before);
        ItemEnchantments afterEnch = EnchantmentHelper.getEnchantmentsForCrafting(after);

        for (var entry : afterEnch.entrySet()) {
            int afterLvl = entry.getIntValue();
            int beforeLvl = beforeEnch.getLevel(entry.getKey());
            if (afterLvl > beforeLvl) {
                return true;
            }
        }
        return false;
    }

    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 3) {
            return;
        }
        boolean stripEnabled = SmpCoreMod.getConfig() != null && SmpCoreMod.getConfig().stripUnapprovedWorldEnchants;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator()) {
                continue;
            }
            boolean shouldStrip = stripEnabled && !player.isCreative();
            sanitizeInventory(player, shouldStrip);
        }
    }

    /**
     * Sanitizes a single ItemStack in-place (strips unapproved vanilla enchantments).
     * Returns true if any unapproved enchantments were stripped.
     */
    public static boolean sanitizeStackInPlace(ItemStack stack) {
        if (SmpCoreMod.getConfig() == null || !SmpCoreMod.getConfig().stripUnapprovedWorldEnchants) {
            return false;
        }
        if (stack.isEmpty() || stack.is(Items.ENCHANTED_BOOK)) {
            return false;
        }
        ItemEnchantments enchants = stack.get(DataComponents.ENCHANTMENTS);
        if (enchants == null || enchants.isEmpty()) {
            return false;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        CompoundTag approved = (data != null)
                ? data.copyTag().getCompound(APPROVED_TAG).orElseGet(CompoundTag::new)
                : new CompoundTag();

        boolean needsFix = false;
        for (var entry : enchants.entrySet()) {
            if (isTreasureWorldEnchant(entry.getKey())) continue;
            String key = entry.getKey().unwrapKey().map(k -> k.identifier().toString()).orElse("");
            int allowed = approved.getIntOr(key, 0);
            if (entry.getIntValue() > allowed) {
                needsFix = true;
                break;
            }
        }
        if (!needsFix) {
            return false;
        }

        ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        for (var entry : enchants.entrySet()) {
            if (isTreasureWorldEnchant(entry.getKey())) {
                mutable.set(entry.getKey(), entry.getIntValue());
                continue;
            }
            String key = entry.getKey().unwrapKey().map(k -> k.identifier().toString()).orElse("");
            int allowed = approved.getIntOr(key, 0);
            if (allowed > 0) {
                mutable.set(entry.getKey(), Math.min(entry.getIntValue(), allowed));
            }
        }
        stack.set(DataComponents.ENCHANTMENTS, mutable.toImmutable());
        return true;
    }

    private static ItemStack convertOrStripEnchantedBook(ItemStack stack, ServerPlayer player) {
        ItemEnchantments stored = stack.get(DataComponents.STORED_ENCHANTMENTS);
        String foundSpecialKey = null;
        if (stored != null && !stored.isEmpty()) {
            for (var entry : stored.entrySet()) {
                String key = entry.getKey().unwrapKey().map(k -> k.identifier().toString()).orElse("");
                if (TREASURE_WORLD_ENCHANTS.contains(key)) {
                    foundSpecialKey = key;
                    break;
                }
            }
        }
        if (foundSpecialKey != null) {
            player.sendSystemMessage(Component.literal("[강화소] ")
                    .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                    .append(Component.literal("특수 인챈트 책이 레벨 없는 [특수 강화서]로 변환되었습니다! (/enhance에서 사용)")
                            .withStyle(ChatFormatting.YELLOW)));
            return createSpecialBook(foundSpecialKey, stack.getCount());
        }
        return new ItemStack(Items.BOOK, stack.getCount());
    }

    private static void sanitizeInventory(ServerPlayer player, boolean shouldStrip) {
        UUID uuid = player.getUUID();
        Inventory inv = player.getInventory();
        int curTimesChanged = inv.getTimesChanged();
        ItemStack carried = (player.containerMenu != null) ? player.containerMenu.getCarried() : ItemStack.EMPTY;

        ScanState prev = SCAN_STATES.get(uuid);
        boolean invChanged = (prev == null || prev.inv() != inv || prev.timesChanged() != curTimesChanged);
        boolean carriedChanged = !carried.isEmpty() && (prev == null || prev.carriedRef() != carried);
        if (!invChanged && !carriedChanged) {
            return;
        }

        boolean strippedAny = false;

        if (invChanged) {
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack stack = inv.getItem(i);
                if (stack.isEmpty()) continue;

                if (shouldStrip && stack.is(Items.ENCHANTED_BOOK)) {
                    ItemStack replacement = convertOrStripEnchantedBook(stack, player);
                    inv.setItem(i, replacement);
                    if (!isAnySpecialBook(replacement)) {
                        strippedAny = true;
                    }
                    continue;
                }

                if (shouldStrip && sanitizeStackInPlace(stack)) {
                    strippedAny = true;
                }
                EnchantValueHelper.syncValueLore(stack);
            }
        }

        // Also sanitize & sync valuation on any stack currently held on the player's GUI cursor
        if (carriedChanged && player.containerMenu != null) {
            if (shouldStrip && carried.is(Items.ENCHANTED_BOOK)) {
                ItemStack replacement = convertOrStripEnchantedBook(carried, player);
                player.containerMenu.setCarried(replacement);
                carried = replacement;
                if (!isAnySpecialBook(replacement)) {
                    strippedAny = true;
                }
            } else {
                if (shouldStrip && sanitizeStackInPlace(carried)) {
                    strippedAny = true;
                }
                EnchantValueHelper.syncValueLore(carried);
            }
        }

        SCAN_STATES.put(uuid, new ScanState(inv, inv.getTimesChanged(), carried));

        if (strippedAny) {
            notifyStripped(player);
        }
    }

    public static void notifyStripped(ServerPlayer player) {
        long now = System.currentTimeMillis();
        long last = LAST_NOTIFY_MS.getOrDefault(player.getUUID(), 0L);
        if (now - last > 5000L) {
            LAST_NOTIFY_MS.put(player.getUUID(), now);
            player.sendSystemMessage(Component.literal("[강화소] ")
                    .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                    .append(Component.literal("자연/드롭 일반 인챈트는 자동 해제됩니다. ")
                            .withStyle(ChatFormatting.RED))
                    .append(Component.literal("(영혼 가속·신속한 잠행·돌풍 책은 특수 강화서로 변환되어 /enhance에서 사용)")
                            .withStyle(ChatFormatting.YELLOW)));
        }
    }
}
