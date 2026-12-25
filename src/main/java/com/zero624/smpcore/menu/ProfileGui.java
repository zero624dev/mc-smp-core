package com.zero624.smpcore.menu;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.challenge.ChallengeService;
import com.zero624.smpcore.codex.CodexService;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.cosmetic.CosmeticDef;
import com.zero624.smpcore.cosmetic.CosmeticService;
import com.zero624.smpcore.economy.EconomyCommands;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.goal.ServerGoalService;
import com.zero624.smpcore.guild.GuildService;
import com.zero624.smpcore.quest.QuestService;
import com.zero624.smpcore.stock.StockService;
import com.zero624.smpcore.util.SoundHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.UUID;

/**
 * Single-page player profile card (/profile [player]) summarizing Economy, Net Worth rank,
 * Guild, Codex, Stunt Challenges, Personal Quests, Server Goals, and Cosmetics.
 */
public class ProfileGui extends SimpleGui {
    private final UUID targetUuid;
    private final String targetName;
    private final SmpConfig config;
    private final EconomyService economy;
    private final StockService stocks;
    private final GuildService guilds;
    private final CodexService codex;
    private final ChallengeService challenges;
    private final QuestService quests;
    private final ServerGoalService serverGoals;
    private final CosmeticService cosmetics;

    public static void openFor(ServerPlayer viewer, UUID targetUuid, String targetName) {
        if (viewer == null || !viewer.isAlive() || viewer.isRemoved() || viewer.isSpectator()) return;
        new ProfileGui(
                viewer,
                targetUuid,
                targetName,
                SmpCoreMod.getConfig(),
                SmpCoreMod.getEconomy(),
                SmpCoreMod.getStocks(),
                SmpCoreMod.getGuilds(),
                SmpCoreMod.getCodex(),
                SmpCoreMod.getChallenges(),
                SmpCoreMod.getQuests(),
                SmpCoreMod.getServerGoals(),
                SmpCoreMod.getCosmetics()
        ).open();
    }

    public ProfileGui(
            ServerPlayer viewer,
            UUID targetUuid,
            String targetName,
            SmpConfig config,
            EconomyService economy,
            StockService stocks,
            GuildService guilds,
            CodexService codex,
            ChallengeService challenges,
            QuestService quests,
            ServerGoalService serverGoals,
            CosmeticService cosmetics
    ) {
        super(MenuType.GENERIC_9x4, viewer, false);
        this.targetUuid = targetUuid;
        this.targetName = targetName;
        this.config = config;
        this.economy = economy;
        this.stocks = stocks;
        this.guilds = guilds;
        this.codex = codex;
        this.challenges = challenges;
        this.quests = quests;
        this.serverGoals = serverGoals;
        this.cosmetics = cosmetics;
        renderUi();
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

    private void renderUi() {
        for (int i = 0; i < 36; i++) {
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.black())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(27 + i, filler);
        }

        MinecraftServer server = player.level().getServer();
        ServerPlayer onlineTarget = server != null ? server.getPlayerList().getPlayer(targetUuid) : null;
        boolean isOnline = onlineTarget != null;

        // Compute net worth & rank
        List<EconomyCommands.NetWorthEntry> allRanks = EconomyCommands.computeTopNetWorth(economy, stocks, 10000);
        int netWorthRank = 0;
        long cash = 0L;
        long stockVal = 0L;
        long totalWealth = 0L;
        for (int i = 0; i < allRanks.size(); i++) {
            EconomyCommands.NetWorthEntry e = allRanks.get(i);
            if (e.uuid().equals(targetUuid)) {
                netWorthRank = i + 1;
                cash = e.cash();
                stockVal = e.stockValue();
                totalWealth = e.total();
                break;
            }
        }

        GuildService.GuildData guild = guilds != null ? guilds.getPlayerGuild(targetUuid) : null;
        GuildService.GuildMember member = guilds != null ? guilds.getMember(targetUuid) : null;
        CosmeticService.CosmeticProfileSummary cosSummary = cosmetics != null ? cosmetics.getProfileSummary(targetUuid) : null;

        // Header styled name
        MutableComponent styledName = Component.empty();
        if (guild != null) {
            styledName.append(Component.literal("[" + guild.tag + "] ")
                    .withStyle(guild.tagColor.formatting(), ChatFormatting.BOLD));
        }
        CosmeticDef equippedColor = (cosSummary != null && cosSummary.equipped() != null)
                ? CosmeticDef.byId(cosSummary.equipped().nameColorId())
                : null;
        if (equippedColor != null) {
            styledName.append(equippedColor.renderStyledText(targetName));
        } else {
            styledName.append(Component.literal(targetName).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        }

        // Slot 4: Player Header Card (with real player skin)
        GuiElementBuilder header = new GuiElementBuilder(Items.PLAYER_HEAD)
                .glow()
                .setName(styledName)
                .addLoreLine(Component.literal("접속 상태: ")
                        .withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(isOnline ? "● 온라인" : "○ 오프라인")
                                .withStyle(isOnline ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("총자산: " + config.formatMoney(totalWealth)
                        + (netWorthRank > 0 ? " (부자 " + netWorthRank + "위)" : ""))
                        .withStyle(ChatFormatting.YELLOW));
        if (onlineTarget != null) {
            header.setProfile(onlineTarget.getGameProfile());
        } else {
            header.setProfile(targetUuid);
        }
        if (guild != null) {
            header.addLoreLine(Component.literal("소속 길드: [" + guild.tag + "] " + guild.name)
                    .withStyle(guild.tagColor.formatting()));
        }
        this.setSlot(4, header);

        // Slot 8: Close
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(type -> {
                    if (isNormalClick(type)) this.close();
                }));

        // Slot 10: Economy & Net Worth Rank
        GuiElementBuilder ecoCard = new GuiElementBuilder(Items.GOLD_BLOCK)
                .setName(Component.literal("자산 & 부자 랭킹").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("보유 현금: " + config.formatMoney(cash)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("주식 평가액: " + config.formatMoney(stockVal)).withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("총자산: " + config.formatMoney(totalWealth)).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(netWorthRank > 0
                        ? "부자 순위: " + netWorthRank + "위 / " + allRanks.size() + "명"
                        : "부자 순위: 기록 없음").withStyle(ChatFormatting.LIGHT_PURPLE));
        this.setSlot(10, ecoCard);

        // Slot 12: Guild Info
        GuiElementBuilder guildCard = new GuiElementBuilder(guild != null ? Items.SHIELD : Items.PAPER)
                .setName(Component.literal("소속 길드").withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));
        if (guild != null && member != null) {
            guildCard.glow();
            guildCard.addLoreLine(Component.literal("길드명: [" + guild.tag + "] " + guild.name)
                    .withStyle(guild.tagColor.formatting(), ChatFormatting.BOLD));
            guildCard.addLoreLine(Component.literal("직급: " + member.role().label()).withStyle(member.role().color()));
            guildCard.addLoreLine(Component.literal("인원: " + guilds.getMemberCount(guild.id) + " / " + config.guildMaxMembers + "명")
                    .withStyle(ChatFormatting.AQUA));
            guildCard.addLoreLine(Component.literal("길드 은행: " + config.formatMoney(guild.bankBalance))
                    .withStyle(ChatFormatting.GREEN));
        } else {
            guildCard.addLoreLine(Component.literal("현재 소속된 길드가 없습니다.").withStyle(ChatFormatting.GRAY));
        }
        this.setSlot(12, guildCard);

        // Slot 14: Codex Progress
        if (codex != null) {
            CodexService.CodexProfileSummary cSum = codex.getProfileSummary(targetUuid);
            GuiElementBuilder codexCard = new GuiElementBuilder(Items.KNOWLEDGE_BOOK)
                    .setName(Component.literal("서버 도감").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("달성률: " + cSum.completionPercent() + "%")
                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("발견 항목: " + cSum.unlockedCount() + " / " + cSum.totalEntries() + "종")
                            .withStyle(ChatFormatting.AQUA))
                    .addLoreLine(Component.literal("마일스톤 수령: " + cSum.claimedMilestones() + " / " + CodexService.MILESTONES.size() + "회")
                            .withStyle(ChatFormatting.GRAY));
            if (cSum.completionPercent() >= 100) codexCard.glow();
            this.setSlot(14, codexCard);
        }

        // Slot 16: Stunt Challenges
        if (challenges != null) {
            ChallengeService.PlayerChallengeProfile ch = challenges.getPlayerChallengeProfile(targetUuid);
            GuiElementBuilder chCard = new GuiElementBuilder(Items.FIREWORK_ROCKET)
                    .setName(Component.literal("스턴트 챌린지").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("누적 포인트: " + ch.totalPoints() + "pt").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("우승 횟수: " + ch.wins() + "회").withStyle(ChatFormatting.YELLOW))
                    .addLoreLine(Component.literal(ch.rank() > 0 ? "챌린지 순위: " + ch.rank() + "위" : "챌린지 순위: 기록 없음")
                            .withStyle(ChatFormatting.GREEN));
            if (ch.wins() > 0) chCard.glow();
            this.setSlot(16, chCard);
        }

        // Slot 20: Personal Quests
        if (quests != null) {
            QuestService.QuestProfileSummary qSum = quests.getProfileSummary(targetUuid);
            GuiElementBuilder qCard = new GuiElementBuilder(Items.WRITABLE_BOOK)
                    .setName(Component.literal("개인 퀘스트").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("오늘 일일 퀘스트: " + qSum.dailyClaimed() + " / 3 완료")
                            .withStyle(ChatFormatting.YELLOW))
                    .addLoreLine(Component.literal("현재 순환 퀘스트: " + qSum.shortClaimed() + " / 3 완료")
                            .withStyle(ChatFormatting.WHITE))
                    .addLoreLine(Component.literal(qSum.dailyAllClearedToday()
                            ? "✔ 오늘 일일 올클리어 달성!"
                            : "오늘 일일 올클리어 미달성")
                            .withStyle(qSum.dailyAllClearedToday() ? ChatFormatting.GREEN : ChatFormatting.GRAY));
            if (qSum.dailyAllClearedToday()) qCard.glow();
            this.setSlot(20, qCard);
        }

        // Slot 22: Server-Wide Goals
        if (serverGoals != null) {
            int participated = serverGoals.getPlayerParticipatedGoalsCount(targetUuid);
            long currentContrib = serverGoals.getPlayerContribution(targetUuid);
            GuiElementBuilder gCard = new GuiElementBuilder(Items.BEACON)
                    .setName(Component.literal("서버 공동 목표 공헌").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("역대 참여 목표 수: " + participated + "회").withStyle(ChatFormatting.AQUA));
            if (serverGoals.getPhase() == ServerGoalService.Phase.ACTIVE) {
                var curGoal = serverGoals.getCurrentGoal();
                gCard.addLoreLine(Component.literal(String.format("현재 목표 기여: %,d%s", currentContrib, curGoal.unit()))
                        .withStyle(ChatFormatting.YELLOW));
            }
            if (participated > 0) gCard.glow();
            this.setSlot(22, gCard);
        }

        // Slot 24: Cosmetics
        if (cosSummary != null) {
            CosmeticDef trail = cosSummary.equipped() != null ? CosmeticDef.byId(cosSummary.equipped().trailId()) : null;
            GuiElementBuilder cosCard = new GuiElementBuilder(Items.DYE.magenta())
                    .setName(Component.literal("보유 · 장착 치장").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("보유 치장: " + cosSummary.ownedCount() + " / " + cosSummary.totalCount() + "종")
                            .withStyle(ChatFormatting.AQUA))
                    .addLoreLine(Component.literal("닉네임 색상: " + (equippedColor != null ? equippedColor.displayName() : "없음"))
                            .withStyle(ChatFormatting.YELLOW))
                    .addLoreLine(Component.literal("파티클 트레일: " + (trail != null ? trail.displayName() : "없음"))
                            .withStyle(ChatFormatting.GREEN));
            if (cosSummary.ownedCount() > 0) cosCard.glow();
            this.setSlot(24, cosCard);
        }

        // Slot 27: Back to Main Menu
        this.setSlot(27, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("◀ 통합 메뉴로 돌아가기").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("/menu 메인 허브로 이동").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    MainMenuGui.openFor(player);
                }));

        this.setTitle(Component.literal("★ " + targetName + "님의 프로필 ★")
                .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));
    }
}
