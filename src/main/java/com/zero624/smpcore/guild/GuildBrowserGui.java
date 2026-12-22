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

import java.util.List;

public class GuildBrowserGui extends SimpleGui {
    private static final int PAGE_SIZE = 36;

    private final GuildService guilds;
    private final EconomyService economy;
    private final SmpConfig config;
    private int page = 0;
    private boolean titleInitialized = false;

    public GuildBrowserGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x6, player, false);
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
        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(Component.literal("★ 서버 길드 목록 ★")
                    .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));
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

        boolean hasGuild = guilds.getPlayerGuild(player.getUUID()) != null;

        // Top info / Create guide (slot 4)
        this.setSlot(4, new GuiElementBuilder(Items.WRITABLE_BOOK)
                .glow()
                .setName(Component.literal("길드 창설 & 가입 안내").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("새 길드 창설: /guild create <이름> <태그>").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("창설 비용: " + config.formatMoney(config.guildCreationCost)
                        + " | 최대 인원: " + config.guildMaxMembers + "명").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("공개 길드는 클릭 시 즉시 가입, 비공개 길드는 가입 신청이 전송됩니다!")
                        .withStyle(ChatFormatting.GRAY)));

        // Close (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        List<GuildService.GuildData> all = guilds.getAllGuildsSorted();
        int totalPages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page >= totalPages) page = totalPages - 1;
        if (page < 0) page = 0;

        int start = page * PAGE_SIZE;
        int end = Math.min(all.size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            GuildService.GuildData g = all.get(i);
            int count = guilds.getMemberCount(g.id);
            boolean full = count >= config.guildMaxMembers;

            GuiElementBuilder btn = new GuiElementBuilder(g.publicJoin ? Items.EMERALD_BLOCK : Items.SHIELD)
                    .setName(Component.literal("[" + g.tag + "] ")
                            .withStyle(g.tagColor.formatting(), ChatFormatting.BOLD)
                            .append(Component.literal(g.name)
                                    .withStyle(g.publicJoin ? ChatFormatting.GREEN : ChatFormatting.WHITE, ChatFormatting.BOLD)))
                    .addLoreLine(Component.literal("길드장: " + g.leaderName).withStyle(ChatFormatting.YELLOW))
                    .addLoreLine(Component.literal("인원: " + count + " / " + config.guildMaxMembers + "명")
                            .withStyle(full ? ChatFormatting.RED : ChatFormatting.WHITE))
                    .addLoreLine(Component.literal("길드 은행: " + config.formatMoney(g.bankBalance)).withStyle(ChatFormatting.GOLD))
                    .addLoreLine(Component.literal("가입 방식: " + (g.publicJoin ? "공개 가입 (즉시 가입)" : "승인제 (가입 신청)"))
                            .withStyle(g.publicJoin ? ChatFormatting.GREEN : ChatFormatting.GRAY));

            if (!hasGuild && !full) {
                btn.addLoreLine(Component.literal(g.publicJoin ? "▶ 클릭하여 즉시 가입하기" : "▶ 클릭하여 가입 신청 보내기")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
            }

            btn.setCallback(type -> {
                if (!isNormalClick(type)) return;
                if (hasGuild) {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.5f, 1.0f);
                    return;
                }
                GuildService.JoinAttemptStatus st = guilds.requestOrJoinGuild(player, g.id);
                switch (st) {
                    case JOINED_IMMEDIATELY -> {
                        SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
                        player.sendSystemMessage(Component.literal("✦ [길드] [" + g.tag + "] " + g.name + " 길드에 가입했습니다!")
                                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
                        new GuildGui(player, guilds, economy, config).open();
                    }
                    case REQUEST_SENT -> {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
                        player.sendSystemMessage(Component.literal("[길드] [" + g.tag + "] " + g.name
                                + " 길드에 가입 신청을 보냈습니다! 길드장의 승인을 기다려주세요.")
                                .withStyle(ChatFormatting.AQUA));
                        refreshUi();
                    }
                    case ALREADY_REQUESTED -> {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[길드] 이미 해당 길드에 가입 신청을 보냈습니다.")
                                .withStyle(ChatFormatting.YELLOW));
                    }
                    case FULL -> {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[길드] 해당 길드의 정원이 가득 찼습니다.")
                                .withStyle(ChatFormatting.RED));
                    }
                    default -> {}
                }
            });
            this.setSlot(9 + (i - start), btn);
        }

        if (all.isEmpty()) {
            this.setSlot(22, new GuiElementBuilder(Items.PAPER)
                    .setName(Component.literal("아직 창설된 길드가 없습니다!").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("/guild create <이름> <태그> 로 첫 길드를 만들어보세요!").withStyle(ChatFormatting.GRAY)));
        }

        // Back button (slot 45)
        this.setSlot(45, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal(hasGuild ? "← 내 길드로 돌아가기" : "← 통합 메뉴로 돌아가기")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    if (hasGuild) {
                        new GuildGui(player, guilds, economy, config).open();
                    } else {
                        MainMenuGui.openFor(player);
                    }
                }));

        // Pagination (slots 48, 50)
        if (page > 0) {
            this.setSlot(48, new GuiElementBuilder(Items.ARROW)
                    .setName(Component.literal("◀ 이전 페이지").withStyle(ChatFormatting.YELLOW))
                    .setCallback(() -> {
                        page--;
                        refreshUi();
                    }));
        }
        if (page + 1 < totalPages) {
            this.setSlot(50, new GuiElementBuilder(Items.ARROW)
                    .setName(Component.literal("다음 페이지 ▶").withStyle(ChatFormatting.YELLOW))
                    .setCallback(() -> {
                        page++;
                        refreshUi();
                    }));
        }
    }
}
