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
 * Permanent Guild Upgrades GUI (Level + Guild Bank Gold gated).
 */
public class GuildUpgradesGui extends SimpleGui {
    private static final int[] UPGRADE_SLOTS = {11, 13, 15, 21, 23};

    private final GuildService guilds;
    private final EconomyService economy;
    private final SmpConfig config;
    private boolean titleInitialized = false;

    public GuildUpgradesGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x4, player, false);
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

    private void refreshUi() {
        GuildService.GuildData guild = guilds.getPlayerGuild(player.getUUID());
        GuildService.GuildMember me = guilds.getMember(player.getUUID());
        if (guild == null || me == null) {
            this.close();
            return;
        }

        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(GuiStyle.title("[" + guild.tag + "] 길드 업그레이드", ChatFormatting.GOLD));
        }

        for (int i = 0; i < 36; i++) {
            this.clearSlot(i);
        }
        GuiStyle.fillHeaderAndFooter(this, 4);

        boolean canManage = me.role().canManageMembers();
        boolean overCap = guilds.isOverCap(guild);

        // Header status card (slot 4)
        GuiElementBuilder info = new GuiElementBuilder(Items.NETHER_STAR)
                .glow()
                .setName(Component.literal("[" + guild.tag + "] " + guild.name + " · Lv." + guild.level)
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드 은행 잔액: " + config.formatMoney(guild.bankBalance))
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("업그레이드 권한: 길드장 / 부길드장")
                        .withStyle(canManage ? ChatFormatting.AQUA : ChatFormatting.GRAY));
        if (overCap) {
            info.addLoreLine(Component.literal("⚠ 정원 초과 페널티 적용 중! 영구 혜택이 비활성화되었습니다.")
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
            info.addLoreLine(Component.literal("  [길드 정원 확장] 업그레이드 또는 인원 정리로 해제하세요.")
                    .withStyle(ChatFormatting.YELLOW));
        }
        this.setSlot(4, info);
        this.setSlot(8, GuiStyle.closeButton(this));

        GuildUpgradeType[] types = GuildUpgradeType.values();
        for (int i = 0; i < types.length && i < UPGRADE_SLOTS.length; i++) {
            GuildUpgradeType type = types[i];
            int curTier = type.currentTier(guild);
            int maxTier = type.maxTier();
            boolean maxed = curTier >= maxTier;

            GuiElementBuilder btn = new GuiElementBuilder(type.icon())
                    .setName(Component.literal("✦ " + type.title() + " (" + curTier + "/" + maxTier + ")")
                            .withStyle(type.color(), ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(type.description()).withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.empty())
                    .addLoreLine(Component.literal("현재 효과: " + type.valueLabel(curTier))
                            .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));

            if (overCap && (type == GuildUpgradeType.PERK_ENHANCE || type == GuildUpgradeType.PERK_SHOP || type == GuildUpgradeType.PERK_XP)) {
                btn.addLoreLine(Component.literal("⚠ 정원 초과로 현재 효과 비활성화 중").withStyle(ChatFormatting.RED));
            }

            if (maxed) {
                btn.glow();
                btn.addLoreLine(Component.literal("✔ 최대 단계 달성 완료!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
            } else {
                int nextTier = curTier + 1;
                int reqLvl = type.requiredLevel(nextTier);
                long cost = type.cost(nextTier);
                boolean levelOk = guild.level >= reqLvl;
                boolean goldOk = guild.bankBalance >= cost;

                btn.addLoreLine(Component.literal("다음 단계(" + nextTier + "): " + type.valueLabel(nextTier))
                        .withStyle(ChatFormatting.AQUA));
                btn.addLoreLine(Component.empty());
                btn.addLoreLine(Component.literal((levelOk ? "✔ " : "✘ ") + "필요 길드 레벨: Lv." + reqLvl + " (현재 Lv." + guild.level + ")")
                        .withStyle(levelOk ? ChatFormatting.GREEN : ChatFormatting.RED));
                btn.addLoreLine(Component.literal((goldOk ? "✔ " : "✘ ") + "길드 은행 비용: " + config.formatMoney(cost))
                        .withStyle(goldOk ? ChatFormatting.YELLOW : ChatFormatting.RED));

                if (!canManage) {
                    btn.addLoreLine(Component.literal("길드장 또는 부길드장만 구매할 수 있습니다.").withStyle(ChatFormatting.DARK_GRAY));
                } else if (levelOk && goldOk) {
                    btn.glow();
                    btn.addLoreLine(Component.literal("▶ 클릭하여 업그레이드 구매").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
                } else {
                    btn.addLoreLine(Component.literal("조건을 충족하면 구매할 수 있습니다.").withStyle(ChatFormatting.RED));
                }

                btn.setCallback(click -> {
                    if (!GuiStyle.isNormalClick(click)) return;
                    String err = guilds.purchaseUpgrade(player, type);
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                        player.sendSystemMessage(Component.literal("[길드 업그레이드] " + err).withStyle(ChatFormatting.RED));
                    }
                    refreshUi();
                });
            }

            this.setSlot(UPGRADE_SLOTS[i], btn);
        }

        // Back (slot 27)
        this.setSlot(27, GuiStyle.backButton(player, "길드 메인으로 돌아가기", "길드 관리 화면으로 이동",
                () -> new GuildGui(player, guilds, economy, config).open()));

        // Shortcut to Bank (slot 31)
        this.setSlot(31, new GuiElementBuilder(Items.GOLD_BLOCK)
                .setName(Component.literal("길드 공용 은행 열기").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("현재 잔액: " + config.formatMoney(guild.bankBalance)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("▶ 클릭하여 은행으로 이동").withStyle(ChatFormatting.GRAY))
                .setCallback(click -> {
                    if (!GuiStyle.isNormalClick(click)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new GuildBankGui(player, guilds, economy, config).open();
                }));
    }
}
