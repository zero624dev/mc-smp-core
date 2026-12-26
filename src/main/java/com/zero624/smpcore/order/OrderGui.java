package com.zero624.smpcore.order;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Optional;

/**
 * Unified 9x6 Buy Order (/order) Chest GUI with 4 tabs + inline Search Results picker:
 *  - ALL: Browse & partially/fully fulfill active orders from other players (0% seller fee)
 *  - MY_ORDERS: Manage your active/expired orders (2-click cancel refunds unfilled escrow)
 *  - CREATE: Pick item via Anvil search, Sample Drop Slot, or Special Book presets; set qty & unit price
 *  - CLAIMS: Persistent SQLite Claim Box with safe partial claiming (never drops items on floor)
 */
public class OrderGui extends SimpleGui {
    public enum Tab { ALL, MY_ORDERS, CREATE, CLAIMS, SEARCH_RESULTS }

    private static final int PAGE_SIZE = 36;
    private static final long CONFIRM_WINDOW_MS = 5000L;
    private static final long CONFIRM_DEBOUNCE_MS = 350L;

    private final OrderService orders;
    private final EconomyService economy;
    private final SmpConfig config;

    private final SimpleContainer sampleContainer;
    private final Runnable returnCallback;

    private Tab currentTab = Tab.ALL;
    private OrderService.SortMode sortMode = OrderService.SortMode.NEWEST;
    private int page = 0;

    // Create Order state
    private String selectedItemKey = null;
    private String selectedDisplayName = null;
    private int createQty = 64;
    private long createUnitPrice = 50L;

    // Search results state
    private String searchQuery = "";
    private List<OrderItemHelper.SearchEntry> searchResults = List.of();

    // Cancel confirmation state
    private long confirmCancelId = -1L;
    private long confirmCancelArmedAtMs = 0L;
    private long confirmCancelUntilMs = 0L;

    // Live refresh state
    private boolean refreshing = false;
    private boolean titleInitialized = false;
    private int tickCounter = 0;
    private long lastOrdersVersion = -1L;

    public OrderGui(ServerPlayer player, OrderService orders, EconomyService economy, SmpConfig config) {
        this(player, orders, economy, config, Tab.ALL);
    }

    public OrderGui(ServerPlayer player, OrderService orders, EconomyService economy, SmpConfig config, Tab initialTab) {
        super(MenuType.GENERIC_9x6, player, false);
        this.orders = orders;
        this.economy = economy;
        this.config = config;
        this.currentTab = initialTab != null ? initialTab : Tab.ALL;

        this.sampleContainer = new SimpleContainer(1) {
            @Override
            public int getMaxStackSize() {
                return 64;
            }

            @Override
            public void setChanged() {
                super.setChanged();
                if (!refreshing) {
                    ItemStack sample = this.getItem(0);
                    if (!sample.isEmpty()) {
                        Optional<OrderItemHelper.SearchEntry> parsed = OrderItemHelper.fromSampleStack(sample);
                        if (parsed.isPresent()) {
                            selectedItemKey = parsed.get().itemKey();
                            selectedDisplayName = parsed.get().displayName();
                            int maxStack = OrderItemHelper.getMaxStackSize(selectedItemKey);
                            if (maxStack == 1 && createQty > 16) {
                                createQty = 1;
                            }
                            SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.5f, 1.3f);
                        } else {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                            player.sendSystemMessage(Component.literal("[구매 의뢰] 해당 아이템은 구매 의뢰로 등록할 수 없습니다.")
                                    .withStyle(ChatFormatting.RED));
                        }
                    }
                    refreshUi(false);
                }
            }
        };
        this.returnCallback = () -> GuiReturnRegistry.returnContainerToPlayer(player, sampleContainer);
        refreshUi(true);
    }

    public static void openCreateTab(
            ServerPlayer player,
            OrderService orders,
            EconomyService economy,
            SmpConfig config,
            OrderItemHelper.SearchEntry preselected
    ) {
        OrderGui gui = new OrderGui(player, orders, economy, config, Tab.CREATE);
        if (preselected != null) {
            gui.selectedItemKey = preselected.itemKey();
            gui.selectedDisplayName = preselected.displayName();
            int maxStack = OrderItemHelper.getMaxStackSize(gui.selectedItemKey);
            if (maxStack == 1) {
                gui.createQty = 1;
            } else if (OrderItemHelper.isSpecialBookKey(gui.selectedItemKey)) {
                gui.createQty = 1;
                gui.createUnitPrice = 20_000L;
            }
            gui.refreshUi(false);
        }
        gui.open();
    }

    public static void openSearchResults(
            ServerPlayer player,
            OrderService orders,
            EconomyService economy,
            SmpConfig config,
            String query,
            List<OrderItemHelper.SearchEntry> results
    ) {
        OrderGui gui = new OrderGui(player, orders, economy, config, Tab.SEARCH_RESULTS);
        gui.searchQuery = query != null ? query : "";
        gui.searchResults = results != null ? results : List.of();
        gui.page = 0;
        gui.refreshUi(true);
        gui.open();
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
        if (!player.isAlive() || player.isRemoved()) return false;
        return super.onAnyClick(index, type, action);
    }

    @Override
    public void onOpen() {
        GuiReturnRegistry.track(player.getUUID(), returnCallback);
    }

    @Override
    public void onTick() {
        tickCounter++;
        if (confirmCancelId != -1L && System.currentTimeMillis() > confirmCancelUntilMs) {
            confirmCancelId = -1L;
            confirmCancelArmedAtMs = 0L;
            if (currentTab == Tab.MY_ORDERS) {
                refreshUi(false);
            }
        }
        if (tickCounter % 40 == 0 && (currentTab == Tab.ALL || currentTab == Tab.MY_ORDERS || currentTab == Tab.CLAIMS)) {
            long ver = orders.getOrdersVersion();
            if (ver != lastOrdersVersion) {
                lastOrdersVersion = ver;
                refreshUi(false);
            }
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

    private void returnSampleIfSwitchingAway(Tab targetTab) {
        if (currentTab == Tab.CREATE && targetTab != Tab.CREATE) {
            GuiReturnRegistry.returnContainerToPlayer(player, sampleContainer);
        }
    }

    private void switchTab(Tab next) {
        returnSampleIfSwitchingAway(next);
        currentTab = next;
        page = 0;
        confirmCancelId = -1L;
        confirmCancelArmedAtMs = 0L;
        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
        refreshUi(true);
    }

    private void refreshUi(boolean updateTitle) {
        refreshing = true;
        try {
            refreshUiInternal(updateTitle);
        } finally {
            refreshing = false;
        }
    }

    private void refreshUiInternal(boolean updateTitle) {
        for (int i = 0; i < 54; i++) {
            if (currentTab == Tab.CREATE && i == 22) continue;
            this.clearSlot(i);
        }

        GuiStyle.fillHeaderAndFooter(this, 6);

        int claimCount = orders.countClaimItemTypes(player.getUUID());
        long myBal = economy.getBalance(player.getUUID());

        // Tab 1 (slot 1): Browse & Fulfill
        boolean allSel = currentTab == Tab.ALL;
        GuiElementBuilder tabAll = new GuiElementBuilder(Items.WRITABLE_BOOK)
                .setName(Component.literal((allSel ? "▶ " : "") + "전체 구매 의뢰")
                        .withStyle(style -> style.withColor(ChatFormatting.GREEN).withBold(allSel).withItalic(false)))
                .addLoreLine(Component.literal("다른 유저의 구매 의뢰에 납품하고 즉시 골드를 받으세요!").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("판매자 수수료: 0% (부분 납품 가능)").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (GuiStyle.isNormalClick(type) && currentTab != Tab.ALL) switchTab(Tab.ALL);
                });
        if (allSel) tabAll.glow();
        this.setSlot(1, tabAll);

        // Tab 2 (slot 2): My Active Orders
        boolean mySel = currentTab == Tab.MY_ORDERS;
        GuiElementBuilder tabMy = new GuiElementBuilder(Items.PAPER)
                .setName(Component.literal((mySel ? "▶ " : "") + "내 의뢰 관리")
                        .withStyle(style -> style.withColor(ChatFormatting.YELLOW).withBold(mySel).withItalic(false)))
                .addLoreLine(Component.literal("진행 중인 내 의뢰 확인 및 취소(미납품 예치금 환불)").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (GuiStyle.isNormalClick(type) && currentTab != Tab.MY_ORDERS) switchTab(Tab.MY_ORDERS);
                });
        if (mySel) tabMy.glow();
        this.setSlot(2, tabMy);

        // Tab 3 (slot 3): Create Order
        boolean createSel = currentTab == Tab.CREATE || currentTab == Tab.SEARCH_RESULTS;
        GuiElementBuilder tabCreate = new GuiElementBuilder(Items.EMERALD)
                .setName(Component.literal((createSel ? "▶ " : "") + "새 구매 의뢰 등록")
                        .withStyle(style -> style.withColor(ChatFormatting.AQUA).withBold(createSel).withItalic(false)))
                .addLoreLine(Component.literal("원하는 아이템을 검색하거나 샘플을 넣어 의뢰 등록!").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("등록 시 서버 전체 채팅으로 자동 홍보됩니다.").withStyle(ChatFormatting.GOLD))
                .setCallback(type -> {
                    if (GuiStyle.isNormalClick(type) && currentTab != Tab.CREATE) switchTab(Tab.CREATE);
                });
        if (createSel) tabCreate.glow();
        this.setSlot(3, tabCreate);

        // Tab 4 (slot 4): Claim Box
        boolean claimSel = currentTab == Tab.CLAIMS;
        GuiElementBuilder tabClaims = new GuiElementBuilder(claimCount > 0 ? Items.CHEST_MINECART : Items.CHEST)
                .setName(Component.literal((claimSel ? "▶ " : "") + "수령함"
                                + (claimCount > 0 ? " (" + claimCount + "종 도착!)" : ""))
                        .withStyle(style -> style.withColor(claimCount > 0 ? ChatFormatting.GOLD : ChatFormatting.LIGHT_PURPLE)
                                .withBold(claimSel || claimCount > 0).withItalic(false)))
                .addLoreLine(Component.literal("납품된 아이템이 안전하게 보관됩니다. (오프라인 가능)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("인벤토리가 가득 차면 남는 수량은 수령함에 안전 보존됩니다.").withStyle(ChatFormatting.DARK_GRAY))
                .setCallback(type -> {
                    if (GuiStyle.isNormalClick(type) && currentTab != Tab.CLAIMS) switchTab(Tab.CLAIMS);
                });
        if (claimSel || claimCount > 0) tabClaims.glow();
        this.setSlot(4, tabClaims);

        // Sort button (slot 6) on ALL tab
        if (currentTab == Tab.ALL) {
            this.setSlot(6, new GuiElementBuilder(Items.HOPPER)
                    .setName(Component.literal("정렬: " + sortMode.label()).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("다음 정렬: " + sortMode.next().label()).withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("▶ 클릭하여 정렬 변경").withStyle(ChatFormatting.WHITE))
                    .setCallback(type -> {
                        if (!GuiStyle.isNormalClick(type)) return;
                        sortMode = sortMode.next();
                        page = 0;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                        refreshUi(false);
                    }));
        }

        // Balance info (slot 7)
        this.setSlot(7, new GuiElementBuilder(Items.GOLD_INGOT)
                .setName(Component.literal("보유 골드: " + config.formatMoney(myBal)).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("명령어: /order | /order create <아이템> <수량> <단가>").withStyle(ChatFormatting.GRAY)));

        // Close (slot 8)
        this.setSlot(8, GuiStyle.closeButton(this));

        lastOrdersVersion = orders.getOrdersVersion();
        switch (currentTab) {
            case ALL -> renderAllOrdersTab();
            case MY_ORDERS -> renderMyOrdersTab();
            case CREATE -> renderCreateTab(myBal);
            case CLAIMS -> renderClaimsTab();
            case SEARCH_RESULTS -> renderSearchResultsTab();
        }

        // Back to Main Menu (slot 45)
        this.setSlot(45, GuiStyle.backToMainMenu(player, this::cleanupOnClose));

        if (updateTitle || !titleInitialized) {
            titleInitialized = true;
            String tabTitle = switch (currentTab) {
                case ALL -> "[전체 구매 의뢰]";
                case MY_ORDERS -> "[내 의뢰 관리]";
                case CREATE -> "[새 의뢰 등록]";
                case CLAIMS -> "[아이템 수령함]";
                case SEARCH_RESULTS -> "[검색 결과: " + (searchQuery.isEmpty() ? "전체" : searchQuery) + "]";
            };
            this.setTitle(GuiStyle.title("구매 의뢰 게시판 " + tabTitle, ChatFormatting.GOLD));
        }
    }

    // ---- Tab 1: Browse & Fulfill ----

    private void renderAllOrdersTab() {
        List<OrderService.BuyOrder> list = orders.getActiveOrders(sortMode);
        if (list.isEmpty()) {
            this.setSlot(22, new GuiElementBuilder(Items.PAPER)
                    .setName(Component.literal("현재 등록된 구매 의뢰가 없습니다.").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("상단 [새 구매 의뢰 등록] 탭에서 첫 의뢰를 올려보세요!").withStyle(ChatFormatting.GRAY)));
            return;
        }

        int totalPages = Math.max(1, (int) Math.ceil((double) list.size() / PAGE_SIZE));
        if (page >= totalPages) page = totalPages - 1;
        if (page < 0) page = 0;

        int start = page * PAGE_SIZE;
        int end = Math.min(list.size(), start + PAGE_SIZE);
        int pageCount = end - start;
        int[] spacedSlots = null;
        if (pageCount <= 12) {
            int[] rows = pageCount <= 4 ? new int[]{2} : (pageCount <= 8 ? new int[]{1, 3} : new int[]{1, 2, 3});
            spacedSlots = GuiStyle.computeSpacedSlots(pageCount, rows);
        }

        for (int idx = start; idx < end; idx++) {
            OrderService.BuyOrder o = list.get(idx);
            boolean isOwn = o.buyerUuid().equals(player.getUUID());
            int remaining = o.remainingQty();
            int have = isOwn ? 0 : OrderItemHelper.countDeliverable(player, o.itemKey());
            int maxStack = OrderItemHelper.getMaxStackSize(o.itemKey());
            int oneStackBatch = Math.min(remaining, Math.min(have, maxStack));
            int allBatch = Math.min(remaining, have);
            int pct = o.totalQty() > 0 ? (int) Math.round((o.filledQty() * 100.0) / o.totalQty()) : 0;

            GuiElementBuilder el = GuiElementBuilder.from(OrderItemHelper.createIconStack(o.itemKey(), 1))
                    .setName(Component.literal(o.displayName() + " (" + String.format("%,d", remaining) + "개 남음)")
                            .withStyle(have > 0 ? ChatFormatting.GREEN : ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("의뢰자: " + o.buyerName()).withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("진행도: " + String.format("%,d / %,d개 (%d%%)", o.filledQty(), o.totalQty(), pct))
                            .withStyle(ChatFormatting.YELLOW))
                    .addLoreLine(Component.literal("개당 매입가: " + config.formatMoney(o.unitPrice())
                                    + (maxStack > 1 ? " (1세트 = " + config.formatMoney(o.unitPrice() * maxStack) + ")" : ""))
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("남은 총 보상: " + config.formatMoney(o.escrowRemaining()))
                            .withStyle(ChatFormatting.GREEN));

            long remSec = orders.getRemainingSeconds(o.createdAt());
            if (remSec >= 0) {
                el.addLoreLine(Component.literal("남은 기한: " + formatDuration(remSec)).withStyle(ChatFormatting.DARK_GRAY));
            }
            el.addLoreLine(Component.empty());

            if (isOwn) {
                el.addLoreLine(Component.literal("★ 내가 등록한 의뢰 ([내 의뢰 관리]에서 취소 가능)").withStyle(ChatFormatting.YELLOW));
            } else if (have > 0) {
                el.glow();
                el.addLoreLine(Component.literal("내 인벤토리 보유: " + String.format("%,d개", have))
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
                el.addLoreLine(Component.literal("▶ 좌클릭: " + String.format("%,d개 납품 (+%s)",
                                oneStackBatch, config.formatMoney(oneStackBatch * o.unitPrice())))
                        .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
                if (allBatch > oneStackBatch) {
                    el.addLoreLine(Component.literal("▶ Shift+좌클릭: 전량 " + String.format("%,d개 납품 (+%s)",
                                    allBatch, config.formatMoney(allBatch * o.unitPrice())))
                            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
                }
                el.setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    boolean deliverAll = (type == ClickType.MOUSE_LEFT_SHIFT || type == ClickType.MOUSE_RIGHT_SHIFT);
                    int cap = deliverAll ? Integer.MAX_VALUE : maxStack;
                    handleFulfillClick(o.id(), cap);
                });
            } else {
                el.addLoreLine(Component.literal("내 인벤토리 보유: 0개 (인챈트·이름변경 장비 제외)").withStyle(ChatFormatting.DARK_GRAY));
            }

            int slot = (spacedSlots != null) ? spacedSlots[idx - start] : (9 + (idx - start));
            this.setSlot(slot, el);
        }

        GuiStyle.renderPagination(this, player, page, totalPages,
                () -> { page--; refreshUi(false); },
                () -> { page++; refreshUi(false); });
    }

    private void handleFulfillClick(long orderId, int maxQty) {
        OrderService.FulfillResult res = orders.fulfillOrder(player, orderId, maxQty);
        switch (res.status()) {
            case SUCCESS -> {
                SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.3f);
                player.sendSystemMessage(Component.literal("✦ [구매 의뢰] ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal(res.buyerName() + "님의 의뢰에 " + res.displayName() + " "
                                + String.format("%,d개", res.deliveredQty()) + " 납품 완료! ").withStyle(ChatFormatting.WHITE))
                        .append(Component.literal("+" + config.formatMoney(res.payoutGold()))
                                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
            }
            case NO_MATCHING_ITEMS -> {
                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                player.sendSystemMessage(Component.literal("[구매 의뢰] 납품 가능한 일반 아이템이 인벤토리에 없습니다.")
                        .withStyle(ChatFormatting.RED));
            }
            case NOT_FOUND, ALREADY_COMPLETE -> {
                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                player.sendSystemMessage(Component.literal("[구매 의뢰] 이미 완료되거나 취소된 의뢰입니다.")
                        .withStyle(ChatFormatting.YELLOW));
            }
            case EXPIRED -> {
                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                player.sendSystemMessage(Component.literal("[구매 의뢰] 만료된 의뢰입니다.").withStyle(ChatFormatting.RED));
            }
            case OWN_ORDER -> {
                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                player.sendSystemMessage(Component.literal("[구매 의뢰] 본인의 의뢰에는 납품할 수 없습니다.").withStyle(ChatFormatting.RED));
            }
            case SELLER_BALANCE_OVERFLOW -> {
                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                player.sendSystemMessage(Component.literal("[구매 의뢰] 계좌 한도 초과로 정산할 수 없습니다.").withStyle(ChatFormatting.RED));
            }
        }
        refreshUi(false);
    }

    // ---- Tab 2: My Active Orders ----

    private void renderMyOrdersTab() {
        List<OrderService.BuyOrder> mine = orders.getBuyerOrders(player.getUUID());
        if (mine.isEmpty()) {
            this.setSlot(22, new GuiElementBuilder(Items.PAPER)
                    .setName(Component.literal("진행 중인 내 구매 의뢰가 없습니다.").withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("상단 [새 구매 의뢰 등록] 탭에서 의뢰를 등록해보세요!").withStyle(ChatFormatting.YELLOW)));
            return;
        }

        int displayCount = Math.min(mine.size(), 12);
        int[] rows = displayCount <= 4 ? new int[]{2} : (displayCount <= 8 ? new int[]{1, 3} : new int[]{1, 2, 3});
        int[] slots = GuiStyle.computeSpacedSlots(displayCount, rows);

        for (int i = 0; i < displayCount; i++) {
            OrderService.BuyOrder o = mine.get(i);
            boolean expired = orders.isExpired(o.createdAt());
            boolean confirming = (confirmCancelId == o.id() && System.currentTimeMillis() <= confirmCancelUntilMs);
            int pct = o.totalQty() > 0 ? (int) Math.round((o.filledQty() * 100.0) / o.totalQty()) : 0;

            GuiElementBuilder el = confirming
                    ? new GuiElementBuilder(Items.TNT).glow()
                    : GuiElementBuilder.from(OrderItemHelper.createIconStack(o.itemKey(), 1));

            el.setName(Component.literal(confirming
                            ? "⚠ 한 번 더 클릭하여 의뢰 취소 확정!"
                            : o.displayName() + (expired ? " [만료됨]" : ""))
                            .withStyle(confirming ? ChatFormatting.RED : (expired ? ChatFormatting.GRAY : ChatFormatting.AQUA), ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("진행도: " + String.format("%,d / %,d개 (%d%%)", o.filledQty(), o.totalQty(), pct))
                            .withStyle(ChatFormatting.YELLOW))
                    .addLoreLine(Component.literal("개당 매입가: " + config.formatMoney(o.unitPrice())).withStyle(ChatFormatting.GOLD))
                    .addLoreLine(Component.literal("취소 시 환불 예치금: " + config.formatMoney(o.escrowRemaining()))
                            .withStyle(ChatFormatting.GREEN))
                    .addLoreLine(Component.literal("※ 이미 납품된 아이템은 [수령함]에 안전 보관됩니다.").withStyle(ChatFormatting.DARK_GRAY))
                    .addLoreLine(Component.literal(confirming
                            ? "▶ 5초 내 재클릭 시 취소 및 예치금 환불"
                            : "▶ 클릭하여 의뢰 취소 (2회 클릭 확인)")
                            .withStyle(ChatFormatting.RED))
                    .setCallback(type -> {
                        if (!GuiStyle.isNormalClick(type)) return;
                        long now = System.currentTimeMillis();
                        if (confirmCancelId != o.id() || now > confirmCancelUntilMs) {
                            confirmCancelId = o.id();
                            confirmCancelArmedAtMs = now;
                            confirmCancelUntilMs = now + CONFIRM_WINDOW_MS;
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.8f);
                            refreshUi(false);
                            return;
                        }
                        if (now - confirmCancelArmedAtMs < CONFIRM_DEBOUNCE_MS) return;
                        confirmCancelId = -1L;
                        long refunded = orders.cancelOrder(player, o.id());
                        if (refunded >= 0L) {
                            SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.0f);
                            player.sendSystemMessage(Component.literal("[구매 의뢰] " + o.displayName() + " 의뢰를 취소했습니다. "
                                            + (refunded > 0L ? "(예치금 +" + config.formatMoney(refunded) + " 환불)" : ""))
                                    .withStyle(ChatFormatting.YELLOW));
                        } else if (refunded == OrderService.CANCEL_OVERFLOW) {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                            player.sendSystemMessage(Component.literal("[구매 의뢰] 예치금 환불 시 계좌 한도를 초과합니다. 잔액을 먼저 정리해주세요.")
                                    .withStyle(ChatFormatting.RED));
                        } else {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                            player.sendSystemMessage(Component.literal("[구매 의뢰] 이미 완료되었거나 존재하지 않는 의뢰입니다.")
                                    .withStyle(ChatFormatting.RED));
                        }
                        refreshUi(false);
                    });
            this.setSlot(slots[i], el);
        }
    }

    // ---- Tab 3: Create New Order ----

    private void renderCreateTab(long myBal) {
        // Subtle inner backdrop panes around sample slot 22
        GuiElementBuilder guide = new GuiElementBuilder(Items.STAINED_GLASS_PANE.lime())
                .setName(Component.literal("샘플 아이템을 가운데 슬롯에 넣거나 위 버튼으로 검색하세요!")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("샘플 아이템은 소모되지 않고 자동으로 반환됩니다.").withStyle(ChatFormatting.GRAY));
        this.setSlot(21, guide);
        this.setSlot(23, guide);

        // Real sample input slot (slot 22)
        if (this.getCustomSlot(22) == null) {
            Slot s = new Slot(sampleContainer, 0, 0, 0, Slot.Section.INPUT);
            s.index = 22;
            this.setSlot(22, s);
        }

        // Search Button via AnvilInputGui (slot 13)
        this.setSlot(13, new GuiElementBuilder(Items.SPYGLASS)
                .glow()
                .setName(Component.literal("🔍 아이템 이름으로 검색하기 (모루 입력)").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("샘플이 없어도 한글/영문으로 모든 아이템을 검색할 수 있습니다!").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("예: 석영, 겉날개, 고대 잔해, 돌풍, quartz, shulker").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("▶ 클릭하여 검색창 열기").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                    GuiReturnRegistry.returnContainerToPlayer(player, sampleContainer);
                    new OrderSearchAnvilGui(player, orders, economy, config).open();
                }));

        // Quick Preset Special Upgrade Books (slots 10, 19, 28)
        String[] bookKeys = {"minecraft:soul_speed", "minecraft:swift_sneak", "minecraft:wind_burst"};
        int[] presetSlots = {10, 19, 28};
        for (int i = 0; i < bookKeys.length; i++) {
            String orderKey = OrderItemHelper.specialBookOrderKey(bookKeys[i]);
            String label = OrderItemHelper.resolveDisplayName(orderKey);
            boolean sel = orderKey.equals(selectedItemKey);
            GuiElementBuilder pb = new GuiElementBuilder(Items.ENCHANTED_BOOK)
                    .setName(Component.literal((sel ? "▶ " : "") + label)
                            .withStyle(sel ? ChatFormatting.GOLD : ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("클릭하여 [특수 강화서] 구매 의뢰로 빠른 선택").withStyle(ChatFormatting.GRAY))
                    .setCallback(type -> {
                        if (!GuiStyle.isNormalClick(type)) return;
                        GuiReturnRegistry.returnContainerToPlayer(player, sampleContainer);
                        selectedItemKey = orderKey;
                        selectedDisplayName = label;
                        createQty = 1;
                        if (createUnitPrice < 5_000L) createUnitPrice = 20_000L;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.2f);
                        refreshUi(false);
                    });
            if (sel) pb.glow();
            this.setSlot(presetSlots[i], pb);
        }

        // Selected item preview card (slot 15)
        if (selectedItemKey != null) {
            this.setSlot(15, GuiElementBuilder.from(OrderItemHelper.createIconStack(selectedItemKey, 1))
                    .glow()
                    .setName(Component.literal("선택된 아이템: " + selectedDisplayName)
                            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("목표 수량: " + String.format("%,d개", createQty)).withStyle(ChatFormatting.YELLOW))
                    .addLoreLine(Component.literal("개당 매입가: " + config.formatMoney(createUnitPrice)).withStyle(ChatFormatting.GREEN)));
        } else {
            this.setSlot(15, new GuiElementBuilder(Items.STAINED_GLASS_PANE.gray())
                    .setName(Component.literal("아직 아이템이 선택되지 않았습니다").withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("샘플을 슬롯에 넣거나 [아이템 검색]을 눌러주세요.").withStyle(ChatFormatting.DARK_GRAY)));
        }

        // Quantity Adjusters (Row 3: slots 29, 30, 31 = minus; 32 = label; 33, 34, 35 = plus)
        placeQtyBtn(29, -64, Items.CONCRETE.red());
        placeQtyBtn(30, -16, Items.DYED_TERRACOTTA.red());
        placeQtyBtn(31, -1, Items.STAINED_GLASS_PANE.red());
        this.setSlot(32, new GuiElementBuilder(Items.CHEST)
                .setName(Component.literal("의뢰 수량: " + String.format("%,d개", createQty))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("최대 " + String.format("%,d개", config.orderMaxQuantity) + " | Shift+클릭 시 10배 조절")
                        .withStyle(ChatFormatting.GRAY)));
        placeQtyBtn(33, +1, Items.STAINED_GLASS_PANE.lime());
        placeQtyBtn(34, +16, Items.DYED_TERRACOTTA.lime());
        placeQtyBtn(35, +64, Items.CONCRETE.lime());

        // Unit Price Adjusters (Row 4: slots 37, 38, 39 = minus; 40 = Confirm!; 41, 42, 43 = plus)
        placePriceBtn(37, -1_000L, Items.CONCRETE.red());
        placePriceBtn(38, -100L, Items.DYED_TERRACOTTA.red());
        placePriceBtn(39, -10L, Items.STAINED_GLASS_PANE.red());
        placePriceBtn(41, +10L, Items.STAINED_GLASS_PANE.lime());
        placePriceBtn(42, +100L, Items.DYED_TERRACOTTA.lime());
        placePriceBtn(43, +1_000L, Items.CONCRETE.lime());

        // Confirm & Post Order Button (slot 40)
        long escrow = (long) createQty * createUnitPrice;
        long fee = orders.computeCreationFee(escrow);
        long total = escrow + fee;
        boolean ready = selectedItemKey != null && myBal >= total;

        GuiElementBuilder confirm = new GuiElementBuilder(ready ? Items.EMERALD_BLOCK : Items.REDSTONE_BLOCK)
                .setName(Component.literal(selectedItemKey == null
                                ? "아이템을 먼저 선택해주세요"
                                : "✔ 구매 의뢰 등록하기 (" + selectedDisplayName + ")")
                        .withStyle(ready ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("수량: " + String.format("%,d개", createQty)
                        + " × 개당 " + config.formatMoney(createUnitPrice)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("예치금: " + config.formatMoney(escrow)).withStyle(ChatFormatting.GOLD))
                .addLoreLine(Component.literal(String.format("등록 수수료 (%.0f%%): %s",
                        config.orderCreationFeeRate * 100.0, config.formatMoney(fee))).withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("총 차감 금액: " + config.formatMoney(total)
                                + (myBal >= total ? "" : " (잔액 부족!)"))
                        .withStyle(myBal >= total ? ChatFormatting.AQUA : ChatFormatting.RED, ChatFormatting.BOLD))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal("★ 등록 시 서버 전체 채팅으로 자동 공지됩니다!").withStyle(ChatFormatting.LIGHT_PURPLE))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    if (selectedItemKey == null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        return;
                    }
                    String err = orders.createOrder(player, selectedItemKey, selectedDisplayName, createQty, createUnitPrice);
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[구매 의뢰] " + err).withStyle(ChatFormatting.RED));
                        refreshUi(false);
                    } else {
                        SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
                        GuiReturnRegistry.returnContainerToPlayer(player, sampleContainer);
                        selectedItemKey = null;
                        selectedDisplayName = null;
                        switchTab(Tab.MY_ORDERS);
                    }
                });
        if (ready) confirm.glow();
        this.setSlot(40, confirm);
    }

    private void placeQtyBtn(int slot, int delta, net.minecraft.world.item.Item icon) {
        String sign = delta > 0 ? "+" : "";
        this.setSlot(slot, new GuiElementBuilder(icon)
                .setName(Component.literal("수량 " + sign + delta + "개")
                        .withStyle(delta > 0 ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("Shift+클릭 시 " + sign + (delta * 10) + "개 조절").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    int mult = (type == ClickType.MOUSE_LEFT_SHIFT || type == ClickType.MOUSE_RIGHT_SHIFT) ? 10 : 1;
                    int maxQ = Math.max(1, config.orderMaxQuantity);
                    createQty = Math.max(1, Math.min(maxQ, createQty + delta * mult));
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, delta > 0 ? 1.2f : 0.9f);
                    refreshUi(false);
                }));
    }

    private void placePriceBtn(int slot, long delta, net.minecraft.world.item.Item icon) {
        String sign = delta > 0 ? "+" : "-";
        long abs = Math.abs(delta);
        this.setSlot(slot, new GuiElementBuilder(icon)
                .setName(Component.literal("단가 " + sign + config.formatMoney(abs))
                        .withStyle(delta > 0 ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("Shift+클릭 시 " + sign + config.formatMoney(abs * 10L) + " 조절").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    long mult = (type == ClickType.MOUSE_LEFT_SHIFT || type == ClickType.MOUSE_RIGHT_SHIFT) ? 10L : 1L;
                    createUnitPrice = Math.max(1L, Math.min(100_000_000L, createUnitPrice + delta * mult));
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, delta > 0 ? 1.2f : 0.9f);
                    refreshUi(false);
                }));
    }

    // ---- Tab 4: Claim Box ----

    private void renderClaimsTab() {
        List<OrderService.ClaimEntry> claims = orders.getClaimEntries(player.getUUID());
        if (claims.isEmpty()) {
            this.setSlot(22, new GuiElementBuilder(Items.CHEST)
                    .setName(Component.literal("수령함이 비어 있습니다.").withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("내 구매 의뢰에 아이템이 납품되면 이곳에 안전 보관됩니다.").withStyle(ChatFormatting.DARK_GRAY)));
            return;
        }

        int totalPages = Math.max(1, (int) Math.ceil((double) claims.size() / PAGE_SIZE));
        if (page >= totalPages) page = totalPages - 1;
        if (page < 0) page = 0;

        int start = page * PAGE_SIZE;
        int end = Math.min(claims.size(), start + PAGE_SIZE);
        int pageCount = end - start;
        int[] spacedSlots = null;
        if (pageCount <= 12) {
            int[] rows = pageCount <= 4 ? new int[]{2} : (pageCount <= 8 ? new int[]{1, 3} : new int[]{1, 2, 3});
            spacedSlots = GuiStyle.computeSpacedSlots(pageCount, rows);
        }

        for (int idx = start; idx < end; idx++) {
            OrderService.ClaimEntry entry = claims.get(idx);
            int capacity = OrderItemHelper.computeInventoryCapacity(player, entry.itemKey());

            GuiElementBuilder el = GuiElementBuilder.from(OrderItemHelper.createIconStack(entry.itemKey(), 1))
                    .glow()
                    .setName(Component.literal(entry.displayName() + " × " + String.format("%,d개", entry.quantity()))
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("인벤토리 수령 가능 공간: " + String.format("%,d개", capacity))
                            .withStyle(capacity > 0 ? ChatFormatting.GREEN : ChatFormatting.RED))
                    .addLoreLine(Component.literal(capacity > 0
                                    ? "▶ 클릭하여 가능한 만큼 안전 수령 (넘치는 수량은 보관 유지)"
                                    : "✘ 인벤토리 공간을 비운 뒤 다시 클릭해주세요!")
                            .withStyle(capacity > 0 ? ChatFormatting.YELLOW : ChatFormatting.RED))
                    .setCallback(type -> {
                        if (!GuiStyle.isNormalClick(type)) return;
                        OrderService.ClaimResult res = orders.claimItem(player, entry.itemKey());
                        if (res.claimedQty() <= 0) {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                            player.sendSystemMessage(Component.literal("[구매 의뢰] 인벤토리 공간이 부족합니다! 가방을 비우고 다시 시도해주세요.")
                                    .withStyle(ChatFormatting.RED));
                        } else {
                            SoundHelper.play(player, SoundEvents.ITEM_PICKUP, 0.7f, 1.2f);
                            if (res.remainingQty() > 0) {
                                player.sendSystemMessage(Component.literal("[구매 의뢰] 인벤토리 공간 한도로 " + res.displayName()
                                                + " " + String.format("%,d개", res.claimedQty()) + "만 먼저 수령했습니다. (수령함 잔여: "
                                                + String.format("%,d개", res.remainingQty()) + ")")
                                        .withStyle(ChatFormatting.YELLOW));
                            } else {
                                player.sendSystemMessage(Component.literal("✦ [구매 의뢰] " + res.displayName()
                                                + " " + String.format("%,d개", res.claimedQty()) + " 수령 완료!")
                                        .withStyle(ChatFormatting.GREEN));
                            }
                        }
                        refreshUi(false);
                    });
            int slot = (spacedSlots != null) ? spacedSlots[idx - start] : (9 + (idx - start));
            this.setSlot(slot, el);
        }

        GuiStyle.renderPagination(this, player, page, totalPages,
                () -> { page--; refreshUi(false); },
                () -> { page++; refreshUi(false); });

        // Claim All Fitting button (centered at slot 49 on single page; slot 53 when pagination occupies 48..50)
        int claimAllSlot = (totalPages > 1) ? 53 : 49;
        this.setSlot(claimAllSlot, new GuiElementBuilder(Items.HOPPER)
                .glow()
                .setName(Component.literal("가능한 만큼 전체 수령").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("인벤토리에 들어가는 만큼 모든 도착 아이템을 한 번에 수령합니다.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("공간이 부족해도 바닥에 드롭되지 않고 안전하게 남습니다.").withStyle(ChatFormatting.DARK_GRAY))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    int claimed = orders.claimAllFitting(player);
                    if (claimed <= 0) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[구매 의뢰] 인벤토리 공간이 부족해 수령할 수 없습니다.")
                                .withStyle(ChatFormatting.RED));
                    } else {
                        SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.6f, 1.3f);
                        player.sendSystemMessage(Component.literal("✦ [구매 의뢰] 수령함에서 총 "
                                        + String.format("%,d개", claimed) + " 아이템을 수령했습니다!")
                                .withStyle(ChatFormatting.GREEN));
                    }
                    refreshUi(false);
                }));
    }

    // ---- Inline Search Results Tab ----

    private void renderSearchResultsTab() {
        if (searchResults.isEmpty()) {
            this.setSlot(22, new GuiElementBuilder(Items.BARRIER)
                    .setName(Component.literal("일치하는 아이템이 없습니다.").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("다시 검색하거나 샘플 아이템을 직접 넣어주세요.").withStyle(ChatFormatting.GRAY)));
        } else {
            int totalPages = Math.max(1, (int) Math.ceil((double) searchResults.size() / PAGE_SIZE));
            if (page >= totalPages) page = totalPages - 1;
            if (page < 0) page = 0;

            int start = page * PAGE_SIZE;
            int end = Math.min(searchResults.size(), start + PAGE_SIZE);
            for (int idx = start; idx < end; idx++) {
                OrderItemHelper.SearchEntry entry = searchResults.get(idx);
                this.setSlot(9 + (idx - start), GuiElementBuilder.from(entry.previewIcon().copy())
                        .setName(Component.literal(entry.displayName()).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                        .addLoreLine(Component.literal("ID: " + entry.itemKey()).withStyle(ChatFormatting.DARK_GRAY))
                        .addLoreLine(Component.literal("▶ 클릭하여 이 아이템으로 의뢰 설정").withStyle(ChatFormatting.YELLOW))
                        .setCallback(type -> {
                            if (!GuiStyle.isNormalClick(type)) return;
                            selectedItemKey = entry.itemKey();
                            selectedDisplayName = entry.displayName();
                            int maxStack = OrderItemHelper.getMaxStackSize(selectedItemKey);
                            if (maxStack == 1) {
                                createQty = 1;
                            } else if (OrderItemHelper.isSpecialBookKey(selectedItemKey)) {
                                createQty = 1;
                                if (createUnitPrice < 5_000L) createUnitPrice = 20_000L;
                            }
                            switchTab(Tab.CREATE);
                        }));
            }

            GuiStyle.renderPagination(this, player, page, totalPages,
                    () -> { page--; refreshUi(false); },
                    () -> { page++; refreshUi(false); });
        }

        // Re-search button (slot 47)
        this.setSlot(47, new GuiElementBuilder(Items.SPYGLASS)
                .setName(Component.literal("🔍 다시 검색하기").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                    new OrderSearchAnvilGui(player, orders, economy, config).open();
                }));
    }

    private static String formatDuration(long secs) {
        long days = secs / 86400L;
        long hours = (secs % 86400L) / 3600L;
        long mins = (secs % 3600L) / 60L;
        if (days > 0) return days + "일 " + hours + "시간";
        if (hours > 0) return hours + "시간 " + mins + "분";
        return Math.max(1L, mins) + "분";
    }
}
