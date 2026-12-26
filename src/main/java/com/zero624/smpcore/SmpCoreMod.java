package com.zero624.smpcore;

import com.zero624.smpcore.auction.AuctionCommands;
import com.zero624.smpcore.auction.AuctionService;
import com.zero624.smpcore.challenge.ChallengeCommands;
import com.zero624.smpcore.challenge.ChallengeService;
import com.zero624.smpcore.codex.CodexCommands;
import com.zero624.smpcore.codex.CodexService;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.cosmetic.CosmeticCommands;
import com.zero624.smpcore.cosmetic.CosmeticService;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyCommands;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.enchant.AetherBoostHandler;
import com.zero624.smpcore.enchant.CustomEnchantHandler;
import com.zero624.smpcore.enchant.CustomEnchantToggleService;
import com.zero624.smpcore.enchant.EnchantCommands;
import com.zero624.smpcore.enchant.EnchantSecurityHelper;
import com.zero624.smpcore.enchant.OvercapEnchantHandler;
import com.zero624.smpcore.enchant.XpMendingHandler;
import com.zero624.smpcore.farming.CustomFarmingHandler;
import com.zero624.smpcore.goal.ServerGoalCommands;
import com.zero624.smpcore.goal.ServerGoalService;
import com.zero624.smpcore.guild.GuildCommands;
import com.zero624.smpcore.guild.GuildService;
import com.zero624.smpcore.item.CoordShareCommands;
import com.zero624.smpcore.item.ShowItemCommands;
import com.zero624.smpcore.item.SpecialItemHandlers;
import com.zero624.smpcore.item.TicketCommands;
import com.zero624.smpcore.menu.MenuCommands;
import com.zero624.smpcore.order.OrderCommands;
import com.zero624.smpcore.order.OrderService;
import com.zero624.smpcore.quest.QuestCommands;
import com.zero624.smpcore.quest.QuestService;
import com.zero624.smpcore.shop.DynamicShopService;
import com.zero624.smpcore.shop.ShopCommands;
import com.zero624.smpcore.stock.StockCommands;
import com.zero624.smpcore.stock.StockService;
import com.zero624.smpcore.trade.TradeCommands;
import com.zero624.smpcore.util.GuiReturnRegistry;
import com.zero624.smpcore.util.NotificationPrefService;
import com.zero624.smpcore.util.SpawnDeathHungerHandler;
import com.zero624.smpcore.util.SystemNoticeService;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

public class SmpCoreMod implements DedicatedServerModInitializer {
    public static final String MOD_ID = "smpcore";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static SmpConfig config;
    private static DatabaseManager database;
    private static SystemNoticeService noticeService;
    private static EconomyService economyService;
    private static DynamicShopService dynamicShopService;
    private static ChallengeService challengeService;
    private static CodexService codexService;
    private static StockService stockService;
    private static AuctionService auctionService;
    private static OrderService orderService;
    private static CosmeticService cosmeticService;
    private static ServerGoalService serverGoalService;
    private static QuestService questService;
    private static GuildService guildService;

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

        // Phase 1-2: Economy, Notices & One-Time Land Claim Removal Refund Migration
        noticeService = new SystemNoticeService(database);
        economyService = new EconomyService(database, config);
        noticeService.runLandClaimRemovalMigration(economyService, config);

        dynamicShopService = new DynamicShopService(database, economyService, config);
        NotificationPrefService.init(database);
        CustomEnchantToggleService.init(database);
        CustomEnchantHandler.register();
        XpMendingHandler.register();
        CustomFarmingHandler.register();

        // Phase 3: Random Stunt Challenges (22) & Codex
        challengeService = new ChallengeService(database, economyService, config);
        challengeService.registerEvents();
        codexService = new CodexService(database, economyService, config);
        codexService.registerEvents();

        // Register special item handlers AFTER ChallengeService so Random Death challenge #21 doesn't consume Keep-Inv tickets
        SpecialItemHandlers.registerUseItem(economyService, config);
        SpecialItemHandlers.registerKeepInvTicket(database);
        TradeCommands.registerEvents();

        // Phase 4: Stock Market, Player Auction House & Buy Orders
        stockService = new StockService(database, economyService, config);
        stockService.loadOrInitStocks();
        auctionService = new AuctionService(database, economyService, config);
        orderService = new OrderService(database, economyService, config);

        // Phase 5: Cosmetics, Server-Wide Goals, Rotating Personal Quests & Guilds
        cosmeticService = new CosmeticService(database, economyService, config);
        serverGoalService = new ServerGoalService(database, economyService, dynamicShopService, config);
        serverGoalService.loadOrInit();
        serverGoalService.registerEvents();
        questService = new QuestService(database, economyService, config);
        questService.registerEvents();
        guildService = new GuildService(database, economyService, config);
        guildService.loadAll();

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
            OrderCommands.register(dispatcher, orderService, economyService, config);
            CosmeticCommands.register(dispatcher, cosmeticService, economyService, config);
            ServerGoalCommands.register(dispatcher, serverGoalService, economyService, config);
            QuestCommands.register(dispatcher, questService, economyService, config);
            GuildCommands.register(dispatcher, guildService, economyService, config);
            TradeCommands.register(dispatcher, economyService, config);
            TicketCommands.register(dispatcher, economyService, config);
            ShowItemCommands.register(dispatcher);
            CoordShareCommands.register(dispatcher);
            MenuCommands.register(dispatcher, config, economyService, dynamicShopService, challengeService,
                    codexService, stockService, auctionService, cosmeticService, serverGoalService, questService, guildService);
        });

        // Register disconnect/shutdown safety for GUI item containers
        GuiReturnRegistry.registerEvents();

        // Keep hunger/saturation when dying near spawn (including bed/anchor)
        SpawnDeathHungerHandler.register();

        // Ensure player economy account exists on join, greet new players, and deliver offline notices
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            var player = handler.getPlayer();
            boolean isNew = economyService.ensureAccount(player.getUUID(), player.getName().getString());
            if (isNew) {
                Component menuBtn = Component.literal("[/menu 통합 메뉴 열기]")
                        .withStyle(style -> style
                                .withColor(ChatFormatting.GREEN)
                                .withBold(true)
                                .withClickEvent(new ClickEvent.RunCommand("/menu"))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 SMP 서버 통합 메뉴를 엽니다"))));
                player.sendSystemMessage(Component.literal("★ [SMP 서버] ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal("환영합니다, " + player.getName().getString() + "님! ")
                                .withStyle(ChatFormatting.WHITE))
                        .append(Component.literal("초기 지원금 " + config.formatMoney(config.starterBalance))
                                .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                        .append(Component.literal("가 지급되었습니다.").withStyle(ChatFormatting.WHITE)));
                player.sendSystemMessage(Component.literal("  상점·강화소·퀘스트·공동목표·길드·치장 등 모든 기능: ")
                        .withStyle(ChatFormatting.GRAY)
                        .append(menuBtn));
            }
            noticeService.deliverOnJoin(player);
            auctionService.notifyPlayerOnJoin(player);
            orderService.notifyPlayerOnJoin(player);
            serverGoalService.onPlayerJoin(player);
            questService.onPlayerJoin(player);
            guildService.syncPlayerName(player);
            guildService.deliverOfflineBonusNotices(player);
            cosmeticService.refreshPlayerAppearance(player);
        });

        // Evict per-player in-memory caches on disconnect to keep heap bounded
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            var player = handler.getPlayer();
            var id = player.getUUID();
            economyService.evictCache(id);
            stockService.evictCache(id);
            cosmeticService.evictCache(id);
            serverGoalService.onPlayerDisconnect(player);
            questService.onPlayerDisconnect(id);
            guildService.onPlayerDisconnect(id);
            EnchantSecurityHelper.onPlayerDisconnect(id);
            XpMendingHandler.onPlayerDisconnect(id);
            AetherBoostHandler.onPlayerDisconnect(id);
            ShowItemCommands.onPlayerDisconnect(id);
            CoordShareCommands.onPlayerDisconnect(id);
        });

        // Unified server tick
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            dynamicShopService.tick(server);
            challengeService.tick(server);
            codexService.tick(server);
            stockService.tick(server);
            cosmeticService.tick(server);
            serverGoalService.tick(server);
            questService.tick(server);
            guildService.tick(server);
            EnchantSecurityHelper.tick(server);
            AetherBoostHandler.tick(server);
            OvercapEnchantHandler.tick(server);
            SpecialItemHandlers.tick(server);
        });

        // Close open guild chests (returning cursor items safely before player save) and flush state
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (challengeService != null) {
                challengeService.onServerStopping(server);
            }
            if (guildService != null) {
                guildService.closeAllOpenChests();
                guildService.flushAllChests(server.registryAccess());
                guildService.flushAllMissions();
            }
            if (questService != null) {
                questService.flushAll();
            }
            if (serverGoalService != null) {
                serverGoalService.flushState();
            }
        });

        // Final flush & clean shutdown AFTER all players have disconnected and worlds are saved
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            if (guildService != null) {
                guildService.flushAllChests(server.registryAccess());
                guildService.flushAllMissions();
            }
            if (questService != null) {
                questService.flushAll();
            }
            if (serverGoalService != null) {
                serverGoalService.flushState();
            }
            if (database != null) {
                database.close();
            }
        });

        ServerLifecycleEvents.SERVER_STARTED.register(server ->
                LOGGER.info("SMP Core ready on Minecraft {} (Economy, Shop, Enchants, 22 Challenges, Codex, Stocks, Auction, Cosmetics, Server Goals, Quests, Guilds active)",
                        server.getServerVersion())
        );
    }

    public static SmpConfig getConfig() { return config; }
    public static DatabaseManager getDatabase() { return database; }
    public static SystemNoticeService getNotices() { return noticeService; }
    public static EconomyService getEconomy() { return economyService; }
    public static DynamicShopService getShop() { return dynamicShopService; }
    public static ChallengeService getChallenges() { return challengeService; }
    public static CodexService getCodex() { return codexService; }
    public static StockService getStocks() { return stockService; }
    public static AuctionService getAuction() { return auctionService; }
    public static OrderService getOrders() { return orderService; }
    public static CosmeticService getCosmetics() { return cosmeticService; }
    public static ServerGoalService getServerGoals() { return serverGoalService; }
    public static QuestService getQuests() { return questService; }
    public static GuildService getGuilds() { return guildService; }
}
