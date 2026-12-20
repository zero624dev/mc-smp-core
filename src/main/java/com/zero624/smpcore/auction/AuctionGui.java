package com.zero624.smpcore.auction;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import com.zero624.smpcore.util.GuiReturnRegistry;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

public class AuctionGui extends SimpleGui {
    private static final int PAGE_SIZE = 36;

    private enum Tab { ALL, MY_LISTINGS, SELL }

    private final AuctionService auction;
    private final EconomyService economy;
    private final SmpConfig config;
    private final SimpleContainer sellSlotContainer = new SimpleContainer(1);
    private final Runnable returnCallback;

    private Tab currentTab = Tab.ALL;
    private int page = 0;
    private long draftPrice = 1000L;

    public AuctionGui(ServerPlayer player, AuctionService auction, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x6, player, false);
        this.auction = auction;
        this.economy = economy;
        this.config = config;
        this.returnCallback = () -> GuiReturnRegistry.returnContainerToPlayer(player, sellSlotContainer);
        GuiReturnRegistry.track(player.getUUID(), returnCallback);
        refreshUi();
    }

    @Override
    public void onRemoved() {
        GuiReturnRegistry.untrack(player.getUUID(), returnCallback);
        returnCallback.run();
    }

    private void returnDraftItem() {
        GuiReturnRegistry.returnContainerToPlayer(player, sellSlotContainer);
    }

    private void switchTab(Tab next) {
        if (this.currentTab == next) return;
        if (this.currentTab == Tab.SELL) {
            returnDraftItem();
        }
        this.currentTab = next;
        this.page = 0;
        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
        refreshUi();
    }

    private void refreshUi() {
        String tabTitle = switch (currentTab) {
            case ALL -> "[전체 매물]";
            case MY_LISTINGS -> "[내 등록 물품]";
            case SELL -> "[물품 판매 등록]";
        };
        this.setTitle(Component.literal("유저 거래소 " + tabTitle)
                .withStyle(ChatFormatting.DARK_GREEN, ChatFormatting.BOLD));

        for (int i = 0; i < 54; i++) {
            if (currentTab == Tab.SELL && i == 22) continue;
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.green())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(45 + i, filler);
        }

        // Tabs (slots 1, 2, 3)
        GuiElementBuilder allTab = new GuiElementBuilder(Items.CHEST)
                .setName(Component.literal((currentTab == Tab.ALL ? "▶ " : "") + "전체 거래소 매물")
                        .withStyle(ChatFormatting.GREEN, currentTab == Tab.ALL ? ChatFormatting.BOLD : ChatFormatting.RESET))
                .setCallback(() -> switchTab(Tab.ALL));
        if (currentTab == Tab.ALL) allTab.glow();
        this.setSlot(1, allTab);

        GuiElementBuilder myTab = new GuiElementBuilder(Items.ENDER_CHEST)
                .setName(Component.literal((currentTab == Tab.MY_LISTINGS ? "▶ " : "") + "내 등록 물품 관리")
                        .withStyle(ChatFormatting.AQUA, currentTab == Tab.MY_LISTINGS ? ChatFormatting.BOLD : ChatFormatting.RESET))
                .addLoreLine(Component.literal("클릭하여 등록 취소 및 회수").withStyle(ChatFormatting.GRAY))
                .setCallback(() -> switchTab(Tab.MY_LISTINGS));
        if (currentTab == Tab.MY_LISTINGS) myTab.glow();
        this.setSlot(2, myTab);

        GuiElementBuilder sellTab = new GuiElementBuilder(Items.EMERALD)
                .setName(Component.literal((currentTab == Tab.SELL ? "▶ " : "") + "물품 판매 등록")
                        .withStyle(ChatFormatting.YELLOW, currentTab == Tab.SELL ? ChatFormatting.BOLD : ChatFormatting.RESET))
                .addLoreLine(Component.literal("GUI에 아이템을 넣어 가격 설정 후 등록").withStyle(ChatFormatting.GRAY))
                .setCallback(() -> switchTab(Tab.SELL));
        if (currentTab == Tab.SELL) sellTab.glow();
        this.setSlot(3, sellTab);

        // Info & Balance (slot 5)
        long balance = economy.getBalance(player.getUUID());
        this.setSlot(5, new GuiElementBuilder(Items.GOLD_INGOT)
                .setName(Component.literal("내 보유 재화: " + config.formatMoney(balance))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("판매 성사 시 수수료 " + Math.round(config.auctionFeeRate * 100) + "% 차감")
                        .withStyle(ChatFormatting.GRAY)));

        // Refresh button (slot 7)
        this.setSlot(7, new GuiElementBuilder(Items.SUNFLOWER)
                .setName(Component.literal("새로고침").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    refreshUi();
                }));

        // Close button (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        if (currentTab == Tab.SELL) {
            renderSellTab();
            return;
        }

        renderListingsTab();
    }

    private void renderSellTab() {
        GuiElementBuilder bg = new GuiElementBuilder(Items.STAINED_GLASS_PANE.gray()).setName(Component.empty());
        for (int i = 9; i < 45; i++) {
            if (i == 22) continue;
            this.setSlot(i, bg);
        }

        // Real item input slot in center (slot 22)
        if (this.getCustomSlot(22) == null) {
            this.setSlot(22, new Slot(sellSlotContainer, 0, 0, 0, Slot.Section.INPUT));
        }

        this.setSlot(13, new GuiElementBuilder(Items.OAK_SIGN)
                .setName(Component.literal("▼ 아래 슬롯에 판매할 아이템을 넣으세요 ▼")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("가격을 조절한 뒤 등록 버튼을 클릭하세요!").withStyle(ChatFormatting.GRAY)));

        // Decrease price buttons (slots 28, 29, 30, 31? Let's put -buttons on left, +buttons on right, price in center!)
        addPriceButton(27, -10000L, "-10,000G", Items.CONCRETE.red());
        addPriceButton(28, -1000L, "-1,000G", Items.WOOL.red());
        addPriceButton(29, -100L, "-100G", Items.CONCRETE.pink());
        addPriceButton(30, -10L, "-10G", Items.WOOL.pink());

        this.setSlot(31, new GuiElementBuilder(Items.GOLD_BLOCK)
                .glow()
                .setName(Component.literal("설정 가격: " + config.formatMoney(draftPrice))
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("좌우 버튼으로 판매 가격을 조절하세요.").withStyle(ChatFormatting.GRAY)));

        addPriceButton(32, 10L, "+10G", Items.WOOL.lime());
        addPriceButton(33, 100L, "+100G", Items.CONCRETE.lime());
        addPriceButton(34, 1000L, "+1,000G", Items.WOOL.green());
        addPriceButton(35, 10000L, "+10,000G", Items.CONCRETE.green());

        // Confirm list button (slot 40)
        long listingFee = auction.computeListingFee(draftPrice);
        this.setSlot(40, new GuiElementBuilder(Items.EMERALD_BLOCK)
                .glow()
                .setName(Component.literal("✔ " + config.formatMoney(draftPrice) + "에 거래소 등록하기")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("등록 수수료: " + config.formatMoney(listingFee)
                        + " (" + Math.round(config.auctionListingFeeRate * 100) + "%, 최소 " + config.formatMoney(config.auctionListingFeeMin) + ")")
                        .withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("판매 성사 시 수수료 " + Math.round(config.auctionFeeRate * 100) + "%가 차감됩니다.")
                        .withStyle(ChatFormatting.GRAY))
                .setCallback(() -> {
                    ItemStack toSell = sellSlotContainer.getItem(0);
                    if (toSell.isEmpty()) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[거래소] 가운데 슬롯에 등록할 아이템을 먼저 넣어주세요.")
                                .withStyle(ChatFormatting.RED));
                        return;
                    }
                    String err = auction.listItemStack(player, toSell.copy(), draftPrice);
                    if (err != null) {
                        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[거래소] " + err).withStyle(ChatFormatting.RED));
                        return;
                    }
                    sellSlotContainer.setItem(0, ItemStack.EMPTY);
                    SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.2f);
                    player.sendSystemMessage(Component.literal("[거래소] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal("아이템을 " + config.formatMoney(draftPrice) + "에 등록했습니다!")
                                    .withStyle(ChatFormatting.GREEN))
                            .append(Component.literal(" (등록 수수료 -" + config.formatMoney(listingFee) + ")")
                                    .withStyle(ChatFormatting.GRAY)));
                    currentTab = Tab.ALL;
                    page = 0;
                    refreshUi();
                }));
    }

    private void addPriceButton(int slot, long delta, String label, net.minecraft.world.item.Item icon) {
        this.setSlot(slot, new GuiElementBuilder(icon)
                .setName(Component.literal(label)
                        .withStyle(delta > 0 ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD))
                .setCallback(() -> {
                    draftPrice = Math.max(10L, draftPrice + delta);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, delta > 0 ? 1.2f : 0.8f);
                    renderSellTab();
                }));
    }

    private void renderListingsTab() {
        List<AuctionService.AuctionListing> listings = (currentTab == Tab.MY_LISTINGS)
                ? auction.getPlayerListings(player.getUUID(), player.level().registryAccess())
                : auction.getAllListings(player.level().registryAccess());

        int totalPages = Math.max(1, (int) Math.ceil((double) listings.size() / PAGE_SIZE));
        if (page >= totalPages) page = totalPages - 1;
        if (page < 0) page = 0;

        int start = page * PAGE_SIZE;
        int end = Math.min(listings.size(), start + PAGE_SIZE);

        for (int i = start; i < end; i++) {
            AuctionService.AuctionListing listing = listings.get(i);
            ItemStack display = listing.item().copy();

            ItemLore existingLore = display.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
            List<Component> lore = new ArrayList<>(existingLore.lines());
            lore.add(Component.literal("────────────────").withStyle(ChatFormatting.DARK_GRAY));
            lore.add(Component.literal("가격: " + config.formatMoney(listing.price()))
                    .withStyle(style -> style.withColor(ChatFormatting.YELLOW).withBold(true).withItalic(false)));
            lore.add(Component.literal("판매자: " + listing.sellerName())
                    .withStyle(style -> style.withColor(ChatFormatting.AQUA).withItalic(false)));

            boolean isOwn = listing.sellerUuid().equals(player.getUUID());
            if (isOwn) {
                lore.add(Component.literal("▶ 클릭하여 등록 취소 (회수)")
                        .withStyle(style -> style.withColor(ChatFormatting.RED).withItalic(false)));
            } else {
                lore.add(Component.literal("▶ 클릭하여 즉시 구매")
                        .withStyle(style -> style.withColor(ChatFormatting.GREEN).withBold(true).withItalic(false)));
            }
            display.set(DataComponents.LORE, new ItemLore(lore));

            this.setSlot(9 + (i - start), display, () -> {
                if (isOwn) {
                    if (auction.cancelListing(player, listing.id())) {
                        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.0f);
                        player.sendSystemMessage(Component.literal("[거래소] 물품 등록을 취소하고 회수했습니다.")
                                .withStyle(ChatFormatting.YELLOW));
                    }
                    refreshUi();
                } else {
                    AuctionService.BuyResult res = auction.buyListing(player, listing.id());
                    switch (res.status()) {
                        case SUCCESS -> {
                            SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.2f);
                            player.sendSystemMessage(Component.literal("[거래소] ")
                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                    .append(Component.literal("구매 완료! (-" + config.formatMoney(listing.price()) + ")")
                                            .withStyle(ChatFormatting.GREEN)));
                        }
                        case INSUFFICIENT_FUNDS -> {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[거래소] 잔액이 부족합니다. 필요: " + config.formatMoney(listing.price()))
                                    .withStyle(ChatFormatting.RED));
                        }
                        case NOT_FOUND -> {
                            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                            player.sendSystemMessage(Component.literal("[거래소] 이미 판매되었거나 취소된 물품입니다.")
                                    .withStyle(ChatFormatting.RED));
                        }
                        default -> {}
                    }
                    refreshUi();
                }
            });
        }

        if (totalPages > 1) {
            if (page > 0) {
                this.setSlot(48, new GuiElementBuilder(Items.ARROW)
                        .setName(Component.literal("◀ 이전 페이지").withStyle(ChatFormatting.YELLOW))
                        .setCallback(() -> {
                            page--;
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                            refreshUi();
                        }));
            }
            this.setSlot(49, new GuiElementBuilder(Items.BOOK)
                    .setName(Component.literal("페이지 " + (page + 1) + " / " + totalPages)
                            .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD)));
            if (page < totalPages - 1) {
                this.setSlot(50, new GuiElementBuilder(Items.ARROW)
                        .setName(Component.literal("다음 페이지 ▶").withStyle(ChatFormatting.YELLOW))
                        .setCallback(() -> {
                            page++;
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                            refreshUi();
                        }));
            }
        }
    }
}
