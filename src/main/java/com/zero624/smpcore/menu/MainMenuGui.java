package com.zero624.smpcore.menu;

import com.zero624.smpcore.auction.AuctionGui;
import com.zero624.smpcore.auction.AuctionService;
import com.zero624.smpcore.challenge.ChallengeService;
import com.zero624.smpcore.challenge.ChallengeType;
import com.zero624.smpcore.codex.CodexGui;
import com.zero624.smpcore.codex.CodexService;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyCommands;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.enchant.CustomEnchantToggleGui;
import com.zero624.smpcore.enchant.EnchantShopGui;
import com.zero624.smpcore.shop.DynamicShopService;
import com.zero624.smpcore.shop.ShopCategory;
import com.zero624.smpcore.shop.ShopGui;
import com.zero624.smpcore.stock.StockDef;
import com.zero624.smpcore.stock.StockGui;
import com.zero624.smpcore.stock.StockProductMode;
import com.zero624.smpcore.stock.StockService;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Map;

public class MainMenuGui extends SimpleGui {
    private final SmpConfig config;
    private final EconomyService economy;
    private final DynamicShopService shop;
    private final ChallengeService challenges;
    private final CodexService codex;
    private final StockService stocks;
    private final AuctionService auction;

    public MainMenuGui(
            ServerPlayer player,
            SmpConfig config,
            EconomyService economy,
            DynamicShopService shop,
            ChallengeService challenges,
            CodexService codex,
            StockService stocks,
            AuctionService auction
    ) {
        super(MenuType.GENERIC_9x4, player, false);
        this.config = config;
        this.economy = economy;
        this.shop = shop;
        this.challenges = challenges;
        this.codex = codex;
        this.stocks = stocks;
        this.auction = auction;
        refreshUi();
    }

    private void refreshUi() {
        this.setTitle(Component.literal("★ SMP 서버 통합 메뉴 ★")
                .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));

        for (int i = 0; i < 36; i++) {
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.black())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(27 + i, filler);
        }

        // Player summary (slot 4)
        long balance = economy.getBalance(player.getUUID());
        long stockVal = computeTotalStockValue();
        int codexPct = codex.getCompletionPercent(player.getUUID());
        this.setSlot(4, new GuiElementBuilder(Items.NETHER_STAR)
                .glow()
                .setName(Component.literal(player.getName().getString() + "님의 정보")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("보유 골드: " + config.formatMoney(balance)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("주식 평가액: " + config.formatMoney(stockVal)).withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("도감 달성률: " + codexPct + "%").withStyle(ChatFormatting.GREEN)));

        // Close button (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        // Row 2: Main interactive systems (slots 10, 11, 12, 14, 15, 16)
        long shopSecs = shop.getSecondsUntilNextCycle();
        this.setSlot(10, new GuiElementBuilder(Items.EMERALD)
                .setName(Component.literal("변동 시세 상점").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("농사·낚시·광물·전리품 판매 (/shop)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal(String.format("다음 시세 변동: %d분 %02d초", shopSecs / 60, shopSecs % 60))
                        .withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new ShopGui(player, shop, economy, config, ShopCategory.FARMING).open();
                }));

        this.setSlot(11, new GuiElementBuilder(Items.HOPPER)
                .setName(Component.literal("인벤토리 일괄 판매").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("상점 품목 전체를 한 번에 판매 (/sellall)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("(특상품/황금 작물 배율 자동 적용)").withStyle(ChatFormatting.GOLD))
                .addLoreLine(Component.literal("▶ 클릭하여 즉시 판매").withStyle(ChatFormatting.GREEN))
                .setCallback(() -> {
                    DynamicShopService.SellResult res = shop.sellAllFromInventory(player);
                    if (res.itemsSold() > 0) {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        player.sendSystemMessage(Component.literal("[상점] ")
                                .withStyle(ChatFormatting.GOLD)
                                .append(Component.literal("총 " + res.itemsSold() + "개 판매 완료! ")
                                        .withStyle(ChatFormatting.GRAY))
                                .append(Component.literal("+" + config.formatMoney(res.totalEarned()))
                                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
                        refreshUi();
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[상점] 판매할 수 있는 품목이 인벤토리에 없습니다.")
                                .withStyle(ChatFormatting.RED));
                    }
                }));

        this.setSlot(12, new GuiElementBuilder(Items.ENCHANTED_BOOK)
                .glow()
                .setName(Component.literal("인챈트 강화소").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("바닐라 2배 초월 & 특수 인챈트 (/enhance)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("실패 시 장비 파괴 없음!").withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new EnchantShopGui(player, economy, config).open();
                }));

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

        this.setSlot(15, new GuiElementBuilder(Items.CHEST)
                .setName(Component.literal("유저 간 거래소").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("유저 매물 구매 및 내 물품 회수 (/ah)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("등록: 손에 들고 /ah sell <가격>").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new AuctionGui(player, auction, economy, config).open();
                }));

        this.setSlot(16, new GuiElementBuilder(Items.KNOWLEDGE_BOOK)
                .setName(Component.literal("서버 도감").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("현재 달성률: " + codexPct + "% (/codex)").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("25% / 50% / 100% 마일스톤 보상 수령").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("▶ 클릭하여 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new CodexGui(player, codex, config).open();
                }));

        // Row 3: Quick actions & rankings (slots 20, 21, 23, 24)
        ChallengeService.Phase chPhase = challenges.getPhase();
        ChallengeType chType = challenges.getCurrentType();
        String chStatus = (chPhase == ChallengeService.Phase.IDLE || chType == null)
                ? "현재 대기 중"
                : chType.title() + " (" + (challenges.getSecondsRemaining() / 60) + "분 " + (challenges.getSecondsRemaining() % 60) + "초)";
        this.setSlot(20, new GuiElementBuilder(Items.FIREWORK_ROCKET)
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

        this.setSlot(21, new GuiElementBuilder(Items.BELL)
                .setName(Component.literal("챌린지 알림 ON / OFF").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("보스바 및 채팅 알림 숨김 토글 (/challenge mute)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("▶ 클릭하여 전환").withStyle(ChatFormatting.WHITE))
                .setCallback(() -> {
                    boolean muted = challenges.toggleMute(player);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, muted ? 0.8f : 1.2f);
                    player.sendSystemMessage(Component.literal(muted
                            ? "[챌린지] 알림 및 보스바를 숨겼습니다."
                            : "[챌린지] 알림 및 보스바를 다시 표시합니다.")
                            .withStyle(muted ? ChatFormatting.GRAY : ChatFormatting.GREEN));
                }));

        this.setSlot(22, new GuiElementBuilder(Items.LEVER)
                .setName(Component.literal("특수 인챈트 ON / OFF").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("3x3 채광·자동 제련·자동 재파종 효과 토글 (/enhance toggle)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("▶ 클릭하여 설정 GUI 열기").withStyle(ChatFormatting.WHITE))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new CustomEnchantToggleGui(player).open();
                }));

        this.setSlot(23, new GuiElementBuilder(Items.GOLD_BLOCK)
                .setName(Component.literal("부자 랭킹 TOP 10").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("서버 총자산(현금+주식) 순위 확인 (/baltop)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("▶ 클릭하여 채팅에 표시").withStyle(ChatFormatting.WHITE))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    this.close();
                    List<EconomyCommands.NetWorthEntry> top = EconomyCommands.computeTopNetWorth(economy, stocks, 10);
                    player.sendSystemMessage(Component.literal("===== [ 부자 랭킹 TOP 10 (현금+주식) ] =====")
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

        this.setSlot(24, new GuiElementBuilder(Items.DIAMOND)
                .setName(Component.literal("챌린지 랭킹 TOP 10").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("스턴트 챌린지 포인트 순위 확인 (/challenge top)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("▶ 클릭하여 채팅에 표시").withStyle(ChatFormatting.WHITE))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    this.close();
                    List<ChallengeService.RankingEntry> top = challenges.getTopRankings(10);
                    player.sendSystemMessage(Component.literal("===== [ 챌린지 포인트 랭킹 TOP 10 ] =====")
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
    }

    private long computeTotalStockValue() {
        Map<String, StockService.Holding> holdings = stocks.getHoldings(player.getUUID());
        long total = 0L;
        for (StockDef def : stocks.getCatalog()) {
            for (StockProductMode m : StockProductMode.values()) {
                StockService.Holding h = holdings.get(m.symbolFor(def.symbol()));
                if (h != null && h.shares() > 0) {
                    total += stocks.getState(def, m).currentPrice() * h.shares();
                }
            }
        }
        return total;
    }
}
