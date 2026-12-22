package com.zero624.smpcore.cosmetic;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.menu.MainMenuGui;
import com.zero624.smpcore.util.SoundHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Set;

public class CosmeticGui extends SimpleGui {
    private static final long CONFIRM_WINDOW_MS = 5000L;
    private static final long CONFIRM_DEBOUNCE_MS = 350L;

    private final CosmeticService cosmetics;
    private final EconomyService economy;
    private final SmpConfig config;

    private CosmeticCategory currentCategory = CosmeticCategory.NAME_COLOR;
    private String pendingBuyId = null;
    private long pendingBuyArmedMs = 0L;
    private long pendingBuyUntilMs = 0L;
    private boolean titleInitialized = false;

    public CosmeticGui(ServerPlayer player, CosmeticService cosmetics, EconomyService economy, SmpConfig config) {
        this(player, cosmetics, economy, config, CosmeticCategory.NAME_COLOR);
    }

    public CosmeticGui(ServerPlayer player, CosmeticService cosmetics, EconomyService economy, SmpConfig config,
                       CosmeticCategory initialCategory) {
        super(MenuType.GENERIC_9x6, player, false);
        this.cosmetics = cosmetics;
        this.economy = economy;
        this.config = config;
        this.currentCategory = initialCategory != null ? initialCategory : CosmeticCategory.NAME_COLOR;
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

    @Override
    public void onTick() {
        if (pendingBuyId != null && System.currentTimeMillis() > pendingBuyUntilMs) {
            pendingBuyId = null;
            pendingBuyArmedMs = 0L;
            pendingBuyUntilMs = 0L;
            refreshUi();
        }
    }

    private void refreshUi() {
        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(Component.literal("✦ 치장 상점 (닉네임 색상·트레일) ✦")
                    .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
        }
        for (int i = 0; i < 54; i++) {
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.black())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(45 + i, filler);
        }

        // Category tabs (slots 1, 2, 3)
        CosmeticCategory[] cats = CosmeticCategory.values();
        for (int i = 0; i < cats.length; i++) {
            CosmeticCategory cat = cats[i];
            boolean selected = cat == currentCategory;
            GuiElementBuilder tab = new GuiElementBuilder(cat.icon())
                    .setName(Component.literal((selected ? "▶ " : "") + cat.label())
                            .withStyle(cat.color(), ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(selected ? "현재 선택된 카테고리" : "클릭하여 전환")
                            .withStyle(selected ? ChatFormatting.YELLOW : ChatFormatting.GRAY))
                    .setCallback(type -> {
                        if (!isNormalClick(type)) return;
                        currentCategory = cat;
                        pendingBuyId = null;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
                        refreshUi();
                    });
            if (selected) tab.glow();
            this.setSlot(1 + i, tab);
        }

        // Player preview & balance (slot 5)
        long balance = economy.getBalance(player.getUUID());
        CosmeticService.EquippedLoadout eq = cosmetics.getEquipped(player.getUUID());
        Set<String> owned = cosmetics.getOwned(player.getUUID());
        MutableComponent preview = cosmetics.buildFormattedName(player);
        if (preview == null) {
            preview = Component.literal(player.getName().getString()).withStyle(ChatFormatting.WHITE);
        }
        CosmeticDef eqColor = CosmeticDef.byId(eq.nameColorId());
        CosmeticDef eqTrail = CosmeticDef.byId(eq.trailId());

        int ownedValidCount = 0;
        for (CosmeticDef d : CosmeticDef.all()) {
            if (owned.contains(d.id())) ownedValidCount++;
        }

        this.setSlot(5, new GuiElementBuilder(Items.NETHER_STAR)
                .glow()
                .setName(Component.literal("내 치장 미리보기").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("채팅 표시: ").withStyle(ChatFormatting.GRAY).append(preview))
                .addLoreLine(Component.literal("장착 색상: ").withStyle(ChatFormatting.GRAY)
                        .append(eqColor != null ? eqColor.renderStyledText(eqColor.displayName()) : Component.literal("기본").withStyle(ChatFormatting.DARK_GRAY)))
                .addLoreLine(Component.literal("장착 트레일: ").withStyle(ChatFormatting.GRAY)
                        .append(eqTrail != null
                                ? Component.literal(eqTrail.displayName() + (eq.trailEnabled() ? " (ON)" : " (OFF)"))
                                        .withStyle(eq.trailEnabled() ? ChatFormatting.AQUA : ChatFormatting.RED)
                                : Component.literal("없음").withStyle(ChatFormatting.DARK_GRAY)))
                .addLoreLine(Component.literal("보유 골드: " + config.formatMoney(balance)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("보유 치장: " + ownedValidCount + " / " + CosmeticDef.all().size()).withStyle(ChatFormatting.GREEN)));

        // Close (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        // Render items in slots 9..44
        List<CosmeticDef> list = CosmeticDef.byCategory(currentCategory);
        for (int i = 0; i < list.size() && i < 36; i++) {
            CosmeticDef def = list.get(i);
            boolean isOwned = owned.contains(def.id());
            boolean isEquipped = isEquipped(eq, def);
            boolean isConfirming = def.id().equals(pendingBuyId) && System.currentTimeMillis() <= pendingBuyUntilMs;

            MutableComponent itemTitle = Component.literal("[" + def.tier().label() + "] ")
                    .withStyle(def.tier().color(), ChatFormatting.BOLD);
            if (def.category() == CosmeticCategory.NAME_COLOR) {
                itemTitle.append(def.renderStyledText(def.displayName()));
            } else {
                itemTitle.append(Component.literal(def.displayName()).withStyle(def.tier().color(), ChatFormatting.BOLD));
            }

            GuiElementBuilder btn = new GuiElementBuilder(isConfirming ? Items.CONCRETE.lime() : def.icon())
                    .setName(itemTitle)
                    .addLoreLine(Component.literal(def.description()).withStyle(ChatFormatting.GRAY));

            if (def.category() == CosmeticCategory.NAME_COLOR) {
                btn.addLoreLine(Component.literal("미리보기: ").withStyle(ChatFormatting.DARK_GRAY)
                        .append(def.renderStyledText(player.getName().getString())));
            }

            if (isEquipped) {
                btn.glow();
                btn.addLoreLine(Component.literal("★ 현재 장착 중").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
                btn.addLoreLine(Component.literal("▶ 좌클릭: 장착 해제").withStyle(ChatFormatting.YELLOW));
            } else if (isOwned) {
                btn.addLoreLine(Component.literal("✔ 보유 중").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
                btn.addLoreLine(Component.literal("▶ 좌클릭: 장착하기").withStyle(ChatFormatting.GREEN));
            } else if (isConfirming) {
                btn.glow();
                btn.addLoreLine(Component.literal("가격: " + config.formatMoney(def.price()))
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
                btn.addLoreLine(Component.literal("⚠ 한 번 더 좌클릭하여 구매 확정! (5초 내)")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
            } else {
                boolean canAfford = balance >= def.price();
                btn.addLoreLine(Component.literal("가격: " + config.formatMoney(def.price()))
                        .withStyle(canAfford ? ChatFormatting.GOLD : ChatFormatting.RED, ChatFormatting.BOLD));
                btn.addLoreLine(Component.literal(canAfford ? "▶ 좌클릭: 구매 (2회 클릭 확인)" : "✖ 골드가 부족합니다")
                        .withStyle(canAfford ? ChatFormatting.YELLOW : ChatFormatting.DARK_RED));
            }

            if (def.category() == CosmeticCategory.TRAIL) {
                btn.addLoreLine(Component.literal("▶ 우클릭: 10초 무료 미리보기 체험! (F5 추천)")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
            }

            btn.setCallback(type -> {
                if (!isNormalClick(type)) return;
                if (def.category() == CosmeticCategory.TRAIL
                        && (type == ClickType.MOUSE_RIGHT || type == ClickType.MOUSE_RIGHT_SHIFT)) {
                    this.close();
                    cosmetics.startTrailPreview(player, def);
                    return;
                }
                handleCosmeticClick(def);
            });
            this.setSlot(9 + i, btn);
        }

        // Bottom controls
        // Main Menu (slot 45)
        this.setSlot(45, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("← 통합 메뉴로 돌아가기").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    MainMenuGui.openFor(player);
                }));

        // Unequip current category (slot 48)
        this.setSlot(48, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal(currentCategory.label() + " 장착 해제").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("현재 카테고리의 치장을 기본 상태로 되돌립니다.").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    cosmetics.unequip(player, currentCategory);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.9f);
                    player.sendSystemMessage(Component.literal("[치장] " + currentCategory.label() + " 장착을 해제했습니다.")
                            .withStyle(ChatFormatting.GRAY));
                    refreshUi();
                }));

        // Trail ON/OFF toggle (slot 50)
        boolean trailOn = eq.trailEnabled();
        GuiElementBuilder trailToggle = new GuiElementBuilder(trailOn ? Items.DYE.lime() : Items.DYE.gray())
                .setName(Component.literal("파티클 트레일 표시: ")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                        .append(Component.literal(trailOn ? "ON" : "OFF")
                                .withStyle(trailOn ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("장착한 파티클 트레일을 켜거나 끕니다.").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    boolean nowOn = cosmetics.toggleTrail(player);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowOn ? 1.2f : 0.8f);
                    refreshUi();
                });
        if (trailOn) trailToggle.glow();
        this.setSlot(50, trailToggle);
    }

    private boolean isEquipped(CosmeticService.EquippedLoadout eq, CosmeticDef def) {
        return switch (def.category()) {
            case NAME_COLOR -> def.id().equals(eq.nameColorId());
            case TRAIL -> def.id().equals(eq.trailId());
        };
    }

    private void handleCosmeticClick(CosmeticDef def) {
        if (cosmetics.owns(player.getUUID(), def.id())) {
            pendingBuyId = null;
            CosmeticService.EquippedLoadout eq = cosmetics.getEquipped(player.getUUID());
            if (isEquipped(eq, def)) {
                cosmetics.unequip(player, def.category());
                SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.9f);
                player.sendSystemMessage(Component.literal("[치장] " + def.displayName() + " 장착을 해제했습니다.")
                        .withStyle(ChatFormatting.GRAY));
            } else {
                cosmetics.equip(player, def);
                SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
                player.sendSystemMessage(Component.literal("[치장] ")
                        .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                        .append(Component.literal(def.displayName() + "을(를) 장착했습니다!").withStyle(ChatFormatting.GREEN)));
            }
            refreshUi();
            return;
        }

        long bal = economy.getBalance(player.getUUID());
        if (bal < def.price()) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            player.sendSystemMessage(Component.literal("[치장] 골드가 부족합니다! (필요: " + config.formatMoney(def.price()) + ")")
                    .withStyle(ChatFormatting.RED));
            return;
        }

        long now = System.currentTimeMillis();
        if (!def.id().equals(pendingBuyId) || now > pendingBuyUntilMs) {
            pendingBuyId = def.id();
            pendingBuyArmedMs = now;
            pendingBuyUntilMs = now + CONFIRM_WINDOW_MS;
            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
            refreshUi();
            return;
        }
        if (now - pendingBuyArmedMs < CONFIRM_DEBOUNCE_MS) {
            return;
        }

        pendingBuyId = null;
        CosmeticService.PurchaseStatus st = cosmetics.purchase(player, def);
        if (st == CosmeticService.PurchaseStatus.SUCCESS) {
            cosmetics.equip(player, def);
            SoundHelper.play(player, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE.value(), 0.8f, 1.1f);
            player.sendSystemMessage(Component.literal("✦ [치장 상점] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("[" + def.tier().label() + "] " + def.displayName() + " 구매 및 장착 완료! (-"
                            + config.formatMoney(def.price()) + ")").withStyle(ChatFormatting.GREEN)));

            // Announce Legendary / Special cosmetic flex purchases to the server!
            if (def.tier() == CosmeticTier.LEGENDARY || def.tier() == CosmeticTier.SPECIAL) {
                var srv = player.level().getServer();
                if (srv != null) {
                    srv.getPlayerList().broadcastSystemMessage(
                            Component.literal("★ [치장 공지] ")
                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                    .append(Component.literal(player.getName().getString() + "님이 ")
                                            .withStyle(ChatFormatting.WHITE))
                                    .append(Component.literal("[" + def.tier().label() + "] " + def.displayName())
                                            .withStyle(def.tier().color(), ChatFormatting.BOLD))
                                    .append(Component.literal(" (" + config.formatMoney(def.price()) + ") 치장을 획득했습니다!")
                                            .withStyle(ChatFormatting.YELLOW)),
                            false
                    );
                }
            }
        } else if (st == CosmeticService.PurchaseStatus.INSUFFICIENT_FUNDS) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            player.sendSystemMessage(Component.literal("[치장] 골드가 부족합니다!").withStyle(ChatFormatting.RED));
        }
        refreshUi();
    }
}
