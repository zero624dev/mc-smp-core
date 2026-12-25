package com.zero624.smpcore.stock;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.menu.MainMenuGui;
import com.zero624.smpcore.util.SoundHelper;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class StockGui extends SimpleGui {
    private static final long CONFIRM_WINDOW_MS = 5000L;
    private static final long CONFIRM_DEBOUNCE_MS = 350L;

    private final StockService stocks;
    private final EconomyService economy;
    private final SmpConfig config;
    private StockProductMode currentMode = StockProductMode.NORMAL;
    private boolean allInBuyMode = false;
    private boolean titleInitialized = false;
    private long lastMarketVersion;
    private long cachedBalance = 0L;
    private Map<String, StockService.Holding> cachedHoldings = Map.of();
    private int tickCounter = 0;
    private long lastTradeClickMs = 0L;
    private String confirmSellAllSymbol = null;
    private long confirmSellAllArmedAtMs = 0L;
    private long confirmSellAllUntilMs = 0L;

    public StockGui(ServerPlayer player, StockService stocks, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x4, player, false);
        this.stocks = stocks;
        this.economy = economy;
        this.config = config;
        this.lastMarketVersion = stocks.getMarketVersion();
        refreshCache();
        refreshUi(true);
    }

    private void refreshCache() {
        this.cachedBalance = economy.getBalance(player.getUUID());
        this.cachedHoldings = stocks.getHoldings(player.getUUID());
    }

    private static boolean isNormalClick(ClickType type) {
        return type == ClickType.MOUSE_LEFT
                || type == ClickType.MOUSE_RIGHT
                || type == ClickType.MOUSE_LEFT_SHIFT
                || type == ClickType.MOUSE_RIGHT_SHIFT;
    }

    private static String formatPercent(double pct) {
        if (Math.abs(pct - Math.rint(pct)) < 1e-6) {
            return String.format("%.0f%%", pct);
        }
        return String.format("%.1f%%", pct);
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

    private void clearSellAllConfirm() {
        confirmSellAllSymbol = null;
        confirmSellAllArmedAtMs = 0L;
        confirmSellAllUntilMs = 0L;
    }

    @Override
    public void onTick() {
        tickCounter++;
        if (confirmSellAllSymbol != null && System.currentTimeMillis() > confirmSellAllUntilMs) {
            clearSellAllConfirm();
            refreshUi(false);
            return;
        }
        long currentVer = stocks.getMarketVersion();
        if (currentVer != lastMarketVersion) {
            lastMarketVersion = currentVer;
            clearSellAllConfirm();
            refreshCache();
            refreshUi(false);
            return;
        }
        if (tickCounter % 60 == 0) {
            refreshCache();
        }
        if (tickCounter % 20 == 0) {
            updatePortfolioSlot(cachedHoldings);
        }
    }

    private void updateNewsMuteSlot() {
        boolean muted = stocks.isNewsMuted(player.getUUID());
        GuiElementBuilder muteBtn = new GuiElementBuilder(muted ? Items.DYE.gray() : Items.BELL)
                .setName(Component.literal("증시 속보 알림: ")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                        .append(Component.literal(muted ? "OFF" : "ON")
                                .withStyle(muted ? ChatFormatting.RED : ChatFormatting.GREEN, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal(muted
                        ? config.stockCycleMinutes + "분마다 출력되는 [증시 속보] 숨김 중 (/stock mute)"
                        : config.stockCycleMinutes + "분마다 출력되는 [증시 속보] 수신 중 (/stock mute)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal(muted ? "▶ 클릭하여 알림 켜기 (ON)" : "▶ 클릭하여 알림 끄기 (OFF)")
                        .withStyle(muted ? ChatFormatting.GREEN : ChatFormatting.RED))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    boolean nowMuted = stocks.toggleNewsMute(player);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowMuted ? 0.8f : 1.2f);
                    player.sendSystemMessage(Component.literal(nowMuted
                            ? "[주식] 증시 속보 알림을 숨겼습니다."
                            : "[주식] 증시 속보 알림을 다시 표시합니다.")
                            .withStyle(nowMuted ? ChatFormatting.GRAY : ChatFormatting.GREEN));
                    updateNewsMuteSlot();
                });
        if (!muted) muteBtn.glow();
        this.setSlot(5, muteBtn);
    }

    private void updatePortfolioSlot(Map<String, StockService.Holding> holdings) {
        long secs = stocks.getSecondsUntilNextCycle();
        long maxShares = Math.max(1L, config.stockMaxSharesPerSymbol);
        long totalStockValue = 0L;
        long totalCostBasis = 0L;
        List<Component> positionLines = new ArrayList<>();
        for (StockDef def : stocks.getCatalog()) {
            for (StockProductMode m : StockProductMode.values()) {
                String sym = m.symbolFor(def.symbol());
                StockService.Holding h = holdings.get(sym);
                if (h != null && h.shares() > 0) {
                    long curPrice = stocks.getState(def, m).currentPrice();
                    long posVal;
                    long posCost;
                    try {
                        posVal = Math.multiplyExact(curPrice, h.shares());
                        totalStockValue = Math.addExact(totalStockValue, posVal);
                    } catch (ArithmeticException e) {
                        posVal = Long.MAX_VALUE;
                        totalStockValue = Long.MAX_VALUE;
                    }
                    try {
                        posCost = Math.multiplyExact(h.avgBuyPrice(), h.shares());
                        totalCostBasis = Math.addExact(totalCostBasis, posCost);
                    } catch (ArithmeticException e) {
                        posCost = Long.MAX_VALUE;
                        totalCostBasis = Long.MAX_VALUE;
                    }
                    double pnlPct = h.avgBuyPrice() > 0
                            ? ((double) (curPrice - h.avgBuyPrice()) / h.avgBuyPrice()) * 100.0
                            : 0.0;
                    positionLines.add(Component.literal(String.format(" • [%s] %,d주 (%s, %+.1f%%)",
                                    sym, h.shares(), config.formatMoney(posVal), pnlPct))
                            .withStyle(pnlPct >= 0 ? ChatFormatting.GREEN : ChatFormatting.RED));
                }
            }
        }
        GuiElementBuilder portfolio = new GuiElementBuilder(Items.GOLD_INGOT)
                .setName(Component.literal("내 투자 현황").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("현금 잔액: " + config.formatMoney(cachedBalance)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("전체 주식 평가액: " + config.formatMoney(totalStockValue)).withStyle(ChatFormatting.AQUA));
        if (totalCostBasis > 0 && totalStockValue < Long.MAX_VALUE && totalCostBasis < Long.MAX_VALUE) {
            long pnl = totalStockValue - totalCostBasis;
            double totalPnlPct = ((double) pnl / totalCostBasis) * 100.0;
            String sign = pnl >= 0 ? "+" : "-";
            portfolio.addLoreLine(Component.literal(String.format("총 평가 손익: %s%s (%+.1f%%)",
                            sign, config.formatMoney(Math.abs(pnl)), totalPnlPct))
                    .withStyle(pnl >= 0 ? ChatFormatting.GREEN : ChatFormatting.RED));
        }
        portfolio.addLoreLine(Component.literal(String.format("다음 주가 갱신: %d분 %02d초", secs / 60, secs % 60)).withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("종목당 최대 보유: " + String.format("%,d주", maxShares)).withStyle(ChatFormatting.DARK_GRAY));
        if (!positionLines.isEmpty()) {
            portfolio.addLoreLine(Component.empty());
            portfolio.addLoreLine(Component.literal("보유 포지션 (" + positionLines.size() + "종):").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
            int limit = Math.min(6, positionLines.size());
            for (int i = 0; i < limit; i++) {
                portfolio.addLoreLine(positionLines.get(i));
            }
            if (positionLines.size() > limit) {
                portfolio.addLoreLine(Component.literal(" … 외 " + (positionLines.size() - limit) + "종").withStyle(ChatFormatting.DARK_GRAY));
            }
        }
        this.setSlot(6, portfolio);
    }

    private void refreshUi(boolean updateTitle) {
        for (int i = 0; i < 36; i++) {
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.blue())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(27 + i, filler);
        }

        Map<String, StockService.Holding> holdings = cachedHoldings;

        // Mode tabs (slots 1, 2, 3, 4) with held-position badge
        StockProductMode[] modes = StockProductMode.values();
        for (int i = 0; i < modes.length; i++) {
            StockProductMode mode = modes[i];
            boolean selected = (mode == currentMode);
            int heldInMode = 0;
            for (StockDef def : stocks.getCatalog()) {
                StockService.Holding h = holdings.get(mode.symbolFor(def.symbol()));
                if (h != null && h.shares() > 0) heldInMode++;
            }
            GuiElementBuilder tab = new GuiElementBuilder(mode.icon())
                    .setName(Component.literal((selected ? "▶ " : "") + mode.label()
                                    + (heldInMode > 0 ? " (" + heldInMode + ")" : ""))
                            .withStyle(style -> style.withColor(mode.color()).withBold(selected).withItalic(false)))
                    .addLoreLine(Component.literal(mode.description()).withStyle(ChatFormatting.GRAY));
            if (heldInMode > 0) {
                tab.addLoreLine(Component.literal("★ 보유 종목: " + heldInMode + "종").withStyle(ChatFormatting.AQUA));
            }
                    tab.setCallback(type -> {
                        if (!isNormalClick(type)) return;
                        if (this.currentMode != mode) {
                            this.currentMode = mode;
                            clearSellAllConfirm();
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                            refreshUi(true);
                        }
                    });
            if (selected) tab.glow();
            this.setSlot(1 + i, tab);
        }

        updateNewsMuteSlot();
        updatePortfolioSlot(holdings);

        // All-in Buy Toggle button (slot 7)
        GuiElementBuilder allInBtn = new GuiElementBuilder(allInBuyMode ? Items.EMERALD_BLOCK : Items.CONCRETE.gray())
                .setName(Component.literal("풀매수 모드: " + (allInBuyMode ? "ON" : "OFF"))
                        .withStyle(allInBuyMode ? ChatFormatting.GREEN : ChatFormatting.GRAY, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(allInBuyMode
                        ? "좌클릭 시 보유 골드로 최대 수량 즉시 매수!"
                        : "켜면 좌클릭 한 번에 전액 매수할 수 있습니다.")
                        .withStyle(allInBuyMode ? ChatFormatting.YELLOW : ChatFormatting.DARK_GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    allInBuyMode = !allInBuyMode;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, allInBuyMode ? 1.3f : 0.8f);
                    refreshUi(false);
                });
        if (allInBuyMode) allInBtn.glow();
        this.setSlot(7, allInBtn);

        // Close button (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(type -> {
                    if (isNormalClick(type)) this.close();
                }));

        // Stock cards (slots 10..12, 14..16)
        List<StockDef> list = stocks.getCatalog();
        int[] slots = {10, 11, 12, 14, 15, 16};
        long maxShares = Math.max(1L, config.stockMaxSharesPerSymbol);
        for (int i = 0; i < list.size() && i < slots.length; i++) {
            StockDef def = list.get(i);
            String sym = currentMode.symbolFor(def.symbol());
            StockService.StockState st = stocks.getState(def, currentMode);
            StockService.StockState baseSt = stocks.getState(def, StockProductMode.NORMAL);
            StockService.Holding h = holdings.get(sym);
            double pct = st.changePercent();

            String displayName = def.name() + (currentMode == StockProductMode.NORMAL ? "" : " " + currentMode.label());
            boolean confirmingSellAll = sym.equals(confirmSellAllSymbol)
                    && System.currentTimeMillis() <= confirmSellAllUntilMs
                    && h != null && h.shares() > 0;
            GuiElementBuilder el = new GuiElementBuilder(confirmingSellAll ? Items.CONCRETE.red() : def.icon())
                    .setName(confirmingSellAll
                            ? Component.literal("⚠ 한 번 더 Shift+우클릭하여 전량 매도!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
                            : Component.literal("[" + sym + "] " + displayName).withStyle(currentMode.color(), ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("현재 주가: " + config.formatMoney(st.currentPrice()))
                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));

            if (pct > 0.05) {
                el.addLoreLine(Component.literal(String.format("등락률: ▲ +%.1f%%", pct)).withStyle(ChatFormatting.GREEN));
            } else if (pct < -0.05) {
                el.addLoreLine(Component.literal(String.format("등락률: ▼ %.1f%%", pct)).withStyle(ChatFormatting.RED));
            } else {
                el.addLoreLine(Component.literal("등락률: ― 0.0%").withStyle(ChatFormatting.GRAY));
            }

            if (currentMode != StockProductMode.NORMAL) {
                el.addLoreLine(Component.literal(String.format("기초 종목(%s): %s (%+.1f%%)",
                        def.symbol(), config.formatMoney(baseSt.currentPrice()), baseSt.changePercent()))
                        .withStyle(ChatFormatting.GRAY));
            }
            el.addLoreLine(Component.literal("소식: " + st.lastNews()).withStyle(ChatFormatting.WHITE));
            el.addLoreLine(Component.empty());

            if (h != null && h.shares() > 0) {
                double pnlPct = h.avgBuyPrice() > 0
                        ? ((double) (st.currentPrice() - h.avgBuyPrice()) / h.avgBuyPrice()) * 100.0
                        : 0.0;
                el.glow();
                el.addLoreLine(Component.literal("보유 수량: " + String.format("%,d주", h.shares())
                        + " (평단 " + config.formatMoney(h.avgBuyPrice()) + ")")
                        .withStyle(ChatFormatting.AQUA));
                el.addLoreLine(Component.literal(String.format("평가 수익률: %+.1f%%", pnlPct))
                        .withStyle(pnlPct >= 0 ? ChatFormatting.GREEN : ChatFormatting.RED));
                if (currentMode == StockProductMode.NORMAL && config.stockDailyDividendRate > 0.0) {
                    long posVal;
                    try {
                        posVal = Math.multiplyExact(st.currentPrice(), h.shares());
                    } catch (ArithmeticException e) {
                        posVal = Long.MAX_VALUE;
                    }
                    String inv1Sym = StockProductMode.INVERSE_1X.symbolFor(def.symbol());
                    String inv2Sym = StockProductMode.INVERSE_2X.symbolFor(def.symbol());
                    StockService.Holding hInv1 = holdings.get(inv1Sym);
                    StockService.Holding hInv2 = holdings.get(inv2Sym);
                    long inv1Val = 0L;
                    if (hInv1 != null && hInv1.shares() > 0) {
                        try {
                            inv1Val = Math.multiplyExact(stocks.getCurrentPrice(inv1Sym), hInv1.shares());
                        } catch (ArithmeticException e) {
                            inv1Val = Long.MAX_VALUE;
                        }
                    }
                    long inv2Val = 0L;
                    if (hInv2 != null && hInv2.shares() > 0) {
                        try {
                            inv2Val = Math.multiplyExact(stocks.getCurrentPrice(inv2Sym), hInv2.shares());
                        } catch (ArithmeticException e) {
                            inv2Val = Long.MAX_VALUE;
                        }
                    }
                    long inv2Exp;
                    try {
                        inv2Exp = Math.multiplyExact(inv2Val, 2L);
                    } catch (ArithmeticException e) {
                        inv2Exp = Long.MAX_VALUE;
                    }
                    long hedgeExp;
                    try {
                        hedgeExp = Math.addExact(inv1Val, inv2Exp);
                    } catch (ArithmeticException e) {
                        hedgeExp = Long.MAX_VALUE;
                    }
                    long netLong = Math.max(0L, posVal - hedgeExp);
                    long estDiv = Math.round((double) netLong * Math.max(0.0, config.stockDailyDividendRate));
                    if (config.stockDailyDividendCap > 0L) {
                        estDiv = Math.min(estDiv, config.stockDailyDividendCap);
                    }
                    el.addLoreLine(Component.literal("예상 일일 배당금: +" + config.formatMoney(estDiv)
                            + (hedgeExp > 0 ? " (인버스 헤지 차감 반영)" : " (인버스 헤지분 제외)"))
                            .withStyle(estDiv > 0 ? ChatFormatting.GOLD : ChatFormatting.DARK_GRAY));
                }
            } else {
                el.addLoreLine(Component.literal("보유 수량: 0주").withStyle(ChatFormatting.DARK_GRAY));
            }

            el.addLoreLine(Component.empty());
            if (confirmingSellAll) {
                double feeRate = stocks.getSellFeeRate(currentMode);
                long grossEst;
                try {
                    grossEst = Math.multiplyExact(st.currentPrice(), h.shares());
                } catch (ArithmeticException e) {
                    grossEst = Long.MAX_VALUE;
                }
                long feeEst = grossEst == Long.MAX_VALUE ? 0L : Math.round(grossEst * feeRate);
                long netEst = grossEst == Long.MAX_VALUE ? Long.MAX_VALUE : Math.max(0L, grossEst - feeEst);
                el.addLoreLine(Component.literal(String.format("전량 매도: %,d주 → 예상 수령 +%s (수수료 %s)",
                                h.shares(), config.formatMoney(netEst), formatPercent(feeRate * 100.0)))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
                el.addLoreLine(Component.literal("⚠ 5초 내 Shift+우클릭으로 전량 매도 확정!")
                        .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
            } else {
                el.addLoreLine(Component.literal(allInBuyMode
                        ? "좌클릭: ★ 풀매수 (보유 골드 최대 수량)"
                        : "좌클릭: 1주 매수 | Shift+좌클릭: 10주 매수")
                        .withStyle(allInBuyMode ? ChatFormatting.GOLD : ChatFormatting.GREEN));
                el.addLoreLine(Component.literal("우클릭: 1주 매도 | Shift+우클릭: 전량 매도 (2회 확인)")
                        .withStyle(ChatFormatting.RED));
            }

            StockProductMode selectedMode = currentMode;
            el.setCallback(type -> {
                if (!isNormalClick(type)) return;
                long nowMs = System.currentTimeMillis();
                if (nowMs - lastTradeClickMs < 150L) {
                    return;
                }
                lastTradeClickMs = nowMs;
                // Always read LIVE state so an open GUI never trades on a stale price
                StockService.StockState liveSt = stocks.getState(def, selectedMode);
                if (type.isLeft) {
                    clearSellAllConfirm();
                    long qty;
                    if (allInBuyMode) {
                        long unitPrice = Math.max(1L, liveSt.currentPrice());
                        long curBal = economy.getBalance(player.getUUID());
                        StockService.Holding curH = stocks.getHoldings(player.getUUID()).get(sym);
                        long alreadyHeld = curH != null ? curH.shares() : 0L;
                        long capRoom = Math.max(0L, maxShares - alreadyHeld);
                        qty = Math.min(capRoom, curBal / unitPrice);
                        if (qty <= 0) {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal(capRoom <= 0
                                    ? "[주식] 종목당 최대 보유 한도(" + String.format("%,d주", maxShares) + ")에 도달했습니다."
                                    : "[주식] 1주도 매수할 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
                            return;
                        }
                    } else {
                        qty = type.shift ? 10L : 1L;
                    }
                    StockService.BuyStockResult res = stocks.buyShares(player, def, selectedMode, qty);
                    switch (res.status()) {
                        case SUCCESS -> {
                            if (allInBuyMode) {
                                allInBuyMode = false;
                            }
                            refreshCache();
                            SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
                            player.sendSystemMessage(Component.literal("[주식] " + displayName + " "
                                    + String.format("%,d주", res.sharesBought()) + " 매수 완료! (-"
                                    + config.formatMoney(res.totalCost()) + ")").withStyle(ChatFormatting.GREEN));
                            refreshUi(false);
                        }
                        case MAX_SHARES_EXCEEDED -> {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[주식] 종목당 최대 보유 한도("
                                    + String.format("%,d주", maxShares) + ")를 초과할 수 없습니다.")
                                    .withStyle(ChatFormatting.RED));
                        }
                        case INSUFFICIENT_FUNDS -> {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[주식] 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
                        }
                        case INVALID_AMOUNT -> {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[주식] 유효하지 않은 매수 수량입니다. (금액 오버플로우 또는 0 이하)")
                                    .withStyle(ChatFormatting.RED));
                        }
                    }
                } else if (type.isRight) {
                    if (type.shift) {
                        StockService.Holding liveH = stocks.getHoldings(player.getUUID()).get(sym);
                        if (liveH == null || liveH.shares() <= 0) {
                            clearSellAllConfirm();
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                            return;
                        }
                        if (liveH.shares() > 1) {
                            if (!sym.equals(confirmSellAllSymbol) || confirmSellAllUntilMs <= nowMs) {
                                confirmSellAllSymbol = sym;
                                confirmSellAllArmedAtMs = nowMs;
                                confirmSellAllUntilMs = nowMs + CONFIRM_WINDOW_MS;
                                SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
                                refreshUi(false);
                                return;
                            }
                            if (nowMs - confirmSellAllArmedAtMs < CONFIRM_DEBOUNCE_MS) {
                                return;
                            }
                        }
                    }
                    clearSellAllConfirm();
                    long qty = type.shift ? Long.MAX_VALUE : 1L;
                    StockService.SellStockResult res;
                    try {
                        res = stocks.sellShares(player, def, selectedMode, qty);
                    } catch (ArithmeticException e) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[주식] 계좌 잔액 한도 초과로 매도할 수 없습니다.")
                                .withStyle(ChatFormatting.RED));
                        return;
                    }
                    if (res.sharesSold() > 0) {
                        refreshCache();
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 0.9f);
                        player.sendSystemMessage(Component.literal("[주식] " + displayName + " "
                                + String.format("%,d주", res.sharesSold()) + " 매도 → +"
                                + config.formatMoney(res.netAmount()) + " (수수료 " + config.formatMoney(res.feeBurned()) + " 소각)")
                                .withStyle(ChatFormatting.YELLOW));
                        refreshUi(false);
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                    }
                }
            });

            this.setSlot(slots[i], el);
        }

        // Back to Main Menu (slot 27)
        this.setSlot(27, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("◀ 통합 메뉴로 돌아가기").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("/menu 메인 허브로 이동").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    MainMenuGui.openFor(player);
                }));

        // Update title AFTER populating slots so forceUpdateAll sends fresh slots without 1-tick flash
        if (updateTitle || !titleInitialized) {
            titleInitialized = true;
            double activeFee = stocks.getSellFeeRate(currentMode);
            this.setTitle(Component.literal("SMP 주식 거래소 [" + currentMode.label() + "] (수수료 "
                    + formatPercent(activeFee * 100.0) + ")")
                    .withStyle(ChatFormatting.DARK_BLUE, ChatFormatting.BOLD));
        }
    }
}
