package com.zero624.smpcore.order;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.GuiStyle;
import com.zero624.smpcore.util.SoundHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.AnvilInputGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * Vanilla-client compatible item search box powered by SGui's AnvilInputGui.
 * Players type an English or Korean keyword into the Anvil rename field, see live match counts,
 * and click the output slot to pick their desired item for a Buy Order.
 */
public class OrderSearchAnvilGui extends AnvilInputGui {
    private final OrderService orders;
    private final EconomyService economy;
    private final SmpConfig config;
    private String lastQuery = "";
    private List<OrderItemHelper.SearchEntry> currentMatches = List.of();

    public OrderSearchAnvilGui(ServerPlayer player, OrderService orders, EconomyService economy, SmpConfig config) {
        super(player, false);
        this.orders = orders;
        this.economy = economy;
        this.config = config;
        this.setTitle(GuiStyle.title("의뢰 아이템 검색 (한글/영문 입력)", ChatFormatting.GOLD));
        this.setDefaultInputValue("");
        setupStaticSlots();
        refreshMatches("");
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

    private void setupStaticSlots() {
        this.setSlot(1, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("◀ 의뢰 등록으로 돌아가기").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("검색을 취소하고 이전 화면으로 이동합니다.").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!GuiStyle.isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 0.9f);
                    OrderGui.openCreateTab(player, orders, economy, config, null);
                }));
    }

    @Override
    public void onInput(String input) {
        super.onInput(input);
        String trimmed = input == null ? "" : input.trim();
        if (trimmed.equals(lastQuery)) return;
        lastQuery = trimmed;
        refreshMatches(trimmed);
    }

    private void refreshMatches(String query) {
        currentMatches = OrderItemHelper.search(query, 72);
        if (currentMatches.isEmpty()) {
            this.setSlot(2, new GuiElementBuilder(Items.DYE.gray())
                    .setName(Component.literal("일치하는 아이템 없음").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("예: 석영, 겉날개, 돌풍, quartz, shulker").withStyle(ChatFormatting.GRAY)));
            return;
        }

        OrderItemHelper.SearchEntry top = currentMatches.get(0);
        GuiElementBuilder out = GuiElementBuilder.from(top.previewIcon().copy())
                .glow()
                .setName(Component.literal("🔍 검색 결과 보기 (" + currentMatches.size() + "개 일치)")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("검색어: " + (query.isEmpty() ? "(전체 인기/기본 목록)" : "\"" + query + "\""))
                        .withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("첫 번째 결과: " + top.displayName()).withStyle(ChatFormatting.AQUA));
        if (currentMatches.size() == 1) {
            out.addLoreLine(Component.literal("▶ 클릭하여 바로 선택하기!").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
        } else {
            out.addLoreLine(Component.literal("▶ 클릭하여 검색 결과 목록에서 선택").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
        }
        out.setCallback(type -> {
            if (!GuiStyle.isNormalClick(type)) return;
            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
            if (currentMatches.size() == 1) {
                OrderGui.openCreateTab(player, orders, economy, config, currentMatches.get(0));
            } else {
                OrderGui.openSearchResults(player, orders, economy, config, query, currentMatches);
            }
        });
        this.setSlot(2, out);
    }
}
