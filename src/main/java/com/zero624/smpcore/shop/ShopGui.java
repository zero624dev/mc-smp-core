package com.zero624.smpcore.shop;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.item.SpecialItems;
import com.zero624.smpcore.util.GuiReturnRegistry;
import com.zero624.smpcore.util.GuiStyle;
import com.zero624.smpcore.util.SoundHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Items;

import java.util.List;

public class ShopGui extends SimpleGui {
    private static final long CONFIRM_WINDOW_MS = 5000L;
    private static final long CONFIRM_DEBOUNCE_MS = 350L;

    private final DynamicShopService shop;
    private final EconomyService economy;
    private final SmpConfig config;
    private final SimpleContainer sellBox;
    private final Runnable returnCallback;

    public enum TabMode { SELL_BOX, CATEGORY, SPECIAL, BUILDING_BLOCKS }

    private ShopCategory currentCategory;
    private TabMode currentTab;
    private boolean refreshing = false;
    private boolean titleInitialized = false;
    private long lastMarketVersion;
    private long sellAllConfirmArmedAtMs = 0L;
    private long sellAllConfirmUntilMs = 0L;
    private int sellAllPreviewItems = 0;
    private long sellAllPreviewGold = 0L;
    private long cachedBalance = 0L;
    private int tickCounter = 0;

    public ShopGui(ServerPlayer player, DynamicShopService shop, EconomyService economy, SmpConfig config, ShopCategory initialCategory) {
        this(player, shop, economy, config, initialCategory, TabMode.SELL_BOX);
    }

    public ShopGui(ServerPlayer player, DynamicShopService shop, EconomyService economy, SmpConfig config, ShopCategory initialCategory, TabMode initialTab) {
        super(MenuType.GENERIC_9x6, player, false);
        this.shop = shop;
        this.economy = economy;
        this.config = config;
        this.currentCategory = initialCategory;
        this.currentTab = initialTab != null ? initialTab : TabMode.SELL_BOX;
        this.lastMarketVersion = shop.getMarketVersion();
        this.cachedBalance = economy.getBalance(player.getUUID());
        this.sellBox = new SimpleContainer(27) {
            @Override
            public void setChanged() {
                super.setChanged();
                if (!refreshing && currentTab == TabMode.SELL_BOX) {
                    updateSellBoxSummaryButtons();
                }
            }
        };
        this.returnCallback = () -> GuiReturnRegistry.returnContainerToPlayer(player, sellBox);
        refreshUi(true);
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
    public void onOpen() {
        GuiReturnRegistry.track(player.getUUID(), returnCallback);
    }

    @Override
    public void onTick() {
        tickCounter++;

        // Clear expired 2-click Sell-All confirmation
        if (sellAllConfirmUntilMs > 0L && System.currentTimeMillis() > sellAllConfirmUntilMs) {
            sellAllConfirmUntilMs = 0L;
            sellAllConfirmArmedAtMs = 0L;
            updateSellAllButton();
        }

        // Immediately reflect live market cycle changes without resetting cursor/title
        long currentVer = shop.getMarketVersion();
        if (currentVer != lastMarketVersion) {
            lastMarketVersion = currentVer;
            cachedBalance = economy.getBalance(player.getUUID());
            if (currentTab == TabMode.SELL_BOX) {
                updateBalanceAndTimerSlot();
                updateSellBoxSummaryButtons();
            } else if (currentTab == TabMode.CATEGORY) {
                refreshUi(false);
            } else {
                updateBalanceAndTimerSlot();
            }
            return;
        }

        // Refresh countdown timer every second; query DB balance only every 3 seconds
        if (tickCounter % 60 == 0) {
            cachedBalance = economy.getBalance(player.getUUID());
        }
        if (tickCounter % 20 == 0) {
            updateBalanceAndTimerSlot();
        }
    }

    private void cleanupOnClose() {
        GuiReturnRegistry.untrack(player.getUUID(), returnCallback);
        returnCallback.run();
    }

    @Override
    public void onManualClose() {
        cleanupOnClose();
    }

    @Override
    public void onRemoved() {
        cleanupOnClose();
    }

    private void returnSellBoxItems() {
        GuiReturnRegistry.returnContainerToPlayer(player, sellBox);
    }

    private void refreshUi(boolean updateTitle) {
        refreshing = true;
        try {
            refreshUiInternal(updateTitle);
        } finally {
            refreshing = false;
        }
    }

    private void updateBalanceAndTimerSlot() {
        long secsLeft = shop.getSecondsUntilNextCycle();
        long minsLeft = secsLeft / 60;
        long remSecs = secsLeft % 60;
        GuiElementBuilder info = new GuiElementBuilder(Items.GOLD_INGOT)
                .setName(Component.literal("내 보유 재화: " + config.formatMoney(cachedBalance))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(String.format("다음 시세 변동까지: %d분 %02d초", minsLeft, remSecs))
                        .withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal(String.format("★ 오늘의 특산물 (%.1f배):", config.specialtyMultiplier))
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        List<ShopItemDef> specs = shop.getSpecialties();
        if (specs.isEmpty()) {
            info.addLoreLine(Component.literal("  없음").withStyle(ChatFormatting.GRAY));
        } else {
            for (ShopItemDef def : specs) {
                info.addLoreLine(Component.literal("  • [" + def.category().displayName() + "] "
                                + def.displayName() + " (" + config.formatMoney(shop.getEffectivePrice(def)) + ")")
                        .withStyle(ChatFormatting.YELLOW));
            }
        }
        double guildBonus = shop.getGuildShopBonusRate(player);
        if (guildBonus > 0.0) {
            info.addLoreLine(Component.literal(String.format("✦ 길드 상단 교역: 판매 총액 +%.0f%% 적용 중", guildBonus * 100.0))
                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
        }
        this.setSlot(7, info);
    }

    private void updateHotbarProtectionButton() {
        boolean protectedOn = shop.isSellAllHotbarProtected(player.getUUID());
        GuiElementBuilder btn = new GuiElementBuilder(protectedOn ? Items.SHIELD : Items.DYE.gray())
                .setName(Component.literal("핫바 보호: ")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
                        .append(Component.literal(protectedOn ? "ON" : "OFF")
                                .withStyle(protectedOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal(protectedOn
                        ? "/sellall 시 핫바(1~9번)·보조손 제외 (안전)"
                        : "/sellall 시 핫바·보조손까지 전체 판매")
                        .withStyle(protectedOn ? ChatFormatting.AQUA : ChatFormatting.RED))
                .addLoreLine(Component.literal("▶ 클릭하여 보호 설정 전환").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    boolean nowProtected = shop.toggleSellAllHotbarProtection(player.getUUID());
                    sellAllConfirmUntilMs = 0L;
                    sellAllConfirmArmedAtMs = 0L;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowProtected ? 1.2f : 0.8f);
                    player.sendSystemMessage(Component.literal(nowProtected
                            ? "[상점] 일괄 판매 핫바·보조손 보호를 켰습니다. (ON)"
                            : "[상점] 일괄 판매 핫바·보조손 보호를 껐습니다. (OFF — 핫바도 함께 판매)")
                            .withStyle(nowProtected ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
                    updateHotbarProtectionButton();
                    updateSellAllButton();
                });
        if (protectedOn) btn.glow();
        this.setSlot(52, btn);
    }

    private void updateSellAllButton() {
        boolean confirming = sellAllConfirmUntilMs > System.currentTimeMillis();
        boolean hotbarProtected = shop.isSellAllHotbarProtected(player.getUUID());
        GuiElementBuilder btn = new GuiElementBuilder(confirming ? Items.CONCRETE.lime() : Items.EMERALD_BLOCK)
                .setName(Component.literal(confirming ? "⚠ 한 번 더 클릭하여 전체 판매 확정!" : "인벤토리 전체 판매")
                        .withStyle(confirming ? ChatFormatting.YELLOW : ChatFormatting.GREEN, ChatFormatting.BOLD));
        if (confirming) {
            btn.addLoreLine(Component.literal("예상 판매: " + sellAllPreviewItems + "개 (+" + config.formatMoney(sellAllPreviewGold) + ")")
                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
            btn.addLoreLine(Component.literal(hotbarProtected
                    ? "핫바·보조손은 안전하게 보호됩니다! (5초 내 클릭)"
                    : "핫바·보조손의 상점 품목도 함께 판매됩니다! (5초 내 클릭)")
                    .withStyle(hotbarProtected ? ChatFormatting.AQUA : ChatFormatting.RED));
        } else {
            btn.addLoreLine(Component.literal(hotbarProtected
                    ? "가방(핫바·보조손 제외)의 상점 품목을 한 번에 판매합니다."
                    : "인벤토리(핫바·보조손 포함)의 상점 품목을 한 번에 판매합니다.")
                    .withStyle(ChatFormatting.GRAY));
        }
        btn.addLoreLine(Component.literal("(인챈트된 아이템은 제외됩니다 / 2회 클릭 확인)")
                        .withStyle(ChatFormatting.DARK_GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    long now = System.currentTimeMillis();
                    if (sellAllConfirmUntilMs <= now) {
                        DynamicShopService.SellResult preview = shop.estimateInventorySellAll(player);
                        if (preview.itemsSold() <= 0) {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            boolean hasInHotbar = hotbarProtected && shop.estimateInventorySellAll(player, true).itemsSold() > 0;
                            player.sendSystemMessage(Component.literal(hasInHotbar
                                    ? "[상점] 가방에 판매할 품목이 없습니다. (핫바 품목은 핫바 보호로 제외됨 — /sellall all 또는 왼쪽 방패 버튼)"
                                    : "[상점] 판매할 수 있는 아이템이 인벤토리에 없습니다.")
                                    .withStyle(ChatFormatting.RED));
                            return;
                        }
                        sellAllPreviewItems = preview.itemsSold();
                        sellAllPreviewGold = preview.totalEarned();
                        sellAllConfirmArmedAtMs = now;
                        sellAllConfirmUntilMs = now + CONFIRM_WINDOW_MS;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
                        updateSellAllButton();
                        return;
                    }
                    if (now - sellAllConfirmArmedAtMs < CONFIRM_DEBOUNCE_MS) {
                        return;
                    }
                    sellAllConfirmUntilMs = 0L;
                    sellAllConfirmArmedAtMs = 0L;
                    DynamicShopService.SellResult res = shop.sellAllFromInventory(player);
                    if (res.itemsSold() > 0) {
                        cachedBalance = economy.getBalance(player.getUUID());
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        player.sendSystemMessage(Component.literal("[상점] ")
                                .withStyle(ChatFormatting.GOLD)
                                .append(Component.literal("총 " + res.itemsSold() + "개 판매 완료! ")
                                        .withStyle(ChatFormatting.GRAY))
                                .append(Component.literal("+" + config.formatMoney(res.totalEarned()))
                                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
                        refreshUi(false);
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[상점] 판매할 수 있는 아이템이 인벤토리에 없습니다.")
                                .withStyle(ChatFormatting.RED));
                        updateSellAllButton();
                    }
                });
        if (confirming) btn.glow();
        this.setSlot(53, btn);
    }

    private void switchTab(TabMode nextTab, ShopCategory nextCat) {
        if (this.currentTab == nextTab && (nextTab != TabMode.CATEGORY || this.currentCategory == nextCat)) {
            return;
        }
        sellAllConfirmUntilMs = 0L;
        sellAllConfirmArmedAtMs = 0L;
        if (this.currentTab == TabMode.SELL_BOX && nextTab != TabMode.SELL_BOX) {
            returnSellBoxItems();
        }
        this.currentTab = nextTab;
        if (nextCat != null) {
            this.currentCategory = nextCat;
        }
        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
        refreshUi(true);
    }

    private void refreshUiInternal(boolean updateTitle) {
        // Clear all slots (preserve real sellBox slots when staying in SELL_BOX mode)
        for (int i = 0; i < 54; i++) {
            if (currentTab == TabMode.SELL_BOX && i >= 9 && i < 36) continue;
            this.clearSlot(i);
        }

        // Top bar background (slots 0..8)
        GuiElementBuilder filler = GuiStyle.borderPane();
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
        }

        // Sell Box tab (slot 0)
        boolean sellBoxSelected = currentTab == TabMode.SELL_BOX;
        GuiElementBuilder sellBoxTab = new GuiElementBuilder(Items.CHEST)
                .setName(Component.literal((sellBoxSelected ? "▶ " : "") + "아이템 넣어 판매")
                        .withStyle(style -> style.withColor(ChatFormatting.YELLOW).withBold(sellBoxSelected).withItalic(false)))
                .addLoreLine(Component.literal("아이템을 직접 넣어서 한 번에 판매합니다!").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (isNormalClick(type)) switchTab(TabMode.SELL_BOX, null);
                });
        if (sellBoxSelected) sellBoxTab.glow();
        this.setSlot(0, sellBoxTab);

        // Category tabs (slots 1, 2, 3, 4, 5)
        ShopCategory[] categories = ShopCategory.values();
        for (int i = 0; i < categories.length; i++) {
            ShopCategory cat = categories[i];
            boolean selected = (currentTab == TabMode.CATEGORY && cat == currentCategory);
            GuiElementBuilder tab = new GuiElementBuilder(cat.icon())
                    .setName(Component.literal((selected ? "▶ " : "") + cat.displayName() + " 시세")
                            .withStyle(style -> style.withColor(cat.color()).withBold(selected).withItalic(false)))
                    .addLoreLine(Component.literal(selected ? "현재 보고 있는 카테고리" : "클릭하여 시세 확인 및 판매")
                            .withStyle(ChatFormatting.GRAY))
                    .setCallback(type -> {
                        if (isNormalClick(type)) switchTab(TabMode.CATEGORY, cat);
                    });
            if (selected) {
                tab.glow();
            }
            this.setSlot(1 + i, tab);
        }

        // Special Items & Cash Checks tab (slot 6)
        boolean specialSelected = currentTab == TabMode.SPECIAL;
        GuiElementBuilder specialTab = new GuiElementBuilder(Items.PAPER)
                .setName(Component.literal((specialSelected ? "▶ " : "") + "특수 아이템 / 수표")
                        .withStyle(style -> style.withColor(ChatFormatting.AQUA).withBold(specialSelected).withItalic(false)))
                .addLoreLine(Component.literal("인벤세이브권 구매 및 현금 수표 출금").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (isNormalClick(type)) switchTab(TabMode.SPECIAL, null);
                });
        if (specialSelected) specialTab.glow();
        this.setSlot(6, specialTab);

        // Player balance & market timer (slot 7)
        updateBalanceAndTimerSlot();

        // Close button (slot 8)
        this.setSlot(8, GuiStyle.closeButton(this));

        switch (currentTab) {
            case SPECIAL -> renderSpecialItemsTab(filler);
            case BUILDING_BLOCKS -> renderBuildingBlocksTab(filler);
            case SELL_BOX -> {
                // 27 real interactive slots (slots 9..35)
                for (int i = 0; i < 27; i++) {
                    if (this.getCustomSlot(9 + i) == null) {
                        Slot s = new Slot(sellBox, i, 0, 0, Slot.Section.CONTAINER);
                        s.index = 9 + i;
                        this.setSlot(9 + i, s);
                    }
                }
                // Divider row (slots 36..44) & Bottom bar (slots 45..53)
                for (int i = 36; i < 54; i++) {
                    this.setSlot(i, filler);
                }
                updateSellBoxSummaryButtons();
            }
            case CATEGORY -> renderCategoryGrid(filler);
        }

        // Back to Main Menu (slot 45, consistent across all tabs)
        this.setSlot(45, GuiStyle.backToMainMenu(player, this::cleanupOnClose));

        // Building Blocks Buy Tab (slot 46, consistent across all tabs)
        boolean blocksSelected = currentTab == TabMode.BUILDING_BLOCKS;
        GuiElementBuilder blocksTab = new GuiElementBuilder(Items.SAND)
                .setName(Component.literal((blocksSelected ? "▶ " : "") + "건축 블록 구매")
                        .withStyle(style -> style.withColor(ChatFormatting.GOLD).withBold(blocksSelected).withItalic(false)))
                .addLoreLine(Component.literal("모래 · 자갈 · 붉은 모래 · 콘크리트 가루 16색").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("세트(64개) 단위 무한 구매 (/shop blocks)").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (isNormalClick(type)) switchTab(TabMode.BUILDING_BLOCKS, null);
                });
        if (blocksSelected) blocksTab.glow();
        this.setSlot(46, blocksTab);

        // Hotbar protection toggle (slot 52) & Sell all button (slot 53)
        updateHotbarProtectionButton();
        updateSellAllButton();

        // Update title AFTER populating slots so forceUpdateAll sends fresh slots without 1-tick flash
        if (updateTitle || !titleInitialized) {
            titleInitialized = true;
            String titleStr = switch (currentTab) {
                case SPECIAL -> "변동 시세 상점 [특수 아이템 / 수표]";
                case BUILDING_BLOCKS -> "변동 시세 상점 [건축 블록 구매]";
                case SELL_BOX -> "변동 시세 상점 [아이템 넣어 판매]";
                case CATEGORY -> "변동 시세 상점 [" + currentCategory.displayName() + "]";
            };
            this.setTitle(GuiStyle.title(titleStr, ChatFormatting.DARK_GRAY));
        }
    }

    private void renderCategoryGrid(GuiElementBuilder filler) {
        // Item grid (slots 9..44)
        List<ShopItemDef> items = shop.getItemsByCategory(currentCategory);
        double guildBonus = shop.getGuildShopBonusRate(player);
        String guildSuffix = guildBonus > 0.0 ? String.format(" (길드 +%.0f%% 정산)", guildBonus * 100.0) : "";
        for (int i = 0; i < items.size() && i < 36; i++) {
            ShopItemDef def = items.get(i);
            MarketPriceState state = shop.getState(def);
            long unitPrice = shop.getEffectivePrice(def);
            double pct = state.changePercent();
            int owned = shop.countInInventory(player, def.item());

            GuiElementBuilder el = new GuiElementBuilder(def.item())
                    .setName(Component.literal((state.specialty() ? "★ " : "") + def.displayName())
                            .withStyle(state.specialty() ? ChatFormatting.GOLD : ChatFormatting.WHITE, ChatFormatting.BOLD));

            if (state.specialty()) {
                el.glow();
                el.addLoreLine(Component.literal(String.format("★ 오늘의 특산물! (%.1f배 적용)", config.specialtyMultiplier))
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
            }

            el.addLoreLine(Component.literal("판매가: " + config.formatMoney(unitPrice) + guildSuffix)
                    .withStyle(ChatFormatting.YELLOW));

            if (pct > 0.1) {
                el.addLoreLine(Component.literal(String.format("시세 변동: ▲ +%.1f%%", pct))
                        .withStyle(ChatFormatting.GREEN));
            } else if (pct < -0.1) {
                el.addLoreLine(Component.literal(String.format("시세 변동: ▼ %.1f%%", pct))
                        .withStyle(ChatFormatting.RED));
            } else {
                el.addLoreLine(Component.literal("시세 변동: ― 0.0%")
                        .withStyle(ChatFormatting.GRAY));
            }

            el.addLoreLine(Component.literal("보유 수량: " + owned + "개")
                    .withStyle(owned > 0 ? ChatFormatting.AQUA : ChatFormatting.DARK_GRAY));
            el.addLoreLine(Component.empty());
            el.addLoreLine(Component.literal("좌클릭: 1개 판매 | 우클릭: 16개 판매")
                    .withStyle(ChatFormatting.GRAY));
            el.addLoreLine(Component.literal("Shift+클릭: 보유 전체 판매")
                    .withStyle(ChatFormatting.GRAY));

            el.setCallback(type -> {
                if (!isNormalClick(type)) return;
                int amountToSell;
                if (type.shift) {
                    amountToSell = Integer.MAX_VALUE;
                } else if (type.isRight) {
                    amountToSell = 16;
                } else {
                    amountToSell = 1;
                }

                DynamicShopService.SellResult res = shop.sellItem(player, def, amountToSell);
                if (res.itemsSold() > 0) {
                    cachedBalance = economy.getBalance(player.getUUID());
                    SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.1f);
                    player.sendSystemMessage(Component.literal("[상점] ")
                            .withStyle(ChatFormatting.GOLD)
                            .append(Component.literal(def.displayName() + " " + res.itemsSold() + "개 판매 → ")
                                    .withStyle(ChatFormatting.GRAY))
                            .append(Component.literal("+" + config.formatMoney(res.totalEarned()))
                                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
                    refreshUi(false);
                } else {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                }
            });

            this.setSlot(9 + i, el);
        }

        // Bottom bar (slots 45..53)
        for (int i = 45; i < 54; i++) {
            this.setSlot(i, filler);
        }
    }

    private void renderSpecialItemsTab(GuiElementBuilder filler) {
        for (int i = 9; i < 54; i++) {
            this.setSlot(i, filler);
        }

        // Keep-Inventory Ticket (centered at slot 22)
        long keepPrice = Math.max(1L, config.keepInvTicketPrice);
        this.setSlot(22, GuiElementBuilder.from(SpecialItems.createKeepInvTicket(1))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal("구매 가격: " + config.formatMoney(keepPrice))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("▶ 클릭하여 1장 구매").withStyle(ChatFormatting.GREEN))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    if (economy.withdraw(player.getUUID(), player.getName().getString(), keepPrice, "SHOP_BUY:keep_inv_ticket")) {
                        cachedBalance = economy.getBalance(player.getUUID());
                        SpecialItems.giveOrDrop(player, SpecialItems.createKeepInvTicket(1));
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        player.sendSystemMessage(Component.literal("[상점] 인벤세이브권 1장을 구매했습니다! (-" + config.formatMoney(keepPrice) + ")")
                                .withStyle(ChatFormatting.GOLD));
                        updateBalanceAndTimerSlot();
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[상점] 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
                    }
                }));

        // Quick Cash Check Withdraw buttons (slots 37, 39, 41, 43)
        long[] presets = {500L, 1000L, 5000L, 10000L};
        int[] checkSlots = {37, 39, 41, 43};
        for (int i = 0; i < presets.length; i++) {
            long amt = presets[i];
            this.setSlot(checkSlots[i], GuiElementBuilder.from(SpecialItems.createCashCheck(amt, config))
                    .addLoreLine(Component.literal("▶ 클릭하여 출금 (또는 /withdraw <금액>)")
                            .withStyle(ChatFormatting.GREEN))
                    .setCallback(type -> {
                        if (!isNormalClick(type)) return;
                        if (economy.withdraw(player.getUUID(), player.getName().getString(), amt, "CASH_CHECK_WITHDRAW")) {
                            cachedBalance = economy.getBalance(player.getUUID());
                            SpecialItems.giveOrDrop(player, SpecialItems.createCashCheck(amt, config));
                            SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[수표] " + config.formatMoney(amt) + " 수표를 발행했습니다! (우클릭으로 입금)")
                                    .withStyle(ChatFormatting.GREEN));
                            updateBalanceAndTimerSlot();
                        } else {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[수표] 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
                        }
                    }));
        }
    }

    private void renderBuildingBlocksTab(GuiElementBuilder filler) {
        for (int i = 9; i < 54; i++) {
            this.setSlot(i, filler);
        }

        List<DynamicShopService.BuildingBlockOffer> offers = shop.getBuildingBlockOffers();
        for (DynamicShopService.BuildingBlockOffer offer : offers) {
            long p1 = offer.stackPrice();
            long p4 = p1 * 4L;
            long p9 = p1 * 9L;
            GuiElementBuilder el = new GuiElementBuilder(offer.item())
                    .setName(Component.literal(offer.displayName()).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("1세트(64개) 가격: " + config.formatMoney(p1))
                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .addLoreLine(Component.empty())
                    .addLoreLine(Component.literal("▶ 좌클릭: 1세트(64개) — " + config.formatMoney(p1))
                            .withStyle(ChatFormatting.GREEN))
                    .addLoreLine(Component.literal("▶ 우클릭: 4세트(256개) — " + config.formatMoney(p4))
                            .withStyle(ChatFormatting.AQUA))
                    .addLoreLine(Component.literal("▶ Shift+클릭: 9세트(576개) — " + config.formatMoney(p9))
                            .withStyle(ChatFormatting.GOLD))
                    .setCallback(type -> {
                        if (!isNormalClick(type)) return;
                        int stacks = type.shift ? 9 : (type.isRight ? 4 : 1);
                        DynamicShopService.BuyBlockResult res = shop.buyBuildingBlockStacks(player, offer, stacks);
                        switch (res.status()) {
                            case SUCCESS -> {
                                cachedBalance = economy.getBalance(player.getUUID());
                                SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
                                player.sendSystemMessage(Component.literal("[건축 상점] ")
                                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                        .append(Component.literal(offer.displayName() + " " + res.stacksBought()
                                                + "세트(" + (res.stacksBought() * 64) + "개) 구매 완료! ")
                                                .withStyle(ChatFormatting.GREEN))
                                        .append(Component.literal("-" + config.formatMoney(res.totalCost()))
                                                .withStyle(ChatFormatting.YELLOW)));
                                updateBalanceAndTimerSlot();
                            }
                            case INSUFFICIENT_SPACE -> {
                                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                                player.sendSystemMessage(Component.literal("[건축 상점] 인벤토리 공간이 부족합니다! (현재 최대 "
                                        + res.availableStacks() + "세트 수령 가능)")
                                        .withStyle(ChatFormatting.RED));
                            }
                            case INSUFFICIENT_FUNDS -> {
                                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                                player.sendSystemMessage(Component.literal("[건축 상점] 잔액이 부족합니다. (필요: "
                                        + config.formatMoney(res.totalCost()) + ")")
                                        .withStyle(ChatFormatting.RED));
                            }
                        }
                    });
            this.setSlot(offer.guiSlot(), el);
        }

        // Info card at slot 40
        this.setSlot(40, new GuiElementBuilder(Items.OAK_SIGN)
                .setName(Component.literal("건축 블록 무한 구매 안내").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("모래 · 자갈 · 붉은 모래 · 콘크리트 가루 16색을 무한 구매할 수 있습니다.")
                        .withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("좌클릭: 1세트 | 우클릭: 4세트 | Shift+클릭: 9세트")
                        .withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("인벤토리에 여유 공간이 있을 때만 안전하게 구매됩니다.")
                        .withStyle(ChatFormatting.DARK_GRAY)));
    }

    private void updateSellBoxSummaryButtons() {
        long estimated = shop.estimateContainerValue(sellBox, player);
        this.setSlot(48, new GuiElementBuilder(Items.PAPER)
                .setName(Component.literal("예상 판매 금액: " + config.formatMoney(estimated))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("위 빈 칸에 판매할 아이템을 자유롭게 넣어주세요.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("상점 품목이 아닌 아이템은 팔리지 않고 안전하게 반환됩니다.").withStyle(ChatFormatting.DARK_GRAY)));

        double guildBonus = shop.getGuildShopBonusRate(player);
        GuiElementBuilder sellBtn = new GuiElementBuilder(Items.WOOL.lime())
                .glow()
                .setName(Component.literal("✔ 넣은 아이템 판매하기 (+" + config.formatMoney(estimated) + ")")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(String.format("특산물(%.1f배) 및 특상품/황금 작물 배율이 자동 적용됩니다.", config.specialtyMultiplier))
                        .withStyle(ChatFormatting.GOLD));
        if (guildBonus > 0.0) {
            sellBtn.addLoreLine(Component.literal(String.format("✦ 길드 상단 교역 (+%.0f%%) 자동 반영됨", guildBonus * 100.0))
                    .withStyle(ChatFormatting.AQUA));
        }
        this.setSlot(50, sellBtn
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    DynamicShopService.SellResult res;
                    refreshing = true;
                    try {
                        res = shop.sellFromContainer(player, sellBox);
                    } finally {
                        refreshing = false;
                    }
                    if (res.itemsSold() > 0) {
                        cachedBalance = economy.getBalance(player.getUUID());
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        player.sendSystemMessage(Component.literal("[상점] ")
                                .withStyle(ChatFormatting.GOLD)
                                .append(Component.literal("넣은 아이템 " + res.itemsSold() + "개 판매 완료! ")
                                        .withStyle(ChatFormatting.GRAY))
                                .append(Component.literal("+" + config.formatMoney(res.totalEarned()))
                                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
                        updateBalanceAndTimerSlot();
                        updateSellBoxSummaryButtons();
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[상점] 판매 가능한 상점 품목을 먼저 넣어주세요.")
                                .withStyle(ChatFormatting.RED));
                    }
                }));
    }
}
