package com.zero624.smpcore.guild;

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
        super(MenuType.GENERIC_9x4, player, false);
        this.guilds = guilds;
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
            this.setTitle(Component.literal("★ 길드 관리 [" + guild.tag + "] " + guild.name + " ★")
                    .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));
        }

        for (int i = 0; i < 36; i++) {
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.black())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(27 + i, filler);
        }

        int memberCount = guilds.getMemberCount(guild.id);
        int pendingReqs = me.role().canManageMembers() ? guilds.countJoinRequests(guild.id) : 0;

        // Top guild info card (slot 4)
        this.setSlot(4, new GuiElementBuilder(Items.NETHER_STAR)
                .glow()
                .setName(Component.literal("[" + guild.tag + "] " + guild.name).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드장: " + guild.leaderName).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("내 직급: " + me.role().label()).withStyle(me.role().color()))
                .addLoreLine(Component.literal("인원: " + memberCount + " / " + config.guildMaxMembers + "명").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("길드 은행: " + config.formatMoney(guild.bankBalance)).withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal("가입 방식: " + (guild.publicJoin ? "공개 가입 (즉시 가입)" : "승인제 / 초대 전용"))
                        .withStyle(guild.publicJoin ? ChatFormatting.GREEN : ChatFormatting.GRAY))
                .addLoreLine(Component.literal("✦ 길드 보너스: 길드원의 퀘스트·챌린지·상점·거래소 수익의 일부를 추가 획득! (오프라인 포함)")
                        .withStyle(ChatFormatting.LIGHT_PURPLE))
                .addLoreLine(Component.literal("길드 채팅: /gc <메시지>").withStyle(ChatFormatting.DARK_AQUA)));

        // Close (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        // Shared 45-slot Guild Chest (slot 10)
        this.setSlot(10, new GuiElementBuilder(Items.ENDER_CHEST)
                .glow()
                .setName(Component.literal("길드 공유 창고 (45칸)").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드원들과 여분 아이템을 자유롭게 나누어 보관하세요!").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("명령어: /guild chest").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("▶ 클릭하여 길드 창고 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.CHEST_OPEN, 0.7f, 1.0f);
                    new GuildChestGui(player, guilds, economy, config, guild.id, guild.tag, guild.name).open();
                }));

        // Shared Guild Bank (slot 12)
        this.setSlot(12, new GuiElementBuilder(Items.GOLD_BLOCK)
                .setName(Component.literal("길드 공용 은행").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("현재 잔액: " + config.formatMoney(guild.bankBalance)).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("출금 권한: 모든 길드원 자유 입출금 가능").withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal("▶ 클릭하여 입출금 및 내역 보기").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildBankGui(player, guilds, economy, config).open();
                }));

        // Members Management (slot 14)
        this.setSlot(14, new GuiElementBuilder(Items.PLAYER_HEAD)
                .setName(Component.literal("길드원 목록 & 관리 (" + memberCount + "/" + config.guildMaxMembers + ")")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드원 접속 상태 확인, 직급 변경, 추방, 위임").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("초대 명령어: /guild invite <닉네임>").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("▶ 클릭하여 길드원 목록 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildMembersGui(player, guilds, economy, config).open();
                }));

        // Join Requests (slot 16)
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
            if (!isNormalClick(type)) return;
            if (!me.role().canManageMembers()) {
                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                player.sendSystemMessage(Component.literal("[길드] 길드장 또는 부길드장만 가입 신청을 관리할 수 있습니다.")
                        .withStyle(ChatFormatting.RED));
                return;
            }
            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
            new GuildRequestsGui(player, guilds, economy, config).open();
        });
        this.setSlot(16, reqBtn);

        // Public Join Toggle (slot 19 — Leader only)
        GuiElementBuilder pubBtn = new GuiElementBuilder(guild.publicJoin ? Items.DYE.lime() : Items.DYE.gray())
                .setName(Component.literal("공개 가입 설정: ")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
                        .append(Component.literal(guild.publicJoin ? "공개 (누구나 즉시 가입)" : "비공개 (승인/초대 필요)")
                                .withStyle(guild.publicJoin ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal(me.role() == GuildRole.LEADER
                        ? "▶ 클릭하여 공개/비공개 전환 (/guild public)"
                        : "길드장만 변경할 수 있습니다.").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    if (me.role() != GuildRole.LEADER) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        return;
                    }
                    guilds.togglePublicJoin(player);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
                    refreshUi();
                });
        if (guild.publicJoin) pubBtn.glow();
        this.setSlot(19, pubBtn);

        // Guild Tag Color Picker (slot 21 — Free, Leader only to change)
        this.setSlot(21, new GuiElementBuilder(guild.tagColor.icon())
                .glow()
                .setName(Component.literal("길드 태그 색상: ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal("[" + guild.tag + "] " + guild.tagColor.label())
                                .withStyle(guild.tagColor.formatting(), ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("채팅·Tab·길드챗에 표시되는 길드 태그 색상을 무료로 변경합니다.")
                        .withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("색상 변경: /guild color").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("이름/태그 변경(길드장): /guild rename <이름> | /guild tag <태그>").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("▶ 클릭하여 색상 선택 GUI 열기").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                    new GuildColorGui(player, guilds, economy, config).open();
                }));

        // Browse All Guilds (slot 23)
        this.setSlot(23, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("전체 길드 목록 보기").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("서버에 창설된 모든 길드 현황을 확인합니다.").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildBrowserGui(player, guilds, economy, config).open();
                }));

        // Leave or Disband (slot 25 — 2-click confirm)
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
                    if (!isNormalClick(type)) return;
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
        this.setSlot(25, exitBtn);

        // Return to Main Menu (slot 27)
        this.setSlot(27, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("← 통합 메뉴로 돌아가기").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    MainMenuGui.openFor(player);
                }));
    }
}
