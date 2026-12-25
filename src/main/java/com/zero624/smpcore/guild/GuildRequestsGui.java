package com.zero624.smpcore.guild;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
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

import java.util.List;

public class GuildRequestsGui extends SimpleGui {
    private final GuildService guilds;
    private final EconomyService economy;
    private final SmpConfig config;
    private boolean titleInitialized = false;

    public GuildRequestsGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config) {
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
        GuildService.GuildMember me = guilds.getMember(player.getUUID());
        return player.isAlive() && !player.isRemoved() && me != null && me.role().canManageMembers();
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
        if (guild == null || me == null || !me.role().canManageMembers()) {
            this.close();
            return;
        }

        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(Component.literal("[" + guild.tag + "] 길드 가입 신청 관리")
                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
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

        this.setSlot(4, new GuiElementBuilder(Items.WRITABLE_BOOK)
                .setName(Component.literal("가입 신청 목록").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("좌클릭: 가입 승인 | 우클릭: 신청 거절").withStyle(ChatFormatting.YELLOW)));

        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        List<GuildService.JoinRequest> reqs = guilds.getJoinRequests(guild.id);
        if (reqs.isEmpty()) {
            this.setSlot(13, new GuiElementBuilder(Items.PAPER)
                    .setName(Component.literal("대기 중인 가입 신청이 없습니다.").withStyle(ChatFormatting.GRAY)));
        } else {
            var server = player.level().getServer();
            for (int i = 0; i < reqs.size() && i < 18; i++) {
                GuildService.JoinRequest req = reqs.get(i);
                ServerPlayer reqOnline = server != null ? server.getPlayerList().getPlayer(req.playerUuid()) : null;
                GuiElementBuilder reqHead = new GuiElementBuilder(Items.PLAYER_HEAD)
                        .glow()
                        .setName(Component.literal(req.playerName()).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                        .addLoreLine(Component.literal("▶ 좌클릭: 가입 승인").withStyle(ChatFormatting.GREEN))
                        .addLoreLine(Component.literal("▶ 우클릭: 신청 거절").withStyle(ChatFormatting.RED))
                        .setCallback(type -> {
                            if (!isNormalClick(type)) return;
                            if (type == ClickType.MOUSE_LEFT || type == ClickType.MOUSE_LEFT_SHIFT) {
                                String err = guilds.approveJoinRequest(player, req.playerUuid(), req.playerName());
                                if (err != null) {
                                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                                    player.sendSystemMessage(Component.literal("[길드] " + err).withStyle(ChatFormatting.RED));
                                } else {
                                    SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.2f);
                                    player.sendSystemMessage(Component.literal("[길드] " + req.playerName() + "님의 가입을 승인했습니다!")
                                            .withStyle(ChatFormatting.GREEN));
                                }
                                refreshUi();
                            } else {
                                guilds.denyJoinRequest(player, req.playerUuid());
                                SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.8f);
                                player.sendSystemMessage(Component.literal("[길드] " + req.playerName() + "님의 가입 신청을 거절했습니다.")
                                        .withStyle(ChatFormatting.GRAY));
                                refreshUi();
                            }
                        });
                if (reqOnline != null) {
                    reqHead.setProfile(reqOnline.getGameProfile());
                } else {
                    reqHead.setProfile(req.playerUuid());
                }
                this.setSlot(9 + i, reqHead);
            }
        }

        this.setSlot(27, new GuiElementBuilder(Items.ARROW)
                .setName(Component.literal("← 길드 메인으로 돌아가기").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildGui(player, guilds, economy, config).open();
                }));
    }
}
