package com.zero624.smpcore.goal;

import net.minecraft.ChatFormatting;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

public enum ServerBuffType {
    SHOP_BONUS("상점 판매가 +20%", "변동 시세 상점 모든 품목 판매가 1.2배!", Items.EMERALD, ChatFormatting.GREEN),
    FARM_LUCK("황금 농사 행운 1.5배", "특상품·황금 작물 수확 확률이 1.5배로 상승!", Items.GOLDEN_CARROT, ChatFormatting.GOLD),
    CHALLENGE_BONUS("챌린지 상금 1.5배", "스턴트 챌린지 순위 상금이 1.5배로 증가!", Items.FIREWORK_ROCKET, ChatFormatting.YELLOW),
    QUEST_BONUS("퀘스트 보상 +30%", "일일·순환 퀘스트 완료 시 골드 보상 1.3배!", Items.WRITABLE_BOOK, ChatFormatting.AQUA);

    private final String title;
    private final String description;
    private final Item icon;
    private final ChatFormatting color;

    ServerBuffType(String title, String description, Item icon, ChatFormatting color) {
        this.title = title;
        this.description = description;
        this.icon = icon;
        this.color = color;
    }

    public String title() { return title; }
    public String description() { return description; }
    public Item icon() { return icon; }
    public ChatFormatting color() { return color; }

    public static ServerBuffType byName(String name) {
        if (name == null || name.isEmpty()) return null;
        try {
            return valueOf(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
