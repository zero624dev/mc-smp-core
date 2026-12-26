package com.zero624.smpcore.guild;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.GuiStyle;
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

public class GuildGui extends SimpleGui {
    private static final long CONFIRM_WINDOW_MS = 5000L;
    private static final long CONFIRM_DEBOUNCE_MS = 350L;

    private final GuildService guilds;
    private final EconomyService economy;
    private final SmpConfig config;

    private long leaveDisbandArmedAtMs = 0L;
    private long leaveDisbandUntilMs = 0L;
    private boolean titleInitialized = false;

    public static void openFor(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config) {
        if (guilds.getPlayerGuild(player.getUUID()) == null) {
            new GuildBrowserGui(player, guilds, economy, config).open();
        } else {
            new GuildGui(player, guilds, economy, config).open();
        }
    }

    public GuildGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x5, player, false);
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
        if (leaveDisbandUntilMs > 0L && System.currentTimeMillis() > leaveDisbandUntilMs) {
            leaveDisbandUntilMs = 0L;
            leaveDisbandArmedAtMs = 0L;
            refreshUi();
        }
    }

    private void refreshUi() {
        GuildService.GuildData guild = guilds.getPlayerGuild(player.getUUID());
        GuildService.GuildMember me = guilds.getMember(player.getUUID());
        if (guild == null || me == null) {
            this.close();
            return;
        }

        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(GuiStyle.title("길드 관리 [" + guild.tag + "] " + guild.name, ChatFormatting.DARK_AQUA));
        }

        for (int i = 0; i < 45; i++) {
            this.clearSlot(i);
        }

        GuiStyle.fillHeaderAndFooter(this, 5);

        int memberCount = guilds.getMemberCount(guild.id);
        int maxMembers = guilds.getMaxMembers(guild);
        int vaultSlots = guilds.getUnlockedVaultSlots(guild);
        int pendingReqs = me.role().canManageMembers() ? guilds.countJoinRequests(guild.id) : 0;
        int doneMissions = guilds.countCompletedDailyMissions(guild.id);
        boolean overCap = guilds.isOverCap(guild);
        GuildBuffType activeBuff = guilds.getActiveBuff(guild);

        String xpProgressLine;
        if (guild.level >= GuildService.MAX_LEVEL) {
            xpProgressLine = String.format("Lv.%d (MAX · 누적 %,d XP)", guild.level, guild.xp);
        } else {
            long curFloor = GuildService.xpThresholdForLevel(guild.level);
            long nextFloor = GuildService.xpThresholdForLevel(guild.level + 1);
            xpProgressLine = String.format("Lv.%d (%,d / %,d XP)", guild.level, guild.xp - curFloor, nextFloor - curFloor);
        }

        // Top guild info card (slot 4)
        GuiElementBuilder infoCard = new GuiElementBuilder(overCap ? Items.REDSTONE_BLOCK : Items.NETHER_STAR)
                .glow()
                .setName(Component.literal("[" + guild.tag + "] " + guild.name + " · Lv." + guild.level)
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("경험치: " + xpProgressLine).withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("길드장: " + guild.leaderName + " | 내 직급: " + me.role().label())
                        .withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("인원: " + memberCount + " / " + maxMembers + "명"
                        + (overCap ? " (⚠ 정원 초과!)" : ""))
                        .withStyle(overCap ? ChatFormatting.RED : ChatFormatting.WHITE))
                .addLoreLine(Component.literal("길드 은행: " + config.formatMoney(guild.bankBalance)).withStyle(ChatFormatting.GREEN));

        if (overCap) {
            int xpCutPct = (int) Math.round((1.0 - guilds.getOverCapXpMultiplier(guild)) * 100.0);
            infoCard.addLoreLine(Component.empty());
            infoCard.addLoreLine(Component.literal("⚠ 정원 초과 페널티 적용 중 (" + guilds.getOverCapCount(guild) + "명 초과)")
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
            infoCard.addLoreLine(Component.literal("  • 길드 혜택·버프·활동 보너스·은행 자동 적립 비활성화").withStyle(ChatFormatting.RED));
            infoCard.addLoreLine(Component.literal("  • 길드 XP -" + xpCutPct + "% · 일일 미션 골드 50% 감소").withStyle(ChatFormatting.RED));
            infoCard.addLoreLine(Component.literal("  ▶ 정원 확장 업그레이드 또는 인원 정리로 해제하세요!").withStyle(ChatFormatting.YELLOW));
        } else {
            infoCard.addLoreLine(Component.literal("✦ 온라인 길드 보너스 + 활동 수익 5% 길드 은행 자동 적립")
                    .withStyle(ChatFormatting.LIGHT_PURPLE));
        }
        infoCard.addLoreLine(Component.literal("길드 채팅: /gc <메시지>").withStyle(ChatFormatting.DARK_AQUA));
        this.setSlot(4, infoCard);

        // Close (slot 8)
        this.setSlot(8, GuiStyle.closeButton(this));

        // === Row 1: Core Facilities (10, 12, 14, 16) ===

        // Shared Guild Vault (slot 10)
        this.setSlot(10, new GuiElementBuilder(Items.ENDER_CHEST)
                .glow()
                .setName(Component.literal("길드 공유 창고 (" + vaultSlots + "칸)").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드원들과 아이템을 실시간으로 함께 보관하세요!").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("업그레이드로 최대 90칸(2탭)까지 확장 가능").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("▶ 클릭하여 길드 창고 열기 (/guild chest)").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.CHEST_OPEN, 0.7f, 1.0f);
                    new GuildChestGui(player, guilds, economy, config, guild.id, guild.tag, guild.name, 0).open();
                }));

        // Shared Guild Bank (slot 12)
        this.setSlot(12, new GuiElementBuilder(Items.GOLD_BLOCK)
                .setName(Component.literal("길드 공용 은행").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("현재 잔액: " + config.formatMoney(guild.bankBalance)).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("출금 권한: " + (guild.memberWithdraw ? "전체 길드원 허용" : "임원 전용 (길드장/부길드장)"))
                        .withStyle(guild.memberWithdraw ? ChatFormatting.GREEN : ChatFormatting.GOLD))
                .addLoreLine(Component.literal("활동 수익의 +5%가 길드 은행에 자동 적립됩니다.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("▶ 클릭하여 입출금 및 권한 설정").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildBankGui(player, guilds, economy, config).open();
                }));

        // Daily Guild Missions (slot 14)
        GuiElementBuilder missionBtn = new GuiElementBuilder(Items.CLOCK)
                .setName(Component.literal("길드 일일 미션 (" + doneMissions + "/3)").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드원 모두가 함께 달성하는 일일 협동 미션!").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("미션당 +80 XP · 은행 +2,500G (올클리어 +60 XP · +2,500G)").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("▶ 클릭하여 오늘의 미션 확인 (/guild missions)").withStyle(ChatFormatting.WHITE));
        if (doneMissions < 3) missionBtn.glow();
        missionBtn.setCallback(type -> {
            if (!GuiStyle.isNormalClick(type)) return;
            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
            new GuildMissionsGui(player, guilds, economy, config).open();
        });
        this.setSlot(14, missionBtn);

        // Permanent Guild Upgrades (slot 16)
        this.setSlot(16, new GuiElementBuilder(Items.ANVIL)
                .glow()
                .setName(Component.literal("길드 업그레이드 & 영구 혜택").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드 레벨과 은행 골드로 영구 혜택을 해금합니다.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("정원 " + maxMembers + "명 · 창고 " + vaultSlots + "칸 · 강화 "
                        + GuildUpgradeType.PERK_ENHANCE.valueLabel(guild.perkEnhance)
                        + " · 상점 " + GuildUpgradeType.PERK_SHOP.valueLabel(guild.perkShop)
                        + " · XP " + GuildUpgradeType.PERK_XP.valueLabel(guild.perkXp))
                        .withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("▶ 클릭하여 업그레이드 열기 (/guild upgrades)").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildUpgradesGui(player, guilds, economy, config).open();
                }));

        // === Row 2: Buffs & Member Management (19, 21, 23, 25) ===

        // Two-Tier 10-Minute Guild Buffs (slot 19)
        GuiElementBuilder buffBtn = new GuiElementBuilder(activeBuff != null ? Items.BEACON : Items.BREWING_STAND)
                .setName(Component.literal("길드 버프 상점 (10분 · 2단계)").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드 은행 골드로 온라인 길드원 전원에게 강력한 버프 부여!").withStyle(ChatFormatting.GRAY));
        if (activeBuff != null && !overCap) {
            buffBtn.glow();
            buffBtn.addLoreLine(Component.literal("★ 활성 중: " + activeBuff.title()
                    + " (" + GuildService.formatDuration(guilds.getBuffRemainingSeconds(guild)) + ")")
                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
        } else if (overCap) {
            buffBtn.addLoreLine(Component.literal("⚠ 정원 초과로 버프 발동 불가").withStyle(ChatFormatting.RED));
        } else {
            long cd = guilds.getBuffCooldownRemainingSeconds(guild);
            buffBtn.addLoreLine(Component.literal(cd > 0L
                    ? "⏳ 쿨타임: " + GuildService.formatDuration(cd)
                    : "✔ 즉시 발동 가능 (I단계 일반 / II단계 프리미엄)")
                    .withStyle(cd > 0L ? ChatFormatting.YELLOW : ChatFormatting.GREEN));
        }
        buffBtn.addLoreLine(Component.literal("▶ 클릭하여 버프 상점 열기 (/guild buffs)").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildBuffsGui(player, guilds, economy, config).open();
                });
        this.setSlot(19, buffBtn);

        // Members Management (slot 21)
        this.setSlot(21, new GuiElementBuilder(Items.PLAYER_HEAD)
                .setName(Component.literal("길드원 목록 & 기여도 (" + memberCount + "/" + maxMembers + ")")
                        .withStyle(overCap ? ChatFormatting.RED : ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("접속 상태, 기여 XP·골드 확인, 직급 변경, 추방").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("초대 명령어: /guild invite <닉네임>").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("▶ 클릭하여 길드원 목록 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildMembersGui(player, guilds, economy, config).open();
                }));

        // Join Requests (slot 23)
        GuiElementBuilder reqBtn = new GuiElementBuilder(Items.WRITABLE_BOOK)
                .setName(Component.literal("가입 신청 관리 (" + pendingReqs + "건)")
                        .withStyle(pendingReqs > 0 ? ChatFormatting.GREEN : ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(me.role().canManageMembers()
                        ? "들어온 길드 가입 신청을 승인하거나 거절합니다."
                        : "길드장 및 부길드장만 관리할 수 있습니다.").withStyle(ChatFormatting.GRAY));
        if (pendingReqs > 0) {
            reqBtn.glow();
            reqBtn.addLoreLine(Component.literal("★ 대기 중인 가입 신청 " + pendingReqs + "건!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        }
        reqBtn.setCallback(type -> {
            if (!GuiStyle.isNormalClick(type)) return;
            if (!me.role().canManageMembers()) {
                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                player.sendSystemMessage(Component.literal("[길드] 길드장 또는 부길드장만 가입 신청을 관리할 수 있습니다.")
                        .withStyle(ChatFormatting.RED));
                return;
            }
            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
            new GuildRequestsGui(player, guilds, economy, config).open();
        });
        this.setSlot(23, reqBtn);

        // Browse All Guilds / Rankings (slot 25)
        this.setSlot(25, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("전체 길드 랭킹 & 목록").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("레벨 → 경험치 → 은행 순으로 정렬된 서버 길드 현황 확인").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("채팅 랭킹: /guild top").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildBrowserGui(player, guilds, economy, config).open();
                }));

        // === Row 3: Settings & Danger Zone (28, 30, 34) ===

        // Public Join Toggle (slot 28 — Leader only)
        GuiElementBuilder pubBtn = new GuiElementBuilder(guild.publicJoin ? Items.DYE.lime() : Items.DYE.gray())
                .setName(Component.literal("공개 가입 설정: ")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
                        .append(Component.literal(guild.publicJoin ? "공개 (즉시 가입)" : "비공개 (승인/초대 필요)")
                                .withStyle(guild.publicJoin ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal(me.role() == GuildRole.LEADER
                        ? "▶ 클릭하여 공개/비공개 전환 (/guild public)"
                        : "길드장만 변경할 수 있습니다.").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    if (me.role() != GuildRole.LEADER) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        return;
                    }
                    guilds.togglePublicJoin(player);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
                    refreshUi();
                });
        if (guild.publicJoin) pubBtn.glow();
        this.setSlot(28, pubBtn);

        // Guild Tag Color Picker (slot 30)
        this.setSlot(30, new GuiElementBuilder(guild.tagColor.icon())
                .glow()
                .setName(Component.literal("길드 태그 색상: ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal("[" + guild.tag + "] " + guild.tagColor.label())
                                .withStyle(guild.tagColor.formatting(), ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("채팅·Tab·길드챗에 표시되는 길드 태그 색상을 무료로 변경합니다.")
                        .withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("이름/태그 변경(길드장): /guild rename <이름> | /guild tag <태그>").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("▶ 클릭하여 색상 선택 GUI 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                    new GuildColorGui(player, guilds, economy, config).open();
                }));

        // Leave or Disband (slot 34 — 2-click confirm)
        boolean confirming = leaveDisbandUntilMs > System.currentTimeMillis();
        boolean isLeader = me.role() == GuildRole.LEADER;
        GuiElementBuilder exitBtn = new GuiElementBuilder(confirming ? Items.TNT : Items.REDSTONE)
                .setName(Component.literal(confirming
                        ? (isLeader ? "⚠ 한 번 더 클릭하여 길드 해산 확정!" : "⚠ 한 번 더 클릭하여 길드 탈퇴 확정!")
                        : (isLeader ? "길드 해산하기" : "길드 탈퇴하기"))
                        .withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(isLeader
                        ? "길드 창고가 비어 있어야 해산 가능합니다. 은행 잔액은 길드장에게 반환됩니다."
                        : "길드에서 탈퇴합니다. (2회 클릭 확인)").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    long now = System.currentTimeMillis();
                    if (leaveDisbandUntilMs <= now) {
                        leaveDisbandArmedAtMs = now;
                        leaveDisbandUntilMs = now + CONFIRM_WINDOW_MS;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.8f);
                        refreshUi();
                        return;
                    }
                    if (now - leaveDisbandArmedAtMs < CONFIRM_DEBOUNCE_MS) return;
                    leaveDisbandUntilMs = 0L;
                    String err = isLeader ? guilds.disbandGuild(player) : guilds.leaveGuild(player);
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[길드] " + err).withStyle(ChatFormatting.RED));
                        refreshUi();
                    } else {
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.7f, 0.7f);
                        player.sendSystemMessage(Component.literal(isLeader
                                ? "[길드] 길드를 해산했습니다."
                                : "[길드] 길드에서 탈퇴했습니다.").withStyle(ChatFormatting.YELLOW));
                        this.close();
                    }
                });
        if (confirming) exitBtn.glow();
        this.setSlot(34, exitBtn);

        // Return to Main Menu (slot 36)
        this.setSlot(36, GuiStyle.backToMainMenu(player));
    }
}
