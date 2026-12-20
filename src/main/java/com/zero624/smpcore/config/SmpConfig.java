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
    public double volumePressureFactor = 0.0005;

    // Enchant Sink settings
    public boolean blockVanillaEnchantingTable = true;
    public boolean blockAnvilEnchanting = true;
    public boolean stripUnapprovedWorldEnchants = true;
    public double enchantCurseChance = 0.0005; // 0.05%
    public long customEnchantRollCost = 1500L;
    public long vanillaUpgradeBaseCost = 400L;

    // Auction House settings
    public double auctionFeeRate = 0.03; // 3% sale fee
    public double auctionListingFeeRate = 0.02; // 2% listing fee
    public long auctionListingFeeMin = 10L;
    public int auctionMaxListingsPerPlayer = 10;

    // Gameplay tweaks
    public double spawnDeathHungerKeepRadius = 32.0;

    // Special Shop Items & XP-based Teleport
    public long tpTicketPrice = 1500L;
    public long keepInvTicketPrice = 2000L;
    public int tpBaseXp = 30;
    public int tpDistanceUnit = 10;
    public int tpXpPerUnit = 1;
    public int tpCrossDimExtraXp = 100;

    // Stunt Challenge settings
    public int challengeMinPlayers = 4;
    public int challengeMinIntervalMinutes = 10;
    public int challengeMaxIntervalMinutes = 10;
    public int challengePrepSeconds = 120;

    // Stock Market settings
    public int stockCycleMinutes = 5;
    public double stockSellFeeRate = 0.01;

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
        } catch (IOException e) {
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
