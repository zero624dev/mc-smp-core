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
            this.setTitle(GuiStyle.title("서버 길드 목록", ChatFormatting.DARK_AQUA));
        }

        for (int i = 0; i < 54; i++) {
            this.clearSlot(i);
        }

        GuiStyle.fillHeaderAndFooter(this, 6);

        boolean hasGuild = guilds.getPlayerGuild(player.getUUID()) != null;

        // Top info / Create guide (slot 4)
        this.setSlot(4, new GuiElementBuilder(Items.WRITABLE_BOOK)
                .glow()
                .setName(Component.literal("길드 창설 & 랭킹 안내").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("새 길드 창설: /guild create <이름> <태그>").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("창설 비용: " + config.formatMoney(config.guildCreationCost)
                        + " | 기본 정원: 3명 (업그레이드로 최대 8명)").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("정렬 기준: 길드 레벨 → 누적 XP → 길드 은행").withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal("공개 길드는 클릭 시 즉시 가입, 비공개 길드는 가입 신청이 전송됩니다!")
                        .withStyle(ChatFormatting.GRAY)));

        // Close (slot 8)
        this.setSlot(8, GuiStyle.closeButton(this));

        List<GuildService.GuildData> all = guilds.getAllGuildsSorted();
        int totalPages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page >= totalPages) page = totalPages - 1;
        if (page < 0) page = 0;

        int start = page * PAGE_SIZE;
        int end = Math.min(all.size(), start + PAGE_SIZE);
        int pageCount = end - start;
        int[] spacedSlots = null;
        if (pageCount > 0 && pageCount <= 12) {
            int[] rows = pageCount <= 4 ? new int[]{2} : (pageCount <= 8 ? new int[]{1, 3} : new int[]{1, 2, 3});
            spacedSlots = GuiStyle.computeSpacedSlots(pageCount, rows);
        }

        for (int i = start; i < end; i++) {
            GuildService.GuildData g = all.get(i);
            int rank = i + 1;
            int count = guilds.getMemberCount(g.id);
            int maxMembers = guilds.getMaxMembers(g);
            boolean full = count >= maxMembers;

            GuiElementBuilder btn = new GuiElementBuilder(g.publicJoin ? Items.EMERALD_BLOCK : Items.SHIELD)
                    .setName(Component.literal("#" + rank + " ")
                            .withStyle(rank <= 3 ? ChatFormatting.GOLD : ChatFormatting.GRAY, ChatFormatting.BOLD)
                            .append(Component.literal("[" + g.tag + "] ")
                                    .withStyle(g.tagColor.formatting(), ChatFormatting.BOLD))
                            .append(Component.literal(g.name)
                                    .withStyle(g.publicJoin ? ChatFormatting.GREEN : ChatFormatting.WHITE, ChatFormatting.BOLD)))
                    .addLoreLine(Component.literal(String.format("레벨: Lv.%d (누적 %,d XP)", g.level, g.xp))
                            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("길드장: " + g.leaderName).withStyle(ChatFormatting.YELLOW))
                    .addLoreLine(Component.literal("인원: " + count + " / " + maxMembers + "명"
                            + (count > maxMembers ? " (⚠ 정원 초과)" : ""))
                            .withStyle(full ? ChatFormatting.RED : ChatFormatting.WHITE))
                    .addLoreLine(Component.literal("길드 은행: " + config.formatMoney(g.bankBalance)).withStyle(ChatFormatting.GOLD))
                    .addLoreLine(Component.literal("가입 방식: " + (g.publicJoin ? "공개 가입 (즉시 가입)" : "승인제 (가입 신청)"))
                            .withStyle(g.publicJoin ? ChatFormatting.GREEN : ChatFormatting.GRAY));

            if (!hasGuild && !full) {
                btn.addLoreLine(Component.literal(g.publicJoin ? "▶ 클릭하여 즉시 가입하기" : "▶ 클릭하여 가입 신청 보내기")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
            }

            btn.setCallback(type -> {
                if (!GuiStyle.isNormalClick(type)) return;
                if (hasGuild) {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.5f, 1.0f);
                    return;
                }
                GuildService.JoinAttemptStatus st = guilds.requestOrJoinGuild(player, g.id);
                switch (st) {
                    case JOINED_IMMEDIATELY -> {
                        SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
                        player.sendSystemMessage(Component.literal("[길드] [" + g.tag + "] " + g.name + " 길드에 가입했습니다!")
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
            int slot = (spacedSlots != null) ? spacedSlots[i - start] : (9 + (i - start));
            this.setSlot(slot, btn);
        }

        if (all.isEmpty()) {
            this.setSlot(22, new GuiElementBuilder(Items.PAPER)
                    .setName(Component.literal("아직 창설된 길드가 없습니다!").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("/guild create <이름> <태그> 로 첫 길드를 만들어보세요!").withStyle(ChatFormatting.GRAY)));
        }

        // Back button (slot 45)
        if (hasGuild) {
            this.setSlot(45, GuiStyle.backButton(player, "내 길드로 돌아가기", "길드 관리 화면으로 이동",
                    () -> new GuildGui(player, guilds, economy, config).open()));
        } else {
            this.setSlot(45, GuiStyle.backToMainMenu(player));
        }

        // Pagination (slots 48, 49, 50)
        GuiStyle.renderPagination(this, player, page, totalPages,
                () -> { page--; refreshUi(); },
                () -> { page++; refreshUi(); });
    }
}
