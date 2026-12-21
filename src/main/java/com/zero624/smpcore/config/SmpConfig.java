package com.zero624.smpcore.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.zero624.smpcore.SmpCoreMod;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class SmpConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public String currencyName = "골드";
    public String currencySymbol = "G";
    public long starterBalance = 500L;

    // Dynamic Shop settings
    public int marketCycleMinutes = 20;
    public int specialtyCount = 2;
    public double specialtyMultiplier = 1.5;
    public double maxRandomFluctuation = 0.15;
    public double volumePressureFactor = 0.0005; // legacy (superseded by value-based cap below)
    public long volumePressureCapGold = 50_000L; // Base-price Gold sold in one cycle for max supply pressure (2,500G per -1%)
    public double maxVolumePressureDrop = 0.20;  // Max single-cycle supply drop (-20%)

    // Enchant Sink settings
    public boolean blockVanillaEnchantingTable = true;
    public boolean blockAnvilEnchanting = true;
    public boolean stripUnapprovedWorldEnchants = true;
    public double enchantCurseChance = 0.0005; // 0.05%
    public int enchantCursePurifyLevels = 40;  // XP levels equivalent required to purify 1 curse in /enhance

    // XP Mending settings
    public boolean xpMendingEnabled = true;
    public double xpMendDurabilityPerXp = 1.5; // Vanilla orb mending is 2.0
    public int xpMendCooldownMs = 500;

    // Auction House settings
    public double auctionFeeRate = 0.03; // 3% sale fee
    public double auctionListingFeeRate = 0.02; // 2% listing fee
    public long auctionListingFeeMin = 10L;
    public int auctionMaxListingsPerPlayer = 10;
    public int auctionExpiryHours = 168; // 7 days (0 = never expires)

    // Gameplay tweaks
    public double spawnDeathHungerKeepRadius = 32.0;

    // Special Shop Items
    public long keepInvTicketPrice = 2000L;

    // Stunt Challenge settings
    public int challengeMinPlayers = 4;
    public int challengeMinIntervalMinutes = 10;
    public int challengeMaxIntervalMinutes = 10;
    public int challengePrepSeconds = 120;

    // Stock Market settings
    public int stockCycleMinutes = 5;
    public double stockSellFeeRate = 0.01;
    public long stockMaxSharesPerSymbol = 100_000L;

    // Land Claim settings
    public boolean claimEnabled = true;
    public long claimChunkPrice = 1000L;
    public double claimRefundRate = 0.50; // 50% refund on unclaim
    public int claimMaxChunksPerPlayer = 0; // 0 = unlimited

    public String formatMoney(long amount) {
        return String.format("%,d%s", amount, currencySymbol);
    }

    public static SmpConfig load(Path configDir) {
        Path file = configDir.resolve("smpcore.json");
        try {
            Files.createDirectories(configDir);
            if (Files.exists(file)) {
                try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    SmpConfig loaded = GSON.fromJson(reader, SmpConfig.class);
                    if (loaded != null) {
                        return loaded;
                    }
                }
            }
            SmpConfig defaults = new SmpConfig();
            defaults.save(file);
            return defaults;
        } catch (IOException | RuntimeException e) {
            SmpCoreMod.LOGGER.error("Failed to load smpcore.json, using defaults", e);
            return new SmpConfig();
        }
    }

    public void save(Path file) throws IOException {
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            GSON.toJson(this, writer);
        }
    }
}
