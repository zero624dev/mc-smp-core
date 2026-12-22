package com.zero624.smpcore.guild;

import net.minecraft.ChatFormatting;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

public enum GuildTagColor {
    DARK_AQUA("청록", ChatFormatting.DARK_AQUA, Items.DYE.cyan()),
    AQUA("하늘", ChatFormatting.AQUA, Items.DYE.lightBlue()),
    BLUE("파랑", ChatFormatting.BLUE, Items.DYE.blue()),
    DARK_BLUE("남색", ChatFormatting.DARK_BLUE, Items.LAPIS_LAZULI),
    GREEN("연두", ChatFormatting.GREEN, Items.DYE.lime()),
    DARK_GREEN("초록", ChatFormatting.DARK_GREEN, Items.DYE.green()),
    YELLOW("노랑", ChatFormatting.YELLOW, Items.DYE.yellow()),
    GOLD("황금", ChatFormatting.GOLD, Items.GOLD_INGOT),
    RED("빨강", ChatFormatting.RED, Items.DYE.red()),
    DARK_RED("진홍", ChatFormatting.DARK_RED, Items.REDSTONE),
    LIGHT_PURPLE("분홍", ChatFormatting.LIGHT_PURPLE, Items.DYE.pink()),
    DARK_PURPLE("보라", ChatFormatting.DARK_PURPLE, Items.DYE.purple()),
    WHITE("하양", ChatFormatting.WHITE, Items.DYE.white()),
    GRAY("회색", ChatFormatting.GRAY, Items.DYE.lightGray());

    private final String label;
    private final ChatFormatting formatting;
    private final Item icon;

    GuildTagColor(String label, ChatFormatting formatting, Item icon) {
        this.label = label;
        this.formatting = formatting;
        this.icon = icon;
    }

    public String label() { return label; }
    public ChatFormatting formatting() { return formatting; }
    public Item icon() { return icon; }

    public static GuildTagColor fromString(String s) {
        if (s == null || s.isEmpty()) return DARK_AQUA;
        for (GuildTagColor c : values()) {
            if (c.name().equalsIgnoreCase(s) || c.label.equalsIgnoreCase(s)) {
                return c;
            }
        }
        return DARK_AQUA;
    }

    public static GuildTagColor parseStrict(String s) {
        if (s == null || s.isEmpty()) return null;
        for (GuildTagColor c : values()) {
            if (c.name().equalsIgnoreCase(s) || c.label.equalsIgnoreCase(s)) {
                return c;
            }
        }
        return null;
    }
}
