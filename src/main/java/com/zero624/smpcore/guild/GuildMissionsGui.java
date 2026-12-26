package com.zero624.smpcore.guild;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.GuiStyle;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * Shared Daily Guild Missions GUI (3 missions/day, resets 00:00 KST).
 */
public class GuildMissionsGui extends SimpleGui {
    private static final int[] MISSION_SLOTS = {11, 13, 15};

    private final GuildService guilds;
    private final EconomyService economy;
    private final SmpConfig config;
    private boolean titleInitialized = false;
    private int tickCounter = 0;

    public GuildMissionsGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x4, player, false);
        this.guilds = guilds;
        this.economy = economy;
        this.config = config;
        refreshUi();
    }

    @Override
    public boolean stillValid() {
        return player.isAlive() && !player.isRemoved() && guilds.getPlayerGuild(player.getUUID()) != null;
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
        if (tickCounter % 40 == 0) {
            refreshUi();
        }
    }

    private void refreshUi() {
        GuildService.GuildData guild = guilds.getPlayerGuild(player.getUUID());
        if (guild == null) {
            this.close();
            return;
        }

        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(GuiStyle.title("[" + guild.tag + "] 길드 일일 미션", ChatFormatting.AQUA));
        }

        for (int i = 0; i < 36; i++) {
            this.clearSlot(i);
        }
        GuiStyle.fillHeaderAndFooter(this, 4);

        List<GuildService.DailyMissionState> missions = guilds.getDailyMissions(guild.id);
        boolean allCleared = guilds.isDailyAllCleared(guild.id);
        int doneCount = guilds.countCompletedDailyMissions(guild.id);
        boolean overCap = guilds.isOverCap(guild);
        double xpMult = guilds.getOverCapXpMultiplier(guild);

        long effMissionXp = Math.max(1L, Math.round(GuildMissionDef.MISSION_XP_REWARD * xpMult));
        long effMissionGold = overCap ? (GuildMissionDef.MISSION_BANK_GOLD_REWARD / 2L) : GuildMissionDef.MISSION_BANK_GOLD_REWARD;
        long effBonusXp = Math.max(1L, Math.round(GuildMissionDef.ALL_CLEAR_XP_BONUS * xpMult));
        long effBonusGold = overCap ? (GuildMissionDef.ALL_CLEAR_BANK_GOLD_BONUS / 2L) : GuildMissionDef.ALL_CLEAR_BANK_GOLD_BONUS;

        // Top info (slot 4)
        GuiElementBuilder header = new GuiElementBuilder(Items.CLOCK)
                .glow()
                .setName(Component.literal("오늘의 길드 협동 미션 (" + doneCount + "/3 완료)")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("모든 길드원의 활동이 공동으로 합산됩니다!").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("완료 시 보상이 길드 XP 및 길드 은행으로 자동 지급됩니다.").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("초기화까지 남은 시간: " + GuildService.formatDuration(GuildService.getSecondsUntilDailyReset()) + " (매일 00:00 KST)")
                        .withStyle(ChatFormatting.YELLOW));
        if (overCap) {
            int xpCutPct = (int) Math.round((1.0 - xpMult) * 100.0);
            header.addLoreLine(Component.literal("⚠ 정원 초과 페널티: 길드 XP -" + xpCutPct + "% · 미션 골드 50% 감소")
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        }
        this.setSlot(4, header);
        this.setSlot(8, GuiStyle.closeButton(this));

        for (int i = 0; i < missions.size() && i < MISSION_SLOTS.length; i++) {
            GuildService.DailyMissionState st = missions.get(i);
            int pct = (int) Math.min(100L, (st.progress * 100L) / st.target);
            String bar = buildProgressBar(pct);

            GuiElementBuilder item = new GuiElementBuilder(st.completed ? Items.STAINED_GLASS_PANE.lime() : st.def.icon())
                    .setName(Component.literal((st.completed ? "✔ " : "◆ ") + st.def.title())
                            .withStyle(st.completed ? ChatFormatting.GREEN : ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(st.def.description()).withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.empty())
                    .addLoreLine(Component.literal(String.format("진행도: %,d / %,d%s (%d%%)", st.progress, st.target, st.def.unit(), pct))
                            .withStyle(st.completed ? ChatFormatting.GREEN : ChatFormatting.WHITE, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(bar).withStyle(st.completed ? ChatFormatting.GREEN : ChatFormatting.AQUA))
                    .addLoreLine(Component.empty())
                    .addLoreLine(Component.literal("보상: +" + effMissionXp + " 길드 XP · 길드 은행 +" + config.formatMoney(effMissionGold))
                            .withStyle(overCap ? ChatFormatting.RED : ChatFormatting.GOLD));
            if (st.completed) {
                item.glow();
                item.addLoreLine(Component.literal("✔ 완료 및 보상 자동 지급 완료!").withStyle(ChatFormatting.GREEN));
            }
            this.setSlot(MISSION_SLOTS[i], item);
        }

        // All-clear bonus card (slot 22)
        GuiElementBuilder bonusCard = new GuiElementBuilder(allCleared ? Items.NETHER_STAR : Items.CHEST)
                .setName(Component.literal("✦ 일일 미션 3종 올클리어 보너스")
                        .withStyle(allCleared ? ChatFormatting.GREEN : ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("오늘의 길드 미션 3종을 모두 완료하면 추가 보상이 지급됩니다!")
                        .withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("추가 보상: +" + effBonusXp + " 길드 XP · 길드 은행 +" + config.formatMoney(effBonusGold))
                        .withStyle(overCap ? ChatFormatting.RED : ChatFormatting.YELLOW))
                .addLoreLine(Component.literal(allCleared ? "✔ 오늘 올클리어 보너스 지급 완료!" : "현재 진행: " + doneCount + " / 3 완료")
                        .withStyle(allCleared ? ChatFormatting.GREEN : ChatFormatting.AQUA, ChatFormatting.BOLD));
        if (allCleared) bonusCard.glow();
        this.setSlot(22, bonusCard);

        // Back (slot 27)
        this.setSlot(27, GuiStyle.backButton(player, "길드 메인으로 돌아가기", "길드 관리 화면으로 이동",
                () -> new GuildGui(player, guilds, economy, config).open()));
    }

    private static String buildProgressBar(int pct) {
        int filled = Math.max(0, Math.min(10, pct / 10));
        return "[" + "■".repeat(filled) + "□".repeat(10 - filled) + "]";
    }
}
