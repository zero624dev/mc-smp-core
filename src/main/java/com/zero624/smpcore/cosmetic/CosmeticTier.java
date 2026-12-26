package com.zero624.smpcore.cosmetic;

import net.minecraft.ChatFormatting;

/**
 * Reuses the server's 5-tier hierarchy (일반 / 희귀 / 영웅 / 전설 / 특수)
 * for Gold sink cosmetics (100,000G ~ 5,000,000G).
 */
public enum CosmeticTier {
    COMMON("일반", ChatFormatting.WHITE, 100_000L),
    RARE("희귀", ChatFormatting.AQUA, 300_000L),
    EPIC("영웅", ChatFormatting.LIGHT_PURPLE, 800_000L),
    LEGENDARY("전설", ChatFormatting.GOLD, 2_000_000L),
    SPECIAL("특수", ChatFormatting.RED, 5_000_000L);

    private final String label;
    private final ChatFormatting color;
    private final long defaultPrice;

    CosmeticTier(String label, ChatFormatting color, long defaultPrice) {
        this.label = label;
        this.color = color;
        this.defaultPrice = defaultPrice;
    }

    public String label() { return label; }
    public ChatFormatting color() { return color; }
    public long defaultPrice() { return defaultPrice; }
}
