package com.zero624.smpcore.goal;

import com.zero624.smpcore.item.SpecialItems;
import com.zero624.smpcore.shop.DynamicShopService;
import com.zero624.smpcore.shop.ShopCategory;
import com.zero624.smpcore.shop.ShopItemDef;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.LinkedHashMap;
import java.util.Map;

public enum ServerGoalType {
    // --- Gold Donation Goals ---
    GOLD_MONUMENT("gold_monument", "황금 기념비 건립", Mode.GOLD_DONATION, 150_000L, "G", Items.GOLD_BLOCK,
            "서버 전체 유저가 함께 골드를 기부해 황금 기념비를 세웁니다!"),
    GOLD_FESTIVAL("gold_festival", "서버 대축제 기금 모금", Mode.GOLD_DONATION, 250_000L, "G", Items.FIREWORK_ROCKET,
            "화려한 서버 축제를 위해 골드를 모아주세요!"),
    GOLD_SKYPORT("gold_skyport", "하늘 항구 건설 프로젝트", Mode.GOLD_DONATION, 350_000L, "G", Items.BEACON,
            "대형 협동 프로젝트에 골드를 후원하세요!"),

    // --- Item Submission Goals ---
    ITEM_CROPS("item_crops", "대풍년 곡식 창고 채우기", Mode.ITEM_SUBMIT, 2000L, "개", Items.WHEAT,
            "상점 농사 카테고리 작물(밀·당근·감자·호박 등)을 납품하세요!"),
    ITEM_FISH("item_fish", "대양 수산 시장 납품", Mode.ITEM_SUBMIT, 300L, "마리", Items.SALMON,
            "상점 낚시 카테고리 어종(커스텀 물고기 포함)을 납품하세요!"),
    ITEM_ORES("item_ores", "대장간 광물 보급", Mode.ITEM_SUBMIT, 1500L, "개", Items.IRON_INGOT,
            "상점 광물 카테고리 광물·주괴를 납품하세요!"),
    ITEM_MOB_DROPS("item_mob_drops", "몬스터 전리품 수거", Mode.ITEM_SUBMIT, 1200L, "개", Items.BONE,
            "상점 전리품 카테고리 몬스터 드롭 아이템을 납품하세요!"),
    ITEM_LOGS("item_logs", "마을 건축 목재 조달", Mode.ITEM_SUBMIT, 1500L, "개", Items.OAK_LOG,
            "아무 종류의 원목(Logs)을 납품하세요!"),

    // --- Automatic Collective Activity Goals ---
    ACT_MINE("act_mine", "전 서버 채광 대작전", Mode.ACTIVITY, 5000L, "블록", Items.DIAMOND_PICKAXE,
            "돌·심층암·광석 등 블록을 채굴하면 자동으로 목표에 합산됩니다!"),
    ACT_MOBS("act_mobs", "몬스터 대토벌 작전", Mode.ACTIVITY, 400L, "마리", Items.IRON_SWORD,
            "적대적 몬스터를 처치하면 자동으로 목표에 합산됩니다!"),
    ACT_FISH("act_fish", "전 서버 낚시 축제", Mode.ACTIVITY, 200L, "회", Items.FISHING_ROD,
            "낚시에 성공하면 자동으로 목표에 합산됩니다!"),
    ACT_CROPS("act_crops", "협동 대수확제", Mode.ACTIVITY, 1500L, "회", Items.GOLDEN_HOE,
            "다 자란 농작물을 수확하면 자동으로 목표에 합산됩니다!"),
    ACT_SHOP_GOLD("act_shop_gold", "경제 활성화 캠페인", Mode.ACTIVITY, 200_000L, "G", Items.EMERALD,
            "/shop 상점에 아이템을 판매해 골드를 벌면 자동으로 합산됩니다!"),
    ACT_XP("act_xp", "지혜의 도서관 축적", Mode.ACTIVITY, 50_000L, "XP", Items.EXPERIENCE_BOTTLE,
            "서버 전체 유저가 경험치를 획득하면 자동으로 합산됩니다!");

    public enum Mode {
        GOLD_DONATION,
        ITEM_SUBMIT,
        ACTIVITY
    }

    private final String id;
    private final String title;
    private final Mode mode;
    private final long target;
    private final String unit;
    private final Item icon;
    private final String description;

    ServerGoalType(String id, String title, Mode mode, long target, String unit, Item icon, String description) {
        this.id = id;
        this.title = title;
        this.mode = mode;
        this.target = target;
        this.unit = unit;
        this.icon = icon;
        this.description = description;
    }

    public String id() { return id; }
    public String title() { return title; }
    public Mode mode() { return mode; }
    public long target() { return target; }
    public String unit() { return unit; }
    public Item icon() { return icon; }
    public String description() { return description; }

    public boolean acceptsItem(ItemStack stack, DynamicShopService shop) {
        if (stack.isEmpty() || stack.isEnchanted() || SpecialItems.isProtectedSpecialItem(stack)) return false;
        return switch (this) {
            case ITEM_LOGS -> stack.is(ItemTags.LOGS);
            case ITEM_CROPS -> matchesShopCategory(stack, shop, ShopCategory.FARMING);
            case ITEM_FISH -> matchesShopCategory(stack, shop, ShopCategory.FISHING);
            case ITEM_ORES -> matchesShopCategory(stack, shop, ShopCategory.MINING);
            case ITEM_MOB_DROPS -> matchesShopCategory(stack, shop, ShopCategory.MOB_DROPS);
            default -> false;
        };
    }

    private static boolean matchesShopCategory(ItemStack stack, DynamicShopService shop, ShopCategory category) {
        if (shop == null) return false;
        ShopItemDef def = shop.getByItem(stack.getItem());
        return def != null && def.category() == category;
    }

    private static final Map<String, ServerGoalType> BY_ID = new LinkedHashMap<>();
    static {
        for (ServerGoalType t : values()) {
            BY_ID.put(t.id, t);
        }
    }

    public static ServerGoalType byId(String id) {
        return id == null ? null : BY_ID.get(id);
    }
}
