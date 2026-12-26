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
    public int specialtyCount = 5; // legacy (Shop now picks 1 specialty per ShopCategory tab)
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

    // Aether Boost (Elytra Shift XP Thruster) settings
    public boolean aetherBoostEnabled = true;
    public int aetherBoostPulseTicks = 2;        // Physics + XP pulse cadence while Shift is held (2 ticks = 0.1s)
    public int aetherBoostXpPerPulse = 1;        // Raw XP points spent per pulse (1 XP / 2 ticks = 10 XP/sec)
    public double aetherBoostTargetSpeed = 1.35; // Blocks/tick soft cruise speed cap (firework rocket ~1.6-1.7)
    public double aetherBoostAccelFactor = 0.28; // Smooth velocity blend per pulse toward look direction

    // Auction House settings
    public double auctionFeeRate = 0.03; // 3% sale fee
    public double auctionListingFeeRate = 0.02; // 2% listing fee
    public long auctionListingFeeMin = 10L;
    public int auctionMaxListingsPerPlayer = 10;
    public int auctionExpiryHours = 168; // 7 days (0 = never expires)

    // Buy Order (/order) settings
    public int orderMaxActivePerPlayer = 8;
    public int orderMaxQuantity = 2304;        // Max 36 stacks per buy order
    public double orderCreationFeeRate = 0.02; // 2% buyer creation fee (0% seller fee)
    public long orderCreationFeeMin = 10L;
    public int orderExpiryHours = 168;         // 7 days (0 = never expires)

    // Gameplay tweaks
    public double spawnDeathHungerKeepRadius = 32.0;

    // Special Shop Items
    public long keepInvTicketPrice = 2000L;

    // Building Block Buy Shop prices (per stack of 64)
    public long shopSandStackPrice = 160L;
    public long shopGravelStackPrice = 160L;
    public long shopRedSandStackPrice = 200L;
    public long shopConcretePowderStackPrice = 240L;

    // Stunt Challenge settings
    public int challengeMinPlayers = 4;
    public int challengeMinPlayersGathering = 6;
    public int challengeMinPlayersEconomy = 5;
    public int challengeMinIntervalMinutes = 10;
    public int challengeMaxIntervalMinutes = 10;
    public int challengePrepSeconds = 60;
    public String gatheringArenaWorld = "minecraft:overworld";
    public double gatheringArenaX = 0.5;
    public double gatheringArenaY = 64.0;
    public double gatheringArenaZ = 0.5;
    public double gatheringArenaRadius = 60.0;
    public int gatheringReturnGraceSeconds = 3;
    public String gluttonyMode = "VARIETY"; // VARIETY or CALORIE
    public int mobTrainMaxPerType = 10;
    public long stockLossMinInvestGold = 500L;

    // Stock Market settings
    public int stockCycleMinutes = 5;
    public double stockSellFeeRate = 0.01; // legacy fallback
    public double stockNormalSellFeeRate = 0.03;      // 3% sell fee for NORMAL stocks
    public double stockDerivativeSellFeeRate = 0.04;  // 4% sell fee for _INV1, _LEV2, _INV2
    public double stockDailyDividendRate = 0.01;      // 1% daily dividend on net-long NORMAL holdings
    public long stockDailyDividendCap = 10_000L;      // Daily dividend cap per account (0 = unlimited)
    public int stockNewsIntervalCycles = 3;           // 1 news catalyst every N cycles (3 = 15m)
    public long stockQuestMinTradeValue = 1000L;      // min trade gold to count toward stock quests
    public long stockMaxSharesPerSymbol = 100_000L;

    // Server-Wide Goal settings
    public boolean serverGoalEnabled = true;
    public int serverGoalCooldownMinMinutes = 120; // 2 hours
    public int serverGoalCooldownMaxMinutes = 240; // 4 hours
    public int serverGoalBuffDurationMinutes = 90; // 1.5 hours reward buff
    public int serverGoalSkipCooldownMinutes = 30; // Cooldown between successful skip votes

    // Rotating Personal Quest settings
    public int questShortMinMinutes = 60;  // 1 hour
    public int questShortMaxMinutes = 120; // 2 hours
    public long questShortRerollCost = 500L;
    public long questDailyRerollCost = 1500L;
    public long questDailyAllClearBonus = 5000L;

    // Guild settings (v2.0)
    public long guildCreationCost = 10_000L;
    public int guildMaxMembers = 8; // legacy fallback; v2.0 uses per-guild upgradeable member cap (base 3 -> max 8)
    public boolean guildShareEnabled = true;
    public double guildTreasuryMatchRate = 0.05;       // +5% automatic Guild Bank deposit on shop/quest/challenge earnings
    public int guildBuffDurationSeconds = 600;         // 10 minutes
    public int guildBuffCooldownSeconds = 1800;        // 30 minutes guild-wide cooldown
    public double guildShareQuestPerMember = 0.05;     // +5% per online guildmate
    public double guildShareQuestMaxTotal = 0.25;      // capped at 25% total across guild
    public double guildShareChallengePerMember = 0.05; // +5% per online guildmate
    public double guildShareChallengeMaxTotal = 0.25;  // capped at 25% total across guild
    public double guildShareShopPerMember = 0.03;      // +3% per online guildmate
    public double guildShareShopMaxTotal = 0.15;       // capped at 15% total across guild
    public double guildShareAhPerMember = 0.01;        // +1% per online guildmate (non-guild buyers only)
    public double guildShareAhMaxTotal = 0.03;         // capped at 3% total (< 5% AH fee: zero wash-trade profit)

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
