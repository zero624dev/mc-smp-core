package com.zero624.smpcore.cosmetic;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record CosmeticDef(
        String id,
        String displayName,
        CosmeticCategory category,
        CosmeticTier tier,
        long price,
        Item icon,
        int[] gradientRgb,
        boolean bold,
        TrailSpec trailSpec,
        String description
) {
    public record TrailSpec(ParticleOptions particle, boolean rainbowDust, int count, double spread, double speed) {
        public static TrailSpec simple(ParticleOptions particle, int count, double spread, double speed) {
            return new TrailSpec(particle, false, count, spread, speed);
        }

        public static TrailSpec rainbow(int count, double spread) {
            return new TrailSpec(null, true, count, spread, 0.0);
        }
    }

    public MutableComponent renderStyledText(String text) {
        if (gradientRgb == null || gradientRgb.length == 0) {
            return Component.literal(text).withStyle(Style.EMPTY.withColor(tier.color()).withBold(bold));
        }
        if (gradientRgb.length == 1) {
            return Component.literal(text).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(gradientRgb[0])).withBold(bold));
        }
        MutableComponent out = Component.empty();
        int len = text.length();
        for (int i = 0; i < len; i++) {
            double t = len <= 1 ? 0.0 : (double) i / (len - 1);
            int rgb = sampleGradient(gradientRgb, t);
            out.append(Component.literal(String.valueOf(text.charAt(i)))
                    .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(rgb)).withBold(bold)));
        }
        return out;
    }

    public static int sampleGradient(int[] stops, double t) {
        if (stops.length == 1) return stops[0];
        double clamped = Math.max(0.0, Math.min(1.0, t));
        double scaled = clamped * (stops.length - 1);
        int idx = Math.min(stops.length - 2, (int) Math.floor(scaled));
        double frac = scaled - idx;
        int c1 = stops[idx];
        int c2 = stops[idx + 1];
        int r = (int) Math.round(((c1 >> 16) & 0xFF) * (1.0 - frac) + ((c2 >> 16) & 0xFF) * frac);
        int g = (int) Math.round(((c1 >> 8) & 0xFF) * (1.0 - frac) + ((c2 >> 8) & 0xFF) * frac);
        int b = (int) Math.round((c1 & 0xFF) * (1.0 - frac) + (c2 & 0xFF) * frac);
        return (r << 16) | (g << 8) | b;
    }

    public static DustParticleOptions rainbowDustForTick(long tick) {
        float hue = ((tick * 4L) % 360L) / 360.0f;
        int rgb = hsvToRgb(hue, 0.92f, 1.0f);
        return new DustParticleOptions(rgb, 1.15f);
    }

    private static int hsvToRgb(float h, float s, float v) {
        float c = v * s;
        float x = c * (1 - Math.abs((h * 6f) % 2f - 1));
        float m = v - c;
        float r, g, b;
        int sector = (int) (h * 6f) % 6;
        switch (sector) {
            case 0 -> { r = c; g = x; b = 0; }
            case 1 -> { r = x; g = c; b = 0; }
            case 2 -> { r = 0; g = c; b = x; }
            case 3 -> { r = 0; g = x; b = c; }
            case 4 -> { r = x; g = 0; b = c; }
            default -> { r = c; g = 0; b = x; }
        }
        int ri = Math.round((r + m) * 255f);
        int gi = Math.round((g + m) * 255f);
        int bi = Math.round((b + m) * 255f);
        return (ri << 16) | (gi << 8) | bi;
    }

    // ---- Master Catalog ----
    private static final List<CosmeticDef> ALL;
    private static final Map<String, CosmeticDef> BY_ID;

    static {
        List<CosmeticDef> list = new ArrayList<>();

        // === NAME COLORS (15: 3 per tier) ===
        // [일반] 500,000G
        addColor(list, "color_lime", "연두 닉네임", CosmeticTier.COMMON, Items.DYE.lime(), new int[]{0x55FF55}, false, "상쾌한 연두빛 닉네임");
        addColor(list, "color_aqua", "하늘 닉네임", CosmeticTier.COMMON, Items.DYE.lightBlue(), new int[]{0x55FFFF}, false, "맑은 하늘빛 닉네임");
        addColor(list, "color_yellow", "노랑 닉네임", CosmeticTier.COMMON, Items.DYE.yellow(), new int[]{0xFFFF55}, false, "밝고 선명한 노란빛 닉네임");

        // [희귀] 1,000,000G
        addColor(list, "color_gold", "황금 닉네임", CosmeticTier.RARE, Items.GOLD_NUGGET, new int[]{0xFFAA00}, false, "고급스러운 황금빛 닉네임");
        addColor(list, "color_pink", "분홍 닉네임", CosmeticTier.RARE, Items.DYE.pink(), new int[]{0xFF77CC}, false, "화사한 벚꽃 분홍 닉네임");
        addColor(list, "color_mint", "민트 청록 닉네임", CosmeticTier.RARE, Items.DYE.cyan(), new int[]{0x2EE6D6}, false, "시원한 민트 청록 RGB 닉네임");

        // [영웅] 2,000,000G
        addColor(list, "color_coral_bold", "산호 레드 (굵게)", CosmeticTier.EPIC, Items.DYE.red(), new int[]{0xFF6B6B}, true, "강렬한 산호빛 굵은 닉네임");
        addColor(list, "color_lavender_bold", "라벤더 퍼플 (굵게)", CosmeticTier.EPIC, Items.DYE.purple(), new int[]{0xC77DFF}, true, "신비로운 라벤더 굵은 닉네임");
        addColor(list, "color_emerald_bold", "에메랄드 (굵게)", CosmeticTier.EPIC, Items.EMERALD, new int[]{0x2ECC71}, true, "선명한 에메랄드 굵은 닉네임");

        // [전설] 3,500,000G (Multi-stop RGB Gradients!)
        addColor(list, "color_grad_sunset", "선셋 그라데이션", CosmeticTier.LEGENDARY, Items.BLAZE_ROD, new int[]{0xFF7E5F, 0xFEB47B, 0xFF6A88}, true, "노을빛이 부드럽게 이어지는 RGB 그라데이션");
        addColor(list, "color_grad_ocean", "오션 그라데이션", CosmeticTier.LEGENDARY, Items.HEART_OF_THE_SEA, new int[]{0x00F5D4, 0x00BBF9, 0x4361EE}, true, "깊은 바다빛 RGB 그라데이션");
        addColor(list, "color_grad_gold", "로얄 골드 그라데이션", CosmeticTier.LEGENDARY, Items.GOLD_BLOCK, new int[]{0xFFF3B0, 0xFFD166, 0xF77F00}, true, "황금 왕관처럼 빛나는 RGB 그라데이션");

        // [특수] 5,000,000G (Ultimate Gradients!)
        addColor(list, "color_grad_rainbow", "무지개 그라데이션", CosmeticTier.SPECIAL, Items.NETHER_STAR, new int[]{0xFF4B4B, 0xFFB84D, 0xFFF275, 0x55FF88, 0x4DD2FF, 0xC77DFF}, true, "화려한 6색 레인보우 굵은 그라데이션");
        addColor(list, "color_grad_galaxy", "은하수 그라데이션", CosmeticTier.SPECIAL, Items.END_CRYSTAL, new int[]{0xA855F7, 0x38BDF8, 0xF472B6}, true, "우주의 성운을 닮은 최상급 그라데이션");
        addColor(list, "color_grad_crimson", "크림슨 플레임 그라데이션", CosmeticTier.SPECIAL, Items.FIRE_CHARGE, new int[]{0xFF1E56, 0xFFAC41, 0xFFFFFF}, true, "타오르는 진홍빛 불꽃 그라데이션");

        // === PARTICLE TRAILS (15: 3 per tier) ===
        // [일반] 500,000G
        addTrail(list, "trail_cloud", "구름 연기 트레일", CosmeticTier.COMMON, Items.WOOL.white(), TrailSpec.simple(ParticleTypes.CLOUD, 2, 0.18, 0.01), "걸을 때마다 부드러운 구름 입자가 흩날립니다");
        addTrail(list, "trail_snow", "눈송이 트레일", CosmeticTier.COMMON, Items.SNOWBALL, TrailSpec.simple(ParticleTypes.SNOWFLAKE, 3, 0.25, 0.01), "발걸음을 따라 하얀 눈송이가 내립니다");
        addTrail(list, "trail_water", "물방울 트레일", CosmeticTier.COMMON, Items.WATER_BUCKET, TrailSpec.simple(ParticleTypes.SPLASH, 4, 0.22, 0.02), "청량한 물보라가 뒤를 따릅니다");

        // [희귀] 1,000,000G
        addTrail(list, "trail_flame", "불꽃 트레일", CosmeticTier.RARE, Items.TORCH, TrailSpec.simple(ParticleTypes.SMALL_FLAME, 3, 0.22, 0.015), "따뜻한 불꽃이 몸 주변에 일렁입니다");
        addTrail(list, "trail_cherry", "벚꽃잎 트레일", CosmeticTier.RARE, Items.CHERRY_LEAVES, TrailSpec.simple(ParticleTypes.CHERRY_LEAVES, 3, 0.30, 0.01), "분홍빛 벚꽃잎이 우아하게 흩날립니다");
        addTrail(list, "trail_firefly", "반딧불이 트레일", CosmeticTier.RARE, Items.GLOW_BERRIES, TrailSpec.simple(ParticleTypes.FIREFLY, 3, 0.32, 0.01), "은은한 반딧불이가 주변을 맴돕니다");

        // [영웅] 2,000,000G
        addTrail(list, "trail_heart", "하트 트레일", CosmeticTier.EPIC, Items.APPLE, TrailSpec.simple(ParticleTypes.HEART, 2, 0.28, 0.02), "사랑스러운 붉은 하트가 피어오릅니다");
        addTrail(list, "trail_note", "음표 트레일", CosmeticTier.EPIC, Items.NOTE_BLOCK, TrailSpec.simple(ParticleTypes.NOTE, 2, 0.30, 0.5), "알록달록한 음악 음표가 춤춥니다");
        addTrail(list, "trail_enchant", "인챈트 문자 트레일", CosmeticTier.EPIC, Items.ENCHANTING_TABLE, TrailSpec.simple(ParticleTypes.ENCHANT, 5, 0.32, 0.25), "신비로운 마법 문자가 주변을 감쌉니다");

        // [전설] 3,500,000G
        addTrail(list, "trail_soul", "영혼 불꽃 트레일", CosmeticTier.LEGENDARY, Items.SOUL_TORCH, TrailSpec.simple(ParticleTypes.SOUL_FIRE_FLAME, 4, 0.25, 0.02), "푸른 영혼의 불꽃이 장엄하게 타오릅니다");
        addTrail(list, "trail_end_rod", "별빛 로드 트레일", CosmeticTier.LEGENDARY, Items.END_ROD, TrailSpec.simple(ParticleTypes.END_ROD, 3, 0.24, 0.02), "순백의 별빛 입자가 꼬리를 그립니다");
        addTrail(list, "trail_electric", "전격 스파크 트레일", CosmeticTier.LEGENDARY, Items.LIGHTNING_ROD.weathering().unaffected(), TrailSpec.simple(ParticleTypes.ELECTRIC_SPARK, 5, 0.28, 0.05), "짜릿한 푸른 전격이 몸을 감쌉니다");

        // [특수] 5,000,000G
        addTrail(list, "trail_totem", "불사의 토템 오라", CosmeticTier.SPECIAL, Items.TOTEM_OF_UNDYING, TrailSpec.simple(ParticleTypes.TOTEM_OF_UNDYING, 5, 0.30, 0.08), "황금·에메랄드 불사의 빛이 화려하게 터져 나옵니다");
        addTrail(list, "trail_rainbow", "무지개 프리즘 트레일", CosmeticTier.SPECIAL, Items.NETHER_STAR, TrailSpec.rainbow(5, 0.28), "실시간으로 색이 변하는 최상급 무지개 오라");
        addTrail(list, "trail_firework", "폭죽 별빛 오라", CosmeticTier.SPECIAL, Items.FIREWORK_STAR, TrailSpec.simple(ParticleTypes.FIREWORK, 4, 0.28, 0.05), "축제의 폭죽 별빛이 걸음마다 수놓아집니다");

        ALL = Collections.unmodifiableList(list);
        Map<String, CosmeticDef> byIdMap = new LinkedHashMap<>();
        for (CosmeticDef d : list) {
            byIdMap.put(d.id(), d);
        }
        BY_ID = Collections.unmodifiableMap(byIdMap);
    }

    private static void addColor(List<CosmeticDef> list, String id, String name,
                                 CosmeticTier tier, Item icon, int[] rgb, boolean bold, String desc) {
        list.add(new CosmeticDef(id, name, CosmeticCategory.NAME_COLOR, tier, tier.defaultPrice(), icon, rgb, bold, null, desc));
    }

    private static void addTrail(List<CosmeticDef> list, String id, String name,
                                 CosmeticTier tier, Item icon, TrailSpec spec, String desc) {
        list.add(new CosmeticDef(id, name, CosmeticCategory.TRAIL, tier, tier.defaultPrice(), icon, null, false, spec, desc));
    }

    public static List<CosmeticDef> all() {
        return ALL;
    }

    public static List<CosmeticDef> byCategory(CosmeticCategory category) {
        List<CosmeticDef> out = new ArrayList<>();
        for (CosmeticDef d : ALL) {
            if (d.category() == category) out.add(d);
        }
        return out;
    }

    public static CosmeticDef byId(String id) {
        return id == null ? null : BY_ID.get(id);
    }
}
