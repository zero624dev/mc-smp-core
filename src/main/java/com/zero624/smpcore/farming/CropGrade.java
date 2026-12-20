package com.zero624.smpcore.farming;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;

public enum CropGrade {
    NORMAL("normal", "", 1.0, ChatFormatting.WHITE, false),
    SPECIAL("special", "★ 특상품", 2.5, ChatFormatting.AQUA, false),
    GOLDEN("golden", "★★ 황금", 6.0, ChatFormatting.GOLD, true);

    public static final String NBT_KEY = "smpcore_crop_grade";

    private final String id;
    private final String prefix;
    private final double priceMultiplier;
    private final ChatFormatting color;
    private final boolean glint;

    CropGrade(String id, String prefix, double priceMultiplier, ChatFormatting color, boolean glint) {
        this.id = id;
        this.prefix = prefix;
        this.priceMultiplier = priceMultiplier;
        this.color = color;
        this.glint = glint;
    }

    public String id() { return id; }
    public String prefix() { return prefix; }
    public double priceMultiplier() { return priceMultiplier; }
    public ChatFormatting color() { return color; }

    public ItemStack createCropStack(Item item, String koreanName) {
        ItemStack stack = new ItemStack(item);
        if (this == NORMAL) return stack;

        stack.set(DataComponents.CUSTOM_NAME, Component.literal(prefix + " " + koreanName)
                .withStyle(style -> style.withColor(color).withBold(true).withItalic(false)));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal(String.format("상점 판매 시 시세 %.1f배 적용!", priceMultiplier))
                        .withStyle(style -> style.withColor(ChatFormatting.YELLOW).withItalic(false))
        )));
        if (glint) {
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        CompoundTag tag = new CompoundTag();
        tag.putString(NBT_KEY, id);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    public static CropGrade fromStack(ItemStack stack) {
        if (stack.isEmpty()) return NORMAL;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return NORMAL;
        String val = data.copyTag().getStringOr(NBT_KEY, "");
        for (CropGrade g : values()) {
            if (g.id.equals(val)) return g;
        }
        return NORMAL;
    }
}
