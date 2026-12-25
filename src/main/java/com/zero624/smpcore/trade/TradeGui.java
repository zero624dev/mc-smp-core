package com.zero624.smpcore.trade;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.GuiReturnRegistry;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public class TradeGui extends SimpleGui {
    // 11 real item slots + 1 dedicated visual Gold Check slot (30 / 35) inside each 4x3 offer window
    private static final int[] MY_SLOTS = {9, 10, 11, 12, 18, 19, 20, 21, 27, 28, 29};
    private static final int MY_GOLD_OFFER_SLOT = 30;
    private static final int[] THEIR_SLOTS = {14, 15, 16, 17, 23, 24, 25, 26, 32, 33, 34};
    private static final int THEIR_GOLD_OFFER_SLOT = 35;
    private static final long GOLD_CLICK_DEBOUNCE_NS = 120_000_000L; // Prevents Minecraft GUI spam-click phantom double-fires

    private final TradeSession session;
    private final boolean isSideA;
    private final EconomyService economy;
    private final SmpConfig config;
    private final Runnable disconnectReturn;
    private boolean titleInitialized = false;
    private boolean wasLocked = false;
    private long lastGoldClickNs = 0L;
    private long cachedBalance = 0L;
    private int tickCounter = 0;

    public TradeGui(ServerPlayer player, TradeSession session, boolean isSideA, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x6, player, false);
        this.session = session;
        this.isSideA = isSideA;
        this.economy = economy;
        this.config = config;
        this.cachedBalance = economy.getBalance(player.getUUID());
        this.disconnectReturn = () -> session.cancel(player.getName().getString() + "님의 접속이 종료되어 거래가 취소되었습니다.", this);
        refreshUi();
    }

    private static boolean isNormalClick(ClickType type) {
        return type == ClickType.MOUSE_LEFT
                || type == ClickType.MOUSE_RIGHT
                || type == ClickType.MOUSE_LEFT_SHIFT
                || type == ClickType.MOUSE_RIGHT_SHIFT;
    }

    void untrackDisconnect() {
        GuiReturnRegistry.untrack(player.getUUID(), disconnectReturn);
    }

    @Override
    public boolean stillValid() {
        return player.isAlive() && !player.isRemoved() && !session.isFinished();
    }

    @Override
    public boolean canSpectatorsClick() {
        return false;
    }

    @Override
    public boolean onAnyClick(int index, ClickType type, ContainerInput action) {
        if (!player.isAlive() || player.isRemoved() || session.isFinished()) {
            return false;
        }
        return super.onAnyClick(index, type, action);
    }

    @Override
    public void onOpen() {
        GuiReturnRegistry.track(player.getUUID(), disconnectReturn);
    }

    @Override
    public void onTick() {
        if (session.isFinished()) return;
        tickCounter++;
        boolean locked = session.isLocked();
        if (wasLocked && !locked) {
            wasLocked = false;
            updateReadyButton();
        } else if (locked && tickCounter % 10 == 0) {
            wasLocked = true;
            updateReadyButton();
        }
        if (tickCounter % 60 == 0) {
            cachedBalance = economy.getBalance(player.getUUID());
            updateMyGoldSlot();
        }
    }

    private void handleClose(String reason) {
        untrackDisconnect();
        if (!session.isFinished()) {
            session.cancel(reason, this);
        }
    }

    @Override
    public void onManualClose() {
        handleClose(player.isAlive()
                ? player.getName().getString() + "님이 거래 창을 닫아 거래가 취소되었습니다."
                : player.getName().getString() + "님이 사망하여 거래가 취소되었습니다.");
    }

    @Override
    public void onRemoved() {
        handleClose(player.getName().getString() + "님이 거래 창을 닫아 거래가 취소되었습니다.");
    }

    private static int countNonEmpty(SimpleContainer container) {
        int count = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (!container.getItem(i).isEmpty()) count++;
        }
        return count;
    }

    private void updateGoldOfferDisplaySlots() {
        ServerPlayer other = isSideA ? session.playerB : session.playerA;
        long myGold = isSideA ? session.goldA : session.goldB;
        long theirGold = isSideA ? session.goldB : session.goldA;

        // Inside MY trade offer box (slot 30): glowing Cash Check appears when offering gold
        if (myGold > 0L) {
            this.setSlot(MY_GOLD_OFFER_SLOT, new GuiElementBuilder(Items.PAPER)
                    .glow()
                    .setName(Component.literal("✦ [상대에게 줄 골드] " + config.formatMoney(myGold))
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("📤 " + other.getName().getString() + "님에게 지급할 골드 수표입니다.")
                            .withStyle(ChatFormatting.RED))
                    .addLoreLine(Component.literal("거래 확정 시 내 계좌에서 즉시 송금됩니다.")
                            .withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.empty())
                    .addLoreLine(Component.literal("▶ 클릭하여 줄 골드를 0G로 초기화")
                            .withStyle(ChatFormatting.YELLOW))
                    .setCallback(type -> {
                        if (!isNormalClick(type)) return;
                        long cur = isSideA ? session.goldA : session.goldB;
                        if (cur > 0L) {
                            session.adjustGold(isSideA, -cur);
                        }
                    }));
        } else {
            this.clearSlot(MY_GOLD_OFFER_SLOT);
        }

        // Inside THEIR trade offer box (slot 35): glowing Cash Check appears when they offer gold
        if (theirGold > 0L) {
            this.setSlot(THEIR_GOLD_OFFER_SLOT, new GuiElementBuilder(Items.PAPER)
                    .glow()
                    .setName(Component.literal("✦ [상대에게 받을 골드] " + config.formatMoney(theirGold))
                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("📥 " + other.getName().getString() + "님이 나에게 지급할 골드 수표입니다.")
                            .withStyle(ChatFormatting.AQUA))
                    .addLoreLine(Component.literal("거래 확정 시 내 계좌로 즉시 입금됩니다.")
                            .withStyle(ChatFormatting.GRAY)));
        } else {
            this.clearSlot(THEIR_GOLD_OFFER_SLOT);
        }
    }

    private void updateMyGoldSlot() {
        long myGold = isSideA ? session.goldA : session.goldB;
        GuiElementBuilder btn = new GuiElementBuilder(Items.GOLD_INGOT)
                .setName(Component.literal("📤 상대에게 줄 골드: " + config.formatMoney(myGold))
                        .withStyle(myGold > 0L ? ChatFormatting.GOLD : ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("내 보유 잔액: " + config.formatMoney(cachedBalance))
                        .withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("골드를 추가하면 위 거래 창에 수표로 표시됩니다.")
                        .withStyle(ChatFormatting.DARK_AQUA));
        if (myGold > 0L) {
            btn.glow();
        }
        this.setSlot(47, btn);
    }

    private void updateTheirGoldSlot() {
        long theirGold = isSideA ? session.goldB : session.goldA;
        GuiElementBuilder btn = new GuiElementBuilder(Items.GOLD_NUGGET)
                .setName(Component.literal("📥 상대에게 받을 골드: " + config.formatMoney(theirGold))
                        .withStyle(theirGold > 0L ? ChatFormatting.GREEN : ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("상대가 골드를 올리면 오른쪽 거래 창에 수표로 표시됩니다.")
                        .withStyle(ChatFormatting.GRAY));
        if (theirGold > 0L) {
            btn.glow();
        }
        this.setSlot(52, btn);
    }

    private void updateReadyButton() {
        boolean myReady = isSideA ? session.readyA : session.readyB;
        boolean locked = session.isLocked();
        wasLocked = locked;

        SimpleContainer myContainer = isSideA ? session.containerA : session.containerB;
        SimpleContainer theirContainer = isSideA ? session.containerB : session.containerA;
        int myItems = countNonEmpty(myContainer);
        int theirItems = countNonEmpty(theirContainer);
        long myGold = isSideA ? session.goldA : session.goldB;
        long theirGold = isSideA ? session.goldB : session.goldA;

        String giveSummary = formatOfferSummary(myItems, myGold);
        String recvSummary = formatOfferSummary(theirItems, theirGold);

        GuiElementBuilder readyBtn;
        if (locked) {
            long secs = session.getLockSecondsRemaining();
            readyBtn = new GuiElementBuilder(Items.STAINED_GLASS_PANE.orange())
                    .setName(Component.literal("⏳ 제안 변경 확인 중... (" + secs + "초)")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("📤 내가 주는 것: " + giveSummary).withStyle(ChatFormatting.RED))
                    .addLoreLine(Component.literal("📥 내가 받는 것: " + recvSummary).withStyle(ChatFormatting.GREEN))
                    .addLoreLine(Component.literal("사기 방지를 위해 제안 변경 후 잠시 대기합니다.").withStyle(ChatFormatting.GRAY))
                    .setCallback(type -> {
                        if (isNormalClick(type)) session.toggleReady(isSideA);
                    });
        } else {
            readyBtn = new GuiElementBuilder(myReady ? Items.EMERALD_BLOCK : Items.WOOL.lime())
                    .setName(Component.literal(myReady ? "✔ 거래 확정됨 (클릭 시 취소)" : "▶ 거래 확정하기 (READY)")
                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("📤 내가 주는 것: " + giveSummary).withStyle(ChatFormatting.RED))
                    .addLoreLine(Component.literal("📥 내가 받는 것: " + recvSummary).withStyle(ChatFormatting.GREEN))
                    .addLoreLine(Component.literal("양쪽 모두 확정하면 즉시 교환됩니다.").withStyle(ChatFormatting.GRAY))
                    .setCallback(type -> {
                        if (isNormalClick(type)) session.toggleReady(isSideA);
                    });
            if (myReady) readyBtn.glow();
        }
        this.setSlot(49, readyBtn);
    }

    private String formatOfferSummary(int itemStacks, long gold) {
        if (itemStacks <= 0 && gold <= 0L) return "없음";
        if (itemStacks > 0 && gold > 0L) return "아이템 " + itemStacks + "칸 + " + config.formatMoney(gold);
        if (gold > 0L) return config.formatMoney(gold);
        return "아이템 " + itemStacks + "칸";
    }

    private void handleGoldButtonClick(ClickType type, long normalDelta, long shiftDelta) {
        if (!isNormalClick(type)) return;
        long nowNs = System.nanoTime();
        if (nowNs - lastGoldClickNs < GOLD_CLICK_DEBOUNCE_NS) return;
        lastGoldClickNs = nowNs;
        session.adjustGold(isSideA, type.shift ? shiftDelta : normalDelta);
    }

    /**
     * Updates gold check displays, gold readouts, head summaries, and ready panes/button without overwriting
     * the gold-adjust buttons, eliminating slot-sync churn when clicking rapidly.
     */
    void refreshGoldAndReadyOnly() {
        ServerPlayer other = isSideA ? session.playerB : session.playerA;
        long myGold = isSideA ? session.goldA : session.goldB;
        long theirGold = isSideA ? session.goldB : session.goldA;
        boolean myReady = isSideA ? session.readyA : session.readyB;
        boolean theirReady = isSideA ? session.readyB : session.readyA;
        cachedBalance = economy.getBalance(player.getUUID());

        this.setSlot(1, new GuiElementBuilder(Items.PLAYER_HEAD)
                .setProfile(player.getGameProfile())
                .setName(Component.literal("📤 내가 줄 제안 (" + player.getName().getString() + ")")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("줄 골드: " + config.formatMoney(myGold)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("상태: " + (myReady ? "✔ 거래 확정" : "대기 중"))
                        .withStyle(myReady ? ChatFormatting.GREEN : ChatFormatting.GRAY)));

        this.setSlot(7, new GuiElementBuilder(Items.PLAYER_HEAD)
                .setProfile(other.getGameProfile())
                .setName(Component.literal("📥 내가 받을 제안 (" + other.getName().getString() + ")")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("받을 골드: " + config.formatMoney(theirGold)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("상태: " + (theirReady ? "✔ 거래 확정" : "대기 중"))
                        .withStyle(theirReady ? ChatFormatting.GREEN : ChatFormatting.GRAY)));

        updateGoldOfferDisplaySlots();

        GuiElementBuilder myStatusPane = new GuiElementBuilder(myReady ? Items.STAINED_GLASS_PANE.lime() : Items.STAINED_GLASS_PANE.yellow())
                .setName(Component.literal(myReady ? "내 상태: ✔ 확정 완료" : "내 상태: 준비 대기")
                        .withStyle(myReady ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        GuiElementBuilder theirStatusPane = new GuiElementBuilder(theirReady ? Items.STAINED_GLASS_PANE.lime() : Items.STAINED_GLASS_PANE.yellow())
                .setName(Component.literal(theirReady ? "상대 상태: ✔ 확정 완료" : "상대 상태: 준비 대기")
                        .withStyle(theirReady ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        for (int i = 36; i < 40; i++) this.setSlot(i, myStatusPane);
        for (int i = 41; i < 45; i++) this.setSlot(i, theirStatusPane);

        updateMyGoldSlot();
        updateReadyButton();
        updateTheirGoldSlot();
    }

    void refreshUi() {
        ServerPlayer other = isSideA ? session.playerB : session.playerA;
        SimpleContainer myContainer = isSideA ? session.containerA : session.containerB;
        SimpleContainer theirContainer = isSideA ? session.containerB : session.containerA;
        long myGold = isSideA ? session.goldA : session.goldB;
        long theirGold = isSideA ? session.goldB : session.goldA;
        boolean myReady = isSideA ? session.readyA : session.readyB;
        boolean theirReady = isSideA ? session.readyB : session.readyA;
        cachedBalance = economy.getBalance(player.getUUID());

        // Top border (0..8)
        GuiElementBuilder border = new GuiElementBuilder(Items.STAINED_GLASS_PANE.gray()).setName(Component.empty());
        GuiElementBuilder divider = new GuiElementBuilder(Items.STAINED_GLASS_PANE.black()).setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, border);
        }
        this.setSlot(1, new GuiElementBuilder(Items.PLAYER_HEAD)
                .setProfile(player.getGameProfile())
                .setName(Component.literal("📤 내가 줄 제안 (" + player.getName().getString() + ")")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("줄 골드: " + config.formatMoney(myGold)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("상태: " + (myReady ? "✔ 거래 확정" : "대기 중"))
                        .withStyle(myReady ? ChatFormatting.GREEN : ChatFormatting.GRAY)));

        this.setSlot(4, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("거래 취소").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .setCallback(type -> {
                    if (isNormalClick(type)) {
                        session.cancel(player.getName().getString() + "님이 거래를 취소했습니다.");
                    }
                }));

        this.setSlot(7, new GuiElementBuilder(Items.PLAYER_HEAD)
                .setProfile(other.getGameProfile())
                .setName(Component.literal("📥 내가 받을 제안 (" + other.getName().getString() + ")")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("받을 골드: " + config.formatMoney(theirGold)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("상태: " + (theirReady ? "✔ 거래 확정" : "대기 중"))
                        .withStyle(theirReady ? ChatFormatting.GREEN : ChatFormatting.GRAY)));

        // Center divider column (13, 22, 31, 40)
        this.setSlot(13, divider);
        this.setSlot(22, divider);
        this.setSlot(31, divider);
        this.setSlot(40, divider);

        // My real interactive item slots (11 slots)
        for (int i = 0; i < MY_SLOTS.length; i++) {
            int guiSlot = MY_SLOTS[i];
            if (this.getCustomSlot(guiSlot) == null) {
                Slot slot = new Slot(myContainer, i, 0, 0, Slot.Section.CONTAINER);
                slot.index = guiSlot;
                this.setSlot(guiSlot, slot);
            }
        }

        // Their read-only preview slots (11 slots)
        for (int i = 0; i < THEIR_SLOTS.length; i++) {
            ItemStack item = theirContainer.getItem(i);
            if (item.isEmpty()) {
                this.clearSlot(THEIR_SLOTS[i]);
            } else {
                this.setSlot(THEIR_SLOTS[i], item.copy());
            }
        }

        // Dedicated glowing Cash Check slots inside both offer boxes (slots 30 & 35)
        updateGoldOfferDisplaySlots();

        // Row 5 (36..44): Ready status panes
        GuiElementBuilder myStatusPane = new GuiElementBuilder(myReady ? Items.STAINED_GLASS_PANE.lime() : Items.STAINED_GLASS_PANE.yellow())
                .setName(Component.literal(myReady ? "내 상태: ✔ 확정 완료" : "내 상태: 준비 대기")
                        .withStyle(myReady ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        GuiElementBuilder theirStatusPane = new GuiElementBuilder(theirReady ? Items.STAINED_GLASS_PANE.lime() : Items.STAINED_GLASS_PANE.yellow())
                .setName(Component.literal(theirReady ? "상대 상태: ✔ 확정 완료" : "상대 상태: 준비 대기")
                        .withStyle(theirReady ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        for (int i = 36; i < 40; i++) this.setSlot(i, myStatusPane);
        for (int i = 41; i < 45; i++) this.setSlot(i, theirStatusPane);

        // Bottom row (45..53): Gold offer controls (click & Shift+click) & Confirm button
        this.setSlot(45, new GuiElementBuilder(Items.CONCRETE.red())
                .setName(Component.literal("줄 골드 -1,000G (Shift: -10,000G)").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .setCallback(type -> handleGoldButtonClick(type, -1000L, -10000L)));
        this.setSlot(46, new GuiElementBuilder(Items.WOOL.red())
                .setName(Component.literal("줄 골드 -100G (Shift: -10G)").withStyle(ChatFormatting.RED))
                .setCallback(type -> handleGoldButtonClick(type, -100L, -10L)));
        updateMyGoldSlot();
        this.setSlot(48, new GuiElementBuilder(Items.WOOL.lime())
                .setName(Component.literal("줄 골드 +100G (Shift: +10G)").withStyle(ChatFormatting.GREEN))
                .setCallback(type -> handleGoldButtonClick(type, 100L, 10L)));

        // Confirm Ready button (slot 49)
        updateReadyButton();

        this.setSlot(50, new GuiElementBuilder(Items.CONCRETE.green())
                .setName(Component.literal("줄 골드 +1,000G (Shift: +10,000G)").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .setCallback(type -> handleGoldButtonClick(type, 1000L, 10000L)));

        for (int i = 51; i <= 53; i++) this.setSlot(i, border);
        updateTheirGoldSlot();

        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(Component.literal("1:1 직거래 - 상대: " + other.getName().getString())
                    .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));
        }
    }
}
