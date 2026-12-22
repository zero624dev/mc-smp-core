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

public class GuildColorGui extends SimpleGui {
    private final GuildService guilds;
    private final EconomyService economy;
    private final SmpConfig config;
    private boolean titleInitialized = false;

    public GuildColorGui(ServerPlayer player, GuildService guilds, EconomyService economy, SmpConfig config) {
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
            this.setTitle(Component.literal("[" + guild.tag + "] 길드 태그 색상 선택 (무료)")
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

        boolean isLeader = me.role() == GuildRole.LEADER;

        // Current tag preview (slot 4)
        this.setSlot(4, new GuiElementBuilder(guild.tagColor.icon())
                .glow()
                .setName(Component.literal("현재 길드 태그 색상: " + guild.tagColor.label())
                        .withStyle(guild.tagColor.formatting(), ChatFormatting.BOLD))
                .addLoreLine(Component.literal("미리보기: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal("[" + guild.tag + "] ")
                                .withStyle(guild.tagColor.formatting(), ChatFormatting.BOLD))
                        .append(Component.literal(player.getName().getString()).withStyle(ChatFormatting.WHITE)))
                .addLoreLine(Component.literal(isLeader
                        ? "원하는 색상을 클릭하면 무료로 즉시 변경됩니다!"
                        : "길드장만 태그 색상을 변경할 수 있습니다.")
                        .withStyle(isLeader ? ChatFormatting.GREEN : ChatFormatting.RED)));

        // Close (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        // Color palette (14 colors across rows 1 and 2)
        GuildTagColor[] colors = GuildTagColor.values();
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
        for (int i = 0; i < colors.length && i < slots.length; i++) {
            GuildTagColor c = colors[i];
            boolean selected = c == guild.tagColor;

            GuiElementBuilder btn = new GuiElementBuilder(c.icon())
                    .setName(Component.literal(c.label() + " [" + guild.tag + "]")
                            .withStyle(c.formatting(), ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("채팅 표시: ").withStyle(ChatFormatting.DARK_GRAY)
                            .append(Component.literal("[" + guild.tag + "] ").withStyle(c.formatting(), ChatFormatting.BOLD))
                            .append(Component.literal(player.getName().getString()).withStyle(ChatFormatting.WHITE)))
                    .addLoreLine(Component.literal("비용: 무료").withStyle(ChatFormatting.GREEN));

            if (selected) {
                btn.glow();
                btn.addLoreLine(Component.literal("★ 현재 적용 중").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
            } else if (isLeader) {
                btn.addLoreLine(Component.literal("▶ 클릭하여 색상 적용").withStyle(ChatFormatting.AQUA));
            } else {
                btn.addLoreLine(Component.literal("(길드장 전용)").withStyle(ChatFormatting.DARK_GRAY));
            }

            btn.setCallback(type -> {
                if (!isNormalClick(type)) return;
                if (selected) return;
                String err = guilds.setTagColor(player, c);
                if (err != null) {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                    player.sendSystemMessage(Component.literal("[길드] " + err).withStyle(ChatFormatting.RED));
                } else {
                    SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
                    refreshUi();
                }
            });
            this.setSlot(slots[i], btn);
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
