package com.zero624.smpcore.trade;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.GuiReturnRegistry;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public class TradeGui extends SimpleGui {
    private static final int[] MY_SLOTS = {9, 10, 11, 12, 18, 19, 20, 21, 27, 28, 29, 30};
    private static final int[] THEIR_SLOTS = {14, 15, 16, 17, 23, 24, 25, 26, 32, 33, 34, 35};

    private final TradeSession session;
    private final boolean isSideA;
    private final EconomyService economy;
    private final SmpConfig config;
    private final Runnable disconnectReturn;

    public TradeGui(ServerPlayer player, TradeSession session, boolean isSideA, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x6, player, false);
        this.session = session;
        this.isSideA = isSideA;
        this.economy = economy;
        this.config = config;
        this.disconnectReturn = () -> session.cancel(player.getName().getString() + "님의 접속이 종료되어 거래가 취소되었습니다.");
        GuiReturnRegistry.track(player.getUUID(), disconnectReturn);
        refreshUi();
    }

    @Override
    public void onRemoved() {
        GuiReturnRegistry.untrack(player.getUUID(), disconnectReturn);
        if (!session.isFinished()) {
            session.cancel(player.getName().getString() + "님이 거래 창을 닫아 거래가 취소되었습니다.");
        }
    }

    void refreshUi() {
        ServerPlayer other = isSideA ? session.playerB : session.playerA;
        SimpleContainer myContainer = isSideA ? session.containerA : session.containerB;
        SimpleContainer theirContainer = isSideA ? session.containerB : session.containerA;
        long myGold = isSideA ? session.goldA : session.goldB;
        long theirGold = isSideA ? session.goldB : session.goldA;
        boolean myReady = isSideA ? session.readyA : session.readyB;
        boolean theirReady = isSideA ? session.readyB : session.readyA;

        this.setTitle(Component.literal("1:1 직거래 - 상대: " + other.getName().getString())
                .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));

        // Top border (0..8)
        GuiElementBuilder border = new GuiElementBuilder(Items.STAINED_GLASS_PANE.gray()).setName(Component.empty());
        GuiElementBuilder divider = new GuiElementBuilder(Items.STAINED_GLASS_PANE.black()).setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, border);
        }
        this.setSlot(1, new GuiElementBuilder(Items.PLAYER_HEAD)
                .setName(Component.literal("내 제안 (" + player.getName().getString() + ")")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("제안 골드: " + config.formatMoney(myGold)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("상태: " + (myReady ? "✔ 거래 확정" : "대기 중"))
                        .withStyle(myReady ? ChatFormatting.GREEN : ChatFormatting.GRAY)));

        this.setSlot(4, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("거래 취소").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .setCallback(() -> session.cancel(player.getName().getString() + "님이 거래를 취소했습니다.")));

        this.setSlot(7, new GuiElementBuilder(Items.PLAYER_HEAD)
                .setName(Component.literal("상대 제안 (" + other.getName().getString() + ")")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("제안 골드: " + config.formatMoney(theirGold)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("상태: " + (theirReady ? "✔ 거래 확정" : "대기 중"))
                        .withStyle(theirReady ? ChatFormatting.GREEN : ChatFormatting.GRAY)));

        // Center divider column (13, 22, 31, 40)
        this.setSlot(13, divider);
        this.setSlot(22, divider);
        this.setSlot(31, divider);
        this.setSlot(40, divider);

        // My real interactive item slots (left 4x3)
        for (int i = 0; i < MY_SLOTS.length; i++) {
            int guiSlot = MY_SLOTS[i];
            if (this.getCustomSlot(guiSlot) == null) {
                this.setSlot(guiSlot, new Slot(myContainer, i, 0, 0, Slot.Section.CONTAINER));
            }
        }

        // Their read-only preview slots (right 4x3)
        for (int i = 0; i < THEIR_SLOTS.length; i++) {
            ItemStack item = theirContainer.getItem(i);
            if (item.isEmpty()) {
                this.clearSlot(THEIR_SLOTS[i]);
            } else {
                this.setSlot(THEIR_SLOTS[i], item.copy());
            }
        }

        // Row 5 (36..44): Ready status panes
        GuiElementBuilder myStatusPane = new GuiElementBuilder(myReady ? Items.STAINED_GLASS_PANE.lime() : Items.STAINED_GLASS_PANE.yellow())
                .setName(Component.literal(myReady ? "내 상태: ✔ 확정 완료" : "내 상태: 준비 대기")
                        .withStyle(myReady ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        GuiElementBuilder theirStatusPane = new GuiElementBuilder(theirReady ? Items.STAINED_GLASS_PANE.lime() : Items.STAINED_GLASS_PANE.yellow())
                .setName(Component.literal(theirReady ? "상대 상태: ✔ 확정 완료" : "상대 상태: 준비 대기")
                        .withStyle(theirReady ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        for (int i = 36; i < 40; i++) this.setSlot(i, myStatusPane);
        for (int i = 41; i < 45; i++) this.setSlot(i, theirStatusPane);

        // Bottom row (45..53): Gold offer controls & Confirm button
        this.setSlot(45, new GuiElementBuilder(Items.CONCRETE.red())
                .setName(Component.literal("-1,000G").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .setCallback(() -> session.adjustGold(isSideA, -1000L)));
        this.setSlot(46, new GuiElementBuilder(Items.WOOL.red())
                .setName(Component.literal("-100G").withStyle(ChatFormatting.RED))
                .setCallback(() -> session.adjustGold(isSideA, -100L)));
        this.setSlot(47, new GuiElementBuilder(Items.GOLD_INGOT)
                .setName(Component.literal("내 제안 골드: " + config.formatMoney(myGold))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("보유 잔액: " + config.formatMoney(economy.getBalance(player.getUUID())))
                        .withStyle(ChatFormatting.GRAY)));
        this.setSlot(48, new GuiElementBuilder(Items.WOOL.lime())
                .setName(Component.literal("+100G").withStyle(ChatFormatting.GREEN))
                .setCallback(() -> session.adjustGold(isSideA, 100L)));

        // Confirm Ready button (slot 49)
        GuiElementBuilder readyBtn = new GuiElementBuilder(myReady ? Items.EMERALD_BLOCK : Items.WOOL.lime())
                .setName(Component.literal(myReady ? "✔ 거래 확정됨 (클릭 시 취소)" : "▶ 거래 확정하기 (READY)")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("양쪽 모두 확정하면 즉시 교환됩니다.").withStyle(ChatFormatting.GRAY))
                .setCallback(() -> session.toggleReady(isSideA));
        if (myReady) readyBtn.glow();
        this.setSlot(49, readyBtn);

        this.setSlot(50, new GuiElementBuilder(Items.CONCRETE.green())
                .setName(Component.literal("+1,000G").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .setCallback(() -> session.adjustGold(isSideA, 1000L)));

        for (int i = 51; i <= 53; i++) this.setSlot(i, border);
        this.setSlot(52, new GuiElementBuilder(Items.GOLD_NUGGET)
                .setName(Component.literal("상대 제안 골드: " + config.formatMoney(theirGold))
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)));
    }
}
