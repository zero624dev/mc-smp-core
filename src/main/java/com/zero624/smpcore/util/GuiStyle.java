package com.zero624.smpcore.util;

import com.zero624.smpcore.menu.MainMenuGui;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.Items;

/**
 * Shared visual & interaction helpers to keep all 20 Chest GUIs consistent in look,
 * navigation, click-safety, pagination, and spaced grid layouts.
 */
public final class GuiStyle {
    private GuiStyle() {}

    public static boolean isNormalClick(ClickType type) {
        return type == ClickType.MOUSE_LEFT
                || type == ClickType.MOUSE_RIGHT
                || type == ClickType.MOUSE_LEFT_SHIFT
                || type == ClickType.MOUSE_RIGHT_SHIFT;
    }

    public static Component title(String text, ChatFormatting color) {
        return Component.literal("✦ " + text).withStyle(color, ChatFormatting.BOLD);
    }

    public static GuiElementBuilder borderPane() {
        return new GuiElementBuilder(Items.STAINED_GLASS_PANE.black())
                .setName(Component.empty());
    }

    public static void fillHeaderAndFooter(SimpleGui gui, int rows) {
        GuiElementBuilder filler = borderPane();
        int footerStart = (rows - 1) * 9;
        for (int i = 0; i < 9; i++) {
            gui.setSlot(i, filler);
            gui.setSlot(footerStart + i, filler);
        }
    }

    public static GuiElementBuilder closeButton(SimpleGui gui) {
        return new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(gui.getPlayer(), SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, 0.9f);
                    gui.close();
                });
    }

    public static GuiElementBuilder backToMainMenu(ServerPlayer player) {
        return backToMainMenu(player, null);
    }

    public static GuiElementBuilder backToMainMenu(ServerPlayer player, Runnable beforeOpen) {
        return new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("◀ 통합 메뉴로 돌아가기").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("/menu 메인 허브로 이동").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    if (beforeOpen != null) {
                        beforeOpen.run();
                    }
                    MainMenuGui.openFor(player);
                });
    }

    public static GuiElementBuilder backButton(ServerPlayer player, String label, String subLore, Runnable onBack) {
        GuiElementBuilder el = new GuiElementBuilder(Items.ARROW)
                .setName(Component.literal("◀ " + label).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
        if (subLore != null && !subLore.isEmpty()) {
            el.addLoreLine(Component.literal(subLore).withStyle(ChatFormatting.GRAY));
        }
        el.setCallback(type -> {
            if (!isNormalClick(type)) return;
            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
            onBack.run();
        });
        return el;
    }

    /**
     * Standard 9x6 bottom-row pagination (slots 48, 49, 50) with click sound and page indicator book.
     */
    public static void renderPagination(
            SimpleGui gui,
            ServerPlayer player,
            int page,
            int totalPages,
            Runnable onPrev,
            Runnable onNext
    ) {
        if (totalPages <= 1) {
            return;
        }
        if (page > 0) {
            gui.setSlot(48, new GuiElementBuilder(Items.ARROW)
                    .setName(Component.literal("◀ 이전 페이지").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .setCallback(type -> {
                        if (!isNormalClick(type)) return;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        onPrev.run();
                    }));
        }
        gui.setSlot(49, new GuiElementBuilder(Items.BOOK)
                .setName(Component.literal("페이지 " + (page + 1) + " / " + totalPages)
                        .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD)));
        if (page < totalPages - 1) {
            gui.setSlot(50, new GuiElementBuilder(Items.ARROW)
                    .setName(Component.literal("다음 페이지 ▶").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .setCallback(type -> {
                        if (!isNormalClick(type)) return;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        onNext.run();
                    }));
        }
    }

    /**
     * Distributes `count` items evenly across the given 9-wide GUI rows,
     * centering each row with clean spacing between icons.
     */
    public static int[] computeSpacedSlots(int count, int[] rows) {
        if (count <= 0 || rows.length == 0) {
            return new int[0];
        }
        int numRows = Math.min(rows.length, count);
        int basePerRow = count / numRows;
        int remainder = count % numRows;

        int[] result = new int[count];
        int out = 0;
        for (int r = 0; r < numRows; r++) {
            int rowItems = basePerRow + (r < remainder ? 1 : 0);
            int[] cols = centeredColumns(rowItems);
            int rowBase = rows[r] * 9;
            for (int c = 0; c < rowItems && c < cols.length; c++) {
                result[out++] = rowBase + cols[c];
            }
        }
        return result;
    }

    public static int[] centeredColumns(int count) {
        return switch (count) {
            case 1 -> new int[]{4};
            case 2 -> new int[]{3, 5};
            case 3 -> new int[]{2, 4, 6};
            case 4 -> new int[]{1, 3, 5, 7};
            case 5 -> new int[]{0, 2, 4, 6, 8};
            case 6 -> new int[]{1, 2, 3, 5, 6, 7};
            case 7 -> new int[]{1, 2, 3, 4, 5, 6, 7};
            case 8 -> new int[]{0, 1, 2, 3, 5, 6, 7, 8};
            default -> new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8};
        };
    }
}
