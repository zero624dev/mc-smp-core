package com.zero624.smpcore.shop;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.item.SpecialItems;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import com.zero624.smpcore.util.GuiReturnRegistry;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

public class ShopGui extends SimpleGui {
    private final DynamicShopService shop;
    private final EconomyService economy;
    private final SmpConfig config;
    private final SimpleContainer sellBox;
    private final Runnable returnCallback;
    private ShopCategory currentCategory;
    private boolean sellBoxMode = true; // default to convenient drag-and-drop Sell Box!
    private boolean specialItemsMode = false;
    private boolean refreshing = false;

    public ShopGui(ServerPlayer player, DynamicShopService shop, EconomyService economy, SmpConfig config, ShopCategory initialCategory) {
        super(MenuType.GENERIC_9x6, player, false);
        this.shop = shop;
        this.economy = economy;
        this.config = config;
        this.currentCategory = initialCategory;
        this.sellBox = new SimpleContainer(27) {
            @Override
            public void setChanged() {
                super.setChanged();
                if (!refreshing && sellBoxMode) {
                    updateSellBoxSummaryButtons();
                }
            }
        };
        this.returnCallback = () -> GuiReturnRegistry.returnContainerToPlayer(player, sellBox);
        GuiReturnRegistry.track(player.getUUID(), returnCallback);
        refreshUi();
    }

    @Override
    public void onRemoved() {
        GuiReturnRegistry.untrack(player.getUUID(), returnCallback);
        returnCallback.run();
    }

    private void returnSellBoxItems() {
        GuiReturnRegistry.returnContainerToPlayer(player, sellBox);
    }

    private void refreshUi() {
        refreshing = true;
        try {
            refreshUiInternal();
        } finally {
            refreshing = false;
        }
    }

    private void refreshUiInternal() {
        this.setTitle(Component.literal(specialItemsMode
                ? "변동 시세 상점 - [특수 아이템 / 수표]"
                : (sellBoxMode
                        ? "변동 시세 상점 - [아이템 넣어 판매]"
                        : "변동 시세 상점 - " + currentCategory.displayName()))
                .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.BOLD));

        // Clear all slots
        for (int i = 0; i < 54; i++) {
            this.clearSlot(i);
        }

        // Top bar background (slots 0..8)
        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.gray())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
        }

        // Sell Box tab (slot 0)
        GuiElementBuilder sellBoxTab = new GuiElementBuilder(Items.CHEST)
                .setName(Component.literal((sellBoxMode && !specialItemsMode ? "▶ " : "") + "아이템 넣어 판매")
                        .withStyle(ChatFormatting.YELLOW, (sellBoxMode && !specialItemsMode) ? ChatFormatting.BOLD : ChatFormatting.RESET))
                .addLoreLine(Component.literal("아이템을 직접 넣어서 한 번에 판매합니다!").withStyle(ChatFormatting.GRAY))
                .setCallback(() -> {
                    if (!sellBoxMode || specialItemsMode) {
                        specialItemsMode = false;
                        sellBoxMode = true;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        refreshUi();
                    }
                });
        if (sellBoxMode && !specialItemsMode) sellBoxTab.glow();
        this.setSlot(0, sellBoxTab);

        // Category tabs (slots 1, 2, 3, 4)
        ShopCategory[] categories = ShopCategory.values();
        for (int i = 0; i < categories.length; i++) {
            ShopCategory cat = categories[i];
            boolean selected = (!sellBoxMode && !specialItemsMode && cat == currentCategory);
            GuiElementBuilder tab = new GuiElementBuilder(cat.icon())
                    .setName(Component.literal((selected ? "▶ " : "") + cat.displayName() + " 시세")
                            .withStyle(cat.color(), selected ? ChatFormatting.BOLD : ChatFormatting.RESET))
                    .addLoreLine(Component.literal(selected ? "현재 보고 있는 카테고리" : "클릭하여 시세 확인 및 판매")
                            .withStyle(ChatFormatting.GRAY))
                    .setCallback(() -> {
                        if (sellBoxMode || specialItemsMode || this.currentCategory != cat) {
                            if (sellBoxMode) returnSellBoxItems();
                            sellBoxMode = false;
                            specialItemsMode = false;
                            this.currentCategory = cat;
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                            refreshUi();
                        }
                    });
            if (selected) {
                tab.glow();
            }
            this.setSlot(1 + i, tab);
        }

        // Special Items & Cash Checks tab (slot 5)
        GuiElementBuilder specialTab = new GuiElementBuilder(Items.ENDER_PEARL)
                .setName(Component.literal((specialItemsMode ? "▶ " : "") + "특수 아이템 / 수표")
                        .withStyle(ChatFormatting.AQUA, specialItemsMode ? ChatFormatting.BOLD : ChatFormatting.RESET))
                .addLoreLine(Component.literal("TP권, 인벤세이브권 구매 및 현금 수표 출금").withStyle(ChatFormatting.GRAY))
                .setCallback(() -> {
                    if (!specialItemsMode) {
                        if (sellBoxMode) returnSellBoxItems();
                        sellBoxMode = false;
                        specialItemsMode = true;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        refreshUi();
                    }
                });
        if (specialItemsMode) specialTab.glow();
        this.setSlot(5, specialTab);

        // Player balance & market timer (slot 6)
        long balance = economy.getBalance(player.getUUID());
        long secsLeft = shop.getSecondsUntilNextCycle();
        long minsLeft = secsLeft / 60;
        long remSecs = secsLeft % 60;
        this.setSlot(6, new GuiElementBuilder(Items.GOLD_INGOT)
                .setName(Component.literal("내 보유 재화: " + config.formatMoney(balance))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(String.format("다음 시세 변동까지: %d분 %02d초", minsLeft, remSecs))
                        .withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("특산물 품목은 판매가 1.5배 적용!")
                        .withStyle(ChatFormatting.GOLD)));

        // Sell all button (slot 7)
        this.setSlot(7, new GuiElementBuilder(Items.EMERALD_BLOCK)
                .setName(Component.literal("인벤토리 전체 판매")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("인벤토리의 모든 상점 품목을 한 번에 판매합니다.")
                        .withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("(인챈트된 아이템은 제외됩니다)")
                        .withStyle(ChatFormatting.DARK_GRAY))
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
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[상점] 판매할 수 있는 아이템이 인벤토리에 없습니다.")
                                .withStyle(ChatFormatting.RED));
                    }
                }));

        // Close button (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        if (specialItemsMode) {
            renderSpecialItemsTab(filler);
            return;
        }

        if (sellBoxMode) {
            // 27 real interactive slots (slots 9..35)
            for (int i = 0; i < 27; i++) {
                this.setSlot(9 + i, new Slot(sellBox, i, 0, 0, Slot.Section.CONTAINER));
            }
            // Divider row (slots 36..44) & Bottom bar (slots 45..53)
            for (int i = 36; i < 54; i++) {
                this.setSlot(i, filler);
            }
            updateSellBoxSummaryButtons();
            return;
        }

        // Item grid (slots 9..44)
        List<ShopItemDef> items = shop.getItemsByCategory(currentCategory);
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
                el.addLoreLine(Component.literal("★ 오늘의 특산물! (1.5배 적용)")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
            }

            el.addLoreLine(Component.literal("판매가: " + config.formatMoney(unitPrice))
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
                    SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.1f);
                    player.sendSystemMessage(Component.literal("[상점] ")
                            .withStyle(ChatFormatting.GOLD)
                            .append(Component.literal(def.displayName() + " " + res.itemsSold() + "개 판매 → ")
                                    .withStyle(ChatFormatting.GRAY))
                            .append(Component.literal("+" + config.formatMoney(res.totalEarned()))
                                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
                    refreshUi();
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

        // XP Teleport info card (slot 20 — replaced TP Ticket)
        int curXp = com.zero624.smpcore.util.XpHelper.getTotalXpPoints(player);
        this.setSlot(20, new GuiElementBuilder(Items.EXPERIENCE_BOTTLE)
                .glow()
                .setName(Component.literal("✦ 경험치 순간이동 (TP) 안내")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("현재 보유 경험치: " + curXp + "XP").withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal("기본: " + config.tpBaseXp + "XP").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("거리: " + config.tpDistanceUnit + "블록당 +" + config.tpXpPerUnit + "XP").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("차원 이동 할증: +" + config.tpCrossDimExtraXp + "XP").withStyle(ChatFormatting.GOLD))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal("좌표: /tpuse [overworld|nether|end] <x> <y> <z>").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("유저: /tpa <닉네임> (상대 동의 필요)").withStyle(ChatFormatting.GRAY)));

        // Keep-Inventory Ticket (slot 24)
        long keepPrice = config.keepInvTicketPrice;
        this.setSlot(24, GuiElementBuilder.from(SpecialItems.createKeepInvTicket(1))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal("구매 가격: " + config.formatMoney(keepPrice))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("▶ 클릭하여 1장 구매").withStyle(ChatFormatting.GREEN))
                .setCallback(() -> {
                    if (economy.withdraw(player.getUUID(), player.getName().getString(), keepPrice, "SHOP_BUY:keep_inv_ticket")) {
                        SpecialItems.giveOrDrop(player, SpecialItems.createKeepInvTicket(1));
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        player.sendSystemMessage(Component.literal("[상점] 인벤세이브권 1장을 구매했습니다! (-" + config.formatMoney(keepPrice) + ")")
                                .withStyle(ChatFormatting.GOLD));
                        refreshUi();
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
                    .setCallback(() -> {
                        if (economy.withdraw(player.getUUID(), player.getName().getString(), amt, "CASH_CHECK_WITHDRAW")) {
                            SpecialItems.giveOrDrop(player, SpecialItems.createCashCheck(amt, config));
                            SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[수표] " + config.formatMoney(amt) + " 수표를 발행했습니다! (우클릭으로 입금)")
                                    .withStyle(ChatFormatting.GREEN));
                            refreshUi();
                        } else {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[수표] 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
                        }
                    }));
        }
    }

    private void updateSellBoxSummaryButtons() {
        long estimated = shop.estimateContainerValue(sellBox);
        this.setSlot(48, new GuiElementBuilder(Items.PAPER)
                .setName(Component.literal("예상 판매 금액: " + config.formatMoney(estimated))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("위 빈 칸에 판매할 아이템을 자유롭게 넣어주세요.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("상점 품목이 아닌 아이템은 팔리지 않고 안전하게 반환됩니다.").withStyle(ChatFormatting.DARK_GRAY)));

        this.setSlot(50, new GuiElementBuilder(Items.WOOL.lime())
                .glow()
                .setName(Component.literal("✔ 넣은 아이템 판매하기 (+" + config.formatMoney(estimated) + ")")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("특산물(1.5배) 및 특상품/황금 작물 배율이 자동 적용됩니다.").withStyle(ChatFormatting.GOLD))
                .setCallback(() -> {
                    DynamicShopService.SellResult res = shop.sellFromContainer(player, sellBox);
                    if (res.itemsSold() > 0) {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        player.sendSystemMessage(Component.literal("[상점] ")
                                .withStyle(ChatFormatting.GOLD)
                                .append(Component.literal("넣은 아이템 " + res.itemsSold() + "개 판매 완료! ")
                                        .withStyle(ChatFormatting.GRAY))
                                .append(Component.literal("+" + config.formatMoney(res.totalEarned()))
                                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
                        refreshUi();
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[상점] 판매 가능한 상점 품목을 먼저 넣어주세요.")
                                .withStyle(ChatFormatting.RED));
                    }
                }));
    }
}
