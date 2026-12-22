package com.zero624.smpcore.guild;

import net.minecraft.ChatFormatting;

public enum GuildRole {
    LEADER("길드장", ChatFormatting.GOLD),
    OFFICER("부길드장", ChatFormatting.AQUA),
    MEMBER("길드원", ChatFormatting.WHITE);

    private final String label;
    private final ChatFormatting color;

    GuildRole(String label, ChatFormatting color) {
        this.label = label;
        this.color = color;
    }

    public String label() { return label; }
    public ChatFormatting color() { return color; }

    public boolean canManageMembers() {
        return this == LEADER || this == OFFICER;
    }

    public static GuildRole fromDb(String s) {
        if ("LEADER".equalsIgnoreCase(s)) return LEADER;
        if ("OFFICER".equalsIgnoreCase(s)) return OFFICER;
        return MEMBER;
    }
}
