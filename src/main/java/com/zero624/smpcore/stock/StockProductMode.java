package com.zero624.smpcore.stock;

import net.minecraft.ChatFormatting;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

public enum StockProductMode {
    NORMAL("", "일반 (1x)", "기초 종목 등락률 ×1배 · 매일 1% 배당 (인버스 헤지분 제외)", 1.0, Items.EMERALD, ChatFormatting.GREEN),
    INVERSE_1X("_INV1", "인버스 (-1x)", "기초 종목 하락 시 수익 (등락률 ×-1배)", -1.0, Items.AMETHYST_SHARD, ChatFormatting.LIGHT_PURPLE),
    LEVERAGE_2X("_LEV2", "레버리지 (2x)", "기초 종목 등락률 ×2배 (고수익·고위험)", 2.0, Items.GOLD_INGOT, ChatFormatting.GOLD),
    INVERSE_2X("_INV2", "인버스 2배 (-2x)", "기초 종목 하락 시 2배 수익 (곱버스)", -2.0, Items.REDSTONE, ChatFormatting.RED);

    private final String suffix;
    private final String label;
    private final String description;
    private final double multiplier;
    private final Item icon;
    private final ChatFormatting color;

    StockProductMode(String suffix, String label, String description, double multiplier, Item icon, ChatFormatting color) {
        this.suffix = suffix;
        this.label = label;
        this.description = description;
        this.multiplier = multiplier;
        this.icon = icon;
        this.color = color;
    }

    public String suffix() { return suffix; }
    public String label() { return label; }
    public String description() { return description; }
    public double multiplier() { return multiplier; }
    public Item icon() { return icon; }
    public ChatFormatting color() { return color; }

    public String symbolFor(String baseSymbol) {
        return baseSymbol + suffix;
    }
}
