package com.zero624.smpcore.enchant;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

public final class CustomEnchantHelper {
    private static final String ROOT_TAG = "smpcore_enchants";
    private static final String LORE_PREFIX = "✦ ";

    private CustomEnchantHelper() {}

    public static boolean hasEnchant(ItemStack stack, CustomEnchantType type) {
        if (stack.isEmpty()) return false;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        CompoundTag root = data.copyTag();
        return root.getCompound(ROOT_TAG)
                .map(ench -> ench.getIntOr(type.key(), 0) > 0)
                .orElse(false);
    }

    public static boolean hasAnyEnchant(ItemStack stack) {
        if (stack.isEmpty()) return false;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        CompoundTag root = data.copyTag();
        return root.getCompound(ROOT_TAG)
                .map(ench -> !ench.isEmpty())
                .orElse(false);
    }

    public static void clearAllEnchants(ItemStack stack) {
        if (stack.isEmpty()) return;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data != null) {
            CompoundTag root = data.copyTag();
            if (root.contains(ROOT_TAG)) {
                root.remove(ROOT_TAG);
                if (root.isEmpty()) {
                    stack.remove(DataComponents.CUSTOM_DATA);
                } else {
                    stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
                }
            }
        }
        stack.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);

        ItemLore existingLore = stack.get(DataComponents.LORE);
        if (existingLore != null) {
            List<Component> kept = new ArrayList<>();
            for (Component line : existingLore.lines()) {
                if (!line.getString().startsWith(LORE_PREFIX)) {
                    kept.add(line);
                }
            }
            if (kept.isEmpty()) {
                stack.remove(DataComponents.LORE);
            } else {
                stack.set(DataComponents.LORE, new ItemLore(kept));
            }
        }
    }

    public static void applyEnchant(ItemStack stack, CustomEnchantType type) {
        CustomData existing = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        CompoundTag root = existing.copyTag();
        CompoundTag ench = root.getCompound(ROOT_TAG).orElseGet(CompoundTag::new);
        ench.putInt(type.key(), 1);
        root.put(ROOT_TAG, ench);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        rebuildLore(stack, ench);
    }

    private static void rebuildLore(ItemStack stack, CompoundTag ench) {
        ItemLore existingLore = stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
        List<Component> lines = new ArrayList<>();
        for (Component line : existingLore.lines()) {
            if (!line.getString().startsWith(LORE_PREFIX)) {
                lines.add(line);
            }
        }
        for (CustomEnchantType type : CustomEnchantType.values()) {
            if (ench.getIntOr(type.key(), 0) > 0) {
                lines.add(Component.literal(LORE_PREFIX + type.displayName() + " I")
                        .withStyle(style -> style.withColor(type.color()).withItalic(false)));
            }
        }
        stack.set(DataComponents.LORE, new ItemLore(lines));
    }
}
