package com.zero624.smpcore.cosmetic;

import net.minecraft.ChatFormatting;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

public enum CosmeticCategory {
    NAME_COLOR("닉네임 색상", Items.DYE.magenta(), ChatFormatting.LIGHT_PURPLE),
    TRAIL("파티클 트레일", Items.FIREWORK_ROCKET, ChatFormatting.AQUA);

    private final String label;
    private final Item icon;
    private final ChatFormatting color;

    CosmeticCategory(String label, Item icon, ChatFormatting color) {
        this.label = label;
        this.icon = icon;
        this.color = color;
    }

    public String label() { return label; }
    public Item icon() { return icon; }
    public ChatFormatting color() { return color; }
}
