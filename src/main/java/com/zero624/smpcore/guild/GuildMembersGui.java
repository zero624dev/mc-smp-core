package com.zero624.smpcore.guild;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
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
            this.setTitle(Component.literal("[" + guild.tag + "] 길드원 목록 & 관리")
                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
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

        this.setSlot(4, new GuiElementBuilder(Items.PLAYER_HEAD)
                .setName(Component.literal("길드원 (" + guilds.getMemberCount(guild.id) + "/" + config.guildMaxMembers + "명)")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("유저 초대: /guild invite <닉네임>").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("길드장 위임: /guild transfer <닉네임>").withStyle(ChatFormatting.GRAY)));

        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        MinecraftServer server = player.level().getServer();
        List<GuildService.GuildMember> members = guilds.getMembers(guild.id);
        for (int i = 0; i < members.size() && i < 18; i++) {
            GuildService.GuildMember m = members.get(i);
            boolean online = server != null && server.getPlayerList().getPlayer(m.uuid()) != null;
            boolean isSelf = m.uuid().equals(player.getUUID());

            GuiElementBuilder btn = new GuiElementBuilder(online ? Items.PLAYER_HEAD : Items.SKELETON_SKULL)
                    .setName(Component.literal("[" + m.role().label() + "] " + m.name())
                            .withStyle(m.role().color(), ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(online ? "● 접속 중" : "○ 오프라인")
                            .withStyle(online ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY));

            if (online) btn.glow();

            if (!isSelf && me.role() == GuildRole.LEADER) {
                btn.addLoreLine(Component.literal(m.role() == GuildRole.OFFICER
                        ? "▶ 좌클릭: 길드원으로 강등"
                        : "▶ 좌클릭: 부길드장으로 임명").withStyle(ChatFormatting.AQUA));
                btn.addLoreLine(Component.literal("▶ Shift+우클릭: 길드에서 추방").withStyle(ChatFormatting.RED));
            } else if (!isSelf && me.role() == GuildRole.OFFICER && m.role() == GuildRole.MEMBER) {
                btn.addLoreLine(Component.literal("▶ Shift+우클릭: 길드에서 추방").withStyle(ChatFormatting.RED));
            }

            btn.setCallback(type -> {
                if (!isNormalClick(type) || isSelf) return;
                if (type == ClickType.MOUSE_LEFT && me.role() == GuildRole.LEADER) {
                    GuildRole nextRole = (m.role() == GuildRole.OFFICER) ? GuildRole.MEMBER : GuildRole.OFFICER;
                    String err = guilds.setMemberRole(player, m.uuid(), nextRole);
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[길드] " + err).withStyle(ChatFormatting.RED));
                    } else {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                        refreshUi();
                    }
                } else if (type == ClickType.MOUSE_RIGHT_SHIFT && me.role().canManageMembers()) {
                    String err = guilds.kickMember(player, m.uuid());
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[길드] " + err).withStyle(ChatFormatting.RED));
                    } else {
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.7f, 0.8f);
                        refreshUi();
                    }
                }
            });
            this.setSlot(9 + i, btn);
        }

        // Back (slot 27)
        this.setSlot(27, new GuiElementBuilder(Items.ARROW)
                .setName(Component.literal("← 길드 메인으로 돌아가기").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildGui(player, guilds, economy, config).open();
                }));
    }
}
