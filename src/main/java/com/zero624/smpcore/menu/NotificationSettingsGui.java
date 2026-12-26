package com.zero624.smpcore.menu;

import com.zero624.smpcore.challenge.ChallengeService;
import com.zero624.smpcore.goal.ServerGoalService;
import com.zero624.smpcore.stock.StockService;
import com.zero624.smpcore.util.GuiStyle;
import com.zero624.smpcore.util.NotificationPrefService;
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

/**
 * Unified notification / bossbar toggle GUI consolidating:
 *  - Stunt Challenge alerts & bossbar (/challenge mute)
 *  - Stock Market news broadcasts (/stock mute)
 *  - Server-Wide Goal bossbar (/goal mute)
 */
public class NotificationSettingsGui extends SimpleGui {
    private final ChallengeService challenges;
    private final StockService stocks;
    private final ServerGoalService serverGoals;
    private boolean titleInitialized = false;

    public NotificationSettingsGui(
            ServerPlayer player,
            ChallengeService challenges,
            StockService stocks,
            ServerGoalService serverGoals
    ) {
        super(MenuType.GENERIC_9x3, player, false);
        this.challenges = challenges;
        this.stocks = stocks;
        this.serverGoals = serverGoals;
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

    private void refreshUi() {
        for (int i = 0; i < 27; i++) {
            this.clearSlot(i);
        }

        GuiStyle.fillHeaderAndFooter(this, 3);

        // Info slot (slot 4)
        this.setSlot(4, new GuiElementBuilder(Items.BELL)
                .glow()
                .setName(Component.literal("서버 알림 · 보스바 통합 설정").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("원하는 알림과 보스바만 골라서 켜거나 끌 수 있습니다.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("설정은 재접속 후에도 자동 유지됩니다. (/notify)").withStyle(ChatFormatting.DARK_GRAY)));

        // Close (slot 8)
        this.setSlot(8, GuiStyle.closeButton(this));

        // 1. Stunt Challenge alerts (slot 9)
        boolean challengeOn = challenges == null || !challenges.isMuted(player.getUUID());
        GuiElementBuilder chBtn = new GuiElementBuilder(challengeOn ? Items.FIREWORK_ROCKET : Items.DYE.gray())
                .setName(Component.literal("스턴트 챌린지 알림: ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal(challengeOn ? "ON" : "OFF")
                                .withStyle(challengeOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("돌발 챌린지 예고·진행 채팅 및 보스바 표시").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("명령어: /challenge mute").withStyle(ChatFormatting.DARK_GRAY))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal(challengeOn ? "▶ 클릭하여 숨기기 (OFF)" : "▶ 클릭하여 다시 켜기 (ON)")
                        .withStyle(challengeOn ? ChatFormatting.RED : ChatFormatting.GREEN))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type) || challenges == null) return;
                    boolean nowMuted = challenges.toggleMute(player);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowMuted ? 0.8f : 1.2f);
                    player.sendSystemMessage(Component.literal(nowMuted
                            ? "[알림] 스턴트 챌린지 알림 및 보스바를 숨겼습니다."
                            : "[알림] 스턴트 챌린지 알림 및 보스바를 다시 표시합니다.")
                            .withStyle(nowMuted ? ChatFormatting.GRAY : ChatFormatting.GREEN));
                    refreshUi();
                });
        if (challengeOn) chBtn.glow();
        this.setSlot(9, chBtn);

        // 2. Stock News broadcasts (slot 11)
        boolean stockOn = stocks == null || !stocks.isNewsMuted(player.getUUID());
        GuiElementBuilder stBtn = new GuiElementBuilder(stockOn ? Items.CLOCK : Items.DYE.gray())
                .setName(Component.literal("증시 속보 채팅 알림: ")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                        .append(Component.literal(stockOn ? "ON" : "OFF")
                                .withStyle(stockOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("주기적 주가 갱신 및 [증시 속보] 채팅 알림").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("명령어: /stock mute").withStyle(ChatFormatting.DARK_GRAY))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal(stockOn ? "▶ 클릭하여 숨기기 (OFF)" : "▶ 클릭하여 다시 켜기 (ON)")
                        .withStyle(stockOn ? ChatFormatting.RED : ChatFormatting.GREEN))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type) || stocks == null) return;
                    boolean nowMuted = stocks.toggleNewsMute(player);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowMuted ? 0.8f : 1.2f);
                    player.sendSystemMessage(Component.literal(nowMuted
                            ? "[알림] 증시 속보 채팅 알림을 숨겼습니다."
                            : "[알림] 증시 속보 채팅 알림을 다시 표시합니다.")
                            .withStyle(nowMuted ? ChatFormatting.GRAY : ChatFormatting.GREEN));
                    refreshUi();
                });
        if (stockOn) stBtn.glow();
        this.setSlot(11, stBtn);

        // 3. Server-Wide Goal bossbar (slot 13)
        boolean goalOn = serverGoals == null || !serverGoals.isMuted(player.getUUID());
        GuiElementBuilder goalBtn = new GuiElementBuilder(goalOn ? Items.BEACON : Items.DYE.gray())
                .setName(Component.literal("서버 공동 목표 보스바: ")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
                        .append(Component.literal(goalOn ? "ON" : "OFF")
                                .withStyle(goalOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("진행 중인 서버 공동 목표 상단 보스바 표시").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("명령어: /goal mute").withStyle(ChatFormatting.DARK_GRAY))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal(goalOn ? "▶ 클릭하여 숨기기 (OFF)" : "▶ 클릭하여 다시 켜기 (ON)")
                        .withStyle(goalOn ? ChatFormatting.RED : ChatFormatting.GREEN))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type) || serverGoals == null) return;
                    boolean nowMuted = serverGoals.toggleMute(player);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowMuted ? 0.8f : 1.2f);
                    player.sendSystemMessage(Component.literal(nowMuted
                            ? "[알림] 서버 공동 목표 보스바를 숨겼습니다."
                            : "[알림] 서버 공동 목표 보스바를 다시 표시합니다.")
                            .withStyle(nowMuted ? ChatFormatting.GRAY : ChatFormatting.GREEN));
                    refreshUi();
                });
        if (goalOn) goalBtn.glow();
        this.setSlot(13, goalBtn);

        // 4. Market refresh broadcast (slot 15)
        boolean marketOn = !NotificationPrefService.isMuted(player.getUUID(), NotificationPrefService.MARKET_REFRESH);
        GuiElementBuilder marketBtn = new GuiElementBuilder(marketOn ? Items.EMERALD : Items.DYE.gray())
                .setName(Component.literal("시세 상점 갱신 알림: ")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                        .append(Component.literal(marketOn ? "ON" : "OFF")
                                .withStyle(marketOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("20분 주기 시세 변동 및 특산물 안내 채팅 표시").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal(marketOn ? "▶ 클릭하여 숨기기 (OFF)" : "▶ 클릭하여 다시 켜기 (ON)")
                        .withStyle(marketOn ? ChatFormatting.RED : ChatFormatting.GREEN))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    boolean nowMuted = NotificationPrefService.toggleMute(player.getUUID(), NotificationPrefService.MARKET_REFRESH);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowMuted ? 0.8f : 1.2f);
                    player.sendSystemMessage(Component.literal(nowMuted
                            ? "[알림] 시세 상점 갱신 알림을 숨겼습니다."
                            : "[알림] 시세 상점 갱신 알림을 다시 표시합니다.")
                            .withStyle(nowMuted ? ChatFormatting.GRAY : ChatFormatting.GREEN));
                    refreshUi();
                });
        if (marketOn) marketBtn.glow();
        this.setSlot(15, marketBtn);

        // 5. Guild activity bonus notices (slot 17)
        boolean guildBonusOn = !NotificationPrefService.isMuted(player.getUUID(), NotificationPrefService.GUILD_BONUS);
        GuiElementBuilder guildBtn = new GuiElementBuilder(guildBonusOn ? Items.GOLD_NUGGET : Items.DYE.gray())
                .setName(Component.literal("길드 보너스 실시간 알림: ")
                        .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                        .append(Component.literal(guildBonusOn ? "ON" : "OFF")
                                .withStyle(guildBonusOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("길드원 활동 보너스 채팅·액션바 표시 (꺼도 골드는 정상 지급)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal(guildBonusOn ? "▶ 클릭하여 숨기기 (OFF)" : "▶ 클릭하여 다시 켜기 (ON)")
                        .withStyle(guildBonusOn ? ChatFormatting.RED : ChatFormatting.GREEN))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    boolean nowMuted = NotificationPrefService.toggleMute(player.getUUID(), NotificationPrefService.GUILD_BONUS);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowMuted ? 0.8f : 1.2f);
                    player.sendSystemMessage(Component.literal(nowMuted
                            ? "[알림] 길드 보너스 실시간 알림을 숨겼습니다. (골드는 정상 지급됩니다)"
                            : "[알림] 길드 보너스 실시간 알림을 다시 표시합니다.")
                            .withStyle(nowMuted ? ChatFormatting.GRAY : ChatFormatting.GREEN));
                    refreshUi();
                });
        if (guildBonusOn) guildBtn.glow();
        this.setSlot(17, guildBtn);

        // Back to Main Menu (slot 18)
        this.setSlot(18, GuiStyle.backToMainMenu(player));

        // All ON (slot 21)
        this.setSlot(21, new GuiElementBuilder(Items.WOOL.lime())
                .setName(Component.literal("전체 알림 켜기 (ALL ON)").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    if (challenges != null && challenges.isMuted(player.getUUID())) challenges.toggleMute(player);
                    if (stocks != null && stocks.isNewsMuted(player.getUUID())) stocks.toggleNewsMute(player);
                    if (serverGoals != null && serverGoals.isMuted(player.getUUID())) serverGoals.toggleMute(player);
                    NotificationPrefService.setMuted(player.getUUID(), NotificationPrefService.MARKET_REFRESH, false);
                    NotificationPrefService.setMuted(player.getUUID(), NotificationPrefService.GUILD_BONUS, false);
                    SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.5f, 1.3f);
                    player.sendSystemMessage(Component.literal("[알림] 모든 서버 알림과 보스바를 켰습니다 (ON).")
                            .withStyle(ChatFormatting.GREEN));
                    refreshUi();
                }));

        // All OFF (slot 23)
        this.setSlot(23, new GuiElementBuilder(Items.WOOL.red())
                .setName(Component.literal("전체 알림 끄기 (ALL OFF)").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    if (challenges != null && !challenges.isMuted(player.getUUID())) challenges.toggleMute(player);
                    if (stocks != null && !stocks.isNewsMuted(player.getUUID())) stocks.toggleNewsMute(player);
                    if (serverGoals != null && !serverGoals.isMuted(player.getUUID())) serverGoals.toggleMute(player);
                    NotificationPrefService.setMuted(player.getUUID(), NotificationPrefService.MARKET_REFRESH, true);
                    NotificationPrefService.setMuted(player.getUUID(), NotificationPrefService.GUILD_BONUS, true);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.7f);
                    player.sendSystemMessage(Component.literal("[알림] 모든 서버 알림과 보스바를 숨겼습니다 (OFF).")
                            .withStyle(ChatFormatting.GRAY));
                    refreshUi();
                }));

        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(GuiStyle.title("서버 알림 · 보스바 설정", ChatFormatting.DARK_AQUA));
        }
    }
}
