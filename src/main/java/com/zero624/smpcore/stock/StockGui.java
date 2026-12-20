package com.zero624.smpcore.stock;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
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

public class StockGui extends SimpleGui {
    private final StockService stocks;
    private final EconomyService economy;
    private final SmpConfig config;
    private StockProductMode currentMode = StockProductMode.NORMAL;
    private boolean allInBuyMode = false;

    public StockGui(ServerPlayer player, StockService stocks, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x4, player, false);
        this.stocks = stocks;
        this.economy = economy;
        this.config = config;
        refreshUi();
    }

    private void refreshUi() {
        this.setTitle(Component.literal("SMP 주식 거래소 [" + currentMode.label() + "] (수수료 "
                + Math.round(config.stockSellFeeRate * 100) + "%)")
                .withStyle(ChatFormatting.DARK_BLUE, ChatFormatting.BOLD));

        for (int i = 0; i < 36; i++) {
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.blue())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(27 + i, filler);
        }

        // Mode tabs (slots 1, 2, 3, 4)
        StockProductMode[] modes = StockProductMode.values();
        for (int i = 0; i < modes.length; i++) {
            StockProductMode mode = modes[i];
            boolean selected = (mode == currentMode);
            GuiElementBuilder tab = new GuiElementBuilder(mode.icon())
                    .setName(Component.literal((selected ? "▶ " : "") + mode.label())
                            .withStyle(mode.color(), selected ? ChatFormatting.BOLD : ChatFormatting.RESET))
                    .addLoreLine(Component.literal(mode.description()).withStyle(ChatFormatting.GRAY))
                    .setCallback(() -> {
                        if (this.currentMode != mode) {
                            this.currentMode = mode;
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                            refreshUi();
                        }
                    });
            if (selected) tab.glow();
            this.setSlot(1 + i, tab);
        }

        long balance = economy.getBalance(player.getUUID());
        long secs = stocks.getSecondsUntilNextCycle();
        Map<String, StockService.Holding> holdings = stocks.getHoldings(player.getUUID());

        long totalStockValue = 0L;
        for (StockDef def : stocks.getCatalog()) {
            for (StockProductMode m : StockProductMode.values()) {
                StockService.Holding h = holdings.get(m.symbolFor(def.symbol()));
                if (h != null && h.shares() > 0) {
                    totalStockValue += stocks.getState(def, m).currentPrice() * h.shares();
                }
            }
        }

        // Portfolio summary (slot 6)
        this.setSlot(6, new GuiElementBuilder(Items.GOLD_INGOT)
                .setName(Component.literal("내 투자 현황").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("현금 잔액: " + config.formatMoney(balance)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("전체 주식 평가액: " + config.formatMoney(totalStockValue)).withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal(String.format("다음 주가 갱신: %d분 %02d초", secs / 60, secs % 60)).withStyle(ChatFormatting.GRAY)));

        // All-in Buy Toggle button (slot 7)
        GuiElementBuilder allInBtn = new GuiElementBuilder(allInBuyMode ? Items.EMERALD_BLOCK : Items.CONCRETE.gray())
                .setName(Component.literal("풀매수 모드: " + (allInBuyMode ? "ON" : "OFF"))
                        .withStyle(allInBuyMode ? ChatFormatting.GREEN : ChatFormatting.GRAY, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(allInBuyMode
                        ? "좌클릭 시 보유 골드로 최대 수량 즉시 매수!"
                        : "켜면 좌클릭 한 번에 전액 매수할 수 있습니다.")
                        .withStyle(allInBuyMode ? ChatFormatting.YELLOW : ChatFormatting.DARK_GRAY))
                .setCallback(() -> {
                    allInBuyMode = !allInBuyMode;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, allInBuyMode ? 1.3f : 0.8f);
                    refreshUi();
                });
        if (allInBuyMode) allInBtn.glow();
        this.setSlot(7, allInBtn);

        // Close button (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        // Stock cards (slots 10..12, 14..16)
        List<StockDef> list = stocks.getCatalog();
        int[] slots = {10, 11, 12, 14, 15, 16};
        for (int i = 0; i < list.size() && i < slots.length; i++) {
            StockDef def = list.get(i);
            String sym = currentMode.symbolFor(def.symbol());
            StockService.StockState st = stocks.getState(def, currentMode);
            StockService.StockState baseSt = stocks.getState(def, StockProductMode.NORMAL);
            StockService.Holding h = holdings.get(sym);
            double pct = st.changePercent();

            String displayName = def.name() + (currentMode == StockProductMode.NORMAL ? "" : " " + currentMode.label());
            GuiElementBuilder el = new GuiElementBuilder(def.icon())
                    .setName(Component.literal("[" + sym + "] " + displayName)
                            .withStyle(currentMode.color(), ChatFormatting.BOLD))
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
                el.addLoreLine(Component.literal("보유 수량: " + h.shares() + "주 (평단 " + config.formatMoney(h.avgBuyPrice()) + ")")
                        .withStyle(ChatFormatting.AQUA));
                el.addLoreLine(Component.literal(String.format("평가 수익률: %+.1f%%", pnlPct))
                        .withStyle(pnlPct >= 0 ? ChatFormatting.GREEN : ChatFormatting.RED));
            } else {
                el.addLoreLine(Component.literal("보유 수량: 0주").withStyle(ChatFormatting.DARK_GRAY));
            }

            el.addLoreLine(Component.empty());
            el.addLoreLine(Component.literal(allInBuyMode
                    ? "좌클릭: ★ 풀매수 (보유 골드 최대 수량)"
                    : "좌클릭: 1주 매수 | Shift+좌클릭: 10주 매수")
                    .withStyle(allInBuyMode ? ChatFormatting.GOLD : ChatFormatting.GREEN));
            el.addLoreLine(Component.literal("우클릭: 1주 매도 | Shift+우클릭: 전량 매도").withStyle(ChatFormatting.RED));

            StockProductMode selectedMode = currentMode;
            el.setCallback(type -> {
                if (type.isLeft) {
                    int qty;
                    if (allInBuyMode) {
                        long unitPrice = Math.max(1L, st.currentPrice());
                        long curBal = economy.getBalance(player.getUUID());
                        qty = (int) Math.min(Integer.MAX_VALUE, curBal / unitPrice);
                        if (qty <= 0) {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[주식] 1주도 매수할 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
                            return;
                        }
                    } else {
                        qty = type.shift ? 10 : 1;
                    }
                    if (stocks.buyShares(player, def, selectedMode, qty)) {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
                        player.sendSystemMessage(Component.literal("[주식] " + displayName + " " + qty + "주 매수 완료! (-"
                                + config.formatMoney(st.currentPrice() * qty) + ")").withStyle(ChatFormatting.GREEN));
                        refreshUi();
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[주식] 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
                    }
                } else if (type.isRight) {
                    int qty = type.shift ? Integer.MAX_VALUE : 1;
                    StockService.SellStockResult res = stocks.sellShares(player, def, selectedMode, qty);
                    if (res.sharesSold() > 0) {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 0.9f);
                        player.sendSystemMessage(Component.literal("[주식] " + displayName + " " + res.sharesSold() + "주 매도 → +"
                                + config.formatMoney(res.netAmount()) + " (수수료 " + config.formatMoney(res.feeBurned()) + " 소각)")
                                .withStyle(ChatFormatting.YELLOW));
                        refreshUi();
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                    }
                }
            });

            this.setSlot(slots[i], el);
        }
    }
}
