package com.zero624.smpcore.guild;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * Two-tier 10-minute Guild Buffs paid directly from Guild Bank Gold.
 * Tier I: affordable session buff. Tier II: stronger high-end Gold sink.
 */
public enum GuildBuffType {
    // Tier I (Standard)
    MINING_1("채광의 축복 I", "온라인 길드원 전원 성급함 I 부여", 1, 8_000L, Items.GOLDEN_PICKAXE, ChatFormatting.YELLOW, 0.0),
    MOBILITY_1("질풍의 축복 I", "온라인 길드원 전원 신속 I + 점프 강화 I 부여", 1, 6_000L, Items.FEATHER, ChatFormatting.AQUA, 0.0),
    COMBAT_1("전투의 축복 I", "온라인 길드원 전원 힘 I + 저항 I 부여", 1, 10_000L, Items.IRON_SWORD, ChatFormatting.RED, 0.0),
    WISDOM_1("지혜의 축복 I", "온라인 길드원 전원 경험치 구슬 획득량 +25%", 1, 10_000L, Items.EXPERIENCE_BOTTLE, ChatFormatting.GREEN, 0.25),

    // Tier II (Premium Gold Sink)
    MINING_2("채광의 축복 II", "온라인 길드원 전원 성급함 II 부여", 2, 35_000L, Items.NETHERITE_PICKAXE, ChatFormatting.GOLD, 0.0),
    MOBILITY_2("질풍의 축복 II", "온라인 길드원 전원 신속 II + 점프 강화 II 부여", 2, 25_000L, Items.WIND_CHARGE, ChatFormatting.DARK_AQUA, 0.0),
    COMBAT_2("전투의 축복 II", "온라인 길드원 전원 힘 II + 저항 II 부여", 2, 45_000L, Items.NETHERITE_SWORD, ChatFormatting.DARK_RED, 0.0),
    WISDOM_2("지혜의 축복 II", "온라인 길드원 전원 경험치 구슬 획득량 +50%", 2, 40_000L, Items.ENCHANTED_BOOK, ChatFormatting.LIGHT_PURPLE, 0.50);

    private static final int PULSE_EFFECT_TICKS = 110; // 5.5s, refreshed every 2s so effects never flicker

    private final String title;
    private final String description;
    private final int tier;
    private final long cost;
    private final Item icon;
    private final ChatFormatting color;
    private final double xpOrbBonus;

    GuildBuffType(String title, String description, int tier, long cost, Item icon, ChatFormatting color, double xpOrbBonus) {
        this.title = title;
        this.description = description;
        this.tier = tier;
        this.cost = cost;
        this.icon = icon;
        this.color = color;
        this.xpOrbBonus = xpOrbBonus;
    }

    public String title() { return title; }
    public String description() { return description; }
    public int tier() { return tier; }
    public long cost() { return cost; }
    public Item icon() { return icon; }
    public ChatFormatting color() { return color; }
    public double xpOrbBonus() { return xpOrbBonus; }

    public void applyPulseEffect(ServerPlayer sp) {
        if (sp == null || !sp.isAlive() || sp.isSpectator()) return;
        switch (this) {
            case MINING_1 -> sp.addEffect(new MobEffectInstance(MobEffects.HASTE, PULSE_EFFECT_TICKS, 0, true, false, true));
            case MINING_2 -> sp.addEffect(new MobEffectInstance(MobEffects.HASTE, PULSE_EFFECT_TICKS, 1, true, false, true));
            case MOBILITY_1 -> {
                sp.addEffect(new MobEffectInstance(MobEffects.SPEED, PULSE_EFFECT_TICKS, 0, true, false, true));
                sp.addEffect(new MobEffectInstance(MobEffects.JUMP_BOOST, PULSE_EFFECT_TICKS, 0, true, false, true));
            }
            case MOBILITY_2 -> {
                sp.addEffect(new MobEffectInstance(MobEffects.SPEED, PULSE_EFFECT_TICKS, 1, true, false, true));
                sp.addEffect(new MobEffectInstance(MobEffects.JUMP_BOOST, PULSE_EFFECT_TICKS, 1, true, false, true));
            }
            case COMBAT_1 -> {
                sp.addEffect(new MobEffectInstance(MobEffects.STRENGTH, PULSE_EFFECT_TICKS, 0, true, false, true));
                sp.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, PULSE_EFFECT_TICKS, 0, true, false, true));
            }
            case COMBAT_2 -> {
                sp.addEffect(new MobEffectInstance(MobEffects.STRENGTH, PULSE_EFFECT_TICKS, 1, true, false, true));
                sp.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, PULSE_EFFECT_TICKS, 1, true, false, true));
            }
            case WISDOM_1, WISDOM_2 -> {
                // Applied passively via ExperienceOrbMixin
            }
        }
    }

    public static GuildBuffType byName(String name) {
        if (name == null || name.isBlank()) return null;
        try {
            return GuildBuffType.valueOf(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
