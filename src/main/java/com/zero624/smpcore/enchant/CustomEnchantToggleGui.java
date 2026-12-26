package com.zero624.smpcore.enchant;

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

public class CustomEnchantToggleGui extends SimpleGui {
    private boolean titleInitialized = false;

    public CustomEnchantToggleGui(ServerPlayer player) {
        super(MenuType.GENERIC_9x3, player, false);
        refreshUi();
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
        for (int i = 0; i < 27; i++) {
            this.clearSlot(i);
        }

        GuiStyle.fillHeaderAndFooter(this, 3);

        // Info slot (slot 4)
        this.setSlot(4, new GuiElementBuilder(Items.BOOK)
                .glow()
                .setName(Component.literal("커스텀 인챈트 효과 토글").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("클릭하여 각 특수 인챈트의 발동 여부를 전환합니다.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("장비에서 인챈트는 사라지지 않으며 재접속 후에도 유지됩니다.").withStyle(ChatFormatting.DARK_GRAY)));

        // Close button (slot 8)
        this.setSlot(8, GuiStyle.closeButton(this));

        // Toggle buttons for all custom enchants evenly centered on Row 1
        CustomEnchantType[] types = CustomEnchantType.values();
        int[] slots = GuiStyle.computeSpacedSlots(types.length, new int[]{1});
        for (int i = 0; i < types.length && i < slots.length; i++) {
            CustomEnchantType type = types[i];
            boolean enabled = CustomEnchantToggleService.isEnabled(player.getUUID(), type);

            GuiElementBuilder el = new GuiElementBuilder(enabled ? type.icon() : Items.DYE.gray())
                    .setName(Component.literal("✦ " + type.displayName() + " : ")
                            .withStyle(type.color(), ChatFormatting.BOLD)
                            .append(Component.literal(enabled ? "ON" : "OFF")
                                    .withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                    .addLoreLine(Component.literal(type.description()).withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.empty())
                    .addLoreLine(Component.literal(enabled ? "▶ 클릭하여 비활성화 (OFF)" : "▶ 클릭하여 활성화 (ON)")
                            .withStyle(enabled ? ChatFormatting.RED : ChatFormatting.GREEN))
                    .setCallback(click -> {
                        if (!GuiStyle.isNormalClick(click)) return;
                        boolean nowOn = CustomEnchantToggleService.toggle(player.getUUID(), type);
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowOn ? 1.2f : 0.8f);
                        player.sendSystemMessage(Component.literal("[특수 인챈트] ")
                                .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                                .append(Component.literal(type.displayName() + " 효과를 ").withStyle(ChatFormatting.WHITE))
                                .append(Component.literal(nowOn ? "활성화(ON)" : "비활성화(OFF)")
                                        .withStyle(nowOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD))
                                .append(Component.literal("했습니다.").withStyle(ChatFormatting.WHITE)));
                        refreshUi();
                    });
            if (enabled) el.glow();
            this.setSlot(slots[i], el);
        }

        // Back to Main Menu (slot 18)
        this.setSlot(18, GuiStyle.backToMainMenu(player));

        // Bottom quick buttons: All ON (21) / All OFF (23)
        this.setSlot(21, new GuiElementBuilder(Items.WOOL.lime())
                .setName(Component.literal("전체 활성화 (ALL ON)").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .setCallback(click -> {
                    if (!GuiStyle.isNormalClick(click)) return;
                    CustomEnchantToggleService.setAll(player.getUUID(), true);
                    SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.5f, 1.3f);
                    player.sendSystemMessage(Component.literal("[특수 인챈트] 모든 특수 인챈트를 활성화(ON)했습니다.")
                            .withStyle(ChatFormatting.GREEN));
                    refreshUi();
                }));

        this.setSlot(23, new GuiElementBuilder(Items.WOOL.red())
                .setName(Component.literal("전체 비활성화 (ALL OFF)").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .setCallback(click -> {
                    if (!GuiStyle.isNormalClick(click)) return;
                    CustomEnchantToggleService.setAll(player.getUUID(), false);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.7f);
                    player.sendSystemMessage(Component.literal("[특수 인챈트] 모든 특수 인챈트를 비활성화(OFF)했습니다.")
                            .withStyle(ChatFormatting.RED));
                    refreshUi();
                }));

        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(GuiStyle.title("특수 인챈트 ON / OFF 설정", ChatFormatting.DARK_PURPLE));
        }
    }
}
