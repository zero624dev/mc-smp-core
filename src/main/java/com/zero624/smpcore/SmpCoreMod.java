package com.zero624.smpcore;

import com.zero624.smpcore.auction.AuctionCommands;
import com.zero624.smpcore.auction.AuctionService;
import com.zero624.smpcore.challenge.ChallengeCommands;
import com.zero624.smpcore.challenge.ChallengeService;
import com.zero624.smpcore.codex.CodexCommands;
import com.zero624.smpcore.codex.CodexService;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyCommands;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.enchant.CustomEnchantHandler;
import com.zero624.smpcore.enchant.CustomEnchantToggleService;
import com.zero624.smpcore.enchant.EnchantCommands;
import com.zero624.smpcore.enchant.EnchantSecurityHelper;
import com.zero624.smpcore.farming.CustomFarmingHandler;
import com.zero624.smpcore.item.SpecialItemHandlers;
import com.zero624.smpcore.item.TicketCommands;
import com.zero624.smpcore.menu.MenuCommands;
import com.zero624.smpcore.shop.DynamicShopService;
import com.zero624.smpcore.shop.ShopCommands;
import com.zero624.smpcore.stock.StockCommands;
import com.zero624.smpcore.stock.StockService;
import com.zero624.smpcore.trade.TradeCommands;
import com.zero624.smpcore.util.GuiReturnRegistry;
import com.zero624.smpcore.util.SpawnDeathHungerHandler;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

public class SmpCoreMod implements DedicatedServerModInitializer {
    public static final String MOD_ID = "smpcore";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static SmpConfig config;
    private static DatabaseManager database;
    private static EconomyService economyService;
    private static DynamicShopService dynamicShopService;
    private static ChallengeService challengeService;
    private static CodexService codexService;
    private static StockService stockService;
    private static AuctionService auctionService;

    @Override
    public void onInitializeServer() {
        LOGGER.info("Initializing SMP Core ({})", MOD_ID);

        Path configDir = FabricLoader.getInstance().getConfigDir();
        Path dataDir = FabricLoader.getInstance().getGameDir().resolve("smpcore-data");

        config = SmpConfig.load(configDir);
        database = new DatabaseManager(dataDir);
        try {
            database.init();
        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize SMP Core SQLite database", e);
        }

        // Phase 1-2: Economy, Dynamic Shop, Enchants, Custom Farming
        economyService = new EconomyService(database, config);
        dynamicShopService = new DynamicShopService(database, economyService, config);
        CustomEnchantToggleService.init(database);
        CustomEnchantHandler.register();
        CustomFarmingHandler.register();

        // Phase 3: Random Stunt Challenges (24) & Codex
        challengeService = new ChallengeService(database, economyService, config);
        challengeService.registerEvents();
        codexService = new CodexService(database, economyService, config);
        codexService.registerEvents();

        // Register special item handlers AFTER ChallengeService so Random Death challenge #21 doesn't consume Keep-Inv tickets
        SpecialItemHandlers.registerUseItem(economyService, config);
        SpecialItemHandlers.registerKeepInvTicket();

        // Phase 4: Stock Market & Player Auction House
        stockService = new StockService(database, economyService, config);
        stockService.loadOrInitStocks();
        auctionService = new AuctionService(database, economyService, config);

        // Initialize modded item integrations (Gone Fishing!) once all mods have registered items
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            dynamicShopService.loadOrInitMarket();
            codexService.registerModdedEntries();
        });

        // Register all commands
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            EconomyCommands.register(dispatcher, economyService, stockService, config);
            ShopCommands.register(dispatcher, dynamicShopService, economyService, config);
            EnchantCommands.register(dispatcher, economyService, config);
            ChallengeCommands.register(dispatcher, challengeService);
            CodexCommands.register(dispatcher, codexService, config);
            StockCommands.register(dispatcher, stockService, economyService, config);
            AuctionCommands.register(dispatcher, auctionService, economyService, config);
            TradeCommands.register(dispatcher, economyService, config);
            TicketCommands.register(dispatcher, economyService, config);
            MenuCommands.register(dispatcher, config, economyService, dynamicShopService, challengeService, codexService, stockService, auctionService);
        });

        // Register disconnect/shutdown safety for GUI item containers
        GuiReturnRegistry.registerEvents();

        // Keep hunger/saturation when dying near spawn (including bed/anchor)
        SpawnDeathHungerHandler.register();

        // Ensure player economy account exists on join
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            var player = handler.getPlayer();
            economyService.ensureAccount(player.getUUID(), player.getName().getString());
        });

        // Unified server tick
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            dynamicShopService.tick(server);
            challengeService.tick(server);
            codexService.tick(server);
            stockService.tick(server);
            EnchantSecurityHelper.tick(server);
        });

        // Clean shutdown
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (database != null) {
                database.close();
            }
        });

        ServerLifecycleEvents.SERVER_STARTED.register(server ->
                LOGGER.info("SMP Core ready on Minecraft {} (Economy, Shop, Enchants, 24 Challenges, Codex, Stocks, Auction active)",
                        server.getServerVersion())
        );
    }

    public static SmpConfig getConfig() { return config; }
    public static DatabaseManager getDatabase() { return database; }
    public static EconomyService getEconomy() { return economyService; }
    public static DynamicShopService getShop() { return dynamicShopService; }
    public static ChallengeService getChallenges() { return challengeService; }
    public static CodexService getCodex() { return codexService; }
    public static StockService getStocks() { return stockService; }
    public static AuctionService getAuction() { return auctionService; }
}
