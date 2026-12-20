package com.zero624.smpcore.stock;

import net.minecraft.world.item.Item;

public record StockDef(
        String symbol,
        String name,
        String linkedCategory, // FARMING, FISHING, MINING, MOB_DROPS, or THEME
        Item icon,
        long basePrice,
        long minPrice,
        long maxPrice,
        double volatility
) {
    public static StockDef of(String symbol, String name, String linkedCategory, Item icon, long basePrice, double volatility) {
        long min = Math.max(20L, Math.round(basePrice * 0.35));
        long max = Math.round(basePrice * 2.8);
        return new StockDef(symbol, name, linkedCategory, icon, basePrice, min, max, volatility);
    }
}
