package com.zero624.smpcore.util;

import net.minecraft.server.level.ServerPlayer;

/**
 * Exact XP-point arithmetic matching Minecraft's official level curve.
 * (Avoids drift bugs from reading ServerPlayer.totalExperience directly.)
 */
public final class XpHelper {
    private XpHelper() {}

    public static int xpForLevel(int level) {
        if (level <= 16) {
            return level * level + 6 * level;
        } else if (level <= 31) {
            return (int) Math.round(2.5 * level * level - 40.5 * level + 360);
        } else {
            return (int) Math.round(4.5 * level * level - 162.5 * level + 2220);
        }
    }

    public static int xpNeededForNextLevel(int level) {
        if (level >= 30) {
            return 112 + (level - 30) * 9;
        } else if (level >= 15) {
            return 37 + (level - 15) * 5;
        } else {
            return 7 + level * 2;
        }
    }

    public static int getTotalXpPoints(ServerPlayer player) {
        int level = Math.max(0, player.experienceLevel);
        int base = xpForLevel(level);
        int partial = Math.round(player.experienceProgress * xpNeededForNextLevel(level));
        return Math.max(0, base + partial);
    }

    public static boolean consumeXpPoints(ServerPlayer player, int amount) {
        if (amount < 0) return false;
        if (amount == 0) return true;
        int total = getTotalXpPoints(player);
        if (total < amount) return false;
        setTotalXpPoints(player, total - amount);
        return true;
    }

    public static void setTotalXpPoints(ServerPlayer player, int targetPoints) {
        int remaining = Math.max(0, targetPoints);
        player.setExperienceLevels(0);
        player.setExperiencePoints(0);
        player.totalExperience = remaining;

        int level = 0;
        while (true) {
            int needed = xpNeededForNextLevel(level);
            if (remaining < needed) {
                break;
            }
            remaining -= needed;
            level++;
        }
        int needed = xpNeededForNextLevel(level);
        player.setExperienceLevels(level);
        player.setExperiencePoints(remaining);
        player.experienceProgress = needed > 0 ? (float) remaining / needed : 0f;
    }
}
