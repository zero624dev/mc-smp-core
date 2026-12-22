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

public class GuildBankGui extends SimpleGui {
    private final GuildService guilds;
    private final EconomyService economy;
    private final SmpConfig config;
    private boolean titleInitialized = false;

    public GuildBankGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config) {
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
            this.setTitle(Component.literal("[" + guild.tag + "] 길드 공용 은행")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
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

        long personalBal = economy.getBalance(player.getUUID());
        boolean canWithdraw = guilds.canWithdrawBank(guild, me);

        // Bank summary (slot 4)
        this.setSlot(4, new GuiElementBuilder(Items.GOLD_BLOCK)
                .glow()
                .setName(Component.literal("길드 은행 잔액: " + config.formatMoney(guild.bankBalance))
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("내 보유 골드: " + config.formatMoney(personalBal)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("직접 금액 입력: /guild bank deposit|withdraw <금액>").withStyle(ChatFormatting.GRAY)));

        // Recent transaction logs (slot 6)
        GuiElementBuilder logBtn = new GuiElementBuilder(Items.PAPER)
                .setName(Component.literal("최근 은행 입출금 내역").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
        List<GuildService.BankLogEntry> logs = guilds.getRecentBankLogs(guild.id, 10);
        if (logs.isEmpty()) {
            logBtn.addLoreLine(Component.literal("아직 입출금 내역이 없습니다.").withStyle(ChatFormatting.GRAY));
        } else {
            for (GuildService.BankLogEntry e : logs) {
                boolean dep = e.delta() >= 0;
                logBtn.addLoreLine(Component.literal((dep ? "+" : "-")
                        + config.formatMoney(Math.abs(e.delta())) + " | " + e.actorName())
                        .withStyle(dep ? ChatFormatting.GREEN : ChatFormatting.RED));
            }
        }
        this.setSlot(6, logBtn);

        // Close (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        // Row 1: Deposit buttons (slots 10, 12, 14, 16)
        placeDepositBtn(10, 1_000L, Items.GOLD_NUGGET);
        placeDepositBtn(12, 10_000L, Items.GOLD_INGOT);
        placeDepositBtn(14, 50_000L, Items.GOLD_BLOCK);
        placeDepositBtn(16, 100_000L, Items.EMERALD_BLOCK);

        // Row 2: Withdraw buttons (slots 19, 21, 23, 25)
        placeWithdrawBtn(19, 1_000L, canWithdraw);
        placeWithdrawBtn(21, 10_000L, canWithdraw);
        placeWithdrawBtn(23, 50_000L, canWithdraw);
        placeWithdrawBtn(25, 100_000L, canWithdraw);

        // Back (slot 27)
        this.setSlot(27, new GuiElementBuilder(Items.ARROW)
                .setName(Component.literal("← 길드 메인으로 돌아가기").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildGui(player, guilds, economy, config).open();
                }));

        // Leader toggle for general member withdrawal (slot 31)
        if (me.role() == GuildRole.LEADER) {
            GuiElementBuilder permBtn = new GuiElementBuilder(guild.memberWithdraw ? Items.DYE.lime() : Items.DYE.red())
                    .setName(Component.literal("일반 길드원 출금 권한: ")
                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
                            .append(Component.literal(guild.memberWithdraw ? "허용" : "임원 전용")
                                    .withStyle(guild.memberWithdraw ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                    .addLoreLine(Component.literal("▶ 클릭하여 일반 길드원 출금 허용/차단 전환").withStyle(ChatFormatting.GRAY))
                    .setCallback(type -> {
                        if (!isNormalClick(type)) return;
                        guilds.toggleMemberWithdraw(player);
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.1f);
                        refreshUi();
                    });
            if (guild.memberWithdraw) permBtn.glow();
            this.setSlot(31, permBtn);
        }
    }

    private void placeDepositBtn(int slot, long amount, net.minecraft.world.item.Item icon) {
        this.setSlot(slot, new GuiElementBuilder(icon)
                .setName(Component.literal("+" + config.formatMoney(amount) + " 입금").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("클릭하여 길드 은행에 입금합니다.").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    String err = guilds.depositBank(player, amount);
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[길드 은행] " + err).withStyle(ChatFormatting.RED));
                    } else {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
                        player.sendSystemMessage(Component.literal("[길드 은행] " + config.formatMoney(amount) + "을(를) 입금했습니다.")
                                .withStyle(ChatFormatting.GREEN));
                        refreshUi();
                    }
                }));
    }

    private void placeWithdrawBtn(int slot, long amount, boolean canWithdraw) {
        this.setSlot(slot, new GuiElementBuilder(canWithdraw ? Items.IRON_INGOT : Items.BARRIER)
                .setName(Component.literal("-" + config.formatMoney(amount) + " 출금")
                        .withStyle(canWithdraw ? ChatFormatting.RED : ChatFormatting.DARK_GRAY, ChatFormatting.BOLD))
                .addLoreLine(Component.literal(canWithdraw ? "클릭하여 길드 은행에서 출금합니다." : "출금 권한이 없습니다 (임원 전용)")
                        .withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    String err = guilds.withdrawBank(player, amount);
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[길드 은행] " + err).withStyle(ChatFormatting.RED));
                    } else {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 0.9f);
                        player.sendSystemMessage(Component.literal("[길드 은행] " + config.formatMoney(amount) + "을(를) 출금했습니다.")
                                .withStyle(ChatFormatting.YELLOW));
                        refreshUi();
                    }
                }));
    }
}
