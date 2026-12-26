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

/**
 * Two-Tier 10-Minute Guild Buffs GUI (Tier I Standard on Row 1, Tier II Premium on Row 2).
 */
public class GuildBuffsGui extends SimpleGui {
    private static final GuildBuffType[] TIER1_BUFFS = {
            GuildBuffType.MINING_1, GuildBuffType.MOBILITY_1, GuildBuffType.COMBAT_1, GuildBuffType.WISDOM_1
    };
    private static final GuildBuffType[] TIER2_BUFFS = {
            GuildBuffType.MINING_2, GuildBuffType.MOBILITY_2, GuildBuffType.COMBAT_2, GuildBuffType.WISDOM_2
    };
    private static final int[] ROW1_SLOTS = {10, 12, 14, 16};
    private static final int[] ROW2_SLOTS = {19, 21, 23, 25};

    private final GuildService guilds;
    private final EconomyService economy;
    private final SmpConfig config;
    private boolean titleInitialized = false;
    private int tickCounter = 0;

    public GuildBuffsGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config) {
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
        tickCounter++;
        if (tickCounter % 20 == 0) {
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
            this.setTitle(GuiStyle.title("[" + guild.tag + "] 길드 버프 상점", ChatFormatting.LIGHT_PURPLE));
        }

        for (int i = 0; i < 45; i++) {
            this.clearSlot(i);
        }
        GuiStyle.fillHeaderAndFooter(this, 5);

        boolean canManage = me.role().canManageMembers();
        boolean overCap = guilds.isOverCap(guild);
        GuildBuffType active = guilds.getActiveBuff(guild);
        long remActive = guilds.getBuffRemainingSeconds(guild);
        long remCooldown = guilds.getBuffCooldownRemainingSeconds(guild);
        int durMin = Math.max(1, config.guildBuffDurationSeconds / 60);
        int cdMin = Math.max(durMin, config.guildBuffCooldownSeconds / 60);

        // Top Status Card (slot 4)
        GuiElementBuilder header = new GuiElementBuilder(active != null ? Items.BEACON : Items.BREWING_STAND)
                .setName(Component.literal("길드 버프 현황 (지속 " + durMin + "분 · 쿨타임 " + cdMin + "분)")
                        .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드 은행 잔액: " + config.formatMoney(guild.bankBalance))
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("발동 권한: 길드장 / 부길드장 · 1회 1종만 활성 가능")
                        .withStyle(ChatFormatting.GRAY));
        if (overCap) {
            header.addLoreLine(Component.literal("⚠ 정원 초과 페널티 상태: 길드 버프 발동 및 효과가 비활성화됩니다!")
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        } else if (active != null) {
            header.glow();
            header.addLoreLine(Component.literal("★ 현재 활성 중: " + active.title()
                    + " (남은 시간: " + GuildService.formatDuration(remActive) + ")")
                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
        } else if (remCooldown > 0L) {
            header.addLoreLine(Component.literal("⏳ 재사용 대기 중: " + GuildService.formatDuration(remCooldown))
                    .withStyle(ChatFormatting.YELLOW));
        } else {
            header.addLoreLine(Component.literal("✔ 즉시 발동 가능! 원하는 버프를 선택하세요.")
                    .withStyle(ChatFormatting.GREEN));
        }
        this.setSlot(4, header);
        this.setSlot(8, GuiStyle.closeButton(this));

        // Row 1: Tier I (Standard)
        for (int i = 0; i < TIER1_BUFFS.length; i++) {
            placeBuffButton(ROW1_SLOTS[i], TIER1_BUFFS[i], guild, canManage, overCap, active, remCooldown, durMin);
        }

        // Row 2: Tier II (Premium)
        for (int i = 0; i < TIER2_BUFFS.length; i++) {
            placeBuffButton(ROW2_SLOTS[i], TIER2_BUFFS[i], guild, canManage, overCap, active, remCooldown, durMin);
        }

        // Tier guide card (slot 31)
        this.setSlot(31, new GuiElementBuilder(Items.PAPER)
                .setName(Component.literal("버프 등급 안내").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("윗줄 [I 단계]: 합리적인 비용의 일반 세션 버프").withStyle(ChatFormatting.WHITE))
                .addLoreLine(Component.literal("아랫줄 [II 단계]: 강력한 효과의 프리미엄 길드 버프").withStyle(ChatFormatting.GOLD))
                .addLoreLine(Component.literal("모든 버프는 발동 시 접속 중인 길드원 전원에게 적용됩니다.").withStyle(ChatFormatting.GRAY)));

        // Back (slot 36)
        this.setSlot(36, GuiStyle.backButton(player, "길드 메인으로 돌아가기", "길드 관리 화면으로 이동",
                () -> new GuildGui(player, guilds, economy, config).open()));
    }

    private void placeBuffButton(
            int slot,
            GuildBuffType buff,
            GuildService.GuildData guild,
            boolean canManage,
            boolean overCap,
            GuildBuffType active,
            long remCooldown,
            int durMin
    ) {
        boolean isThisActive = (active == buff);
        boolean canAfford = guild.bankBalance >= buff.cost();
        boolean ready = canManage && !overCap && active == null && remCooldown <= 0L && canAfford;

        GuiElementBuilder btn = new GuiElementBuilder(buff.icon())
                .setName(Component.literal((buff.tier() == 2 ? "★ " : "✦ ") + buff.title())
                        .withStyle(buff.color(), ChatFormatting.BOLD))
                .addLoreLine(Component.literal(buff.description()).withStyle(ChatFormatting.WHITE))
                .addLoreLine(Component.literal("지속 시간: " + durMin + "분 (온라인 길드원 전원)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal("길드 은행 비용: " + config.formatMoney(buff.cost())
                        + (canAfford ? "" : " (잔액 부족)"))
                        .withStyle(canAfford ? ChatFormatting.YELLOW : ChatFormatting.RED));

        if (isThisActive) {
            btn.glow();
            btn.addLoreLine(Component.literal("★ 현재 발동 중! (남은 " + GuildService.formatDuration(guilds.getBuffRemainingSeconds(guild)) + ")")
                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
        } else if (overCap) {
            btn.addLoreLine(Component.literal("✘ 정원 초과 상태에서는 발동 불가").withStyle(ChatFormatting.RED));
        } else if (active != null) {
            btn.addLoreLine(Component.literal("✘ 다른 버프가 이미 활성 중입니다").withStyle(ChatFormatting.RED));
        } else if (remCooldown > 0L) {
            btn.addLoreLine(Component.literal("⏳ 쿨타임 대기 중 (" + GuildService.formatDuration(remCooldown) + ")")
                    .withStyle(ChatFormatting.YELLOW));
        } else if (!canManage) {
            btn.addLoreLine(Component.literal("길드장 또는 부길드장만 발동 가능합니다.").withStyle(ChatFormatting.DARK_GRAY));
        } else if (ready) {
            if (buff.tier() == 2) btn.glow();
            btn.addLoreLine(Component.literal("▶ 클릭하여 버프 발동!").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
        }

        btn.setCallback(click -> {
            if (!GuiStyle.isNormalClick(click)) return;
            String err = guilds.activateBuff(player, buff);
            if (err != null) {
                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                player.sendSystemMessage(Component.literal("[길드 버프] " + err).withStyle(ChatFormatting.RED));
            } else {
                refreshUi();
            }
        });

        this.setSlot(slot, btn);
    }
}
