package com.zero624.smpcore.codex;

import net.minecraft.world.item.Item;

public record CodexEntryDef(
        String id,
        String displayName,
        CodexCategory category,
        Item icon,
        Item targetItem,
        String targetEntityId,
        long rewardGold,
        int rewardXp
) {
    public static CodexEntryDef ofItem(String id, String name, CodexCategory cat, Item item, long gold, int xp) {
        return new CodexEntryDef(id, name, cat, item, item, null, gold, xp);
    }

    public static CodexEntryDef ofEntity(String id, String name, CodexCategory cat, Item icon, String entityId, long gold, int xp) {
        return new CodexEntryDef(id, name, cat, icon, null, entityId, gold, xp);
    }
}
