package com.zero624.smpcore.guild;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.menu.ProfileGui;
import com.zero624.smpcore.util.GuiStyle;
import com.zero624.smpcore.util.SoundHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;

import java.util.List;

public class GuildMembersGui extends SimpleGui {
    private final GuildService guilds;
    private final EconomyService economy;
    private final SmpConfig config;
    private boolean titleInitialized = false;

    public GuildMembersGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config) {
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

    private void refreshUi() {
        GuildService.GuildData guild = guilds.getPlayerGuild(player.getUUID());
        GuildService.GuildMember me = guilds.getMember(player.getUUID());
        if (guild == null || me == null) {
            this.close();
            return;
        }

        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(GuiStyle.title("[" + guild.tag + "] 길드원 목록 & 관리", ChatFormatting.AQUA));
        }

        for (int i = 0; i < 36; i++) {
            this.clearSlot(i);
        }

        GuiStyle.fillHeaderAndFooter(this, 4);

        int memberCount = guilds.getMemberCount(guild.id);
        int maxMembers = guilds.getMaxMembers(guild);
        boolean overCap = guilds.isOverCap(guild);

        GuiElementBuilder header = new GuiElementBuilder(Items.PLAYER_HEAD)
                .setName(Component.literal("길드원 (" + memberCount + "/" + maxMembers + "명)")
                        .withStyle(overCap ? ChatFormatting.RED : ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("유저 초대: /guild invite <닉네임>").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("길드장 위임: /guild transfer <닉네임>").withStyle(ChatFormatting.GRAY));
        if (overCap) {
            header.addLoreLine(Component.literal("⚠ 정원 " + guilds.getOverCapCount(guild) + "명 초과! 인원 정리 또는 정원 확장 필요")
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        }
        this.setSlot(4, header);

        this.setSlot(8, GuiStyle.closeButton(this));

        MinecraftServer server = player.level().getServer();
        List<GuildService.GuildMember> members = guilds.getMembers(guild.id);
        int displayCount = Math.min(members.size(), 18);
        int[] memberSlots = displayCount <= 10
                ? GuiStyle.computeSpacedSlots(displayCount, displayCount <= 5 ? new int[]{1} : new int[]{1, 2})
                : null;
        for (int i = 0; i < displayCount; i++) {
            GuildService.GuildMember m = members.get(i);
            ServerPlayer onlinePlayer = server != null ? server.getPlayerList().getPlayer(m.uuid()) : null;
            boolean online = onlinePlayer != null;
            boolean isSelf = m.uuid().equals(player.getUUID());
            boolean canPromoteDemote = !isSelf && me.role() == GuildRole.LEADER;
            boolean canKick = !isSelf && (me.role() == GuildRole.LEADER
                    || (me.role() == GuildRole.OFFICER && m.role() == GuildRole.MEMBER));

            GuiElementBuilder btn = new GuiElementBuilder(Items.PLAYER_HEAD)
                    .setName(Component.literal("[" + m.role().label() + "] " + m.name())
                            .withStyle(m.role().color(), ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(online ? "● 접속 중" : "○ 오프라인")
                            .withStyle(online ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY))
                    .addLoreLine(Component.literal(String.format("기여 XP: %,d XP | 은행 기여: %s",
                            m.contributedXp(), config.formatMoney(m.contributedGold())))
                            .withStyle(ChatFormatting.AQUA));

            if (onlinePlayer != null) {
                btn.setProfile(onlinePlayer.getGameProfile());
                btn.glow();
            } else {
                btn.setProfile(m.uuid());
            }

            if (canPromoteDemote) {
                btn.addLoreLine(Component.literal(m.role() == GuildRole.OFFICER
                        ? "▶ 좌클릭: 길드원으로 강등"
                        : "▶ 좌클릭: 부길드장으로 임명").withStyle(ChatFormatting.AQUA));
                btn.addLoreLine(Component.literal("▶ 우클릭: 프로필 보기 (/profile)").withStyle(ChatFormatting.YELLOW));
                btn.addLoreLine(Component.literal("▶ Shift+우클릭: 길드에서 추방").withStyle(ChatFormatting.RED));
            } else if (canKick) {
                btn.addLoreLine(Component.literal("▶ 클릭: 프로필 보기 (/profile)").withStyle(ChatFormatting.YELLOW));
                btn.addLoreLine(Component.literal("▶ Shift+우클릭: 길드에서 추방").withStyle(ChatFormatting.RED));
            } else {
                btn.addLoreLine(Component.literal("▶ 클릭: 프로필 보기 (/profile)").withStyle(ChatFormatting.YELLOW));
            }

            btn.setCallback(type -> {
                if (!isNormalClick(type)) return;
                if (type == ClickType.MOUSE_RIGHT_SHIFT && canKick) {
                    String err = guilds.kickMember(player, m.uuid());
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[길드] " + err).withStyle(ChatFormatting.RED));
                    } else {
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.7f, 0.8f);
                        refreshUi();
                    }
                    return;
                }
                if (type == ClickType.MOUSE_LEFT && canPromoteDemote) {
                    GuildRole nextRole = (m.role() == GuildRole.OFFICER) ? GuildRole.MEMBER : GuildRole.OFFICER;
                    String err = guilds.setMemberRole(player, m.uuid(), nextRole);
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[길드] " + err).withStyle(ChatFormatting.RED));
                    } else {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                        refreshUi();
                    }
                    return;
                }
                if (type == ClickType.MOUSE_RIGHT || (!canPromoteDemote && type == ClickType.MOUSE_LEFT)) {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    ProfileGui.openFor(player, m.uuid(), m.name());
                }
            });
            this.setSlot(memberSlots != null ? memberSlots[i] : (9 + i), btn);
        }

        // Back (slot 27)
        this.setSlot(27, GuiStyle.backButton(player, "길드 메인으로 돌아가기", "길드 관리 화면으로 이동",
                () -> new GuildGui(player, guilds, economy, config).open()));
    }
}
