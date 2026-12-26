package com.zero624.smpcore.guild;

import com.zero624.smpcore.quest.QuestAction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared Daily Guild Missions (3 selected per guild per day at 00:00 KST).
 * All guild members contribute to shared progress.
 */
public record GuildMissionDef(
        String id,
        String category,
        QuestAction action,
        boolean tracksQuestClaim,
        String title,
        String description,
        long target,
        String unit,
        Item icon
) {
    public static final int MISSION_XP_REWARD = 80;
    public static final long MISSION_BANK_GOLD_REWARD = 2_500L;
    public static final int ALL_CLEAR_XP_BONUS = 60;
    public static final long ALL_CLEAR_BANK_GOLD_BONUS = 2_500L;

    private static final List<GuildMissionDef> POOL;
    private static final Map<String, GuildMissionDef> BY_ID;

    static {
        List<GuildMissionDef> list = List.of(
                new GuildMissionDef("gm_mine_ore", "MINING", QuestAction.MINE_ANY_ORE, false,
                        "광맥 대탐사", "길드원이 함께 아무 광석 블록을 채굴하세요", 180L, "개", Items.DIAMOND_PICKAXE),
                new GuildMissionDef("gm_mine_stone", "MINING", QuestAction.MINE_STONE, false,
                        "지하 대굴착", "길드원이 함께 돌 또는 심층암을 채굴하세요", 900L, "블록", Items.DEEPSLATE),
                new GuildMissionDef("gm_chop_logs", "LOGGING", QuestAction.CHOP_LOGS, false,
                        "길드 벌목 작전", "길드원이 함께 아무 원목 블록을 벌목하세요", 350L, "개", Items.OAK_LOG),
                new GuildMissionDef("gm_farm_crop", "FARMING", QuestAction.HARVEST_ANY_CROP, false,
                        "풍년의 수확", "길드원이 함께 다 자란 농작물을 수확하세요", 300L, "회", Items.WHEAT),
                new GuildMissionDef("gm_fish_catch", "FISHING", QuestAction.FISH_CATCH, false,
                        "길드 낚시 대회", "길드원이 함께 낚시에 성공하세요", 45L, "회", Items.FISHING_ROD),
                new GuildMissionDef("gm_kill_hostile", "COMBAT", QuestAction.KILL_ANY_HOSTILE, false,
                        "몬스터 대토벌", "길드원이 함께 적대적 몬스터를 처치하세요", 160L, "마리", Items.DIAMOND_SWORD),
                new GuildMissionDef("gm_kill_nether", "COMBAT", QuestAction.KILL_NETHER_MOB, false,
                        "네더 원정대", "길드원이 함께 네더 몬스터를 처치하세요", 45L, "마리", Items.BLAZE_ROD),
                new GuildMissionDef("gm_shop_gold", "ECONOMY", QuestAction.SHOP_EARN_GOLD, false,
                        "길드 상단 매출", "길드원이 함께 /shop 판매 수익을 달성하세요", 35_000L, "G", Items.GOLD_BLOCK),
                new GuildMissionDef("gm_shop_items", "ECONOMY", QuestAction.SHOP_SELL_ITEMS, false,
                        "물량 납품", "길드원이 함께 /shop 에 아이템을 판매하세요", 800L, "개", Items.CHEST),
                new GuildMissionDef("gm_enchant", "ENCHANT", QuestAction.ENCHANT_ATTEMPT, false,
                        "마법 연구", "길드원이 함께 /enhance 강화를 시도하세요", 12L, "회", Items.ENCHANTED_BOOK),
                new GuildMissionDef("gm_xp", "XP", QuestAction.GAIN_XP, false,
                        "지혜의 축적", "길드원이 함께 경험치를 획득하세요", 3_000L, "XP", Items.EXPERIENCE_BOTTLE),
                new GuildMissionDef("gm_quest_claim", "QUEST", null, true,
                        "퀘스트 합동 수행", "길드원이 함께 개인 퀘스트 보상을 수령하세요", 4L, "회", Items.WRITABLE_BOOK)
        );
        POOL = Collections.unmodifiableList(list);
        Map<String, GuildMissionDef> byId = new LinkedHashMap<>();
        for (GuildMissionDef def : list) {
            byId.put(def.id(), def);
        }
        BY_ID = Collections.unmodifiableMap(byId);
    }

    public static List<GuildMissionDef> pool() {
        return POOL;
    }

    public static GuildMissionDef byId(String id) {
        return id == null ? null : BY_ID.get(id);
    }
}
