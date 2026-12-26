package com.zero624.smpcore.guild;

import net.minecraft.ChatFormatting;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * Permanent Guild v2.0 upgrades gated by BOTH Guild Level and Guild Bank Gold.
 */
public enum GuildUpgradeType {
    MEMBER_CAP(
            "길드 정원 확장",
            "길드 최대 인원을 +1명씩 확장합니다 (기본 3명 → 최대 8명)",
            Items.PLAYER_HEAD,
            ChatFormatting.AQUA,
            new int[]{2, 4, 6, 8, 10},
            new long[]{15_000L, 40_000L, 90_000L, 180_000L, 350_000L},
            new String[]{"3명", "4명", "5명", "6명", "7명", "8명"}
    ),
    VAULT(
            "길드 창고 확장",
            "길드 공유 창고 슬롯을 확장합니다 (18 → 36 → 45 → 90칸)",
            Items.ENDER_CHEST,
            ChatFormatting.LIGHT_PURPLE,
            new int[]{2, 4, 7},
            new long[]{15_000L, 45_000L, 150_000L},
            new String[]{"18칸 (2줄)", "36칸 (4줄)", "45칸 (5줄)", "90칸 (2탭)"}
    ),
    PERK_ENHANCE(
            "마법 대장간",
            "길드원 전원의 /enhance 강화 비용을 영구 할인합니다",
            Items.ANVIL,
            ChatFormatting.GOLD,
            new int[]{3, 6, 9},
            new long[]{30_000L, 100_000L, 300_000L},
            new String[]{"0%", "-3%", "-6%", "-10%"}
    ),
    PERK_SHOP(
            "상단 교역",
            "길드원 전원의 /shop 상점 판매가를 영구 증가시킵니다",
            Items.EMERALD_BLOCK,
            ChatFormatting.GREEN,
            new int[]{3, 6, 9},
            new long[]{30_000L, 100_000L, 300_000L},
            new String[]{"+0%", "+2%", "+4%", "+6%"}
    ),
    PERK_XP(
            "지혜의 공유",
            "길드원 전원의 경험치 구슬 획득량을 영구 증가시킵니다",
            Items.EXPERIENCE_BOTTLE,
            ChatFormatting.YELLOW,
            new int[]{2, 5, 8},
            new long[]{20_000L, 75_000L, 220_000L},
            new String[]{"+0%", "+10%", "+20%", "+30%"}
    );

    private final String title;
    private final String description;
    private final Item icon;
    private final ChatFormatting color;
    private final int[] requiredLevels;
    private final long[] costs;
    private final String[] valueLabels;

    GuildUpgradeType(String title, String description, Item icon, ChatFormatting color,
                     int[] requiredLevels, long[] costs, String[] valueLabels) {
        this.title = title;
        this.description = description;
        this.icon = icon;
        this.color = color;
        this.requiredLevels = requiredLevels;
        this.costs = costs;
        this.valueLabels = valueLabels;
    }

    public String title() { return title; }
    public String description() { return description; }
    public Item icon() { return icon; }
    public ChatFormatting color() { return color; }
    public int maxTier() { return costs.length; }

    /** Required guild level for upgrading to {@code nextTier} (1-indexed). */
    public int requiredLevel(int nextTier) {
        if (nextTier < 1 || nextTier > requiredLevels.length) return 99;
        return requiredLevels[nextTier - 1];
    }

    /** Guild Bank Gold cost for upgrading to {@code nextTier} (1-indexed). */
    public long cost(int nextTier) {
        if (nextTier < 1 || nextTier > costs.length) return 0L;
        return costs[nextTier - 1];
    }

    /** Human-readable effect label for a tier (0..maxTier). */
    public String valueLabel(int tier) {
        int clamped = Math.max(0, Math.min(valueLabels.length - 1, tier));
        return valueLabels[clamped];
    }

    public int currentTier(GuildService.GuildData guild) {
        if (guild == null) return 0;
        return switch (this) {
            case MEMBER_CAP -> guild.memberCapTier;
            case VAULT -> guild.vaultTier;
            case PERK_ENHANCE -> guild.perkEnhance;
            case PERK_SHOP -> guild.perkShop;
            case PERK_XP -> guild.perkXp;
        };
    }

    public String dbColumn() {
        return switch (this) {
            case MEMBER_CAP -> "member_cap_tier";
            case VAULT -> "vault_tier";
            case PERK_ENHANCE -> "perk_enhance";
            case PERK_SHOP -> "perk_shop";
            case PERK_XP -> "perk_xp";
        };
    }

    public static int maxMembersForTier(int tier) {
        return 3 + Math.max(0, Math.min(5, tier));
    }

    public static int vaultSlotsForTier(int tier) {
        return switch (Math.max(0, Math.min(3, tier))) {
            case 0 -> 18;
            case 1 -> 36;
            case 2 -> 45;
            default -> 90;
        };
    }

    public static double enhanceDiscountForTier(int tier) {
        return switch (Math.max(0, Math.min(3, tier))) {
            case 1 -> 0.03;
            case 2 -> 0.06;
            case 3 -> 0.10;
            default -> 0.0;
        };
    }

    public static double shopBonusForTier(int tier) {
        return switch (Math.max(0, Math.min(3, tier))) {
            case 1 -> 0.02;
            case 2 -> 0.04;
            case 3 -> 0.06;
            default -> 0.0;
        };
    }

    public static double xpBonusForTier(int tier) {
        return switch (Math.max(0, Math.min(3, tier))) {
            case 1 -> 0.10;
            case 2 -> 0.20;
            case 3 -> 0.30;
            default -> 0.0;
        };
    }
}
