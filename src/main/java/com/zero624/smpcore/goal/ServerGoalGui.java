package com.zero624.smpcore.goal;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.menu.MainMenuGui;
import com.zero624.smpcore.util.GuiReturnRegistry;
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

public class ServerGoalGui extends SimpleGui {
    private final ServerGoalService goals;
    private final EconomyService economy;
    private final SmpConfig config;
    private final SimpleContainer submitBox;
    private final Runnable returnCallback;

    private long lastVersion;
    private long lastRenderedGoalSeq;
    private ServerGoalService.Phase lastRenderedPhase;
    private int tickCounter = 0;
    private boolean titleInitialized = false;

    public ServerGoalGui(ServerPlayer player, ServerGoalService goals, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x6, player, false);
        this.goals = goals;
        this.economy = economy;
        this.config = config;
        this.lastVersion = goals.getStateVersion();
        this.lastRenderedGoalSeq = goals.getGoalSeq();
        this.lastRenderedPhase = goals.getPhase();
        this.submitBox = new SimpleContainer(27);
        this.returnCallback = () -> GuiReturnRegistry.returnContainerToPlayer(player, submitBox);
        refreshUi();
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
        if (!player.isAlive() || player.isRemoved()) return false;
        return super.onAnyClick(index, type, action);
    }

    @Override
    public void onOpen() {
        GuiReturnRegistry.track(player.getUUID(), returnCallback);
    }

    @Override
    public void onRemoved() {
        GuiReturnRegistry.untrack(player.getUUID(), returnCallback);
        GuiReturnRegistry.returnContainerToPlayer(player, submitBox);
    }

    @Override
    public void onTick() {
        tickCounter++;
        // Throttle live polling to every 10 ticks (0.5s) to avoid per-tick redraws during heavy activity bursts
        if (tickCounter % 10 != 0) {
            return;
        }
        long v = goals.getStateVersion();
        if (v != lastVersion || tickCounter % 40 == 0) {
            lastVersion = v;
            if (goals.getGoalSeq() != lastRenderedGoalSeq || goals.getPhase() != lastRenderedPhase) {
                lastRenderedGoalSeq = goals.getGoalSeq();
                lastRenderedPhase = goals.getPhase();
                refreshUi();
            } else {
                refreshHeaderAndFooter();
            }
        }
    }

    private void refreshUi() {
        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(Component.literal("★ 서버 공동 목표 ★")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        }

        // Return any pending box items if switching out of ITEM_SUBMIT mode
        boolean itemMode = goals.getPhase() == ServerGoalService.Phase.ACTIVE
                && goals.getCurrentGoal().mode() == ServerGoalType.Mode.ITEM_SUBMIT;
        if (!itemMode) {
            GuiReturnRegistry.returnContainerToPlayer(player, submitBox);
        }

        for (int i = 0; i < 54; i++) {
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.black())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(45 + i, filler);
        }

        refreshHeaderAndFooter();

        if (goals.getPhase() == ServerGoalService.Phase.COOLDOWN) {
            long secs = goals.getCooldownSecondsRemaining();
            this.setSlot(22, new GuiElementBuilder(Items.CLOCK)
                    .glow()
                    .setName(Component.literal("다음 공동 목표 준비 중...").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(String.format("남은 대기 시간: %d시간 %02d분 %02d초",
                            secs / 3600, (secs % 3600) / 60, secs % 60)).withStyle(ChatFormatting.AQUA))
                    .addLoreLine(Component.literal("직전 공동 목표를 완료해 서버 전체가 휴식 중입니다!").withStyle(ChatFormatting.GRAY)));
            return;
        }

        ServerGoalType goal = goals.getCurrentGoal();
        if (goal.mode() == ServerGoalType.Mode.GOLD_DONATION) {
            // Gold quick donate buttons in row 2 (slots 19, 21, 23, 25)
            placeGoldDonateButton(19, 1_000L, Items.GOLD_NUGGET);
            placeGoldDonateButton(21, 5_000L, Items.GOLD_INGOT);
            placeGoldDonateButton(23, 25_000L, Items.GOLD_BLOCK);
            placeGoldDonateButton(25, 100_000L, Items.NETHER_STAR);
        } else if (goal.mode() == ServerGoalType.Mode.ITEM_SUBMIT) {
            // 27-slot submission box (slots 9..35)
            for (int i = 0; i < 27; i++) {
                Slot s = new Slot(submitBox, i, 0, 0, Slot.Section.CONTAINER);
                s.index = 9 + i;
                this.setSlot(9 + i, s);
            }
            // Submit confirm button (slot 40)
            this.setSlot(40, new GuiElementBuilder(Items.CONCRETE.lime())
                    .glow()
                    .setName(Component.literal("✔ 넣은 아이템 납품하기").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("위 상자에 목표 품목을 넣고 클릭하세요!").withStyle(ChatFormatting.YELLOW))
                    .addLoreLine(Component.literal("(대상 외 아이템은 반환됩니다)").withStyle(ChatFormatting.GRAY))
                    .setCallback(type -> {
                        if (!isNormalClick(type)) return;
                        long submitted = goals.submitContainerItems(player, submitBox);
                        if (submitted > 0L) {
                            SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.3f);
                            player.sendSystemMessage(Component.literal("✦ [공동 목표] ")
                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                    .append(Component.literal(String.format("%,d%s 납품 완료! 기여해 주셔서 감사합니다!",
                                            submitted, goal.unit())).withStyle(ChatFormatting.GREEN)));
                            refreshUi();
                        } else {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                            player.sendSystemMessage(Component.literal("[공동 목표] 납품 가능한 목표 아이템이 없습니다.")
                                    .withStyle(ChatFormatting.RED));
                        }
                    }));
        } else {
            // ACTIVITY mode info card
            this.setSlot(22, new GuiElementBuilder(goal.icon())
                    .glow()
                    .setName(Component.literal("자동 집계 협동 목표 진행 중!").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(goal.description()).withStyle(ChatFormatting.WHITE))
                    .addLoreLine(Component.literal("평소처럼 야생을 플레이하면 자동으로 기여도가 쌓입니다!").withStyle(ChatFormatting.AQUA)));
        }
    }

    private void placeGoldDonateButton(int slot, long amount, net.minecraft.world.item.Item icon) {
        long bal = economy.getBalance(player.getUUID());
        boolean canAfford = bal >= amount;
        this.setSlot(slot, new GuiElementBuilder(icon)
                .setName(Component.literal(config.formatMoney(amount) + " 기부하기")
                        .withStyle(canAfford ? ChatFormatting.GOLD : ChatFormatting.RED, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("내 보유 골드: " + config.formatMoney(bal)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal(canAfford ? "▶ 클릭하여 즉시 기부" : "✖ 보유 골드가 부족합니다")
                        .withStyle(canAfford ? ChatFormatting.GREEN : ChatFormatting.DARK_RED))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    long donated = goals.donateGold(player, amount);
                    if (donated > 0L) {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.25f);
                        player.sendSystemMessage(Component.literal("✦ [공동 목표] ")
                                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                .append(Component.literal(config.formatMoney(donated) + " 기부 완료!")
                                        .withStyle(ChatFormatting.GREEN)));
                        refreshUi();
                    } else {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[공동 목표] 기부할 수 없습니다. (잔액 부족 또는 이미 완료됨)")
                                .withStyle(ChatFormatting.RED));
                    }
                }));
    }

    private void refreshHeaderAndFooter() {
        ServerGoalType goal = goals.getCurrentGoal();
        long cur = goals.getCurrentAmount();
        long target = goals.getTargetAmount();
        int pct = target > 0 ? (int) Math.min(100L, Math.round((cur * 100.0) / target)) : 0;
        long myContrib = goals.getPlayerContribution(player.getUUID());

        // Goal progress summary (slot 4)
        GuiElementBuilder summary = new GuiElementBuilder(goal.icon())
                .glow()
                .setName(Component.literal(goals.getPhase() == ServerGoalService.Phase.ACTIVE
                        ? "★ " + goal.title() + " (" + pct + "%)"
                        : "★ 서버 공동 목표 (대기 중)")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        if (goals.getPhase() == ServerGoalService.Phase.ACTIVE) {
            summary.addLoreLine(Component.literal(goal.description()).withStyle(ChatFormatting.GRAY));
            summary.addLoreLine(Component.literal(String.format("진행도: %,d / %,d%s (%d%%)", cur, target, goal.unit(), pct))
                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
            summary.addLoreLine(Component.literal(buildProgressBar(pct)).withStyle(ChatFormatting.GREEN));
            summary.addLoreLine(Component.literal(String.format("내 기여도: %,d%s", myContrib, goal.unit()))
                    .withStyle(ChatFormatting.AQUA));
            summary.addLoreLine(Component.literal("보상: 전체 버프(" + config.serverGoalBuffDurationMinutes + "분) + TOP 3 & 참여 골드")
                    .withStyle(ChatFormatting.LIGHT_PURPLE));
        } else {
            long secs = goals.getCooldownSecondsRemaining();
            summary.addLoreLine(Component.literal(String.format("다음 목표까지: %d시간 %02d분 %02d초",
                    secs / 3600, (secs % 3600) / 60, secs % 60)).withStyle(ChatFormatting.AQUA));
        }
        this.setSlot(4, summary);

        // Active server buff indicator (slot 2)
        ServerBuffType buff = goals.getActiveBuff();
        if (buff != null) {
            long bSecs = goals.getBuffSecondsRemaining();
            this.setSlot(2, new GuiElementBuilder(buff.icon())
                    .glow()
                    .setName(Component.literal("✦ 활성 서버 버프: " + buff.title())
                            .withStyle(buff.color(), ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(buff.description()).withStyle(ChatFormatting.WHITE))
                    .addLoreLine(Component.literal(String.format("남은 시간: %d분 %02d초", bSecs / 60, bSecs % 60))
                            .withStyle(ChatFormatting.YELLOW)));
        } else {
            this.setSlot(2, new GuiElementBuilder(Items.GLASS_BOTTLE)
                    .setName(Component.literal("활성 서버 버프 없음").withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("공동 목표를 달성하면 서버 전체 버프가 발동합니다!").withStyle(ChatFormatting.DARK_GRAY)));
        }

        // Top 5 Contributors (slot 6)
        GuiElementBuilder topBtn = new GuiElementBuilder(Items.GOLDEN_HELMET)
                .setName(Component.literal("이번 목표 공헌 TOP 5").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        List<ServerGoalService.ContributorEntry> top = goals.getTopContributors(5);
        if (top.isEmpty()) {
            topBtn.addLoreLine(Component.literal("아직 기여자가 없습니다.").withStyle(ChatFormatting.GRAY));
        } else {
            for (int i = 0; i < top.size(); i++) {
                ServerGoalService.ContributorEntry e = top.get(i);
                topBtn.addLoreLine(Component.literal(String.format("%d위. %s — %,d%s",
                        i + 1, e.name(), e.amount(), goal.unit()))
                        .withStyle(i == 0 ? ChatFormatting.GOLD : (i < 3 ? ChatFormatting.YELLOW : ChatFormatting.WHITE)));
            }
        }
        this.setSlot(6, topBtn);

        // Close (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        // Main menu return (slot 45)
        this.setSlot(45, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("← 통합 메뉴로 돌아가기").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    MainMenuGui.openFor(player);
                }));

        // Goal Skip Vote button (slot 49 — active phase only)
        if (goals.getPhase() == ServerGoalService.Phase.ACTIVE) {
            int votes = goals.getSkipVoteCount();
            int required = goals.getRequiredSkipVotes(player.level().getServer());
            boolean voted = goals.hasVotedSkip(player.getUUID());
            boolean blockedByProgress = goals.isSkipBlockedByProgress();
            long cdLeft = goals.getSkipCooldownSecondsRemaining();

            GuiElementBuilder skipBtn = new GuiElementBuilder(voted ? Items.SPECTRAL_ARROW : Items.ARROW)
                    .setName(Component.literal("목표 건너뛰기 투표 (" + votes + "/" + required + "명)")
                            .withStyle(voted ? ChatFormatting.GREEN : ChatFormatting.GOLD, ChatFormatting.BOLD));
            if (blockedByProgress) {
                skipBtn.addLoreLine(Component.literal("✖ 진행도가 50% 이상이라 건너뛸 수 없습니다.").withStyle(ChatFormatting.RED));
            } else if (cdLeft > 0L) {
                skipBtn.addLoreLine(Component.literal(String.format("⏱ 건너뛰기 쿨타임: %d분 %02d초 남음", cdLeft / 60, cdLeft % 60))
                        .withStyle(ChatFormatting.YELLOW));
            } else {
                skipBtn.addLoreLine(Component.literal("접속자 과반 동의 시 즉시 새 목표로 교체됩니다. (/goal skip)")
                        .withStyle(ChatFormatting.GRAY));
                if (goal.mode() == ServerGoalType.Mode.GOLD_DONATION) {
                    skipBtn.addLoreLine(Component.literal("※ 골드 기부 목표는 건너뛰기 시 기부금 전액 환불!")
                            .withStyle(ChatFormatting.GREEN));
                }
                skipBtn.addLoreLine(Component.literal(voted ? "▶ 클릭하여 투표 취소" : "▶ 클릭하여 건너뛰기 투표")
                        .withStyle(voted ? ChatFormatting.RED : ChatFormatting.YELLOW));
            }
            if (voted) skipBtn.glow();
            skipBtn.setCallback(type -> {
                if (!isNormalClick(type)) return;
                ServerGoalService.SkipVoteResult res = goals.voteSkip(player, player.level().getServer());
                switch (res.status()) {
                    case VOTED -> {
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
                        refreshHeaderAndFooter();
                    }
                    case UNVOTED -> {
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.8f);
                        player.sendSystemMessage(Component.literal("[공동 목표] 건너뛰기 투표를 취소했습니다. ("
                                + res.currentVotes() + "/" + res.requiredVotes() + "명)").withStyle(ChatFormatting.GRAY));
                        refreshHeaderAndFooter();
                    }
                    case SKIPPED -> {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
                        refreshUi();
                    }
                    case PROGRESS_TOO_HIGH -> {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[공동 목표] 진행도가 50% 이상인 목표는 건너뛸 수 없습니다.")
                                .withStyle(ChatFormatting.RED));
                    }
                    case COOLDOWN -> {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal(String.format(
                                "[공동 목표] 건너뛰기 쿨타임이 남아 있습니다. (%d분 %02d초 후 가능)",
                                res.cooldownSecs() / 60, res.cooldownSecs() % 60)).withStyle(ChatFormatting.RED));
                    }
                    case NOT_ACTIVE -> refreshUi();
                }
            });
            this.setSlot(49, skipBtn);
        } else {
            this.setSlot(49, new GuiElementBuilder(Items.STAINED_GLASS_PANE.black()).setName(Component.empty()));
        }

        // Bossbar mute toggle (slot 53)
        boolean muted = goals.isMuted(player.getUUID());
        GuiElementBuilder muteBtn = new GuiElementBuilder(muted ? Items.DYE.gray() : Items.BELL)
                .setName(Component.literal("공동 목표 보스바: ")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
                        .append(Component.literal(muted ? "OFF" : "ON")
                                .withStyle(muted ? ChatFormatting.RED : ChatFormatting.GREEN, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("클릭하여 보스바 표시 토글 (/goal mute)").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    goals.toggleMute(player);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                    refreshHeaderAndFooter();
                });
        if (!muted) muteBtn.glow();
        this.setSlot(53, muteBtn);
    }

    private static String buildProgressBar(int pct) {
        int filled = Math.max(0, Math.min(20, pct / 5));
        return "[" + "■".repeat(filled) + "□".repeat(20 - filled) + "]";
    }
}
