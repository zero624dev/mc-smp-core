package com.zero624.smpcore.auction;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.enchant.EnchantValueHelper;
import com.zero624.smpcore.menu.MainMenuGui;
import com.zero624.smpcore.util.GuiReturnRegistry;
import com.zero624.smpcore.util.SoundHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

public class AuctionGui extends SimpleGui {
    private static final int PAGE_SIZE = 36;
    private static final long CONFIRM_WINDOW_MS = 5000L;
    private static final long CONFIRM_DEBOUNCE_MS = 350L;
    private static final long PRICE_CLICK_DEBOUNCE_NS = 120_000_000L; // Prevents Minecraft GUI spam-click phantom double-fires

    private enum Tab { ALL, MY_LISTINGS, SELL }

    private final AuctionService auction;
    private final EconomyService economy;
    private final SmpConfig config;
    private final SimpleContainer sellSlotContainer = new SimpleContainer(1);
    private final Runnable returnCallback;

    private Tab currentTab = Tab.ALL;
    private AuctionService.SortMode sortMode = AuctionService.SortMode.NEWEST;
    private int page = 0;
    private long draftPrice = 1000L;
    private long lastPriceClickNs = 0L;
    private boolean titleInitialized = false;
    private long lastListingsVersion;
    private long confirmBuyListingId = -1L;
    private long confirmBuyArmedAtMs = 0L;
    private long confirmBuyUntilMs = 0L;
    private long cachedBalance = 0L;
    private long lastMyCountsVersion = -1L;
    private int cachedMyListingCount = 0;
    private int cachedMyExpiredCount = 0;
    private int tickCounter = 0;

    public AuctionGui(ServerPlayer player, AuctionService auction, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x6, player, false);
        this.auction = auction;
        this.economy = economy;
        this.config = config;
        this.lastListingsVersion = auction.getListingsVersion();
        this.cachedBalance = economy.getBalance(player.getUUID());
        this.returnCallback = () -> GuiReturnRegistry.returnContainerToPlayer(player, sellSlotContainer);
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

        // Expire 2-click buy confirmation
        if (confirmBuyListingId != -1L && System.currentTimeMillis() > confirmBuyUntilMs) {
            confirmBuyListingId = -1L;
            confirmBuyArmedAtMs = 0L;
            confirmBuyUntilMs = 0L;
            if (currentTab != Tab.SELL) {
                refreshUi(false);
            }
        }

        // Auto-refresh listings whenever anyone lists, buys, or cancels (or every 10s to drop time-expired listings)
        if (currentTab != Tab.SELL) {
            if (tickCounter % 10 == 0) {
                long currentVer = auction.getListingsVersion();
                if (currentVer != lastListingsVersion) {
                    lastListingsVersion = currentVer;
                    cachedBalance = economy.getBalance(player.getUUID());
                    confirmBuyListingId = -1L;
                    confirmBuyArmedAtMs = 0L;
                    confirmBuyUntilMs = 0L;
                    refreshUi(false);
                    return;
                }
            }
            if (tickCounter % 200 == 0 && confirmBuyListingId == -1L) {
                lastMyCountsVersion = -1L;
                refreshUi(false);
            }
        }

        // Refresh balance info slot every 3 seconds
        if (tickCounter % 60 == 0) {
            cachedBalance = economy.getBalance(player.getUUID());
            updateBalanceSlot();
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

    private void returnDraftItem() {
        GuiReturnRegistry.returnContainerToPlayer(player, sellSlotContainer);
    }

    private void switchTab(Tab next) {
        if (this.currentTab == next) return;
        if (this.currentTab == Tab.SELL) {
            returnDraftItem();
        }
        this.currentTab = next;
        this.page = 0;
        this.confirmBuyListingId = -1L;
        this.confirmBuyArmedAtMs = 0L;
        this.confirmBuyUntilMs = 0L;
        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
        refreshUi(true);
    }

    private void updateBalanceSlot() {
        this.setSlot(5, new GuiElementBuilder(Items.GOLD_INGOT)
                .setName(Component.literal("내 보유 재화: " + config.formatMoney(cachedBalance))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("판매 성사 시 수수료 " + Math.round(config.auctionFeeRate * 100) + "% 차감")
                        .withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("매물 목록은 실시간 자동 갱신됩니다.").withStyle(ChatFormatting.AQUA)));
    }

    private void refreshUi(boolean updateTitle) {
        for (int i = 0; i < 54; i++) {
            if (currentTab == Tab.SELL && i == 22) continue;
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.green())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(45 + i, filler);
        }

        // Tabs (slots 1, 2, 3)
        boolean allSel = currentTab == Tab.ALL;
        GuiElementBuilder allTab = new GuiElementBuilder(Items.CHEST)
                .setName(Component.literal((allSel ? "▶ " : "") + "전체 거래소 매물")
                        .withStyle(style -> style.withColor(ChatFormatting.GREEN).withBold(allSel).withItalic(false)))
                .setCallback(type -> {
                    if (isNormalClick(type)) switchTab(Tab.ALL);
                });
        if (allSel) allTab.glow();
        this.setSlot(1, allTab);

        boolean mySel = currentTab == Tab.MY_LISTINGS;
        long verNow = auction.getListingsVersion();
        if (lastMyCountsVersion != verNow) {
            lastMyCountsVersion = verNow;
            cachedMyListingCount = auction.countPlayerListings(player.getUUID());
            cachedMyExpiredCount = auction.countExpiredPlayerListings(player.getUUID());
        }
        GuiElementBuilder myTab = new GuiElementBuilder(Items.ENDER_CHEST)
                .setName(Component.literal((mySel ? "▶ " : "") + "내 등록 물품 관리 ("
                                + cachedMyListingCount + "/" + config.auctionMaxListingsPerPlayer + ")")
                        .withStyle(style -> style.withColor(ChatFormatting.AQUA).withBold(mySel).withItalic(false)))
                .addLoreLine(Component.literal("클릭하여 등록 취소 및 회수").withStyle(ChatFormatting.GRAY));
        if (cachedMyExpiredCount > 0) {
            myTab.addLoreLine(Component.literal("⚠ 만료된 물품 " + cachedMyExpiredCount + "개 회수 대기!")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        }
        myTab.setCallback(type -> {
                    if (isNormalClick(type)) switchTab(Tab.MY_LISTINGS);
                });
        if (mySel || cachedMyExpiredCount > 0) myTab.glow();
        this.setSlot(2, myTab);

        boolean sellSel = currentTab == Tab.SELL;
        GuiElementBuilder sellTab = new GuiElementBuilder(Items.EMERALD)
                .setName(Component.literal((sellSel ? "▶ " : "") + "물품 판매 등록")
                        .withStyle(style -> style.withColor(ChatFormatting.YELLOW).withBold(sellSel).withItalic(false)))
                .addLoreLine(Component.literal("GUI에 아이템을 넣어 가격 설정 후 등록").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (isNormalClick(type)) switchTab(Tab.SELL);
                });
        if (sellSel) sellTab.glow();
        this.setSlot(3, sellTab);

        // Info & Balance (slot 5)
        updateBalanceSlot();

        // Sort button on ALL listings tab (slot 6)
        if (currentTab == Tab.ALL) {
            this.setSlot(6, new GuiElementBuilder(Items.HOPPER)
                    .setName(Component.literal("정렬: " + sortMode.label()).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("다음 정렬: " + sortMode.next().label()).withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("▶ 클릭하여 정렬 방식 변경").withStyle(ChatFormatting.YELLOW))
                    .setCallback(type -> {
                        if (!isNormalClick(type)) return;
                        sortMode = sortMode.next();
                        page = 0;
                        confirmBuyListingId = -1L;
                        confirmBuyArmedAtMs = 0L;
                        confirmBuyUntilMs = 0L;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                        refreshUi(false);
                    }));
        }

        // Close button (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(type -> {
                    if (isNormalClick(type)) this.close();
                }));

        if (currentTab == Tab.SELL) {
            renderSellTab();
        } else {
            lastListingsVersion = auction.getListingsVersion();
            renderListingsTab();
        }

        // Back to Main Menu (slot 45)
        this.setSlot(45, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("◀ 통합 메뉴로 돌아가기").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("/menu 메인 허브로 이동").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    cleanupOnClose();
                    MainMenuGui.openFor(player);
                }));

        // Update title AFTER populating slots so forceUpdateAll sends fresh slots without 1-tick flash
        if (updateTitle || !titleInitialized) {
            titleInitialized = true;
            String tabTitle = switch (currentTab) {
                case ALL -> "[전체 매물]";
                case MY_LISTINGS -> "[내 등록 물품]";
                case SELL -> "[물품 판매 등록]";
            };
            this.setTitle(Component.literal("유저 거래소 " + tabTitle)
                    .withStyle(ChatFormatting.DARK_GREEN, ChatFormatting.BOLD));
        }
    }

    private void renderSellTab() {
        GuiElementBuilder bg = new GuiElementBuilder(Items.STAINED_GLASS_PANE.gray()).setName(Component.empty());
        for (int i = 9; i < 45; i++) {
            if (i == 22) continue;
            this.setSlot(i, bg);
        }

        // Real item input slot in center (slot 22) with explicit slot.index so single-slot drag works properly
        if (this.getCustomSlot(22) == null) {
            Slot sellSlot = new Slot(sellSlotContainer, 0, 0, 0, Slot.Section.INPUT);
            sellSlot.index = 22;
            this.setSlot(22, sellSlot);
        }

        this.setSlot(13, new GuiElementBuilder(Items.OAK_SIGN)
                .setName(Component.literal("▼ 아래 슬롯에 판매할 아이템을 넣으세요 ▼")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("가격을 조절한 뒤 등록 버튼을 클릭하세요!").withStyle(ChatFormatting.GRAY)));

        addPriceButton(27, -10000L, "-10,000G", "-100,000G", Items.CONCRETE.red());
        addPriceButton(28, -1000L, "-1,000G", "-10,000G", Items.WOOL.red());
        addPriceButton(29, -100L, "-100G", "-1,000G", Items.CONCRETE.pink());
        addPriceButton(30, -10L, "-10G", "-100G", Items.WOOL.pink());

        addPriceButton(32, 10L, "+10G", "+100G", Items.WOOL.lime());
        addPriceButton(33, 100L, "+100G", "+1,000G", Items.CONCRETE.lime());
        addPriceButton(34, 1000L, "+1,000G", "+10,000G", Items.WOOL.green());
        addPriceButton(35, 10000L, "+10,000G", "+100,000G", Items.CONCRETE.green());

        updateSellPriceSlots();
    }

    /**
     * Updates only the price readout (slot 31) and confirm button (slot 40) without re-sending the 8 price buttons,
     * eliminating slot-sync churn when clicking rapidly.
     */
    private void updateSellPriceSlots() {
        this.setSlot(31, new GuiElementBuilder(Items.GOLD_BLOCK)
                .glow()
                .setName(Component.literal("설정 가격: " + config.formatMoney(draftPrice))
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("좌우 버튼으로 판매 가격을 조절하세요. (Shift: 10배)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("우클릭: 기본가(1,000G)로 초기화").withStyle(ChatFormatting.DARK_GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type) || !type.isRight) return;
                    long nowNs = System.nanoTime();
                    if (nowNs - lastPriceClickNs < PRICE_CLICK_DEBOUNCE_NS) return;
                    lastPriceClickNs = nowNs;
                    if (draftPrice != 1000L) {
                        draftPrice = 1000L;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, 1.0f);
                        updateSellPriceSlots();
                    }
                }));

        // Confirm list button (slot 40)
        long listingFee = auction.computeListingFee(draftPrice);
        this.setSlot(40, new GuiElementBuilder(Items.EMERALD_BLOCK)
                .glow()
                .setName(Component.literal("✔ " + config.formatMoney(draftPrice) + "에 거래소 등록하기")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("등록 수수료: " + config.formatMoney(listingFee)
                        + " (" + Math.round(config.auctionListingFeeRate * 100) + "%, 최소 " + config.formatMoney(config.auctionListingFeeMin) + ")")
                        .withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("판매 성사 시 수수료 " + Math.round(config.auctionFeeRate * 100) + "%가 차감됩니다.")
                        .withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    ItemStack toSell = sellSlotContainer.getItem(0);
                    if (toSell.isEmpty()) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[거래소] 가운데 슬롯에 등록할 아이템을 먼저 넣어주세요.")
                                .withStyle(ChatFormatting.RED));
                        return;
                    }
                    String err = auction.listItemStack(player, toSell.copy(), draftPrice);
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[거래소] " + err).withStyle(ChatFormatting.RED));
                        return;
                    }
                    sellSlotContainer.setItem(0, ItemStack.EMPTY);
                    cachedBalance = economy.getBalance(player.getUUID());
                    SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.2f);
                    player.sendSystemMessage(Component.literal("[거래소] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal("아이템을 " + config.formatMoney(draftPrice) + "에 등록했습니다!")
                                    .withStyle(ChatFormatting.GREEN))
                            .append(Component.literal(" (등록 수수료 -" + config.formatMoney(listingFee) + ")")
                                    .withStyle(ChatFormatting.GRAY)));
                    currentTab = Tab.ALL;
                    page = 0;
                    refreshUi(true);
                }));
    }

    private void addPriceButton(int slot, long delta, String label, String shiftLabel, net.minecraft.world.item.Item icon) {
        this.setSlot(slot, new GuiElementBuilder(icon)
                .setName(Component.literal(label)
                        .withStyle(delta > 0 ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("Shift+클릭: " + shiftLabel).withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    long nowNs = System.nanoTime();
                    if (nowNs - lastPriceClickNs < PRICE_CLICK_DEBOUNCE_NS) return;
                    lastPriceClickNs = nowNs;
                    long effectiveDelta = type.shift ? delta * 10L : delta;
                    long next = draftPrice + effectiveDelta;
                    if (effectiveDelta > 0 && next < draftPrice) next = AuctionService.MAX_LISTING_PRICE;
                    if (effectiveDelta < 0 && next > draftPrice) next = 10L;
                    draftPrice = Math.max(10L, Math.min(AuctionService.MAX_LISTING_PRICE, next));
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, effectiveDelta > 0 ? 1.2f : 0.8f);
                    updateSellPriceSlots();
                }));
    }

    private void renderListingsTab() {
        List<AuctionService.AuctionListing> pageItems;
        int totalPages;
        if (currentTab == Tab.MY_LISTINGS) {
            List<AuctionService.AuctionListing> myListings = auction.getPlayerListings(player.getUUID(), player.level().registryAccess());
            totalPages = Math.max(1, (int) Math.ceil((double) myListings.size() / PAGE_SIZE));
            if (page >= totalPages) page = totalPages - 1;
            if (page < 0) page = 0;
            int start = page * PAGE_SIZE;
            int end = Math.min(myListings.size(), start + PAGE_SIZE);
            pageItems = myListings.subList(start, end);
        } else {
            int totalCount = auction.countActiveListings();
            totalPages = Math.max(1, (int) Math.ceil((double) totalCount / PAGE_SIZE));
            if (page >= totalPages) page = totalPages - 1;
            if (page < 0) page = 0;
            pageItems = auction.getActiveListingsPage(player.level().registryAccess(), PAGE_SIZE, page * PAGE_SIZE, sortMode);
        }

        long nowMs = System.currentTimeMillis();

        for (int i = 0; i < pageItems.size() && i < PAGE_SIZE; i++) {
            AuctionService.AuctionListing listing = pageItems.get(i);
            ItemStack display = listing.item().copy();
            EnchantValueHelper.syncValueLore(display);

            ItemLore existingLore = display.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
            List<Component> lore = new ArrayList<>(existingLore.lines());
            lore.add(Component.literal("────────────────").withStyle(ChatFormatting.DARK_GRAY));
            lore.add(Component.literal("가격: " + config.formatMoney(listing.price()))
                    .withStyle(style -> style.withColor(ChatFormatting.YELLOW).withBold(true).withItalic(false)));
            lore.add(Component.literal("판매자: " + listing.sellerName())
                    .withStyle(style -> style.withColor(ChatFormatting.AQUA).withItalic(false)));

            boolean isOwn = listing.sellerUuid().equals(player.getUUID());
            boolean expired = auction.isExpired(listing.createdAt());
            long remSecs = auction.getRemainingSeconds(listing.createdAt());
            if (!expired && remSecs >= 0L) {
                long remHours = remSecs / 3600L;
                long remMins = (remSecs % 3600L) / 60L;
                String timeText = remHours > 0
                        ? remHours + "시간 " + remMins + "분"
                        : Math.max(1L, remMins) + "분";
                lore.add(Component.literal("남은 시간: " + timeText)
                        .withStyle(style -> style.withColor(remHours < 3 ? ChatFormatting.GOLD : ChatFormatting.GRAY).withItalic(false)));
            }
            boolean confirmingThis = !isOwn && confirmBuyListingId == listing.id() && confirmBuyUntilMs > nowMs;

            if (isOwn) {
                if (expired) {
                    lore.add(Component.literal("[만료됨] ▶ 클릭하여 아이템 회수")
                            .withStyle(style -> style.withColor(ChatFormatting.GOLD).withBold(true).withItalic(false)));
                } else {
                    lore.add(Component.literal("▶ 클릭하여 등록 취소 (회수)")
                            .withStyle(style -> style.withColor(ChatFormatting.RED).withItalic(false)));
                }
            } else if (confirmingThis) {
                display.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                lore.add(Component.literal("⚠ 한 번 더 클릭하여 구매 확정! (-" + config.formatMoney(listing.price()) + ")")
                        .withStyle(style -> style.withColor(ChatFormatting.YELLOW).withBold(true).withItalic(false)));
            } else {
                lore.add(Component.literal("▶ 클릭하여 구매 (2회 클릭 확인)")
                        .withStyle(style -> style.withColor(ChatFormatting.GREEN).withBold(true).withItalic(false)));
            }
            display.set(DataComponents.LORE, new ItemLore(lore));

            this.setSlot(9 + i, GuiElementBuilder.from(display).setCallback(type -> {
                if (!isNormalClick(type)) return;
                if (isOwn) {
                    if (auction.cancelListing(player, listing.id())) {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[거래소] 물품 등록을 취소하고 회수했습니다.")
                                .withStyle(ChatFormatting.YELLOW));
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[거래소] 물품을 회수할 수 없습니다. (이미 판매되었거나 오류)")
                                .withStyle(ChatFormatting.RED));
                    }
                    refreshUi(false);
                } else {
                    long clickNow = System.currentTimeMillis();
                    if (confirmBuyListingId != listing.id() || confirmBuyUntilMs <= clickNow) {
                        confirmBuyListingId = listing.id();
                        confirmBuyArmedAtMs = clickNow;
                        confirmBuyUntilMs = clickNow + CONFIRM_WINDOW_MS;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
                        refreshUi(false);
                        return;
                    }
                    if (clickNow - confirmBuyArmedAtMs < CONFIRM_DEBOUNCE_MS) {
                        return;
                    }
                    confirmBuyListingId = -1L;
                    confirmBuyArmedAtMs = 0L;
                    confirmBuyUntilMs = 0L;

                    AuctionService.BuyResult res = auction.buyListing(player, listing.id());
                    switch (res.status()) {
                        case SUCCESS -> {
                            cachedBalance = economy.getBalance(player.getUUID());
                            SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.2f);
                            player.sendSystemMessage(Component.literal("[거래소] ")
                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                    .append(Component.literal("구매 완료! (-" + config.formatMoney(listing.price()) + ")")
                                            .withStyle(ChatFormatting.GREEN)));
                        }
                        case INSUFFICIENT_FUNDS -> {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[거래소] 잔액이 부족합니다. 필요: " + config.formatMoney(listing.price()))
                                    .withStyle(ChatFormatting.RED));
                        }
                        case SELLER_BALANCE_OVERFLOW -> {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[거래소] 판매자 계좌 잔액 한도 초과로 구매할 수 없습니다.")
                                    .withStyle(ChatFormatting.RED));
                        }
                        case EXPIRED -> {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[거래소] 만료된 매물입니다.")
                                    .withStyle(ChatFormatting.RED));
                        }
                        case NOT_FOUND -> {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[거래소] 이미 판매되었거나 취소된 물품입니다.")
                                    .withStyle(ChatFormatting.RED));
                        }
                        default -> {}
                    }
                    refreshUi(false);
                }
            }));
        }

        if (totalPages > 1) {
            if (page > 0) {
                this.setSlot(48, new GuiElementBuilder(Items.ARROW)
                        .setName(Component.literal("◀ 이전 페이지").withStyle(ChatFormatting.YELLOW))
                        .setCallback(type -> {
                            if (!isNormalClick(type)) return;
                            page--;
                            confirmBuyListingId = -1L;
                            confirmBuyArmedAtMs = 0L;
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                            refreshUi(false);
                        }));
            }
            this.setSlot(49, new GuiElementBuilder(Items.BOOK)
                    .setName(Component.literal("페이지 " + (page + 1) + " / " + totalPages)
                            .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD)));
            if (page < totalPages - 1) {
                this.setSlot(50, new GuiElementBuilder(Items.ARROW)
                        .setName(Component.literal("다음 페이지 ▶").withStyle(ChatFormatting.YELLOW))
                        .setCallback(type -> {
                            if (!isNormalClick(type)) return;
                            page++;
                            confirmBuyListingId = -1L;
                            confirmBuyArmedAtMs = 0L;
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                            refreshUi(false);
                        }));
            }
        }
    }
}
