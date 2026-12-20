package com.zero624.smpcore.trade;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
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
    public static final int OFFER_SLOTS = 12;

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
                    readyA = false;
                    readyB = false;
                    refreshBoth();
                }
            }
        };
        this.containerB = new SimpleContainer(OFFER_SLOTS) {
            @Override
            public void setChanged() {
                super.setChanged();
                if (!updating && !finished) {
                    readyA = false;
                    readyB = false;
                    refreshBoth();
                }
            }
        };
    }

    public void open() {
        this.guiA = new TradeGui(playerA, this, true, economy, config);
        this.guiB = new TradeGui(playerB, this, false, economy, config);
        guiA.open();
        guiB.open();
    }

    public boolean isSideA(UUID uuid) {
        return playerA.getUUID().equals(uuid);
    }

    public void adjustGold(boolean isA, long delta) {
        if (finished) return;
        ServerPlayer sp = isA ? playerA : playerB;
        long bal = economy.getBalance(sp.getUUID());
        long cur = isA ? goldA : goldB;
        long next = Math.max(0L, Math.min(bal, cur + delta));
        if (isA) {
            goldA = next;
        } else {
            goldB = next;
        }
        readyA = false;
        readyB = false;
        SoundHelper.play(sp, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, delta > 0 ? 1.2f : 0.8f);
        refreshBoth();
    }

    public void toggleReady(boolean isA) {
        if (finished) return;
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

        // Validate gold balances before swapping anything
        if (goldA > 0 && economy.getBalance(playerA.getUUID()) < goldA) {
            readyA = false;
            readyB = false;
            playerA.sendSystemMessage(Component.literal("[거래] 골드 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
            playerB.sendSystemMessage(Component.literal("[거래] 상대방의 골드 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
            refreshBoth();
            return;
        }
        if (goldB > 0 && economy.getBalance(playerB.getUUID()) < goldB) {
            readyA = false;
            readyB = false;
            playerB.sendSystemMessage(Component.literal("[거래] 골드 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
            playerA.sendSystemMessage(Component.literal("[거래] 상대방의 골드 잔액이 부족합니다.").withStyle(ChatFormatting.RED));
            refreshBoth();
            return;
        }

        finished = true;

        // Transfer gold atomically
        if (goldA > 0) {
            economy.transfer(playerA.getUUID(), playerA.getName().getString(),
                    playerB.getUUID(), playerB.getName().getString(), goldA);
        }
        if (goldB > 0) {
            economy.transfer(playerB.getUUID(), playerB.getName().getString(),
                    playerA.getUUID(), playerA.getName().getString(), goldB);
        }

        // Snapshot and clear offered items
        updating = true;
        List<ItemStack> fromA = drain(containerA);
        List<ItemStack> fromB = drain(containerB);
        updating = false;

        // Give A's items to B and B's items to A
        giveAll(playerB, fromA);
        giveAll(playerA, fromB);

        SoundHelper.play(playerA, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
        SoundHelper.play(playerB, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
        playerA.sendSystemMessage(Component.literal("[거래] " + playerB.getName().getString() + "님과의 거래가 완료되었습니다!")
                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
        playerB.sendSystemMessage(Component.literal("[거래] " + playerA.getName().getString() + "님과의 거래가 완료되었습니다!")
                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));

        closeBothSafely();
    }

    public void cancel(String reason) {
        if (finished) return;
        finished = true;

        updating = true;
        GuiReturnRegistry.returnContainerToPlayer(playerA, containerA);
        GuiReturnRegistry.returnContainerToPlayer(playerB, containerB);
        updating = false;

        Component msg = Component.literal("[거래] " + reason).withStyle(ChatFormatting.YELLOW);
        playerA.sendSystemMessage(msg);
        playerB.sendSystemMessage(msg);

        closeBothSafely();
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

    private void closeBothSafely() {
        if (guiA != null && guiA.isOpen()) guiA.close();
        if (guiB != null && guiB.isOpen()) guiB.close();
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
            if (!target.getInventory().add(s)) {
                target.level().addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(
                        target.level(), target.getX(), target.getY() + 0.5, target.getZ(), s
                ));
            }
        }
    }
}
