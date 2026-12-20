package com.zero624.smpcore.stock;

import net.minecraft.world.item.Item;

public record StockDef(
        String symbol,
        String name,
        String linkedCategory, // FARMING, FISHING, MINING, MOB_DROPS, or THEME
        Item icon,
        long basePrice,
        double volatility
) {
    public static StockDef of(String symbol, String name, String linkedCategory, Item icon, long basePrice, double volatility) {
        return new StockDef(symbol, name, linkedCategory, icon, basePrice, volatility);
    }
}
