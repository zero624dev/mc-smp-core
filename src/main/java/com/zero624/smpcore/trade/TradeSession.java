package com.zero624.smpcore.trade;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.item.SpecialItems;
import com.zero624.smpcore.util.GuiReturnRegistry;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class TradeSession {
    public static final int OFFER_SLOTS = 11; // 11 item slots + 1 dedicated visual Gold Check slot inside each 4x3 trade box
    public static final long CHANGE_LOCK_MS = 2500L;

    private final EconomyService economy;
    private final SmpConfig config;

    final ServerPlayer playerA;
    final ServerPlayer playerB;

    final SimpleContainer containerA;
    final SimpleContainer containerB;

    long goldA = 0L;
    long goldB = 0L;

    boolean readyA = false;
    boolean readyB = false;

    private long lockedUntilMs = 0L;
    private boolean finished = false;
    private boolean updating = false;

    private TradeGui guiA;
    private TradeGui guiB;

    public TradeSession(ServerPlayer playerA, ServerPlayer playerB, EconomyService economy, SmpConfig config) {
        this.playerA = playerA;
        this.playerB = playerB;
        this.economy = economy;
        this.config = config;

        this.containerA = new SimpleContainer(OFFER_SLOTS) {
            @Override
            public void setChanged() {
                super.setChanged();
                if (!updating && !finished) {
                    onOfferModified();
                }
            }
        };
        this.containerB = new SimpleContainer(OFFER_SLOTS) {
            @Override
            public void setChanged() {
                super.setChanged();
                if (!updating && !finished) {
                    onOfferModified();
                }
            }
        };
    }

    private void onOfferModified() {
        readyA = false;
        readyB = false;
        lockedUntilMs = System.currentTimeMillis() + CHANGE_LOCK_MS;
        refreshBoth();
    }

    public boolean isLocked() {
        return System.currentTimeMillis() < lockedUntilMs;
    }

    public long getLockSecondsRemaining() {
        long remMs = lockedUntilMs - System.currentTimeMillis();
        if (remMs <= 0L) return 0L;
        return (remMs + 999L) / 1000L;
    }

    public void open() {
        TradeCommands.markTrading(playerA.getUUID(), playerB.getUUID());
        this.guiA = new TradeGui(playerA, this, true, economy, config);
        this.guiB = new TradeGui(playerB, this, false, economy, config);
        boolean openA = guiA.open();
        boolean openB = openA && guiB.open();
        if (!openA || !openB) {
            cancel("거래 창을 열지 못해 거래가 취소되었습니다.");
            guiA.untrackDisconnect();
            guiB.untrackDisconnect();
        }
    }

    public boolean isSideA(UUID uuid) {
        return playerA.getUUID().equals(uuid);
    }

    public void adjustGold(boolean isA, long delta) {
        if (finished) return;
        ServerPlayer sp = isA ? playerA : playerB;
        long bal = economy.getBalance(sp.getUUID());
        long cur = isA ? goldA : goldB;
        long sum = cur + delta;
        if (delta > 0 && sum < cur) sum = Long.MAX_VALUE;
        long next = Math.max(0L, Math.min(bal, sum));
        if (next == cur) {
            // No actual change: do not reset readiness or lock
            SoundHelper.play(sp, SoundEvents.VILLAGER_NO, 0.4f, 1.0f);
            return;
        }
        if (isA) {
            goldA = next;
        } else {
            goldB = next;
        }
        SoundHelper.play(sp, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, delta > 0 ? 1.2f : 0.8f);
        readyA = false;
        readyB = false;
        lockedUntilMs = System.currentTimeMillis() + CHANGE_LOCK_MS;
        refreshGoldAndReadyBoth();
    }

    private void refreshGoldAndReadyBoth() {
        if (finished) return;
        updating = true;
        try {
            if (guiA != null) guiA.refreshGoldAndReadyOnly();
            if (guiB != null) guiB.refreshGoldAndReadyOnly();
        } finally {
            updating = false;
        }
    }

    public void toggleReady(boolean isA) {
        if (finished) return;
        ServerPlayer sp = isA ? playerA : playerB;
        boolean curReady = isA ? readyA : readyB;
        if (!curReady && isLocked()) {
            SoundHelper.play(sp, SoundEvents.VILLAGER_NO, 0.5f, 1.0f);
            sp.sendOverlayMessage(Component.literal("[거래] 제안 변경 직후 " + getLockSecondsRemaining() + "초간 확정할 수 없습니다.")
                    .withStyle(ChatFormatting.YELLOW));
            return;
        }
        if (isA) {
            readyA = !readyA;
            SoundHelper.play(playerA, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, readyA ? 1.3f : 0.8f);
        } else {
            readyB = !readyB;
            SoundHelper.play(playerB, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, readyB ? 1.3f : 0.8f);
        }

        if (readyA && readyB) {
            completeTrade();
        } else {
            refreshBoth();
        }
    }

    private void completeTrade() {
        if (finished) return;

        // Verify both players are still alive and connected
        if (!playerA.isAlive() || playerA.isRemoved() || !playerB.isAlive() || playerB.isRemoved()) {
            cancel("참여자 상태가 변경되어 거래가 취소되었습니다.");
            return;
        }

        // Validate and execute net gold transfer atomically inside a single transaction
        long netFromA = goldA - goldB;
        if (netFromA != 0L) {
            boolean ok;
            boolean overflow = false;
            try {
                ok = SmpCoreMod.getDatabase().executeInTransaction(conn -> {
                    if (netFromA > 0L) {
                        return economy.transferInTx(
                                conn,
                                playerA.getUUID(), playerA.getName().getString(),
                                playerB.getUUID(), playerB.getName().getString(),
                                netFromA, "TRADE"
                        );
                    } else {
                        return economy.transferInTx(
                                conn,
                                playerB.getUUID(), playerB.getName().getString(),
                                playerA.getUUID(), playerA.getName().getString(),
                                -netFromA, "TRADE"
                        );
                    }
                });
            } catch (ArithmeticException e) {
                ok = false;
                overflow = true;
            } catch (RuntimeException e) {
                ok = false;
            }
            if (!ok) {
                readyA = false;
                readyB = false;
                if (overflow) {
                    Component msg = Component.literal("[거래] 수령자 계좌 잔액 한도 초과로 거래가 보류되었습니다.").withStyle(ChatFormatting.RED);
                    playerA.sendSystemMessage(msg);
                    playerB.sendSystemMessage(msg);
                } else {
                    ServerPlayer lacking = netFromA > 0L ? playerA : playerB;
                    ServerPlayer other = netFromA > 0L ? playerB : playerA;
                    lacking.sendSystemMessage(Component.literal("[거래] 골드 잔액이 부족하거나 송금에 실패했습니다.").withStyle(ChatFormatting.RED));
                    other.sendSystemMessage(Component.literal("[거래] 상대방의 골드 잔액이 부족하여 거래가 보류되었습니다.").withStyle(ChatFormatting.RED));
                }
                refreshBoth();
                return;
            }
        }

        finished = true;
        TradeCommands.unmarkTrading(playerA.getUUID(), playerB.getUUID());
        if (guiA != null) guiA.untrackDisconnect();
        if (guiB != null) guiB.untrackDisconnect();

        // Snapshot and clear offered items
        updating = true;
        List<ItemStack> fromA = drain(containerA);
        List<ItemStack> fromB = drain(containerB);
        updating = false;

        // Give A's items to B and B's items to A (with full-inventory warning)
        giveAll(playerB, fromA);
        giveAll(playerA, fromB);

        SoundHelper.play(playerA, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
        SoundHelper.play(playerB, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
        sendCompletionMessage(playerA, playerB.getName().getString(), -netFromA);
        sendCompletionMessage(playerB, playerA.getName().getString(), netFromA);

        closeBothSafely(null);
    }

    private void sendCompletionMessage(ServerPlayer recipient, String partnerName, long goldDelta) {
        var msg = Component.literal("[거래] " + partnerName + "님과의 거래가 완료되었습니다!")
                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD);
        if (goldDelta > 0L) {
            msg.append(Component.literal(" (+" + config.formatMoney(goldDelta) + " 수령)")
                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
        } else if (goldDelta < 0L) {
            msg.append(Component.literal(" (-" + config.formatMoney(-goldDelta) + " 송금)")
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        }
        recipient.sendSystemMessage(msg);
    }

    public void cancel(String reason) {
        cancel(reason, null);
    }

    public void cancel(String reason, TradeGui alreadyClosingGui) {
        if (finished) return;
        finished = true;
        TradeCommands.unmarkTrading(playerA.getUUID(), playerB.getUUID());
        if (guiA != null) guiA.untrackDisconnect();
        if (guiB != null) guiB.untrackDisconnect();

        updating = true;
        GuiReturnRegistry.returnContainerToPlayer(playerA, containerA);
        GuiReturnRegistry.returnContainerToPlayer(playerB, containerB);
        updating = false;

        Component msg = Component.literal("[거래] " + reason).withStyle(ChatFormatting.YELLOW);
        playerA.sendSystemMessage(msg);
        playerB.sendSystemMessage(msg);

        closeBothSafely(alreadyClosingGui);
    }

    public boolean isFinished() {
        return finished;
    }

    void refreshBoth() {
        if (finished) return;
        updating = true;
        try {
            if (guiA != null) guiA.refreshUi();
            if (guiB != null) guiB.refreshUi();
        } finally {
            updating = false;
        }
    }

    private void closeBothSafely(TradeGui exclude) {
        if (guiA != null && guiA != exclude && guiA.isOpen()) guiA.close();
        if (guiB != null && guiB != exclude && guiB.isOpen()) guiB.close();
    }

    private List<ItemStack> drain(SimpleContainer c) {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack s = c.removeItemNoUpdate(i);
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    private void giveAll(ServerPlayer target, List<ItemStack> stacks) {
        for (ItemStack s : stacks) {
            SpecialItems.giveOrDrop(target, s);
        }
    }
}
