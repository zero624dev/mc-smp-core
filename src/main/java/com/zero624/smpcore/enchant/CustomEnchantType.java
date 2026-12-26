package com.zero624.smpcore.enchant;

import net.minecraft.ChatFormatting;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public enum CustomEnchantType {
    AREA_MINING(
            "area_mining",
            "3x3 채광",
            "곡괭이/삽으로 3x3 범위를 한 번에 채굴 (웅크리면 해제)",
            Items.DIAMOND_PICKAXE,
            3000L,
            0.30,
            ChatFormatting.LIGHT_PURPLE
    ),
    AUTO_SMELT(
            "auto_smelt",
            "자동 제련",
            "철/금/구리 광석·원석 블록 채광 시 즉시 주괴/블록으로 제련",
            Items.BLAST_FURNACE,
            1800L,
            0.65,
            ChatFormatting.GOLD
    ),
    AUTO_REPLANT(
            "auto_replant",
            "자동 재파종",
            "다 자란 농작물 수확 시 자동으로 씨앗을 다시 심음",
            Items.DIAMOND_HOE,
            1200L,
            0.75,
            ChatFormatting.GREEN
    ),
    ANGLER_FORTUNE(
            "angler_fortune",
            "낚시 행운",
            "낚시/수확 활동 시 추가 골드 보너스 발동",
            Items.FISHING_ROD,
            1500L,
            0.70,
            ChatFormatting.AQUA
    ),
    AETHER_BOOST(
            "aether_boost",
            "에테르 부스트",
            "겉날개 활공 중 Shift를 누르고 있으면 경험치를 소모해 지속 추진 (쿨타임·추가 내구도 소모 없음)",
            Items.ELYTRA,
            4000L,
            0.05,
            ChatFormatting.AQUA
    );

    private final String key;
    private final String displayName;
    private final String description;
    private final Item icon;
    private final long cost;
    private final double successRate;
    private final ChatFormatting color;

    CustomEnchantType(String key, String displayName, String description, Item icon, long cost, double successRate, ChatFormatting color) {
        this.key = key;
        this.displayName = displayName;
        this.description = description;
        this.icon = icon;
        this.cost = cost;
        this.successRate = successRate;
        this.color = color;
    }

    public String key() { return key; }
    public String displayName() { return displayName; }
    public String description() { return description; }
    public Item icon() { return icon; }
    public long cost() { return cost; }
    public double successRate() { return successRate; }
    public ChatFormatting color() { return color; }
    public boolean isLegendary() { return successRate <= 0.10; }

    public boolean canApplyTo(ItemStack stack) {
        if (stack.isEmpty()) return false;
        return switch (this) {
            case AREA_MINING -> stack.is(ItemTags.PICKAXES) || stack.is(ItemTags.SHOVELS);
            case AUTO_SMELT -> stack.is(ItemTags.PICKAXES);
            case AUTO_REPLANT -> stack.is(ItemTags.HOES);
            case ANGLER_FORTUNE -> stack.is(Items.FISHING_ROD);
            case AETHER_BOOST -> stack.is(Items.ELYTRA);
        };
    }

    public String requiredToolLabel() {
        return switch (this) {
            case AREA_MINING -> "곡괭이 / 삽";
            case AUTO_SMELT -> "곡괭이";
            case AUTO_REPLANT -> "괭이";
            case ANGLER_FORTUNE -> "낚싯대";
            case AETHER_BOOST -> "겉날개";
        };
    }
}
