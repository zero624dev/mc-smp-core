package com.zero624.smpcore.menu;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.auction.AuctionGui;
import com.zero624.smpcore.auction.AuctionService;
import com.zero624.smpcore.challenge.ChallengeService;
import com.zero624.smpcore.challenge.ChallengeType;
import com.zero624.smpcore.codex.CodexGui;
import com.zero624.smpcore.codex.CodexService;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.cosmetic.CosmeticGui;
import com.zero624.smpcore.cosmetic.CosmeticService;
import com.zero624.smpcore.economy.EconomyCommands;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.enchant.CustomEnchantToggleGui;
import com.zero624.smpcore.enchant.EnchantShopGui;
import com.zero624.smpcore.enchant.XpMendingHandler;
import com.zero624.smpcore.goal.ServerBuffType;
import com.zero624.smpcore.goal.ServerGoalGui;
import com.zero624.smpcore.goal.ServerGoalService;
import com.zero624.smpcore.guild.GuildGui;
import com.zero624.smpcore.guild.GuildService;
import com.zero624.smpcore.order.OrderGui;
import com.zero624.smpcore.order.OrderService;
import com.zero624.smpcore.quest.QuestGui;
import com.zero624.smpcore.quest.QuestService;
import com.zero624.smpcore.shop.DynamicShopService;
import com.zero624.smpcore.shop.ShopCategory;
import com.zero624.smpcore.shop.ShopGui;
import com.zero624.smpcore.shop.ShopItemDef;
import com.zero624.smpcore.stock.StockDef;
import com.zero624.smpcore.stock.StockGui;
import com.zero624.smpcore.stock.StockProductMode;
import com.zero624.smpcore.stock.StockService;
import com.zero624.smpcore.util.GuiStyle;
import com.zero624.smpcore.util.NotificationPrefService;
import com.zero624.smpcore.util.SoundHelper;
import com.zero624.smpcore.util.XpHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Map;

public class MainMenuGui extends SimpleGui {
    private static final long CONFIRM_DEBOUNCE_MS = 350L;

    private final SmpConfig config;
    private final EconomyService economy;
    private final DynamicShopService shop;
    private final ChallengeService challenges;
    private final CodexService codex;
    private final StockService stocks;
    private final AuctionService auction;
    private final CosmeticService cosmetics;
    private final ServerGoalService serverGoals;
    private final QuestService quests;
    private final GuildService guilds;

    private boolean titleInitialized = false;
    private long sellAllConfirmArmedAtMs = 0L;
    private long sellAllConfirmUntilMs = 0L;
    private int sellAllPreviewItems = 0;
    private long sellAllPreviewGold = 0L;
    private long cachedBalance = 0L;
    private long cachedStockVal = 0L;
    private int cachedClaimableMilestones = 0;
    private int cachedExpiredAuctions = 0;
    private int cachedClaimableQuests = 0;
    private int tickCounter = 0;

    public static void openFor(ServerPlayer player) {
        if (player == null || !player.isAlive() || player.isRemoved() || player.isSpectator()) return;
        new MainMenuGui(
                player,
                SmpCoreMod.getConfig(),
                SmpCoreMod.getEconomy(),
                SmpCoreMod.getShop(),
                SmpCoreMod.getChallenges(),
                SmpCoreMod.getCodex(),
                SmpCoreMod.getStocks(),
                SmpCoreMod.getAuction(),
                SmpCoreMod.getCosmetics(),
                SmpCoreMod.getServerGoals(),
                SmpCoreMod.getQuests(),
                SmpCoreMod.getGuilds()
        ).open();
    }

    public MainMenuGui(
            ServerPlayer player,
            SmpConfig config,
            EconomyService economy,
            DynamicShopService shop,
            ChallengeService challenges,
            CodexService codex,
            StockService stocks,
            AuctionService auction,
            CosmeticService cosmetics,
            ServerGoalService serverGoals,
            QuestService quests,
            GuildService guilds
    ) {
        super(MenuType.GENERIC_9x5, player, false);
        this.config = config;
        this.economy = economy;
        this.shop = shop;
        this.challenges = challenges;
        this.codex = codex;
        this.stocks = stocks;
        this.auction = auction;
        this.cosmetics = cosmetics;
        this.serverGoals = serverGoals;
        this.quests = quests;
        this.guilds = guilds;
        refreshDbCache();
        refreshUi();
    }

    private void refreshDbCache() {
        this.cachedBalance = economy.getBalance(player.getUUID());
        this.cachedStockVal = computeTotalStockValue();
        this.cachedClaimableMilestones = codex.countClaimableMilestones(player.getUUID());
        this.cachedExpiredAuctions = auction.countExpiredPlayerListings(player.getUUID());
        this.cachedClaimableQuests = quests != null ? quests.countClaimable(player.getUUID()) : 0;
    }

    private static boolean isNormalClick(ClickType type) {
        return type == ClickType.MOUSE_LEFT
                || type == ClickType.MOUSE_RIGHT
                || type == ClickType.MOUSE_LEFT_SHIFT
                || type == ClickType.MOUSE_RIGHT_SHIFT;
    }

    @Override
    public boolean stillValid() {
        return player.isAlive() && !player.isRemoved();
    }

    @Override
    public boolean canSpectatorsClick() {
        return false;
    }

    @Override
    public boolean onAnyClick(int index, ClickType type, ContainerInput action) {
        if (!player.isAlive() || player.isRemoved()) {
            return false;
        }
        return super.onAnyClick(index, type, action);
    }

    @Override
    public void onTick() {
        tickCounter++;
        if (sellAllConfirmUntilMs > 0L && System.currentTimeMillis() > sellAllConfirmUntilMs) {
            sellAllConfirmUntilMs = 0L;
            sellAllConfirmArmedAtMs = 0L;
            updateSellAllSlot();
        }
        if (tickCounter % 60 == 0) {
            refreshDbCache();
            updateSummarySlots();
        }
        if (tickCounter % 20 == 0) {
            updateTimerSlots();
        }
    }

    private void updateSummarySlots() {
        int codexPct = codex.getCompletionPercent(player.getUUID());
        GuildService.GuildData myGuild = guilds != null ? guilds.getPlayerGuild(player.getUUID()) : null;
        String guildText = myGuild != null ? ("[" + myGuild.tag + "] " + myGuild.name) : "없음";

        this.setSlot(4, new GuiElementBuilder(Items.NETHER_STAR)
                .glow()
                .setName(Component.literal(player.getName().getString() + "님의 정보")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("보유 골드: " + config.formatMoney(cachedBalance)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("주식 평가액: " + config.formatMoney(cachedStockVal)).withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("소속 길드: " + guildText).withStyle(ChatFormatting.DARK_AQUA))
                .addLoreLine(Component.literal("도감 달성률: " + codexPct + "%").withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal("▶ 클릭하여 내 상세 프로필 보기 (/profile)").withStyle(ChatFormatting.WHITE))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    ProfileGui.openFor(player, player.getUUID(), player.getName().getString());
                }));

        GuiElementBuilder ahBtn = new GuiElementBuilder(Items.CHEST)
                .setName(Component.literal("유저 간 거래소").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("유저 매물 구매 및 내 물품 등록·회수 (/ah)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("GUI 등록 또는 /ah sell <가격>").withStyle(ChatFormatting.AQUA));
        if (cachedExpiredAuctions > 0) {
            ahBtn.glow();
            ahBtn.addLoreLine(Component.literal("⚠ 만료된 내 물품 " + cachedExpiredAuctions + "개 회수 대기!")
                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
        }
        ahBtn.addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new AuctionGui(player, auction, economy, config).open();
                });
        this.setSlot(15, ahBtn);

        GuiElementBuilder codexBtn = new GuiElementBuilder(Items.KNOWLEDGE_BOOK)
                .setName(Component.literal("서버 도감").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("현재 달성률: " + codexPct + "% (/codex)").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("25% / 50% / 100% 마일스톤 보상 수령").withStyle(ChatFormatting.GRAY));
        if (cachedClaimableMilestones > 0) {
            codexBtn.glow();
            codexBtn.addLoreLine(Component.literal("★ 수령 가능한 마일스톤 보상 " + cachedClaimableMilestones + "개!")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        }
        codexBtn.addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new CodexGui(player, codex, config).open();
                });
        this.setSlot(16, codexBtn);

        // Quests button (slot 19)
        if (quests != null) {
            GuiElementBuilder questBtn = new GuiElementBuilder(Items.WRITABLE_BOOK)
                    .setName(Component.literal("개인 퀘스트").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("순환 퀘스트 3종 (1~2시간) + 일일 퀘스트 3종 (/quest)").withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("일일 3종 올클리어 보너스: +" + config.formatMoney(config.questDailyAllClearBonus))
                            .withStyle(ChatFormatting.YELLOW));
            if (cachedClaimableQuests > 0) {
                questBtn.glow();
                questBtn.addLoreLine(Component.literal("★ 수령 가능한 퀘스트 보상 " + cachedClaimableQuests + "개!")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
            }
            questBtn.addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                    .setCallback(() -> {
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        new QuestGui(player, quests, economy, config).open();
                    });
            this.setSlot(19, questBtn);
        }

        // Guild button (slot 21)
        if (guilds != null) {
            GuiElementBuilder guildBtn = new GuiElementBuilder(myGuild != null ? Items.SHIELD : Items.PAPER)
                    .setName(Component.literal(myGuild != null ? ("내 길드: [" + myGuild.tag + "] " + myGuild.name) : "길드 시스템")
                            .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));
            if (myGuild != null) {
                guildBtn.glow();
                guildBtn.addLoreLine(Component.literal("Lv." + myGuild.level + " | 인원: " + guilds.getMemberCount(myGuild.id) + "/" + guilds.getMaxMembers(myGuild)
                        + "명 | 은행: " + config.formatMoney(myGuild.bankBalance)).withStyle(ChatFormatting.AQUA));
                guildBtn.addLoreLine(Component.literal("일일 미션·업그레이드·버프·공유 창고 (/guild, /gc)").withStyle(ChatFormatting.GRAY));
                if (guilds.isOverCap(myGuild)) {
                    guildBtn.addLoreLine(Component.literal("⚠ 정원 초과 페널티 적용 중!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
                }
            } else {
                guildBtn.addLoreLine(Component.literal("길드에 가입하거나 새 길드를 창설하세요! (/guild)").withStyle(ChatFormatting.GRAY));
                guildBtn.addLoreLine(Component.literal("확장형 공유 창고(최대 90칸) · 일일 미션 · 영구 혜택 · 길드 버프").withStyle(ChatFormatting.YELLOW));
            }
            guildBtn.addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                    .setCallback(() -> {
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        GuildGui.openFor(player, guilds, economy, config);
                    });
            this.setSlot(21, guildBtn);
        }
    }

    private void updateTimerSlots() {
        long shopSecs = shop.getSecondsUntilNextCycle();
        GuiElementBuilder shopBtn = new GuiElementBuilder(Items.EMERALD)
                .setName(Component.literal("변동 시세 상점").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("농사·낚시·광물·도축·전리품 판매 (/shop)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal(String.format("다음 시세 변동: %d분 %02d초", shopSecs / 60, shopSecs % 60))
                        .withStyle(ChatFormatting.AQUA));
        List<ShopItemDef> specs = shop.getSpecialties();
        if (!specs.isEmpty()) {
            shopBtn.addLoreLine(Component.literal("★ 오늘의 특산물 (탭별 1종):").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
            for (ShopItemDef spec : specs) {
                shopBtn.addLoreLine(Component.literal("  • [" + spec.category().displayName() + "] " + spec.displayName())
                        .withStyle(ChatFormatting.YELLOW));
            }
        }
        shopBtn.addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new ShopGui(player, shop, economy, config, ShopCategory.FARMING).open();
                });
        this.setSlot(10, shopBtn);

        long stockSecs = stocks.getSecondsUntilNextCycle();
        this.setSlot(14, new GuiElementBuilder(Items.CLOCK)
                .setName(Component.literal("SMP 주식 거래소").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("일반 / 인버스 / 레버리지 / 곱버스 (/stock)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal(String.format("다음 주가 갱신: %d분 %02d초", stockSecs / 60, stockSecs % 60))
                        .withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new StockGui(player, stocks, economy, config).open();
                }));

        updateServerGoalSlot();
        updateChallengeStatusSlot();
        updateMendSlot();
    }

    private void updateServerGoalSlot() {
        if (serverGoals == null) return;
        GuiElementBuilder btn = new GuiElementBuilder(Items.BEACON)
                .setName(Component.literal("서버 공동 목표").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        if (serverGoals.getPhase() == ServerGoalService.Phase.ACTIVE) {
            var g = serverGoals.getCurrentGoal();
            long cur = serverGoals.getCurrentAmount();
            long target = serverGoals.getTargetAmount();
            int pct = target > 0 ? (int) Math.min(100L, Math.round((cur * 100.0) / target)) : 0;
            btn.glow();
            btn.addLoreLine(Component.literal("진행 중: " + g.title() + " (" + pct + "%)").withStyle(ChatFormatting.YELLOW));
            btn.addLoreLine(Component.literal(String.format("현황: %,d / %,d%s (/goal)", cur, target, g.unit())).withStyle(ChatFormatting.AQUA));
        } else {
            long secs = serverGoals.getCooldownSecondsRemaining();
            btn.addLoreLine(Component.literal(String.format("다음 목표 대기: %d시간 %02d분", secs / 3600, (secs % 3600) / 60))
                    .withStyle(ChatFormatting.GRAY));
        }
        ServerBuffType buff = serverGoals.getActiveBuff();
        if (buff != null) {
            long bSecs = serverGoals.getBuffSecondsRemaining();
            btn.addLoreLine(Component.literal(String.format("✦ 버프 활성: %s (%d분 남음)", buff.title(), bSecs / 60))
                    .withStyle(buff.color(), ChatFormatting.BOLD));
        }
        btn.addLoreLine(Component.literal("▶ 클릭하여 참여 & 현황 보기").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new ServerGoalGui(player, serverGoals, economy, config).open();
                });
        this.setSlot(20, btn);
    }

    private void updateMendSlot() {
        int currentXp = XpHelper.getTotalXpPoints(player);
        double rate = XpMendingHandler.getDurabilityPerXp(config);
        XpMendingHandler.MendPreview preview = XpMendingHandler.preview(player, config);

        GuiElementBuilder btn = new GuiElementBuilder(Items.EXPERIENCE_BOTTLE)
                .setName(Component.literal("경험치 장비 수선").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(String.format("보유 경험치: %,d XP (Lv.%d)", currentXp, player.experienceLevel))
                        .withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("수선 비율: 1 XP당 내구도 " + XpMendingHandler.formatRate(rate) + " 복구")
                        .withStyle(ChatFormatting.GRAY));

        if (!config.xpMendingEnabled) {
            btn.addLoreLine(Component.literal("현재 비활성화됨").withStyle(ChatFormatting.RED));
        } else if (preview.repairableItems() > 0) {
            btn.addLoreLine(Component.literal(String.format("수선 가능 장비: %d개 (필요: %,d XP)",
                            preview.repairableItems(), preview.fullXpCost()))
                    .withStyle(ChatFormatting.YELLOW));
            if (preview.heldRepairable()) {
                btn.addLoreLine(Component.literal(String.format("▶ 좌클릭: 손에 든 장비 수선 (-%,d XP)", preview.heldFullXpCost()))
                        .withStyle(ChatFormatting.GREEN));
            } else {
                btn.addLoreLine(Component.literal("▶ 좌클릭: 손에 든 장비 수선 (/mend)")
                        .withStyle(ChatFormatting.GRAY));
            }
            btn.addLoreLine(Component.literal("▶ 우클릭 / Shift+클릭: 전체 수선 (/mend all)")
                    .withStyle(ChatFormatting.GOLD));
            if (currentXp > 0) {
                btn.glow();
            }
        } else {
            btn.addLoreLine(Component.literal("수선 가능한 손상 장비가 없습니다.").withStyle(ChatFormatting.GRAY));
            btn.addLoreLine(Component.literal("공중 쉬프트+우클릭 또는 /mend 로 즉시 수선!").withStyle(ChatFormatting.DARK_AQUA));
        }

        btn.setCallback(type -> {
            if (!isNormalClick(type)) return;
            boolean mendAll = type == ClickType.MOUSE_RIGHT
                    || type == ClickType.MOUSE_LEFT_SHIFT
                    || type == ClickType.MOUSE_RIGHT_SHIFT;
            if (mendAll) {
                XpMendingHandler.mendAllWithFeedback(player, config);
            } else {
                XpMendingHandler.mendHeldWithFeedback(player, config);
            }
            updateMendSlot();
        });
        this.setSlot(13, btn);
    }

    private void updateDynamicSlots() {
        updateSummarySlots();
        updateTimerSlots();
    }

    private void updateSellAllSlot() {
        boolean confirming = sellAllConfirmUntilMs > System.currentTimeMillis();
        boolean hotbarProtected = shop.isSellAllHotbarProtected(player.getUUID());
        GuiElementBuilder btn = new GuiElementBuilder(confirming ? Items.CONCRETE.lime() : Items.HOPPER)
                .setName(Component.literal(confirming ? "⚠ 한 번 더 클릭하여 일괄 판매 확정!" : "인벤토리 일괄 판매")
                        .withStyle(confirming ? ChatFormatting.GREEN : ChatFormatting.YELLOW, ChatFormatting.BOLD));
        if (confirming) {
            btn.addLoreLine(Component.literal("예상 판매: " + sellAllPreviewItems + "개 (+" + config.formatMoney(sellAllPreviewGold) + ")")
                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
            btn.addLoreLine(Component.literal(hotbarProtected
                    ? "핫바·보조손은 안전하게 보호됩니다! (5초 내 클릭)"
                    : "핫바·보조손의 상점 품목도 함께 판매됩니다! (5초 내 클릭)")
                    .withStyle(hotbarProtected ? ChatFormatting.AQUA : ChatFormatting.RED));
        } else {
            btn.addLoreLine(Component.literal(hotbarProtected
                    ? "가방(핫바·보조손 제외)의 상점 품목 일괄 판매 (/sellall)"
                    : "인벤토리 전체(핫바 포함) 상점 품목 일괄 판매 (/sellall)").withStyle(ChatFormatting.GRAY));
        }
        btn.addLoreLine(Component.literal("(특상품/황금 작물 배율 자동 적용 / 2회 클릭 확인)").withStyle(ChatFormatting.GOLD))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    long now = System.currentTimeMillis();
                    if (sellAllConfirmUntilMs <= now) {
                        DynamicShopService.SellResult preview = shop.estimateInventorySellAll(player);
                        if (preview.itemsSold() <= 0) {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                            boolean hasInHotbar = hotbarProtected && shop.estimateInventorySellAll(player, true).itemsSold() > 0;
                            player.sendSystemMessage(Component.literal(hasInHotbar
                                    ? "[상점] 가방에 판매할 품목이 없습니다. (핫바 품목은 보호됨 — /sellall all)"
                                    : "[상점] 판매할 수 있는 품목이 인벤토리에 없습니다.")
                                    .withStyle(ChatFormatting.RED));
                            return;
                        }
                        sellAllPreviewItems = preview.itemsSold();
                        sellAllPreviewGold = preview.totalEarned();
                        sellAllConfirmArmedAtMs = now;
                        sellAllConfirmUntilMs = now + 5000L;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
                        updateSellAllSlot();
                        return;
                    }
                    if (now - sellAllConfirmArmedAtMs < CONFIRM_DEBOUNCE_MS) {
                        return;
                    }
                    sellAllConfirmUntilMs = 0L;
                    sellAllConfirmArmedAtMs = 0L;
                    DynamicShopService.SellResult res = shop.sellAllFromInventory(player);
                    if (res.itemsSold() > 0) {
                        refreshDbCache();
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        player.sendSystemMessage(Component.literal("[상점] ")
                                .withStyle(ChatFormatting.GOLD)
                                .append(Component.literal("총 " + res.itemsSold() + "개 판매 완료! ")
                                        .withStyle(ChatFormatting.GRAY))
                                .append(Component.literal("+" + config.formatMoney(res.totalEarned()))
                                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
                        updateDynamicSlots();
                        updateSellAllSlot();
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[상점] 판매할 수 있는 품목이 인벤토리에 없습니다.")
                                .withStyle(ChatFormatting.RED));
                        updateSellAllSlot();
                    }
                });
        if (confirming) btn.glow();
        this.setSlot(11, btn);
    }

    private void updateNotificationSettingsSlot() {
        boolean chOn = challenges == null || !challenges.isMuted(player.getUUID());
        boolean stOn = stocks == null || !stocks.isNewsMuted(player.getUUID());
        boolean glOn = serverGoals == null || !serverGoals.isMuted(player.getUUID());
        boolean mkOn = !NotificationPrefService.isMuted(player.getUUID(), NotificationPrefService.MARKET_REFRESH);
        boolean gbOn = !NotificationPrefService.isMuted(player.getUUID(), NotificationPrefService.GUILD_BONUS);
        int onCount = (chOn ? 1 : 0) + (stOn ? 1 : 0) + (glOn ? 1 : 0) + (mkOn ? 1 : 0) + (gbOn ? 1 : 0);

        GuiElementBuilder btn = new GuiElementBuilder(onCount > 0 ? Items.BELL : Items.DYE.gray())
                .setName(Component.literal("알림 · 보스바 설정 (" + onCount + "/5 ON)")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("• 스턴트 챌린지: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(chOn ? "ON" : "OFF").withStyle(chOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("• 증시 속보 알림: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(stOn ? "ON" : "OFF").withStyle(stOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("• 공동 목표 보스바: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(glOn ? "ON" : "OFF").withStyle(glOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("• 시세 갱신 알림: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(mkOn ? "ON" : "OFF").withStyle(mkOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("• 길드 보너스 알림: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(gbOn ? "ON" : "OFF").withStyle(gbOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("▶ 클릭하여 통합 알림 설정 열기 (/notify)").withStyle(ChatFormatting.WHITE))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new NotificationSettingsGui(player, challenges, stocks, serverGoals).open();
                });
        if (onCount > 0) btn.glow();
        this.setSlot(24, btn);
    }

    private void updateChallengeStatusSlot() {
        ChallengeService.Phase chPhase = challenges.getPhase();
        ChallengeType chType = challenges.getCurrentType();
        String chStatus = (chPhase == ChallengeService.Phase.IDLE || chType == null)
                ? "현재 대기 중"
                : chType.title() + " (" + (challenges.getSecondsRemaining() / 60) + "분 " + (challenges.getSecondsRemaining() % 60) + "초)";
        this.setSlot(23, new GuiElementBuilder(Items.FIREWORK_ROCKET)
                .setName(Component.literal("스턴트 챌린지 현황").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("상태: " + chStatus).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("▶ 클릭하여 현재 TOP 3 & 내 기록 확인").withStyle(ChatFormatting.GRAY))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    this.close();
                    if (challenges.getPhase() == ChallengeService.Phase.IDLE || challenges.getCurrentType() == null) {
                        player.sendSystemMessage(Component.literal("[챌린지] 현재 진행 중인 스턴트 챌린지가 없습니다.")
                                .withStyle(ChatFormatting.GRAY));
                    } else {
                        ChallengeType t = challenges.getCurrentType();
                        long secs = challenges.getSecondsRemaining();
                        player.sendSystemMessage(Component.literal("[챌린지] " + t.title()
                                + " (남은 시간: " + (secs / 60) + "분 " + (secs % 60) + "초)")
                                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
                        player.sendSystemMessage(Component.literal("규칙: " + challenges.buildDetailedRule())
                                .withStyle(ChatFormatting.WHITE));
                        var top3 = challenges.getCurrentTopScores(3);
                        for (int i = 0; i < top3.size(); i++) {
                            var entry = top3.get(i);
                            player.sendSystemMessage(Component.literal((i + 1) + "위. "
                                    + challenges.getParticipantName(entry.getKey()) + " - "
                                    + String.format("%.1f%s", challenges.formatDisplayScore(entry.getValue()), t.unit()))
                                    .withStyle(ChatFormatting.YELLOW));
                        }
                        String myText = challenges.hasPlayerScore(player.getUUID())
                                ? String.format("%.1f%s", challenges.formatDisplayScore(challenges.getPlayerScore(player.getUUID())), t.unit())
                                : "기록 없음";
                        player.sendSystemMessage(Component.literal("내 현재 기록: " + myText)
                                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
                    }
                }));
    }

    private void refreshUi() {
        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(GuiStyle.title("SMP 서버 통합 메뉴", ChatFormatting.DARK_AQUA));
        }

        for (int i = 0; i < 45; i++) {
            this.clearSlot(i);
        }

        GuiStyle.fillHeaderAndFooter(this, 5);

        updateDynamicSlots();
        updateSellAllSlot();
        updateNotificationSettingsSlot();

        // Close button (slot 8)
        this.setSlot(8, GuiStyle.closeButton(this));

        // Enchant Shop (slot 12)
        this.setSlot(12, new GuiElementBuilder(Items.ENCHANTED_BOOK)
                .glow()
                .setName(Component.literal("인챈트 강화소").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("바닐라 2배 초월 & 특수 인챈트 (/enhance)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("실패 시 장비 파괴 없음!").withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new EnchantShopGui(player, economy, config).open();
                }));

        // Cosmetics Shop (slot 22)
        if (cosmetics != null) {
            this.setSlot(22, new GuiElementBuilder(Items.DYE.magenta())
                    .glow()
                    .setName(Component.literal("✦ 치장 상점 (색상·트레일)").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("RGB 그라데이션 닉네임 색상, 파티클 트레일 (/cosmetic)").withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("일반 10만G ~ 특수 500만G (5계급)").withStyle(ChatFormatting.GOLD))
                    .addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                    .setCallback(type -> {
                        if (!GuiStyle.isNormalClick(type)) return;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        new CosmeticGui(player, cosmetics, economy, config).open();
                    }));
        }

        // Custom Enchant Toggle (slot 25)
        this.setSlot(25, new GuiElementBuilder(Items.LEVER)
                .setName(Component.literal("특수 인챈트 ON / OFF").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("특수 인챈트(3x3 채광·에테르 부스트 등) 효과 토글 (/enhance toggle)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("▶ 클릭하여 설정 GUI 열기").withStyle(ChatFormatting.WHITE))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new CustomEnchantToggleGui(player).open();
                }));

        // Row 3: Buy Orders + Rankings (slots 28, 30, 32, 34)
        OrderService orders = SmpCoreMod.getOrders();
        if (orders != null) {
            int activeOrders = orders.countActiveOrders();
            int unclaimedTypes = orders.countClaimItemTypes(player.getUUID());
            GuiElementBuilder orderBtn = new GuiElementBuilder(unclaimedTypes > 0 ? Items.CHEST_MINECART : Items.WRITABLE_BOOK)
                    .setName(Component.literal("구매 의뢰 게시판 (/order)")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("원하는 아이템을 예치금으로 의뢰하거나 부분 납품으로 수익 창출!").withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("현재 활성 의뢰: " + activeOrders + "건 | 판매 수수료 0%").withStyle(ChatFormatting.AQUA));
            if (unclaimedTypes > 0) {
                orderBtn.glow();
                orderBtn.addLoreLine(Component.literal("★ 수령함에 도착한 아이템 " + unclaimedTypes + "종!").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
            }
            orderBtn.addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                    .setCallback(type -> {
                        if (!GuiStyle.isNormalClick(type)) return;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        new OrderGui(player, orders, economy, config).open();
                    });
            this.setSlot(28, orderBtn);
        }

        this.setSlot(30, new GuiElementBuilder(Items.GOLD_BLOCK)
                .setName(Component.literal("부자 랭킹 TOP 10").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("서버 총자산(현금+주식) 순위 확인 (/baltop)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("▶ 클릭하여 채팅에 표시").withStyle(ChatFormatting.WHITE))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    this.close();
                    List<EconomyCommands.NetWorthEntry> top = EconomyCommands.computeTopNetWorth(economy, stocks, 10);
                    player.sendSystemMessage(Component.literal("─── ★ [부자 랭킹 TOP 10 (현금+주식)] ───")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
                    int rank = 1;
                    for (EconomyCommands.NetWorthEntry e : top) {
                        player.sendSystemMessage(Component.literal((rank++) + "위. ")
                                .withStyle(ChatFormatting.YELLOW)
                                .append(Component.literal(e.name() + " ").withStyle(ChatFormatting.WHITE))
                                .append(Component.literal("- " + config.formatMoney(e.total()))
                                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                                .append(Component.literal(" (현금 " + config.formatMoney(e.cash())
                                        + " + 주식 " + config.formatMoney(e.stockValue()) + ")")
                                        .withStyle(ChatFormatting.GRAY)));
                    }
                }));

        this.setSlot(32, new GuiElementBuilder(Items.DIAMOND)
                .setName(Component.literal("챌린지 랭킹 TOP 10").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("스턴트 챌린지 포인트 순위 확인 (/challenge top)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("▶ 클릭하여 채팅에 표시").withStyle(ChatFormatting.WHITE))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    this.close();
                    List<ChallengeService.RankingEntry> top = challenges.getTopRankings(10);
                    player.sendSystemMessage(Component.literal("─── ★ [챌린지 포인트 랭킹 TOP 10] ───")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
                    int rank = 1;
                    for (ChallengeService.RankingEntry e : top) {
                        player.sendSystemMessage(Component.literal((rank++) + "위. ")
                                .withStyle(ChatFormatting.YELLOW)
                                .append(Component.literal(e.name() + " ").withStyle(ChatFormatting.WHITE))
                                .append(Component.literal(e.totalPoints() + "pt (우승 " + e.wins() + "회)")
                                        .withStyle(ChatFormatting.AQUA)));
                    }
                }));

        if (guilds != null) {
            this.setSlot(34, new GuiElementBuilder(Items.EMERALD_BLOCK)
                    .setName(Component.literal("길드 랭킹 TOP 10").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("레벨·XP·은행 기준 상위 길드 순위 확인 (/guild top)").withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("▶ 클릭하여 채팅에 표시").withStyle(ChatFormatting.WHITE))
                    .setCallback(type -> {
                        if (!GuiStyle.isNormalClick(type)) return;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        this.close();
                        List<GuildService.GuildData> top = guilds.getAllGuildsSorted();
                        player.sendSystemMessage(Component.literal("─── ★ [길드 랭킹 TOP 10] ───")
                                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
                        int limit = Math.min(10, top.size());
                        if (limit == 0) {
                            player.sendSystemMessage(Component.literal("아직 창설된 길드가 없습니다.").withStyle(ChatFormatting.GRAY));
                        }
                        for (int i = 0; i < limit; i++) {
                            GuildService.GuildData g = top.get(i);
                            player.sendSystemMessage(Component.literal((i + 1) + "위. ")
                                    .withStyle(ChatFormatting.YELLOW)
                                    .append(Component.literal("[" + g.tag + "] ")
                                            .withStyle(g.tagColor.formatting(), ChatFormatting.BOLD))
                                    .append(Component.literal(g.name + " ")
                                            .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
                                    .append(Component.literal(String.format("Lv.%d (%,d XP) ", g.level, g.xp))
                                            .withStyle(ChatFormatting.AQUA))
                                    .append(Component.literal("| " + guilds.getMemberCount(g.id) + "/" + guilds.getMaxMembers(g) + "명 | 은행 "
                                            + config.formatMoney(g.bankBalance)).withStyle(ChatFormatting.GRAY)));
                        }
                    }));
        }
    }

    private long computeTotalStockValue() {
        Map<String, StockService.Holding> holdings = stocks.getHoldings(player.getUUID());
        long total = 0L;
        for (StockDef def : stocks.getCatalog()) {
            for (StockProductMode m : StockProductMode.values()) {
                StockService.Holding h = holdings.get(m.symbolFor(def.symbol()));
                if (h != null && h.shares() > 0) {
                    try {
                        total = Math.addExact(total,
                                Math.multiplyExact(stocks.getState(def, m).currentPrice(), h.shares()));
                    } catch (ArithmeticException e) {
                        return Long.MAX_VALUE;
                    }
                }
            }
        }
        return total;
    }
}
