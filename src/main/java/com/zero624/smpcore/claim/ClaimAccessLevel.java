package com.zero624.smpcore.claim;

import net.minecraft.ChatFormatting;

public enum ClaimAccessLevel {
    BLOCKED(1, "차단 (Lv.1)", "출입 불가", ChatFormatting.RED),
    GUEST(2, "손님 (Lv.2)", "출입·구경 가능 (상호작용 불가)", ChatFormatting.YELLOW),
    MEMBER(3, "멤버 (Lv.3)", "전체 권한", ChatFormatting.GREEN);

    private final int level;
    private final String shortLabel;
    private final String description;
    private final ChatFormatting color;

    ClaimAccessLevel(int level, String shortLabel, String description, ChatFormatting color) {
        this.level = level;
        this.shortLabel = shortLabel;
        this.description = description;
        this.color = color;
    }

    public int level() {
        return level;
    }

    public String shortLabel() {
        return shortLabel;
    }

    public String description() {
        return description;
    }

    public ChatFormatting color() {
        return color;
    }

    public boolean canEnter() {
        return level >= GUEST.level;
    }

    public boolean canInteract() {
        return level >= MEMBER.level;
    }

    public static ClaimAccessLevel fromLevel(int lvl) {
        if (lvl >= MEMBER.level) return MEMBER;
        if (lvl == GUEST.level) return GUEST;
        return BLOCKED;
    }
}
