package com.zero624.smpcore.quest;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.menu.MainMenuGui;
import com.zero624.smpcore.util.SoundHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;

import java.time.Instant;
import java.util.List;

public class QuestGui extends SimpleGui {
    private static final long CONFIRM_WINDOW_MS = 5000L;
    private static final long CONFIRM_DEBOUNCE_MS = 350L;

    private final QuestService quests;
    private final EconomyService economy;
    private final SmpConfig config;
    private int tickCounter = 0;
    private boolean titleInitialized = false;
    private String confirmRerollKey = null;
    private long confirmRerollArmedAtMs = 0L;
    private long confirmRerollUntilMs = 0L;

    public QuestGui(ServerPlayer player, QuestService quests, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x5, player, false);
        this.quests = quests;
        this.economy = economy;
        this.config = config;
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
    public void onTick() {
        tickCounter++;
        if (confirmRerollKey != null && System.currentTimeMillis() > confirmRerollUntilMs) {
            confirmRerollKey = null;
            confirmRerollArmedAtMs = 0L;
            confirmRerollUntilMs = 0L;
            refreshUi();
            return;
        }
        if (tickCounter % 40 == 0) {
            refreshUi();
        }
    }

    private void refreshUi() {
        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(Component.literal("★ 개인 퀘스트 보드 (순환 / 일일) ★")
                    .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));
        }

        for (int i = 0; i < 45; i++) {
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.black())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(36 + i, filler);
        }

        double buffMult = (SmpCoreMod.getServerGoals() != null)
                ? SmpCoreMod.getServerGoals().getQuestRewardMultiplier()
                : 1.0;

        // Top info (slot 4)
        GuiElementBuilder info = new GuiElementBuilder(Items.WRITABLE_BOOK)
                .glow()
                .setName(Component.literal("개인 퀘스트 안내").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("• 순환 퀘스트 3종: 1~2시간마다 개인 자동 교체").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("• 일일 퀘스트 3종: 매일 자정(00:00 KST) 자동 교체").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("• 일일 퀘스트 3종 모두 완료 시 보너스 +"
                        + config.formatMoney(config.questDailyAllClearBonus) + "!").withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal("• 좌클릭: 보상 수령 | 우클릭: 퀘스트 교체(슬롯당 1회)").withStyle(ChatFormatting.GRAY));
        if (buffMult > 1.0) {
            info.addLoreLine(Component.literal("✦ 현재 서버 버프 적용 중: 퀘스트 골드 +30%!")
                    .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
        }
        this.setSlot(4, info);

        // Close (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        long now = Instant.now().getEpochSecond();

        // Row 1: Short-Cycle quests (label at slot 10, 3 quests at slots 12, 14, 16)
        List<QuestService.PlayerQuestSlot> shortQuests = quests.getQuestsFor(player.getUUID(), QuestSlotType.SHORT);
        long shortRem = shortQuests.isEmpty() ? 0L : Math.max(0L, shortQuests.get(0).expiresAt - now);
        this.setSlot(10, new GuiElementBuilder(Items.CLOCK)
                .setName(Component.literal("⏱ 순환 퀘스트 (1~2시간)").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(String.format("다음 교체까지: %d시간 %02d분 %02d초",
                        shortRem / 3600, (shortRem % 3600) / 60, shortRem % 60)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("교체 비용: " + config.formatMoney(config.questShortRerollCost))
                        .withStyle(ChatFormatting.GRAY)));

        int[] shortSlots = {12, 14, 16};
        for (int i = 0; i < shortQuests.size() && i < 3; i++) {
            renderQuestSlot(shortSlots[i], shortQuests.get(i), buffMult);
        }

        // Row 2: Daily quests (label at slot 19, 3 quests at slots 21, 23, 25)
        List<QuestService.PlayerQuestSlot> dailyQuests = quests.getQuestsFor(player.getUUID(), QuestSlotType.DAILY);
        long dailyRem = dailyQuests.isEmpty() ? 0L : Math.max(0L, dailyQuests.get(0).expiresAt - now);
        this.setSlot(19, new GuiElementBuilder(Items.SUNFLOWER)
                .glow()
                .setName(Component.literal("☀ 일일 퀘스트 (매일 초기화)").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(String.format("다음 교체까지: %d시간 %02d분 %02d초",
                        dailyRem / 3600, (dailyRem % 3600) / 60, dailyRem % 60)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("3종 올클리어 보너스: +" + config.formatMoney(config.questDailyAllClearBonus))
                        .withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal("교체 비용: " + config.formatMoney(config.questDailyRerollCost))
                        .withStyle(ChatFormatting.GRAY)));

        int[] dailySlots = {21, 23, 25};
        for (int i = 0; i < dailyQuests.size() && i < 3; i++) {
            renderQuestSlot(dailySlots[i], dailyQuests.get(i), buffMult);
        }

        // Row 3: Daily All-Clear progress tracker (slot 31)
        int dailyClaimed = 0;
        for (QuestService.PlayerQuestSlot s : dailyQuests) {
            if (s.claimed) dailyClaimed++;
        }
        GuiElementBuilder bonusCard = new GuiElementBuilder(dailyClaimed >= 3 ? Items.NETHER_STAR : Items.CHEST)
                .setName(Component.literal("일일 올클리어 보너스 (" + dailyClaimed + "/3)")
                        .withStyle(dailyClaimed >= 3 ? ChatFormatting.GREEN : ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("보너스: +" + config.formatMoney(config.questDailyAllClearBonus))
                        .withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal(dailyClaimed >= 3
                        ? "✔ 오늘의 올클리어 보너스를 수령했습니다!"
                        : "일일 퀘스트 3개를 모두 수령하면 자동 지급됩니다!").withStyle(ChatFormatting.GRAY));
        if (dailyClaimed >= 3) bonusCard.glow();
        this.setSlot(31, bonusCard);

        // Return to Main Menu (slot 36)
        this.setSlot(36, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("← 통합 메뉴로 돌아가기").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    MainMenuGui.openFor(player);
                }));
    }

    private void renderQuestSlot(int guiSlot, QuestService.PlayerQuestSlot slot, double buffMult) {
        int pct = slot.target > 0 ? (int) Math.min(100L, Math.round((slot.progress * 100.0) / slot.target)) : 100;
        long displayGold = Math.round(slot.rewardGold * buffMult);
        String rerollKey = slot.slotType.name() + ":" + slot.slotIndex + ":" + slot.def.id();
        boolean confirmingReroll = !slot.claimed && !slot.isClaimable() && !slot.rerolled
                && rerollKey.equals(confirmRerollKey)
                && System.currentTimeMillis() <= confirmRerollUntilMs;

        net.minecraft.world.item.Item icon = slot.claimed
                ? Items.STAINED_GLASS_PANE.lime()
                : (slot.isClaimable()
                        ? Items.CHEST_MINECART
                        : (confirmingReroll ? Items.CONCRETE.orange() : slot.def.icon()));

        GuiElementBuilder btn = new GuiElementBuilder(icon)
                .setName(Component.literal(confirmingReroll ? "⚠ 한 번 더 우클릭하여 퀘스트 교체!" : slot.def.title())
                        .withStyle(slot.claimed ? ChatFormatting.GRAY
                                : (slot.isClaimable() ? ChatFormatting.GREEN
                                        : (confirmingReroll ? ChatFormatting.YELLOW : ChatFormatting.GOLD)), ChatFormatting.BOLD))
                .addLoreLine(Component.literal(slot.def.description()).withStyle(ChatFormatting.WHITE))
                .addLoreLine(Component.literal(String.format("진행도: %,d / %,d%s (%d%%)",
                        slot.progress, slot.target, slot.def.unit(), pct))
                        .withStyle(slot.isCompleted() ? ChatFormatting.GREEN : ChatFormatting.AQUA))
                .addLoreLine(Component.literal(buildBar(pct))
                        .withStyle(slot.isCompleted() ? ChatFormatting.GREEN : ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("보상: " + config.formatMoney(displayGold) + " + " + slot.rewardXp + " XP")
                        .withStyle(ChatFormatting.GOLD));

        if (slot.claimed) {
            btn.addLoreLine(Component.literal("✔ 보상 수령 완료").withStyle(ChatFormatting.DARK_GREEN, ChatFormatting.BOLD));
        } else if (slot.isClaimable()) {
            btn.glow();
            btn.addLoreLine(Component.literal("▶ 좌클릭하여 보상 수령!").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
        } else {
            long rerollCost = slot.slotType == QuestSlotType.SHORT
                    ? config.questShortRerollCost : config.questDailyRerollCost;
            if (confirmingReroll) {
                btn.glow();
                btn.addLoreLine(Component.literal("⚠ 교체 비용: -" + config.formatMoney(rerollCost)
                        + " | 진행도(" + pct + "%) 초기화! (5초 내 우클릭)")
                        .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
            } else if (!slot.rerolled) {
                btn.addLoreLine(Component.literal("▶ 우클릭: 다른 퀘스트로 교체 (-" + config.formatMoney(rerollCost) + " / 2회 확인)")
                        .withStyle(ChatFormatting.GRAY));
            } else {
                btn.addLoreLine(Component.literal("(이미 교체된 슬롯입니다)").withStyle(ChatFormatting.DARK_GRAY));
            }
        }

        btn.setCallback(type -> {
            if (!isNormalClick(type)) return;
            if (slot.isClaimable()) {
                confirmRerollKey = null;
                confirmRerollArmedAtMs = 0L;
                confirmRerollUntilMs = 0L;
                QuestService.ClaimResult res = quests.claimReward(player, slot.slotType, slot.slotIndex, slot.def.id());
                if (res.success()) {
                    SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.25f);
                    player.sendSystemMessage(Component.literal("✦ [퀘스트 보상] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal(slot.def.title() + " 완료! ")
                                    .withStyle(ChatFormatting.WHITE))
                            .append(Component.literal("+" + config.formatMoney(res.goldPaid()) + " / +" + res.xpPaid() + " XP")
                                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
                    if (res.dailyBonusTriggered()) {
                        SoundHelper.play(player, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE.value(), 0.9f, 1.1f);
                        player.sendSystemMessage(Component.literal("★ [일일 퀘스트 올클리어!] ")
                                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                .append(Component.literal("추가 보너스 +" + config.formatMoney(res.dailyBonusGold()) + " 지급!")
                                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)));
                    }
                    refreshUi();
                } else {
                    refreshUi();
                }
            } else if (!slot.claimed && (type == ClickType.MOUSE_RIGHT || type == ClickType.MOUSE_RIGHT_SHIFT)) {
                if (slot.rerolled) {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                    player.sendSystemMessage(Component.literal("[퀘스트] 이 슬롯은 이번 주기에 이미 교체했습니다!").withStyle(ChatFormatting.RED));
                    return;
                }
                long rerollCost = slot.slotType == QuestSlotType.SHORT
                        ? config.questShortRerollCost : config.questDailyRerollCost;
                long now = System.currentTimeMillis();
                if (!rerollKey.equals(confirmRerollKey) || confirmRerollUntilMs <= now) {
                    if (economy.getBalance(player.getUUID()) < rerollCost) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[퀘스트] 교체 비용이 부족합니다! (필요: "
                                + config.formatMoney(rerollCost) + ")").withStyle(ChatFormatting.RED));
                        return;
                    }
                    confirmRerollKey = rerollKey;
                    confirmRerollArmedAtMs = now;
                    confirmRerollUntilMs = now + CONFIRM_WINDOW_MS;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
                    refreshUi();
                    return;
                }
                if (now - confirmRerollArmedAtMs < CONFIRM_DEBOUNCE_MS) {
                    return;
                }
                confirmRerollKey = null;
                confirmRerollArmedAtMs = 0L;
                confirmRerollUntilMs = 0L;
                QuestService.RerollStatus st = quests.rerollQuest(player, slot.slotType, slot.slotIndex, slot.def.id());
                if (st == QuestService.RerollStatus.SUCCESS) {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.7f, 1.2f);
                    player.sendSystemMessage(Component.literal("[퀘스트] 새로운 퀘스트로 교체했습니다!").withStyle(ChatFormatting.AQUA));
                    refreshUi();
                } else if (st == QuestService.RerollStatus.EXPIRED_STALE) {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.0f);
                    player.sendSystemMessage(Component.literal("[퀘스트] 퀘스트 주기가 갱신되어 화면을 새로고침했습니다!").withStyle(ChatFormatting.YELLOW));
                    refreshUi();
                } else if (st == QuestService.RerollStatus.INSUFFICIENT_FUNDS) {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                    player.sendSystemMessage(Component.literal("[퀘스트] 교체 비용이 부족합니다!").withStyle(ChatFormatting.RED));
                } else if (st == QuestService.RerollStatus.ALREADY_REROLLED) {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                    player.sendSystemMessage(Component.literal("[퀘스트] 이 슬롯은 이번 주기에 이미 교체했습니다!").withStyle(ChatFormatting.RED));
                }
            }
        });

        this.setSlot(guiSlot, btn);
    }

    private static String buildBar(int pct) {
        int filled = Math.max(0, Math.min(10, pct / 10));
        return "[" + "■".repeat(filled) + "□".repeat(10 - filled) + "]";
    }
}
