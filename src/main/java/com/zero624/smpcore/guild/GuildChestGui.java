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
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Live expandable shared virtual vault per guild (18 -> 36 -> 45 -> 90 slots across 2 tabs).
 * Legacy items sitting in currently-locked slots remain safely withdraw-only until emptied or unlocked.
 */
public class GuildChestGui extends SimpleGui {
    private final GuildService guilds;
    private final EconomyService economy;
    private final SmpConfig config;
    private final long guildId;
    private final String guildTag;
    private final String guildName;
    private final int tab; // 0 = slots 0..44, 1 = slots 45..89

    public GuildChestGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config,
                         long guildId, String guildTag, String guildName) {
        this(player, guilds, economy, config, guildId, guildTag, guildName, 0);
    }

    public GuildChestGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config,
                         long guildId, String guildTag, String guildName, int tab) {
        super(MenuType.GENERIC_9x6, player, false);
        this.guilds = guilds;
        this.economy = economy;
        this.config = config;
        this.guildId = guildId;
        this.guildTag = guildTag;
        this.guildName = guildName;
        this.tab = (tab == 1) ? 1 : 0;

        GuildService.GuildData guild = guilds.getGuild(guildId);
        int unlockedSlots = guilds.getUnlockedVaultSlots(guild);
        boolean hasTab2 = unlockedSlots > GuildService.CHEST_PAGE_SIZE;

        String tabSuffix = hasTab2 ? (" (" + (this.tab + 1) + "/2탭)") : "";
        this.setTitle(GuiStyle.title("[" + guildTag + "] " + guildName + " 길드 창고" + tabSuffix, ChatFormatting.DARK_PURPLE));

        SimpleContainer sharedChest = guilds.getOrLoadChest(guildId, player.registryAccess());
        int offset = this.tab * GuildService.CHEST_PAGE_SIZE;

        GuiElementBuilder lockedPane = new GuiElementBuilder(Items.STAINED_GLASS_PANE.red())
                .setName(Component.literal("🔒 잠긴 창고 슬롯").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드 업그레이드에서 [길드 창고 확장]을 구매하면 해금됩니다!").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("현재 해금: " + unlockedSlots + "칸 (최대 90칸 / 2탭)").withStyle(ChatFormatting.YELLOW));

        for (int i = 0; i < GuildService.CHEST_PAGE_SIZE; i++) {
            int containerSlot = offset + i;
            if (containerSlot < unlockedSlots) {
                Slot s = new Slot(sharedChest, containerSlot, 0, 0, Slot.Section.CONTAINER);
                s.index = i;
                this.setSlot(i, s);
            } else if (!sharedChest.getItem(containerSlot).isEmpty()) {
                // Legacy pre-v2.0 item in a now-locked slot: allow safe withdrawal only (never delete)
                Slot withdrawOnly = new Slot(sharedChest, containerSlot, 0, 0, Slot.Section.CONTAINER) {
                    @Override
                    public boolean mayPlace(ItemStack stack) {
                        return false;
                    }
                };
                withdrawOnly.index = i;
                this.setSlot(i, withdrawOnly);
            } else {
                this.setSlot(i, lockedPane);
            }
        }

        GuiElementBuilder filler = GuiStyle.borderPane();
        for (int i = 45; i < 54; i++) {
            this.setSlot(i, filler);
        }

        // Back to Guild Main Menu (slot 45)
        this.setSlot(45, GuiStyle.backButton(player, "길드 메인으로 돌아가기", "창고 내용은 자동으로 저장됩니다.", () -> {
            guilds.flushChest(guildId, player.registryAccess());
            new GuildGui(player, guilds, economy, config).open();
        }));

        // Tab 1 / Tab 2 switcher when 90-slot upgrade is unlocked (slots 47 & 51)
        if (hasTab2) {
            GuiElementBuilder tab1Btn = new GuiElementBuilder(this.tab == 0 ? Items.ENDER_CHEST : Items.CHEST)
                    .setName(Component.literal("1번 탭 (슬롯 1~45)").withStyle(this.tab == 0 ? ChatFormatting.GREEN : ChatFormatting.GRAY, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(this.tab == 0 ? "✔ 현재 보고 있는 탭" : "▶ 클릭하여 1번 탭으로 전환").withStyle(ChatFormatting.YELLOW));
            if (this.tab == 0) tab1Btn.glow();
            else {
                tab1Btn.setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                    new GuildChestGui(player, guilds, economy, config, guildId, guildTag, guildName, 0).open();
                });
            }
            this.setSlot(47, tab1Btn);

            GuiElementBuilder tab2Btn = new GuiElementBuilder(this.tab == 1 ? Items.ENDER_CHEST : Items.CHEST)
                    .setName(Component.literal("2번 탭 (슬롯 46~90)").withStyle(this.tab == 1 ? ChatFormatting.GREEN : ChatFormatting.GRAY, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(this.tab == 1 ? "✔ 현재 보고 있는 탭" : "▶ 클릭하여 2번 탭으로 전환").withStyle(ChatFormatting.YELLOW));
            if (this.tab == 1) tab2Btn.glow();
            else {
                tab2Btn.setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                    new GuildChestGui(player, guilds, economy, config, guildId, guildTag, guildName, 1).open();
                });
            }
            this.setSlot(51, tab2Btn);
        }

        // Info badge (slot 49)
        this.setSlot(49, new GuiElementBuilder(Items.ENDER_CHEST)
                .glow()
                .setName(Component.literal("[" + guildTag + "] 길드 공유 창고 (" + unlockedSlots + "칸)")
                        .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드원 모두가 실시간으로 함께 사용하는 창고입니다.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("업그레이드: /guild upgrades (18 → 36 → 45 → 90칸)").withStyle(ChatFormatting.AQUA)));

        // Close (slot 53)
        this.setSlot(53, GuiStyle.closeButton(this));
    }

    public void reopenOnCurrentTab() {
        GuildService.GuildData g = guilds.getGuild(guildId);
        if (g == null || !stillValid()) {
            this.close();
            return;
        }
        int nextTab = (guilds.getUnlockedVaultSlots(g) > GuildService.CHEST_PAGE_SIZE) ? this.tab : 0;
        new GuildChestGui(player, guilds, economy, config, g.id, g.tag, g.name, nextTab).open();
    }

    @Override
    public void onOpen() {
        guilds.trackOpenChest(guildId, this);
    }

    @Override
    public boolean onAnyClick(int index, ClickType type, ContainerInput action) {
        if (!stillValid()) {
            this.close();
            return false;
        }
        return super.onAnyClick(index, type, action);
    }

    @Override
    public boolean stillValid() {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) return false;
        GuildService.GuildData current = guilds.getPlayerGuild(player.getUUID());
        return current != null && current.id == guildId;
    }

    @Override
    public boolean canSpectatorsClick() {
        return false;
    }

    @Override
    public void onRemoved() {
        guilds.untrackOpenChest(guildId, this);
        SoundHelper.play(player, SoundEvents.CHEST_CLOSE, 0.7f, 1.0f);
        guilds.flushChest(guildId, player.registryAccess());
    }
}
