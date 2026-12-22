package com.zero624.smpcore.quest;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record QuestDef(
        String id,
        QuestSlotType slotType,
        QuestAction action,
        String title,
        String description,
        long target,
        String unit,
        long rewardGold,
        int rewardXp,
        Item icon
) {
    private static final List<QuestDef> SHORT_POOL;
    private static final List<QuestDef> DAILY_POOL;
    private static final Map<String, QuestDef> BY_ID;

    static {
        List<QuestDef> shorts = new ArrayList<>();
        List<QuestDef> dailies = new ArrayList<>();

        // === SHORT-CYCLE QUEST POOL (24 quests, rotate every 1~2 hours) ===
        add(shorts, "s_mine_coal", QuestSlotType.SHORT, QuestAction.MINE_COAL, "석탄 채굴", "석탄 광석을 채굴하세요", 24, "개", 900L, 40, Items.COAL);
        add(shorts, "s_mine_iron", QuestSlotType.SHORT, QuestAction.MINE_IRON, "철 광맥 탐사", "철 광석을 채굴하세요", 16, "개", 1100L, 50, Items.IRON_INGOT);
        add(shorts, "s_mine_copper", QuestSlotType.SHORT, QuestAction.MINE_COPPER, "구리 채굴", "구리 광석을 채굴하세요", 20, "개", 900L, 40, Items.COPPER_INGOT);
        add(shorts, "s_mine_gold", QuestSlotType.SHORT, QuestAction.MINE_GOLD, "황금 광맥", "금 광석을 채굴하세요", 12, "개", 1300L, 60, Items.GOLD_INGOT);
        add(shorts, "s_mine_red_lapis", QuestSlotType.SHORT, QuestAction.MINE_REDSTONE_LAPIS, "광석 수집가", "레드스톤 또는 청금석 광석을 채굴하세요", 14, "개", 1100L, 50, Items.REDSTONE);
        add(shorts, "s_mine_diamond", QuestSlotType.SHORT, QuestAction.MINE_DIAMOND, "다이아몬드 발견", "다이아몬드 광석을 채굴하세요", 3, "개", 2000L, 90, Items.DIAMOND);
        add(shorts, "s_mine_quartz", QuestSlotType.SHORT, QuestAction.MINE_QUARTZ, "네더 석영 채굴", "네더 석영 광석을 채굴하세요", 24, "개", 1200L, 55, Items.QUARTZ);
        add(shorts, "s_mine_stone", QuestSlotType.SHORT, QuestAction.MINE_STONE, "광산 개척", "돌 또는 심층암을 채굴하세요", 128, "블록", 1000L, 45, Items.IRON_PICKAXE);
        add(shorts, "s_chop_logs", QuestSlotType.SHORT, QuestAction.CHOP_LOGS, "숲속 벌목꾼", "아무 원목 블록을 벌목하세요", 48, "개", 950L, 40, Items.OAK_LOG);

        add(shorts, "s_farm_wheat", QuestSlotType.SHORT, QuestAction.HARVEST_WHEAT, "밀 추수", "다 자란 밀을 수확하세요", 32, "회", 1000L, 45, Items.WHEAT);
        add(shorts, "s_farm_root", QuestSlotType.SHORT, QuestAction.HARVEST_ROOT_CROPS, "뿌리 작물 수확", "다 자란 당근·감자·비트를 수확하세요", 36, "회", 1050L, 45, Items.CARROT);
        add(shorts, "s_farm_nether", QuestSlotType.SHORT, QuestAction.HARVEST_NETHER_COCOA, "특수 작물 수확", "다 자란 네더 사마귀 또는 코코아를 수확하세요", 20, "회", 1250L, 55, Items.NETHER_WART);
        add(shorts, "s_farm_graded", QuestSlotType.SHORT, QuestAction.HARVEST_GRADED_CROP, "특상품 장인", "특상품 또는 황금 작물을 수확하세요", 3, "회", 1600L, 70, Items.GOLDEN_CARROT);

        add(shorts, "s_fish_catch", QuestSlotType.SHORT, QuestAction.FISH_CATCH, "잠깐의 낚시", "낚시에 성공하세요", 8, "회", 1200L, 55, Items.FISHING_ROD);

        add(shorts, "s_kill_zombie", QuestSlotType.SHORT, QuestAction.KILL_ZOMBIE, "좀비 소탕", "좀비(익사체·허스크 포함)를 처치하세요", 14, "마리", 1050L, 50, Items.ROTTEN_FLESH);
        add(shorts, "s_kill_skeleton", QuestSlotType.SHORT, QuestAction.KILL_SKELETON, "스켈레톤 사냥", "스켈레톤(스트레이 포함)을 처치하세요", 12, "마리", 1150L, 55, Items.BONE);
        add(shorts, "s_kill_creeper", QuestSlotType.SHORT, QuestAction.KILL_CREEPER, "크리퍼 해체반", "크리퍼를 처치하세요", 6, "마리", 1300L, 60, Items.GUNPOWDER);
        add(shorts, "s_kill_spider", QuestSlotType.SHORT, QuestAction.KILL_SPIDER, "거미 퇴치", "거미(동굴 거미 포함)를 처치하세요", 10, "마리", 1050L, 45, Items.STRING);
        add(shorts, "s_kill_enderman", QuestSlotType.SHORT, QuestAction.KILL_ENDERMAN, "엔더맨 추적자", "엔더맨을 처치하세요", 5, "마리", 1600L, 75, Items.ENDER_PEARL);
        add(shorts, "s_kill_blaze", QuestSlotType.SHORT, QuestAction.KILL_BLAZE, "블레이즈 토벌", "블레이즈를 처치하세요", 6, "마리", 1700L, 80, Items.BLAZE_ROD);

        add(shorts, "s_shop_items", QuestSlotType.SHORT, QuestAction.SHOP_SELL_ITEMS, "상점 납품", "/shop 상점에 아이템을 판매하세요", 64, "개", 1000L, 40, Items.EMERALD);
        add(shorts, "s_shop_gold", QuestSlotType.SHORT, QuestAction.SHOP_EARN_GOLD, "소소한 매출", "/shop 상점 판매로 골드를 버세요", 2000, "G", 1200L, 50, Items.GOLD_NUGGET);
        add(shorts, "s_gain_xp", QuestSlotType.SHORT, QuestAction.GAIN_XP, "경험치 수집", "경험치를 획득하세요", 300, "XP", 1100L, 40, Items.EXPERIENCE_BOTTLE);
        add(shorts, "s_enchant_try", QuestSlotType.SHORT, QuestAction.ENCHANT_ATTEMPT, "강화 도전", "/enhance 강화소에서 강화를 시도하세요", 2, "회", 1300L, 50, Items.ENCHANTED_BOOK);

        // === DAILY QUEST POOL (22 quests, rotate every day at 00:00 KST) ===
        add(dailies, "d_mine_any_ore", QuestSlotType.DAILY, QuestAction.MINE_ANY_ORE, "오늘의 광부", "아무 광석 블록을 채굴하세요", 80, "개", 4500L, 180, Items.DIAMOND_PICKAXE);
        add(dailies, "d_mine_diamond", QuestSlotType.DAILY, QuestAction.MINE_DIAMOND, "다이아몬드 헌터", "다이아몬드 광석을 채굴하세요", 12, "개", 6500L, 260, Items.DIAMOND);
        add(dailies, "d_mine_gold", QuestSlotType.DAILY, QuestAction.MINE_GOLD, "황금 러시", "금 광석을 채굴하세요", 32, "개", 5000L, 200, Items.GOLD_BLOCK);
        add(dailies, "d_mine_iron", QuestSlotType.DAILY, QuestAction.MINE_IRON, "철강 대량 채굴", "철 광석을 채굴하세요", 56, "개", 4500L, 180, Items.IRON_BLOCK);
        add(dailies, "d_mine_stone", QuestSlotType.DAILY, QuestAction.MINE_STONE, "지하 대굴착", "돌 또는 심층암을 채굴하세요", 500, "블록", 4200L, 170, Items.DEEPSLATE);
        add(dailies, "d_mine_quartz", QuestSlotType.DAILY, QuestAction.MINE_QUARTZ, "네더 광부", "네더 석영 광석을 채굴하세요", 90, "개", 4800L, 200, Items.QUARTZ_BLOCK);
        add(dailies, "d_chop_logs", QuestSlotType.DAILY, QuestAction.CHOP_LOGS, "대규모 벌목", "아무 원목 블록을 벌목하세요", 200, "개", 4200L, 170, Items.DIAMOND_AXE);

        add(dailies, "d_farm_any", QuestSlotType.DAILY, QuestAction.HARVEST_ANY_CROP, "풍년의 농부", "다 자란 농작물을 수확하세요", 160, "회", 4800L, 190, Items.GOLDEN_HOE);
        add(dailies, "d_farm_graded", QuestSlotType.DAILY, QuestAction.HARVEST_GRADED_CROP, "황금 손길", "특상품 또는 황금 작물을 수확하세요", 15, "회", 6000L, 240, Items.GOLDEN_APPLE);

        add(dailies, "d_fish_catch", QuestSlotType.DAILY, QuestAction.FISH_CATCH, "오늘의 강태공", "낚시에 성공하세요", 35, "회", 5500L, 220, Items.SALMON);

        add(dailies, "d_kill_hostile", QuestSlotType.DAILY, QuestAction.KILL_ANY_HOSTILE, "몬스터 토벌대", "아무 적대적 몬스터를 처치하세요", 80, "마리", 5000L, 210, Items.DIAMOND_SWORD);
        add(dailies, "d_kill_undead", QuestSlotType.DAILY, QuestAction.KILL_UNDEAD, "언데드 정화", "좀비 또는 스켈레톤 계열을 처치하세요", 55, "마리", 4600L, 190, Items.GOLDEN_SWORD);
        add(dailies, "d_kill_creeper", QuestSlotType.DAILY, QuestAction.KILL_CREEPER, "화약 수집가", "크리퍼를 처치하세요", 20, "마리", 5500L, 220, Items.TNT);
        add(dailies, "d_kill_enderman", QuestSlotType.DAILY, QuestAction.KILL_ENDERMAN, "엔더 헌터", "엔더맨을 처치하세요", 20, "마리", 6000L, 240, Items.ENDER_EYE);
        add(dailies, "d_kill_nether", QuestSlotType.DAILY, QuestAction.KILL_NETHER_MOB, "네더 원정대", "블레이즈·가스트·위더 스켈레톤·피글린을 처치하세요", 25, "마리", 6200L, 250, Items.MAGMA_CREAM);

        add(dailies, "d_shop_gold", QuestSlotType.DAILY, QuestAction.SHOP_EARN_GOLD, "오늘의 상인왕", "/shop 상점 판매로 골드를 버세요", 15_000, "G", 5000L, 180, Items.EMERALD_BLOCK);
        add(dailies, "d_shop_items", QuestSlotType.DAILY, QuestAction.SHOP_SELL_ITEMS, "물량 대공급", "/shop 상점에 아이템을 판매하세요", 400, "개", 4500L, 170, Items.CHEST);
        add(dailies, "d_stock_trade", QuestSlotType.DAILY, QuestAction.STOCK_TRADE, "주식 트레이더", "/stock 주식 매수 또는 매도를 체결하세요", 5, "회", 4000L, 150, Items.CLOCK);
        add(dailies, "d_challenge", QuestSlotType.DAILY, QuestAction.CHALLENGE_PARTICIPATE, "스턴트 도전자", "스턴트 챌린지에 참여해 기록을 남기세요", 2, "회", 5000L, 200, Items.FIREWORK_ROCKET);
        add(dailies, "d_goal_contrib", QuestSlotType.DAILY, QuestAction.GOAL_CONTRIBUTE, "서버 공헌자", "서버 공동 목표에 기여하세요", 1, "회", 4500L, 180, Items.BEACON);
        add(dailies, "d_gain_xp", QuestSlotType.DAILY, QuestAction.GAIN_XP, "지혜의 축적", "경험치를 획득하세요", 1500, "XP", 4800L, 180, Items.ENCHANTED_BOOK);
        add(dailies, "d_enchant_try", QuestSlotType.DAILY, QuestAction.ENCHANT_ATTEMPT, "강화 장인", "/enhance 강화소에서 강화를 시도하세요", 6, "회", 5000L, 190, Items.ANVIL);

        SHORT_POOL = Collections.unmodifiableList(shorts);
        DAILY_POOL = Collections.unmodifiableList(dailies);
        Map<String, QuestDef> map = new LinkedHashMap<>();
        for (QuestDef d : shorts) map.put(d.id(), d);
        for (QuestDef d : dailies) map.put(d.id(), d);
        BY_ID = Collections.unmodifiableMap(map);
    }

    private static void add(List<QuestDef> list, String id, QuestSlotType slotType, QuestAction action,
                            String title, String desc, long target, String unit, long gold, int xp, Item icon) {
        list.add(new QuestDef(id, slotType, action, title, desc, target, unit, gold, xp, icon));
    }

    public static List<QuestDef> poolFor(QuestSlotType type) {
        return type == QuestSlotType.SHORT ? SHORT_POOL : DAILY_POOL;
    }

    public static QuestDef byId(String id) {
        return id == null ? null : BY_ID.get(id);
    }
}
