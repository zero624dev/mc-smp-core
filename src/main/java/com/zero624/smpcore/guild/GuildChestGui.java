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
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Items;

/**
 * Live 45-slot shared virtual chest per guild (rows 0..4) + bottom navigation bar (row 5).
 * All guild members share the exact same in-memory SimpleContainer instance (zero dupes, real-time sync),
 * flushed to SQLite periodically and on close/shutdown.
 */
public class GuildChestGui extends SimpleGui {
    private final GuildService guilds;
    private final long guildId;

    public GuildChestGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config,
                         long guildId, String guildTag, String guildName) {
        super(MenuType.GENERIC_9x6, player, false);
        this.guilds = guilds;
        this.guildId = guildId;

        this.setTitle(Component.literal("[" + guildTag + "] " + guildName + " 길드 공유 창고")
                .withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.BOLD));

        SimpleContainer sharedChest = guilds.getOrLoadChest(guildId, player.registryAccess());
        for (int i = 0; i < GuildService.CHEST_SIZE; i++) {
            Slot s = new Slot(sharedChest, i, 0, 0, Slot.Section.CONTAINER);
            s.index = i;
            this.setSlot(i, s);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.black())
                .setName(Component.empty());
        for (int i = 45; i < 54; i++) {
            this.setSlot(i, filler);
        }

        // Back to Guild Main Menu (slot 45)
        this.setSlot(45, new GuiElementBuilder(Items.ARROW)
                .setName(Component.literal("← 길드 메인으로 돌아가기").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("창고 내용은 자동으로 저장됩니다.").withStyle(ChatFormatting.GRAY))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    guilds.flushChest(guildId, player.registryAccess());
                    new GuildGui(player, guilds, economy, config).open();
                }));

        // Info badge (slot 49)
        this.setSlot(49, new GuiElementBuilder(Items.ENDER_CHEST)
                .glow()
                .setName(Component.literal("[" + guildTag + "] 길드 공유 창고 (45칸)")
                        .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("길드원 모두가 실시간으로 함께 사용하는 창고입니다.").withStyle(ChatFormatting.GRAY)));

        // Close (slot 53)
        this.setSlot(53, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));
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
