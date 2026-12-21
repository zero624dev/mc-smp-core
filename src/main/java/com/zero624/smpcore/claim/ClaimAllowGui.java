package com.zero624.smpcore.claim;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.SoundHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class ClaimAllowGui extends SimpleGui {
    private static final int PAGE_SIZE = 36; // Rows 1..4 (slots 9..44)

    private final ClaimService claimService;
    private final ClaimMovementHandler movement;
    private final EconomyService economy;
    private final SmpConfig config;

    private boolean addMode;
    private int page = 0;
    private boolean titleInitialized = false;

    public ClaimAllowGui(
            ServerPlayer player,
            ClaimService claimService,
            ClaimMovementHandler movement,
            EconomyService economy,
            SmpConfig config,
            boolean addMode
    ) {
        super(MenuType.GENERIC_9x6, player, false);
        this.claimService = claimService;
        this.movement = movement;
        this.economy = economy;
        this.config = config;
        this.addMode = addMode;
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
        if (!player.isAlive() || player.isRemoved()) {
            return false;
        }
        return super.onAnyClick(index, type, action);
    }

    private static boolean isNormalClick(ClickType type) {
        return type == ClickType.MOUSE_LEFT
                || type == ClickType.MOUSE_RIGHT
                || type == ClickType.MOUSE_LEFT_SHIFT
                || type == ClickType.MOUSE_RIGHT_SHIFT;
    }

    private void refreshUi() {
        if (!titleInitialized) {
            titleInitialized = true;
            this.setTitle(Component.literal("영토 출입 권한 관리 (손님 / 멤버)")
                    .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));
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

        UUID myUuid = player.getUUID();
        MinecraftServer server = player.level().getServer();
        Map<UUID, ClaimService.AllowedEntry> allowedMap = claimService.getAllowedEntries(myUuid);

        // Top tabs: [2] 권한 부여된 유저 목록, [6] 온라인 유저 추가
        GuiElementBuilder listTab = new GuiElementBuilder(addMode ? Items.BOOK : Items.WRITABLE_BOOK)
                .setName(Component.literal("권한 목록 (" + allowedMap.size() + "명)")
                        .withStyle(addMode ? ChatFormatting.GRAY : ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("손님(Lv.2) 및 멤버(Lv.3)로 등록된 유저 목록입니다.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("좌클릭: 손님 ↔ 멤버 전환 | 우클릭: 권한 해제(차단)").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    if (addMode) {
                        addMode = false;
                        page = 0;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        refreshUi();
                    }
                });
        if (!addMode) listTab.glow();
        this.setSlot(2, listTab);

        GuiElementBuilder addTab = new GuiElementBuilder(addMode ? Items.EMERALD : Items.DYE.lime())
                .setName(Component.literal("+ 온라인 유저 추가")
                        .withStyle(addMode ? ChatFormatting.GREEN : ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("접속 중인 유저를 클릭 한 번으로 손님/멤버로 추가합니다.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("좌클릭: 손님(Lv.2) 추가 | 우클릭: 멤버(Lv.3) 추가").withStyle(ChatFormatting.YELLOW))
                .setCallback(() -> {
                    if (!addMode) {
                        addMode = true;
                        page = 0;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        refreshUi();
                    }
                });
        if (addMode) addTab.glow();
        this.setSlot(6, addTab);

        // [4] Info icon
        this.setSlot(4, new GuiElementBuilder(Items.PAPER)
                .setName(Component.literal("권한 등급 안내 (3단계)").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("• Lv.1 차단 (기본): 출입 불가").withStyle(ChatFormatting.RED))
                .addLoreLine(Component.literal("• Lv.2 손님: 출입·문/울타리문 열기 가능").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("  (블록·상자·거래·이름표 몹 공격 불가)").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("• Lv.3 멤버: 모든 상호작용 가능").withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal("오프라인 유저: /claim guest <닉네임> 또는 /claim allow <닉네임>").withStyle(ChatFormatting.AQUA)));

        int totalItems;
        int maxPage;

        if (!addMode) {
            List<ClaimService.AllowedEntry> entries = new ArrayList<>(allowedMap.values());
            entries.sort(Comparator.comparingInt((ClaimService.AllowedEntry e) -> -e.level().level())
                    .thenComparing(e -> e.name().toLowerCase()));
            totalItems = entries.size();
            maxPage = Math.max(0, (totalItems - 1) / PAGE_SIZE);
            if (page > maxPage) page = maxPage;

            if (entries.isEmpty()) {
                this.setSlot(22, new GuiElementBuilder(Items.BARRIER)
                        .setName(Component.literal("등록된 유저가 없습니다").withStyle(ChatFormatting.GRAY))
                        .addLoreLine(Component.literal("상단의 「+ 온라인 유저 추가」 탭을 눌러 추가하거나").withStyle(ChatFormatting.YELLOW))
                        .addLoreLine(Component.literal("/claim guest <닉네임> / /claim allow <닉네임> 을 사용하세요!").withStyle(ChatFormatting.AQUA)));
            } else {
                int start = page * PAGE_SIZE;
                int end = Math.min(entries.size(), start + PAGE_SIZE);
                for (int i = start; i < end; i++) {
                    ClaimService.AllowedEntry entry = entries.get(i);
                    UUID targetUuid = entry.uuid();
                    String targetName = entry.name();
                    ClaimAccessLevel lvl = entry.level();
                    ServerPlayer onlineTarget = server != null ? server.getPlayerList().getPlayer(targetUuid) : null;

                    GuiElementBuilder head = new GuiElementBuilder(Items.PLAYER_HEAD);
                    if (onlineTarget != null) {
                        head.setComponent(DataComponents.PROFILE, ResolvableProfile.createResolved(onlineTarget.getGameProfile()));
                    } else {
                        head.setComponent(DataComponents.PROFILE, ResolvableProfile.createUnresolved(targetName));
                    }
                    String badge = (lvl == ClaimAccessLevel.MEMBER) ? "★ 멤버 (Lv.3)" : "✦ 손님 (Lv.2)";
                    head.setName(Component.literal(targetName + " — ")
                                    .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD)
                                    .append(Component.literal(badge).withStyle(lvl.color(), ChatFormatting.BOLD)))
                            .addLoreLine(Component.literal(onlineTarget != null ? "● 온라인" : "○ 오프라인")
                                    .withStyle(onlineTarget != null ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY))
                            .addLoreLine(Component.literal("현재 권한: " + lvl.description()).withStyle(ChatFormatting.GRAY))
                            .addLoreLine(Component.empty())
                            .addLoreLine(Component.literal(lvl == ClaimAccessLevel.MEMBER
                                    ? "▶ 좌클릭: 손님 (Lv.2)으로 변경"
                                    : "▶ 좌클릭: 멤버 (Lv.3)로 승급")
                                    .withStyle(lvl == ClaimAccessLevel.MEMBER ? ChatFormatting.YELLOW : ChatFormatting.GREEN))
                            .addLoreLine(Component.literal("▶ 우클릭: 권한 해제 (Lv.1 차단)")
                                    .withStyle(ChatFormatting.RED))
                            .setCallback(type -> {
                                if (!isNormalClick(type)) return;
                                if (type == ClickType.MOUSE_RIGHT || type == ClickType.MOUSE_RIGHT_SHIFT) {
                                    boolean removed = claimService.disallowPlayer(myUuid, targetUuid);
                                    if (removed) {
                                        if (server != null) {
                                            movement.ejectUnauthorizedForOwner(server, myUuid);
                                        }
                                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.8f);
                                        player.sendSystemMessage(Component.literal("[영토] ")
                                                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                                                .append(Component.literal(targetName + "님의 영토 권한을 해제했습니다. (Lv.1 차단)")
                                                        .withStyle(ChatFormatting.RED)));
                                    }
                                } else {
                                    ClaimAccessLevel next = (lvl == ClaimAccessLevel.MEMBER)
                                            ? ClaimAccessLevel.GUEST
                                            : ClaimAccessLevel.MEMBER;
                                    claimService.setPlayerAccess(myUuid, targetUuid, targetName, next);
                                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, next == ClaimAccessLevel.MEMBER ? 1.3f : 1.0f);
                                    player.sendSystemMessage(Component.literal("[영토] ")
                                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                                            .append(Component.literal(targetName + "님의 권한을 ")
                                                    .withStyle(ChatFormatting.WHITE))
                                            .append(Component.literal(next.shortLabel()).withStyle(next.color(), ChatFormatting.BOLD))
                                            .append(Component.literal("(으)로 변경했습니다.").withStyle(ChatFormatting.WHITE)));
                                    if (onlineTarget != null) {
                                        onlineTarget.sendSystemMessage(Component.literal("[영토] ")
                                                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                                                .append(Component.literal(player.getName().getString() + "님 영토에서의 권한이 ")
                                                        .withStyle(ChatFormatting.GRAY))
                                                .append(Component.literal(next.shortLabel()).withStyle(next.color(), ChatFormatting.BOLD))
                                                .append(Component.literal("(으)로 변경되었습니다.").withStyle(ChatFormatting.GRAY)));
                                    }
                                }
                                refreshUi();
                            });
                    if (lvl == ClaimAccessLevel.MEMBER) {
                        head.glow();
                    }
                    this.setSlot(9 + (i - start), head);
                }
            }
        } else {
            List<ServerPlayer> candidates = new ArrayList<>();
            if (server != null) {
                for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                    if (!sp.getUUID().equals(myUuid) && !allowedMap.containsKey(sp.getUUID())) {
                        candidates.add(sp);
                    }
                }
            }
            candidates.sort(Comparator.comparing(sp -> sp.getName().getString().toLowerCase()));
            totalItems = candidates.size();
            maxPage = Math.max(0, (totalItems - 1) / PAGE_SIZE);
            if (page > maxPage) page = maxPage;

            if (candidates.isEmpty()) {
                this.setSlot(22, new GuiElementBuilder(Items.PAPER)
                        .setName(Component.literal("추가할 수 있는 온라인 유저가 없습니다").withStyle(ChatFormatting.GRAY))
                        .addLoreLine(Component.literal("모든 접속자가 이미 등록되었거나 다른 접속자가 없습니다.").withStyle(ChatFormatting.DARK_GRAY))
                        .addLoreLine(Component.literal("오프라인 유저: /claim guest <닉네임> 또는 /claim allow <닉네임>")
                                .withStyle(ChatFormatting.AQUA)));
            } else {
                int start = page * PAGE_SIZE;
                int end = Math.min(candidates.size(), start + PAGE_SIZE);
                for (int i = start; i < end; i++) {
                    ServerPlayer target = candidates.get(i);
                    UUID targetUuid = target.getUUID();
                    String targetName = target.getName().getString();

                    GuiElementBuilder head = new GuiElementBuilder(Items.PLAYER_HEAD)
                            .setComponent(DataComponents.PROFILE, ResolvableProfile.createResolved(target.getGameProfile()))
                            .setName(Component.literal(targetName).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                            .addLoreLine(Component.literal("● 온라인").withStyle(ChatFormatting.GREEN))
                            .addLoreLine(Component.empty())
                            .addLoreLine(Component.literal("▶ 좌클릭: 손님 (Lv.2 — 구경만 가능)으로 추가").withStyle(ChatFormatting.YELLOW))
                            .addLoreLine(Component.literal("▶ 우클릭: 멤버 (Lv.3 — 전체 권한)으로 추가").withStyle(ChatFormatting.GREEN))
                            .setCallback(type -> {
                                if (!isNormalClick(type)) return;
                                ClaimAccessLevel chosen = (type == ClickType.MOUSE_RIGHT || type == ClickType.MOUSE_RIGHT_SHIFT)
                                        ? ClaimAccessLevel.MEMBER
                                        : ClaimAccessLevel.GUEST;
                                boolean added = claimService.setPlayerAccess(myUuid, targetUuid, targetName, chosen);
                                if (added) {
                                    SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.5f, chosen == ClaimAccessLevel.MEMBER ? 1.3f : 1.1f);
                                    player.sendSystemMessage(Component.literal("[영토] ")
                                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                                            .append(Component.literal(targetName + "님을 ").withStyle(ChatFormatting.WHITE))
                                            .append(Component.literal(chosen.shortLabel()).withStyle(chosen.color(), ChatFormatting.BOLD))
                                            .append(Component.literal("(으)로 등록했습니다.").withStyle(ChatFormatting.WHITE)));
                                    target.sendSystemMessage(Component.literal("[영토] ")
                                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                                            .append(Component.literal(player.getName().getString() + "님이 영토 ")
                                                    .withStyle(ChatFormatting.GRAY))
                                            .append(Component.literal(chosen.shortLabel()).withStyle(chosen.color(), ChatFormatting.BOLD))
                                            .append(Component.literal(" 권한을 부여했습니다.").withStyle(ChatFormatting.GRAY)));
                                }
                                refreshUi();
                            });
                    this.setSlot(9 + (i - start), head);
                }
            }
        }

        // Bottom bar: [45] Back to Map, [48] Prev, [49] Page info, [50] Next, [53] Close
        this.setSlot(45, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("◀ 영토 지도로 돌아가기").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new ClaimMapGui(player, claimService, movement, economy, config).open();
                }));

        if (page > 0) {
            this.setSlot(48, new GuiElementBuilder(Items.ARROW)
                    .setName(Component.literal("◀ 이전 페이지").withStyle(ChatFormatting.YELLOW))
                    .setCallback(() -> {
                        page--;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        refreshUi();
                    }));
        }

        this.setSlot(49, new GuiElementBuilder(Items.PAPER)
                .setName(Component.literal("페이지 " + (page + 1) + " / " + (maxPage + 1))
                        .withStyle(ChatFormatting.WHITE)));

        if (page < maxPage) {
            this.setSlot(50, new GuiElementBuilder(Items.ARROW)
                    .setName(Component.literal("다음 페이지 ▶").withStyle(ChatFormatting.YELLOW))
                    .setCallback(() -> {
                        page++;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        refreshUi();
                    }));
        }

        this.setSlot(53, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));
    }
}
