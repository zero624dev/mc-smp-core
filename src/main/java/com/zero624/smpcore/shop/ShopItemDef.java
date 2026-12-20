package com.zero624.smpcore.shop;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

public record ShopItemDef(
        String id,
        Item item,
        String displayName,
        ShopCategory category,
        long basePrice,
        long minPrice,
        long maxPrice
) {
    public static ShopItemDef of(Item item, String displayName, ShopCategory category, long basePrice) {
        String id = BuiltInRegistries.ITEM.getKey(item).toString();
        long min = Math.max(1L, Math.round(basePrice * 0.6));
        long max = Math.max(min + 1L, Math.round(basePrice * 2.0));
        return new ShopItemDef(id, item, displayName, category, basePrice, min, max);
    }
}
