package com.zero624.smpcore.challenge;

public enum ChallengeType {
    // A. 이동 & 스턴트 (6종)
    ALTITUDE_EXTREME("altitude_extreme", "최고/최저 좌표 도달", "이동 & 스턴트", 5, "종료 시점 기준 목표(최고 또는 최저) Y좌표에 가장 가깝게 도달하세요!", "Y", true),
    WATER_MLG("water_mlg", "물 양동이 착지 MLG", "이동 & 스턴트", 5, "낙하 대미지 없이 가장 높은 낙차에서 물 착지에 성공하세요!", "m", true),
    NONSTOP_GLIDE("nonstop_glide", "무착륙 활공 대결", "이동 & 스턴트", 7, "겉날개로 땅에 닿지 않고 한 번에 가장 먼 수평 거리를 비행하세요!", "m", true),
    LOW_ALTITUDE_FLIGHT("low_altitude_flight", "저공비행 스턴트", "이동 & 스턴트", 5, "겉날개로 지면 5블록 이하를 유지하며 가장 멀리 비행하세요!", "m", true),
    BOAT_SPRINT("boat_sprint", "얼음/바다 보트 질주", "이동 & 스턴트", 5, "오버월드에서 보트를 타고 가장 먼 거리를 질주하세요!", "m", true),
    HORSE_LONG_JUMP("horse_long_jump", "말 타고 장거리 점프", "이동 & 스턴트", 7, "말/낙타를 타고 1회 점프로 가장 먼 수평 거리를 기록하세요!", "m", true),

    // B. 수집 & 채집 (5종)
    COAL_MINER("coal_miner", "석탄 광부왕", "수집 & 채집", 7, "제한 시간 내 석탄 원석을 가장 많이 직접 채광하세요!", "개", false),
    XP_VACUUM("xp_vacuum", "경험치 진공청소기", "수집 & 채집", 7, "사냥·채광·제련 등으로 가장 많은 경험치를 획득하세요!", "XP", false),
    MASTER_ANGLER("master_angler", "강태공 대결", "수집 & 채집", 7, "낚싯대로 물고기/보물을 가장 많이 낚아 올리세요!", "회", false),
    LUMBERJACK_MARATHON("lumberjack_marathon", "벌목 마라톤", "수집 & 채집", 5, "종류 무관 원목(Log)을 가장 많이 직접 채집하세요!", "개", false),
    TREASURE_SPEEDRUN("treasure_speedrun", "보물찾기 스피드런", "수집 & 채집", 10, "지정된 랜덤 아이템을 가장 빠르게 획득해 인벤토리에 넣으세요!", "점", false),

    // C. 점령 & 생존 (5종)
    KING_OF_THE_HILL("king_of_the_hill", "특정 좌표 3분 버티기", "점령 & 생존", 10, "지정된 목표 좌표 반경 15블록 안에서 가장 오래 버티세요! (PVP 비활성화)", "초", true),
    NO_DAMAGE_SURVIVAL("no_damage_survival", "무피해 챌린지", "점령 & 생존", 7, "피해를 입지 않고 계속 이동하며 최장 시간 생존하세요! (10초 정지 시 초기화)", "초", false),
    LOW_HP_SURVIVAL("low_hp_survival", "극한 저체력 생존", "점령 & 생존", 5, "체력 2칸(HP 4) 이하 상태를 유지하며 가장 오래 버티세요!", "초", false),
    BREATH_HOLDING("breath_holding", "숨 참기 대결", "점령 & 생존", 5, "수중 호흡 버프/거북 등딱지 없이 물속에서 가장 오래 버티세요!", "초", false),
    NIGHT_OUTDOOR_WALK("night_outdoor_walk", "야외 생존 마라톤", "점령 & 생존", 7, "지붕 없는 야외에서 이동하며 가장 먼 거리를 생존 주행하세요!", "m", true),

    // D. 전투 & 사냥 (4종)
    MONSTER_CODEX("monster_codex", "몬스터 도감 채우기", "전투 & 사냥", 10, "가장 많은 종류의 적대적 몬스터를 처치하세요! (중복 제외)", "종", false),
    LONG_RANGE_SNIPER("long_range_sniper", "최장거리 저격수", "전투 & 사냥", 7, "활/쇠뇌로 가장 먼 거리의 몬스터를 처치하세요!", "m", false),
    BARE_HANDS_BRAWLER("bare_hands_brawler", "맨손 격투가", "전투 & 사냥", 5, "빈 손으로 적대적 몬스터를 가장 많이 처치하세요!", "마리", false),
    CREEPER_HUNTER("creeper_hunter", "크리퍼 사냥꾼", "전투 & 사냥", 7, "크리퍼를 폭발시키지 않고 가장 많이 처치하세요!", "마리", false),

    // E. 예능 & 돌발 (4종)
    RANDOM_DEATH("random_death", "랜덤 조건 사망 챌린지", "예능 & 돌발", 7, "지정된 특이 사인으로 가장 먼저 사망하세요! (임시 인벤토리 세이브 적용)", "점", false),
    MAX_FALL_SURVIVE("max_fall_survive", "최대 낙하 대미지", "예능 & 돌발", 5, "죽지 않으면서 한 번에 가장 큰 낙하 대미지를 입으세요!", "HP", false),
    ANIMAL_MATCHMAKER("animal_matchmaker", "동물 중매쟁이", "예능 & 돌발", 7, "동물들에게 먹이를 주어 교배를 가장 많이 시키세요!", "회", false),
    VILLAGER_FLEX("villager_flex", "주민 플렉스", "예능 & 돌발", 5, "주민 거래를 통해 에메랄드를 가장 많이 소비/거래하세요!", "회", false);

    private final String id;
    private final String title;
    private final String theme;
    private final int durationMinutes;
    private final String description;
    private final String unit;
    private final boolean antiTeleport;

    ChallengeType(String id, String title, String theme, int durationMinutes, String description, String unit, boolean antiTeleport) {
        this.id = id;
        this.title = title;
        this.theme = theme;
        this.durationMinutes = durationMinutes;
        this.description = description;
        this.unit = unit;
        this.antiTeleport = antiTeleport;
    }

    public String id() { return id; }
    public String title() { return title; }
    public String theme() { return theme; }
    public int durationMinutes() { return durationMinutes; }
    public String description() { return description; }
    public String unit() { return unit; }
    public boolean antiTeleport() { return antiTeleport; }

    public static ChallengeType byId(String id) {
        for (ChallengeType t : values()) {
            if (t.id.equalsIgnoreCase(id)) return t;
        }
        return null;
    }
}
