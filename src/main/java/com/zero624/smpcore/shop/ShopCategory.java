package com.zero624.smpcore.shop;

import net.minecraft.ChatFormatting;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

public enum ShopCategory {
    FARMING("농사", Items.GOLDEN_HOE, ChatFormatting.GREEN),
    FISHING("낚시", Items.FISHING_ROD, ChatFormatting.AQUA),
    MINING("광물", Items.IRON_PICKAXE, ChatFormatting.GOLD),
    BUTCHERY("도축", Items.BEEF, ChatFormatting.RED),
    MOB_DROPS("전리품", Items.IRON_SWORD, ChatFormatting.LIGHT_PURPLE);

    private final String displayName;
    private final Item icon;
    private final ChatFormatting color;

    ShopCategory(String displayName, Item icon, ChatFormatting color) {
        this.displayName = displayName;
        this.icon = icon;
        this.color = color;
    }

    public String displayName() {
        return displayName;
    }

    public Item icon() {
        return icon;
    }

    public ChatFormatting color() {
        return color;
    }
}
