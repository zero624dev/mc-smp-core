package com.zero624.smpcore.enchant;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.item.SpecialItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.List;

/**
 * Calculates the expected Gold creation cost of an enhanced item from its current enchants
 * (summing cost(L) / successRate(L) across all vanilla levels and custom enchants) and
 * maintains a clean, idempotent lore line on the item.
 */
public final class EnchantValueHelper {
    public static final String VALUE_LORE_PREFIX = "◆ 예상 강화 가치: ";

    public record EnchantValuation(long expectedGold, int specialBooks) {
        public boolean hasValue() {
            return expectedGold > 0L || specialBooks > 0;
        }
    }

    private EnchantValueHelper() {}

    public static EnchantValuation computeValuation(ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.is(Items.ENCHANTED_BOOK)) {
            return new EnchantValuation(0L, 0);
        }

        ItemEnchantments vanilla = stack.get(DataComponents.ENCHANTMENTS);
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        boolean hasVanilla = vanilla != null && !vanilla.isEmpty();
        if (!hasVanilla && (customData == null || customData.isEmpty())) {
            return new EnchantValuation(0L, 0);
        }

        // Single copyTag() instead of up to 6 deep copies per stack
        CompoundTag customTag = (customData != null && !customData.isEmpty()) ? customData.copyTag() : null;
        if (customTag != null) {
            if (!customTag.getStringOr(SpecialItems.ITEM_TYPE_KEY, "").isEmpty()) {
                return new EnchantValuation(0L, 0);
            }
            if (stack.is(Items.BOOK) && !customTag.getStringOr(EnchantSecurityHelper.SPECIAL_BOOK_TAG, "").isEmpty()) {
                return new EnchantValuation(0L, 0);
            }
        }

        long expectedGold = 0L;
        int specialBooks = 0;

        if (hasVanilla) {
            for (var entry : vanilla.entrySet()) {
                Holder<Enchantment> holder = entry.getKey();
                if (holder.is(EnchantmentTags.CURSE)) {
                    continue;
                }
                int level = entry.getIntValue();
                if (level <= 0) continue;

                EnchantShopGui.VanillaUpgradeDef def = EnchantShopGui.findVanillaDef(holder);
                if (def == null) continue;

                for (int lvl = 1; lvl <= level; lvl++) {
                    long cost = def.costForNextLevel(lvl);
                    double rate = def.rateForNextLevel(lvl);
                    if (cost > 0L && rate > 0.0) {
                        expectedGold += Math.round(cost / rate);
                    }
                    if (def.requiredBookKey() != null && rate > 0.0) {
                        specialBooks += Math.max(1, (int) Math.round(1.0 / rate));
                    }
                }
            }
        }

        if (customTag != null) {
            var enchOpt = customTag.getCompound(CustomEnchantHelper.ROOT_TAG);
            if (enchOpt.isPresent()) {
                CompoundTag enchTag = enchOpt.get();
                for (CustomEnchantType type : CustomEnchantType.values()) {
                    if (enchTag.getIntOr(type.key(), 0) > 0) {
                        if (type.cost() > 0L && type.successRate() > 0.0) {
                            expectedGold += Math.round(type.cost() / type.successRate());
                        }
                    }
                }
            }
        }

        return new EnchantValuation(expectedGold, specialBooks);
    }

    private static long roundDisplayGold(long rawGold) {
        if (rawGold >= 100L) {
            return Math.round(rawGold / 10.0) * 10L;
        }
        return rawGold;
    }

    private static Component buildValueLine(EnchantValuation val) {
        SmpConfig cfg = SmpCoreMod.getConfig();
        long displayGold = roundDisplayGold(val.expectedGold());
        String goldText = (cfg != null) ? cfg.formatMoney(displayGold) : String.format("%,dG", displayGold);

        var line = Component.literal(VALUE_LORE_PREFIX)
                .withStyle(style -> style.withColor(ChatFormatting.GOLD).withItalic(false))
                .append(Component.literal("약 " + goldText)
                        .withStyle(style -> style.withColor(ChatFormatting.YELLOW).withBold(true).withItalic(false)));

        if (val.specialBooks() > 0) {
            line.append(Component.literal(" (+강화서 " + val.specialBooks() + "권)")
                    .withStyle(style -> style.withColor(ChatFormatting.LIGHT_PURPLE).withItalic(false)));
        }
        return line;
    }

    /**
     * Synchronizes the "◆ 예상 강화 가치: ..." lore line on an ItemStack.
     * Strictly idempotent: returns false with zero NBT writes when already up to date.
     */
    public static boolean syncValueLore(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;

        // Fast-exit for plain unenchanted items with no custom data and no lore (zero allocations)
        ItemLore existingLore = stack.get(DataComponents.LORE);
        ItemEnchantments vanilla = stack.get(DataComponents.ENCHANTMENTS);
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        if (existingLore == null
                && (vanilla == null || vanilla.isEmpty())
                && (customData == null || customData.isEmpty())) {
            return false;
        }

        EnchantValuation val = computeValuation(stack);

        int existingIdx = -1;
        List<Component> existingLines = (existingLore != null) ? existingLore.lines() : List.of();
        for (int i = 0; i < existingLines.size(); i++) {
            if (existingLines.get(i).getString().startsWith(VALUE_LORE_PREFIX)) {
                existingIdx = i;
                break;
            }
        }

        if (!val.hasValue()) {
            if (existingIdx < 0) {
                return false;
            }
            List<Component> kept = new ArrayList<>(existingLines.size());
            for (Component line : existingLines) {
                if (!line.getString().startsWith(VALUE_LORE_PREFIX)) {
                    kept.add(line);
                }
            }
            if (kept.isEmpty()) {
                stack.remove(DataComponents.LORE);
            } else {
                stack.set(DataComponents.LORE, new ItemLore(kept));
            }
            return true;
        }

        Component desired = buildValueLine(val);
        String desiredText = desired.getString();

        // Fast no-op check: exact same line already present as the last line -> zero writes
        if (existingIdx >= 0
                && existingIdx == existingLines.size() - 1
                && existingLines.get(existingIdx).getString().equals(desiredText)) {
            return false;
        }

        List<Component> updated = new ArrayList<>(existingLines.size() + 1);
        for (Component line : existingLines) {
            if (!line.getString().startsWith(VALUE_LORE_PREFIX)) {
                updated.add(line);
            }
        }
        updated.add(desired);
        stack.set(DataComponents.LORE, new ItemLore(updated));
        return true;
    }
}
