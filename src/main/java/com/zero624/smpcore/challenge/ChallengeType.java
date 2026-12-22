package com.zero624.smpcore.challenge;

public enum ChallengeType {
    // A. 이동 & 스턴트 (5종)
    ALTITUDE_EXTREME("altitude_extreme", "최고/최저 좌표 도달", "이동 & 스턴트", 5,
            "종료 시점 기준 목표(최고 또는 최저) Y좌표에 가장 가깝게 도달하세요!", "Y", true, false, false),
    WATER_MLG("water_mlg", "물 양동이 착지 MLG", "이동 & 스턴트", 5,
            "낙하 대미지 없이 가장 높은 낙차에서 물 착지에 성공하세요!", "m", true, false, false),
    BOAT_SPRINT("boat_sprint", "얼음/바다 보트 질주", "이동 & 스턴트", 5,
            "오버월드에서 보트를 타고 가장 먼 거리를 질주하세요!", "m", true, false, false),
    RED_LIGHT_GREEN_LIGHT("red_light_green_light", "무궁화 꽃이 피었습니다", "이동 & 스턴트", 5,
            "초록 불에만 수평 이동하세요! 빨간 불에 움직이거나 고개를 돌리면 점수 50% 차감!", "m", true, false, false),
    BIOME_EXPLORER("biome_explorer", "전국 팔도 유람", "이동 & 스턴트", 7,
            "겉날개·TP 없이 가장 많은 종류의 바이옴을 직접 탐험하세요!", "종", true, false, false),

    // B. 생활 & 채집 (4종)
    MASTER_ANGLER("master_angler", "강태공 대결", "생활 & 채집", 7,
            "낚싯대로 물고기/보물을 가장 많이 낚아 올리세요!", "회", false, false, false),
    TREASURE_SPEEDRUN("treasure_speedrun", "보물찾기 스피드런", "생활 & 채집", 10,
            "지정된 랜덤 아이템을 가장 빠르게 획득해 인벤토리에 넣으세요!", "점", false, false, false),
    TOUCH_GRASS("touch_grass", "나가서 풀 좀 만져라", "생활 & 채집", 5,
            "뼛가루·재설치·3x3 없이 자연 생성된 풀을 가장 많이 베세요!", "개", false, false, false),
    GOLDEN_HARVEST("golden_harvest", "황금 손가락", "생활 & 채집", 7,
            "성숙 작물을 직접 수확해 특상품(+1)/황금(+3) 등급을 획득하세요!", "점", false, false, false),

    // C. 전투 & 생존 (5종)
    LOW_HP_SURVIVAL("low_hp_survival", "극한 저체력 생존", "전투 & 생존", 5,
            "체력 2칸(HP 4) 이하를 유지하며 10초마다 5블록 이상 이동해 버티세요!", "초", false, false, false),
    MONSTER_CODEX("monster_codex", "몬스터 도감 채우기", "전투 & 생존", 10,
            "가장 많은 종류의 적대적 몬스터를 처치하세요! (중복 제외)", "종", false, false, false),
    LONG_RANGE_SNIPER("long_range_sniper", "최장거리 저격수", "전투 & 생존", 7,
            "활/쇠뇌로 가장 먼 거리의 몬스터를 처치하세요!", "m", false, false, false),
    CREEPER_HUNTER("creeper_hunter", "크리퍼 사냥꾼", "전투 & 생존", 7,
            "크리퍼를 폭발시키지 않고 가장 많이 처치하세요!", "마리", false, false, false),
    MOB_TRAIN("mob_train", "어그로 킹", "전투 & 생존", 5,
            "주변 15블록 내 가장 많은 몬스터의 어그로를 동시에 끌어모으세요!", "마리", false, false, false),

    // D. 예능 & 돌발 (4종)
    RANDOM_DEATH("random_death", "랜덤 조건 사망 챌린지", "예능 & 돌발", 7,
            "지정된 특이 사인으로 가장 먼저 사망하세요! (임시 인벤토리 세이브 적용)", "점", false, false, false),
    MAX_FALL_SURVIVE("max_fall_survive", "최대 낙하 대미지", "예능 & 돌발", 5,
            "죽지 않으면서 한 번에 가장 큰 낙하 대미지를 입으세요!", "HP", false, false, false),
    GLUTTONY_FEAST("gluttony_feast", "댇지 같은 나", "예능 & 돌발", 5,
            "배가 불러도 계속 먹을 수 있습니다! 가장 많이/다양하게 음식을 섭취하세요!", "점", false, false, false),
    DAMAGE_COLLECTOR("damage_collector", "맞아야 제맛", "예능 & 돌발", 5,
            "가장 다양한 피해 유형(Damage Type)을 맞아 수집하세요! (사망 시 절반 손실)", "종", false, false, false),

    // E. 교류 & 경제 (4종)
    REVERSE_HOT_POTATO("reverse_hot_potato", "내 폭탄 내놔!", "교류 & 경제", 5,
            "폭탄 보유자를 때려 빼앗으세요! 종료 시 최종 보유자 1등! (/challenge join)", "초", false, true, false),
    HUMAN_FISHING("human_fishing", "월척이요! 인간 낚시", "교류 & 경제", 5,
            "낚싯대로 참가자(+3)와 몹(+1)을 끌어당기세요! (/challenge join)", "점", false, true, false),
    ENHANCE_FAIL_KING("enhance_fail_king", "강화 똥손 대회", "교류 & 경제", 7,
            "강화소(/enhance)에서 실패로 소각된 골드 합계로 경쟁합니다!", "G", false, false, true),
    STOCK_LOSS_KING("stock_loss_king", "한강 물 온도 체크", "교류 & 경제", 7,
            "신규 매수분 수익률이 가장 낮은(손실률 최대) 유저가 우승합니다! (최소 투자금 필요)", "%", false, false, true);

    private final String id;
    private final String title;
    private final String theme;
    private final int durationMinutes;
    private final String description;
    private final String unit;
    private final boolean antiTeleport;
    private final boolean gatheringType;
    private final boolean economyType;

    ChallengeType(String id, String title, String theme, int durationMinutes, String description, String unit,
                  boolean antiTeleport, boolean gatheringType, boolean economyType) {
        this.id = id;
        this.title = title;
        this.theme = theme;
        this.durationMinutes = durationMinutes;
        this.description = description;
        this.unit = unit;
        this.antiTeleport = antiTeleport;
        this.gatheringType = gatheringType;
        this.economyType = economyType;
    }

    public String id() { return id; }
    public String title() { return title; }
    public String theme() { return theme; }
    public int durationMinutes() { return durationMinutes; }
    public String description() { return description; }
    public String unit() { return unit; }
    public boolean antiTeleport() { return antiTeleport; }
    public boolean isGatheringType() { return gatheringType; }
    public boolean isEconomyType() { return economyType; }

    public int minOnlinePlayers(com.zero624.smpcore.config.SmpConfig config) {
        if (gatheringType) return Math.max(1, config.challengeMinPlayersGathering);
        if (economyType) return Math.max(1, config.challengeMinPlayersEconomy);
        return Math.max(1, config.challengeMinPlayers);
    }

    public static ChallengeType byId(String id) {
        for (ChallengeType t : values()) {
            if (t.id.equalsIgnoreCase(id)) return t;
        }
        return null;
    }
}
