package com.zero624.smpcore.codex;

import net.minecraft.ChatFormatting;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

public enum CodexCategory {
    CROPS("농작물", Items.WHEAT, ChatFormatting.GREEN),
    FISH("어종 & 해양", Items.SALMON, ChatFormatting.AQUA),
    MINERALS("광물 & 보석", Items.DIAMOND, ChatFormatting.GOLD),
    MONSTERS("몬스터 사냥", Items.ZOMBIE_HEAD, ChatFormatting.RED);

    private final String displayName;
    private final Item icon;
    private final ChatFormatting color;

    CodexCategory(String displayName, Item icon, ChatFormatting color) {
        this.displayName = displayName;
        this.icon = icon;
        this.color = color;
    }

    public String displayName() { return displayName; }
    public Item icon() { return icon; }
    public ChatFormatting color() { return color; }
}
