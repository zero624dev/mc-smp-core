package com.zero624.smpcore.claim;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.menu.MainMenuGui;
import com.zero624.smpcore.util.SoundHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.Map;
import java.util.UUID;

public class ClaimMapGui extends SimpleGui {
    private static final long CONFIRM_DEBOUNCE_MS = 350L;
    private static final int MAP_ROWS = 5;
    private static final int MAP_COLS = 9;
    private static final int CENTER_ROW = 2;
    private static final int CENTER_COL = 4;

    private final ClaimService claimService;
    private final ClaimMovementHandler movement;
    private final EconomyService economy;
    private final SmpConfig config;

    private boolean titleInitialized = false;
    private long unclaimAllArmedAtMs = 0L;
    private long unclaimAllConfirmUntilMs = 0L;
    private int tickCounter = 0;

    public ClaimMapGui(
            ServerPlayer player,
            ClaimService claimService,
            ClaimMovementHandler movement,
            EconomyService economy,
            SmpConfig config
    ) {
        super(MenuType.GENERIC_9x6, player, false);
        this.claimService = claimService;
        this.movement = movement;
        this.economy = economy;
        this.config = config;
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

    @Override
    public void onTick() {
        tickCounter++;
        if (unclaimAllConfirmUntilMs > 0L && System.currentTimeMillis() > unclaimAllConfirmUntilMs) {
            unclaimAllConfirmUntilMs = 0L;
            unclaimAllArmedAtMs = 0L;
            updateUnclaimAllSlot();
        }
        if (tickCounter % 20 == 0) {
            updateBorderToggleSlot();
        }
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
            this.setTitle(Component.literal("영토 관리 지도 (/claim)")
                    .withStyle(ChatFormatting.DARK_GREEN, ChatFormatting.BOLD));
        }

        for (int i = 0; i < 54; i++) {
            this.clearSlot(i);
        }

        String dim = player.level().dimension().identifier().toString();
        String dimLabel = ClaimService.formatDimensionName(dim);
        int centerCx = player.blockPosition().getX() >> 4;
        int centerCz = player.blockPosition().getZ() >> 4;
        UUID myUuid = player.getUUID();
        long price = claimService.getClaimPrice();
        int refundPct = (int) Math.round(Math.max(0.0, Math.min(1.0, config.claimRefundRate)) * 100.0);

        Direction facing = player.getDirection();
        String facingLabel = switch (facing) {
            case NORTH -> "북쪽 ▲";
            case SOUTH -> "남쪽 ▼";
            case EAST -> "동쪽 ►";
            case WEST -> "서쪽 ◄";
            default -> "북쪽 ▲";
        };

        // Render 5x9 chunk grid (North = Up, East = Right)
        for (int row = 0; row < MAP_ROWS; row++) {
            int dz = row - CENTER_ROW;
            for (int col = 0; col < MAP_COLS; col++) {
                int dx = col - CENTER_COL;
                int slot = row * 9 + col;
                int cx = centerCx + dx;
                int cz = centerCz + dz;
                boolean isCenter = (dx == 0 && dz == 0);

                ClaimService.ChunkClaim claim = claimService.getClaim(dim, cx, cz);
                boolean isOwn = claim != null && claim.ownerUuid().equals(myUuid);
                ClaimAccessLevel access = (claim != null) ? claimService.getAccessLevel(claim, myUuid) : ClaimAccessLevel.MEMBER;
                boolean isMember = claim != null && !isOwn && access == ClaimAccessLevel.MEMBER;
                boolean isGuest = claim != null && !isOwn && access == ClaimAccessLevel.GUEST;
                boolean isBlocked = claim != null && !isOwn && access == ClaimAccessLevel.BLOCKED;

                Item icon;
                if (isCenter) {
                    icon = Items.COMPASS;
                } else if (isOwn) {
                    icon = Items.STAINED_GLASS.lime();
                } else if (isMember) {
                    icon = Items.STAINED_GLASS.lightBlue();
                } else if (isGuest) {
                    icon = Items.STAINED_GLASS.yellow();
                } else if (isBlocked) {
                    icon = Items.STAINED_GLASS.red();
                } else {
                    icon = Items.STAINED_GLASS_PANE.lightGray();
                }

                GuiElementBuilder tile = new GuiElementBuilder(icon);
                if (isCenter) {
                    tile.glow();
                }

                String coordText = String.format("청크 (%d, %d)", cx, cz);
                if (isCenter) {
                    tile.setName(Component.literal("★ 현재 위치 — " + coordText)
                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
                    tile.addLoreLine(Component.literal("차원: " + dimLabel + " | 방향: " + facingLabel)
                            .withStyle(ChatFormatting.AQUA));
                } else if (isOwn) {
                    tile.setName(Component.literal("내 영토 — " + coordText)
                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
                } else if (isMember) {
                    tile.setName(Component.literal(claim.ownerName() + "님의 영토 (멤버)")
                            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
                } else if (isGuest) {
                    tile.setName(Component.literal(claim.ownerName() + "님의 영토 (손님)")
                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
                } else if (isBlocked) {
                    tile.setName(Component.literal(claim.ownerName() + "님의 영토 (출입 불가)")
                            .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
                } else {
                    tile.setName(Component.literal("야생 구역 — " + coordText)
                            .withStyle(ChatFormatting.WHITE));
                }

                // Block range info
                int minX = cx << 4;
                int minZ = cz << 4;
                tile.addLoreLine(Component.literal(String.format("좌표: X %d~%d, Z %d~%d",
                        minX, minX + 15, minZ, minZ + 15)).withStyle(ChatFormatting.DARK_GRAY));

                if (claim == null) {
                    tile.addLoreLine(Component.literal("상태: 미점령 (야생)").withStyle(ChatFormatting.GRAY));
                    tile.addLoreLine(Component.empty());
                    tile.addLoreLine(Component.literal("▶ 좌클릭: 영토 점령 (-" + config.formatMoney(price) + ")")
                            .withStyle(ChatFormatting.GREEN));
                } else if (isOwn) {
                    long refund = claimService.computeRefundFor(claim);
                    tile.addLoreLine(Component.literal("소유자: 나 (" + claim.ownerName() + ")").withStyle(ChatFormatting.GREEN));
                    tile.addLoreLine(Component.empty());
                    tile.addLoreLine(Component.literal("▶ Shift + 우클릭: 영토 해제 (+" + config.formatMoney(refund) + ", " + refundPct + "% 환급)")
                            .withStyle(ChatFormatting.YELLOW));
                } else if (isMember) {
                    tile.addLoreLine(Component.literal("소유자: " + claim.ownerName()).withStyle(ChatFormatting.AQUA));
                    tile.addLoreLine(Component.literal("권한: 멤버 (Lv.3 — 자유 출입·상호작용 가능)")
                            .withStyle(ChatFormatting.GREEN));
                } else if (isGuest) {
                    tile.addLoreLine(Component.literal("소유자: " + claim.ownerName()).withStyle(ChatFormatting.YELLOW));
                    tile.addLoreLine(Component.literal("권한: 손님 (Lv.2 — 출입·문 열기 가능, 상호작용 불가)")
                            .withStyle(ChatFormatting.YELLOW));
                } else {
                    tile.addLoreLine(Component.literal("소유자: " + claim.ownerName()).withStyle(ChatFormatting.RED));
                    tile.addLoreLine(Component.literal("권한: 차단 (Lv.1 — 출입 불가)").withStyle(ChatFormatting.RED));
                }

                final int targetCx = cx;
                final int targetCz = cz;
                tile.setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    handleMapTileClick(dim, targetCx, targetCz, type);
                });
                this.setSlot(slot, tile);
            }
        }

        // Bottom toolbar (Row 5: slots 45..53)
        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.black())
                .setName(Component.empty());
        for (int i = 45; i < 54; i++) {
            this.setSlot(i, filler);
        }

        // [45] Back to /menu
        this.setSlot(45, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("◀ 통합 메뉴로 돌아가기").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("/menu 메인 허브로 이동").withStyle(ChatFormatting.GRAY))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    MainMenuGui.openFor(player);
                }));

        // [46] Claim Summary & Balance
        int ownedTotal = claimService.getOwnedChunkCount(myUuid);
        Map<String, Integer> byDim = claimService.getOwnedCountsByDimension(myUuid);
        long balance = economy.getBalance(myUuid);
        GuiElementBuilder infoBtn = new GuiElementBuilder(Items.BOOK)
                .setName(Component.literal("내 영토 현황").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("보유 골드: " + config.formatMoney(balance)).withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("총 보유 영토: " + ownedTotal + "청크"
                        + (config.claimMaxChunksPerPlayer > 0 ? " / " + config.claimMaxChunksPerPlayer + "청크" : " (제한 없음)"))
                        .withStyle(ChatFormatting.GREEN));
        if (!byDim.isEmpty()) {
            for (Map.Entry<String, Integer> entry : byDim.entrySet()) {
                infoBtn.addLoreLine(Component.literal("  • " + ClaimService.formatDimensionName(entry.getKey())
                        + ": " + entry.getValue() + "청크").withStyle(ChatFormatting.GRAY));
            }
        }
        infoBtn.addLoreLine(Component.empty());
        infoBtn.addLoreLine(Component.literal("청크 점령 비용: " + config.formatMoney(price)).withStyle(ChatFormatting.AQUA));
        infoBtn.addLoreLine(Component.literal("해제 시 환급률: " + refundPct + "%").withStyle(ChatFormatting.GRAY));
        this.setSlot(46, infoBtn);

        // [47] Border Preview Toggle
        updateBorderToggleSlot();

        // [48] Allowed Players Management (Guest & Member)
        int memberCount = claimService.countByLevel(myUuid, ClaimAccessLevel.MEMBER);
        int guestCount = claimService.countByLevel(myUuid, ClaimAccessLevel.GUEST);
        GuiElementBuilder allowBtn = new GuiElementBuilder(Items.PLAYER_HEAD)
                .setComponent(DataComponents.PROFILE, ResolvableProfile.createResolved(player.getGameProfile()))
                .setName(Component.literal("출입 권한 관리 (손님 / 멤버)").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("멤버(Lv.3): " + memberCount + "명 | 손님(Lv.2): " + guestCount + "명")
                        .withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("• 손님(Lv.2): 입장·구경·문 열기 가능 (블록/상자/거래 불가)")
                        .withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("• 멤버(Lv.3): 모든 상호작용 자유롭게 가능")
                        .withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("▶ 클릭하여 권한 관리 및 온라인 유저 추가").withStyle(ChatFormatting.GREEN))
                .setCallback(() -> {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    new ClaimAllowGui(player, claimService, movement, economy, config, false).open();
                });
        this.setSlot(48, allowBtn);

        // [49] Public Access Toggle (Private Lv.1 vs Public Guest Lv.2)
        boolean isPublic = claimService.isPublicAccess(myUuid);
        GuiElementBuilder publicBtn = new GuiElementBuilder(isPublic ? Items.OAK_DOOR : Items.IRON_DOOR)
                .setName(Component.literal("전체 출입 설정: ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal(isPublic ? "전체 손님 허용 (Lv.2)" : "비공개 (Lv.1 차단)")
                                .withStyle(isPublic ? ChatFormatting.YELLOW : ChatFormatting.RED, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal(isPublic
                        ? "모든 유저가 '손님(Lv.2)'으로 입장·구경할 수 있습니다."
                        : "권한 목록에 없는 유저는 내 영토에 들어올 수 없습니다.").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("손님은 문/울타리문만 열 수 있으며 블록·상자·거래·이름표 몹은 보호됩니다.")
                        .withStyle(ChatFormatting.DARK_GRAY))
                .addLoreLine(Component.literal(isPublic ? "▶ 클릭하여 비공개(Lv.1)로 전환" : "▶ 클릭하여 전체 손님 허용(Lv.2)으로 전환")
                        .withStyle(isPublic ? ChatFormatting.RED : ChatFormatting.GREEN))
                .setCallback(() -> {
                    boolean nowPublic = claimService.togglePublicAccess(myUuid);
                    if (!nowPublic && player.level().getServer() != null) {
                        movement.ejectUnauthorizedForOwner(player.level().getServer(), myUuid);
                    }
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowPublic ? 1.2f : 0.8f);
                    player.sendSystemMessage(Component.literal("[영토] ")
                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                            .append(Component.literal(nowPublic
                                    ? "내 영토를 '전체 손님 허용 (Lv.2)' 상태로 전환했습니다."
                                    : "내 영토를 '비공개 (Lv.1 차단)' 상태로 전환했습니다.")
                                    .withStyle(nowPublic ? ChatFormatting.YELLOW : ChatFormatting.RED)));
                    refreshUi();
                });
        if (isPublic) publicBtn.glow();
        this.setSlot(49, publicBtn);

        // [50] Legend & Help
        this.setSlot(50, new GuiElementBuilder(Items.PAPER)
                .setName(Component.literal("지도 범례 & 권한 안내").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("지도 위쪽 = 북쪽 (North ▲)").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("■ 연두색: 내 영토").withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal("■ 하늘색: 멤버 영토 (Lv.3 전체 권한)").withStyle(ChatFormatting.AQUA))
                .addLoreLine(Component.literal("■ 노란색: 손님 영토 (Lv.2 구경 전용)").withStyle(ChatFormatting.YELLOW))
                .addLoreLine(Component.literal("■ 빨간색: 출입 불가 영토 (Lv.1 차단)").withStyle(ChatFormatting.RED))
                .addLoreLine(Component.literal("□ 밝은 회색: 미점령 야생 구역").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.empty())
                .addLoreLine(Component.literal("• 좌클릭: 야생 청크 점령 / Shift+우클릭: 내 청크 해제").withStyle(ChatFormatting.WHITE))
                .addLoreLine(Component.literal("• 겉날개 비행 중에는 통과 가능 (착륙 시 즉시 퇴장)").withStyle(ChatFormatting.DARK_AQUA)));

        // [52] Unclaim All (2-click confirm)
        updateUnclaimAllSlot();

        // [53] Close
        this.setSlot(53, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));
    }

    private void updateBorderToggleSlot() {
        boolean active = movement.isBorderPreviewActive(player);
        GuiElementBuilder btn = new GuiElementBuilder(active ? Items.GLOWSTONE_DUST : Items.SPYGLASS)
                .setName(Component.literal("경계선 미리보기: ")
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
                        .append(Component.literal(active ? "ON" : "OFF")
                                .withStyle(active ? ChatFormatting.GREEN : ChatFormatting.GRAY, ChatFormatting.BOLD)))
                .addLoreLine(Component.literal("내 화면에만 주변 청크 경계선을 파티클로 표시합니다. (60초)")
                        .withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("초록: 내 영토 | 하늘: 멤버 | 주황: 손님 | 빨강: 타인 | 노랑: 현재 야생")
                        .withStyle(ChatFormatting.DARK_GRAY))
                .addLoreLine(Component.literal(active ? "▶ 클릭하여 끄기 (OFF)" : "▶ 클릭하여 켜기 (ON)")
                        .withStyle(active ? ChatFormatting.RED : ChatFormatting.GREEN))
                .setCallback(() -> {
                    boolean nowOn = movement.toggleBorderPreview(player);
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, nowOn ? 1.25f : 0.8f);
                    player.sendSystemMessage(Component.literal("[영토] ")
                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                            .append(Component.literal(nowOn
                                    ? "청크 경계선 미리보기를 켰습니다. (60초간 내 화면에만 표시)"
                                    : "청크 경계선 미리보기를 껐습니다.")
                                    .withStyle(nowOn ? ChatFormatting.YELLOW : ChatFormatting.GRAY)));
                    updateBorderToggleSlot();
                });
        if (active) btn.glow();
        this.setSlot(47, btn);
    }

    private void updateUnclaimAllSlot() {
        UUID myUuid = player.getUUID();
        int count = claimService.getOwnedChunkCount(myUuid);
        long estRefund = claimService.estimateTotalRefund(myUuid);
        boolean confirming = unclaimAllConfirmUntilMs > System.currentTimeMillis();

        GuiElementBuilder btn = new GuiElementBuilder(confirming ? Items.CONCRETE.red() : Items.TNT)
                .setName(Component.literal(confirming ? "⚠ 한 번 더 클릭하여 전체 해제 확정!" : "내 영토 전체 해제")
                        .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        if (count <= 0) {
            btn.addLoreLine(Component.literal("현재 보유 중인 영토가 없습니다.").withStyle(ChatFormatting.GRAY));
        } else if (confirming) {
            btn.addLoreLine(Component.literal("해제 대상: 모든 차원 총 " + count + "청크")
                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
            btn.addLoreLine(Component.literal("예상 환급액: +" + config.formatMoney(estRefund))
                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
            btn.addLoreLine(Component.literal("5초 안에 한 번 더 클릭하면 즉시 해제됩니다!").withStyle(ChatFormatting.RED));
            btn.glow();
        } else {
            btn.addLoreLine(Component.literal("보유 중인 모든 영토(" + count + "청크)를 한 번에 해제합니다.")
                    .withStyle(ChatFormatting.GRAY));
            btn.addLoreLine(Component.literal("예상 환급액: +" + config.formatMoney(estRefund))
                    .withStyle(ChatFormatting.YELLOW));
            btn.addLoreLine(Component.literal("▶ 2회 클릭 확인").withStyle(ChatFormatting.RED));
        }

        btn.setCallback(type -> {
            if (!isNormalClick(type)) return;
            if (claimService.getOwnedChunkCount(myUuid) <= 0) {
                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                return;
            }
            long now = System.currentTimeMillis();
            if (unclaimAllConfirmUntilMs <= now) {
                unclaimAllArmedAtMs = now;
                unclaimAllConfirmUntilMs = now + 5000L;
                SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
                updateUnclaimAllSlot();
                return;
            }
            if (now - unclaimAllArmedAtMs < CONFIRM_DEBOUNCE_MS) {
                return;
            }
            unclaimAllConfirmUntilMs = 0L;
            unclaimAllArmedAtMs = 0L;

            ClaimService.UnclaimAllResult res = claimService.unclaimAll(player);
            if (res.removedCount() > 0) {
                SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.0f);
                player.sendSystemMessage(Component.literal("[영토] ")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                        .append(Component.literal("모든 영토 " + res.removedCount() + "청크를 해제했습니다. ")
                                .withStyle(ChatFormatting.WHITE))
                        .append(Component.literal("환급: +" + config.formatMoney(res.totalRefund()))
                                .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)));
            }
            refreshUi();
        });
        this.setSlot(52, btn);
    }

    private void handleMapTileClick(String dim, int cx, int cz, ClickType type) {
        ClaimService.ChunkClaim existing = claimService.getClaim(dim, cx, cz);
        UUID myUuid = player.getUUID();

        // Unclaimed -> Left-click to claim
        if (existing == null) {
            if (type != ClickType.MOUSE_LEFT && type != ClickType.MOUSE_LEFT_SHIFT) {
                return;
            }
            ClaimService.ClaimActionResult res = claimService.claimChunk(player, dim, cx, cz);
            switch (res.status()) {
                case SUCCESS -> {
                    SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.55f, 1.3f);
                    player.sendSystemMessage(Component.literal("[영토] ")
                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                            .append(Component.literal(String.format("청크 (%d, %d) 점령 완료! ", cx, cz))
                                    .withStyle(ChatFormatting.WHITE))
                            .append(Component.literal("-" + config.formatMoney(-res.goldDelta()))
                                    .withStyle(ChatFormatting.YELLOW)));
                    if (player.level().getServer() != null) {
                        movement.ejectUnauthorizedInChunk(player.level().getServer(), dim, cx, cz);
                    }
                    movement.enableBriefBorderPreview(player);
                    refreshUi();
                }
                case INSUFFICIENT_FUNDS -> {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                    player.sendSystemMessage(Component.literal("[영토] 골드가 부족합니다! (필요: "
                            + config.formatMoney(claimService.getClaimPrice()) + ")")
                            .withStyle(ChatFormatting.RED));
                }
                case LIMIT_REACHED -> {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                    player.sendSystemMessage(Component.literal("[영토] 최대 보유 가능 청크 수("
                            + config.claimMaxChunksPerPlayer + "개)에 도달했습니다.")
                            .withStyle(ChatFormatting.RED));
                }
                case DISABLED -> {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                    player.sendSystemMessage(Component.literal("[영토] 현재 영토 점령 기능이 비활성화되어 있습니다.")
                            .withStyle(ChatFormatting.RED));
                }
                default -> {
                    SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
                    refreshUi();
                }
            }
            return;
        }

        // Own chunk -> Shift + Right-click to unclaim
        if (existing.ownerUuid().equals(myUuid)) {
            if (type == ClickType.MOUSE_RIGHT_SHIFT) {
                ClaimService.ClaimActionResult res = claimService.unclaimChunk(player, dim, cx, cz);
                if (res.status() == ClaimService.ClaimActionStatus.SUCCESS) {
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.7f, 0.85f);
                    player.sendSystemMessage(Component.literal("[영토] ")
                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                            .append(Component.literal(String.format("청크 (%d, %d) 점령 해제! ", cx, cz))
                                    .withStyle(ChatFormatting.WHITE))
                            .append(Component.literal("환급: +" + config.formatMoney(res.goldDelta()))
                                    .withStyle(ChatFormatting.YELLOW)));
                    refreshUi();
                }
            } else {
                SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, 0.9f);
                player.sendSystemMessage(Component.literal("[영토] 실수 방지를 위해 내 청크는 Shift + 우클릭으로 해제할 수 있습니다.")
                        .withStyle(ChatFormatting.GRAY));
            }
            return;
        }

        // Other player's chunk
        SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.5f, 1.0f);
        player.sendSystemMessage(Component.literal("[영토] 이미 " + existing.ownerName() + "님이 점령한 구역입니다.")
                .withStyle(ChatFormatting.RED));
    }
}
