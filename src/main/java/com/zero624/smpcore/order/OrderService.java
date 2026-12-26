package com.zero624.smpcore.order;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Escrow-backed Buy Order (/order) service:
 * - Buyers escrow total_qty * unit_price upfront (+ 2% creation fee; 0% seller fee).
 * - Multiple sellers can partially fulfill an order and get paid instantly.
 * - Delivered items land safely in the buyer's persistent SQLite Claim Box (buy_order_claims),
 *   supporting offline delivery and smart partial claiming without ever dropping items.
 * - Creating a new order automatically broadcasts a clickable server-wide announcement.
 */
public class OrderService {
    public static final long MAX_TOTAL_ESCROW = 1_000_000_000_000L; // 1T G overflow guard

    public record BuyOrder(
            long id,
            UUID buyerUuid,
            String buyerName,
            String itemKey,
            String displayName,
            int totalQty,
            int filledQty,
            long unitPrice,
            long escrowRemaining,
            long createdAt
    ) {
        public int remainingQty() {
            return Math.max(0, totalQty - filledQty);
        }
    }

    public record ClaimEntry(
            long id,
            String itemKey,
            String displayName,
            int quantity
    ) {}

    public enum FulfillStatus {
        SUCCESS, NOT_FOUND, EXPIRED, OWN_ORDER, NO_MATCHING_ITEMS, ALREADY_COMPLETE, SELLER_BALANCE_OVERFLOW
    }

    public record FulfillResult(
            FulfillStatus status,
            int deliveredQty,
            long payoutGold,
            boolean completedOrder,
            String displayName,
            String buyerName
    ) {}

    public record ClaimResult(int claimedQty, int remainingQty, String displayName) {}

    public enum SortMode {
        NEWEST("최신순", "created_at DESC, id DESC"),
        TOTAL_DESC("총 보상 높은순", "escrow_remaining DESC, id DESC"),
        UNIT_DESC("개당 가격 높은순", "unit_price DESC, id DESC");

        private final String label;
        private final String orderBy;

        SortMode(String label, String orderBy) {
            this.label = label;
            this.orderBy = orderBy;
        }

        public String label() { return label; }
        public String orderBy() { return orderBy; }

        public SortMode next() {
            SortMode[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    private record OfflineDeliveryNotif(String sellerName, String displayName, int quantity, long totalPaid) {}

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;
    private final AtomicLong ordersVersion = new AtomicLong(0);

    public OrderService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
    }

    public long getOrdersVersion() {
        return ordersVersion.get();
    }

    public boolean isExpired(long createdAt) {
        if (config.orderExpiryHours <= 0) return false;
        long expirySecs = config.orderExpiryHours * 3600L;
        return Instant.now().getEpochSecond() - createdAt >= expirySecs;
    }

    public long getRemainingSeconds(long createdAt) {
        if (config.orderExpiryHours <= 0) return -1L;
        long expiryAt = createdAt + (config.orderExpiryHours * 3600L);
        return Math.max(0L, expiryAt - Instant.now().getEpochSecond());
    }

    public long computeCreationFee(long escrowTotal) {
        if (config.orderCreationFeeRate <= 0.0 && config.orderCreationFeeMin <= 0L) {
            return 0L;
        }
        return Math.max(config.orderCreationFeeMin, Math.round(escrowTotal * config.orderCreationFeeRate));
    }

    /**
     * Creates a new escrow-backed Buy Order and broadcasts a clickable server-wide announcement.
     * @return null on success, or a Korean error message on failure.
     */
    public String createOrder(ServerPlayer buyer, String itemKey, String displayName, int totalQty, long unitPrice) {
        if (buyer == null || itemKey == null || itemKey.isEmpty()) {
            return "유효한 아이템을 선택해주세요.";
        }
        if (!OrderItemHelper.isSpecialBookKey(itemKey) && !OrderItemHelper.isOrderableItem(OrderItemHelper.resolveItem(itemKey))) {
            return "구매 의뢰로 등록할 수 없는 아이템입니다.";
        }
        int maxQty = Math.max(1, config.orderMaxQuantity);
        if (totalQty <= 0 || totalQty > maxQty) {
            return "수량은 1 ~ " + String.format("%,d", maxQty) + "개 사이여야 합니다.";
        }
        if (unitPrice <= 0L) {
            return "개당 가격은 1G 이상이어야 합니다.";
        }

        long escrowTotal;
        long creationFee;
        long totalRequired;
        try {
            escrowTotal = Math.multiplyExact((long) totalQty, unitPrice);
            if (escrowTotal > MAX_TOTAL_ESCROW) {
                return "총 의뢰 금액은 최대 " + config.formatMoney(MAX_TOTAL_ESCROW) + " 이하로 설정해주세요.";
            }
            creationFee = computeCreationFee(escrowTotal);
            totalRequired = Math.addExact(escrowTotal, creationFee);
        } catch (ArithmeticException ex) {
            return "의뢰 금액이 너무 큽니다.";
        }

        String safeDisplay = (displayName != null && !displayName.isEmpty())
                ? displayName
                : OrderItemHelper.resolveDisplayName(itemKey);

        UUID buyerUuid = buyer.getUUID();
        String buyerName = buyer.getName().getString();
        long now = Instant.now().getEpochSecond();

        String err = db.executeInTransaction(conn -> {
            int activeCount = 0;
            try (PreparedStatement cnt = conn.prepareStatement("SELECT COUNT(*) FROM buy_orders WHERE buyer_uuid = ?")) {
                cnt.setString(1, buyerUuid.toString());
                try (ResultSet rs = cnt.executeQuery()) {
                    if (rs.next()) activeCount = rs.getInt(1);
                }
            }
            if (activeCount >= config.orderMaxActivePerPlayer) {
                return "동시 등록 가능한 구매 의뢰는 최대 " + config.orderMaxActivePerPlayer + "개입니다.";
            }

            if (!economy.withdrawInTx(conn, buyerUuid, buyerName, totalRequired,
                    "ORDER_CREATE:" + itemKey + "x" + totalQty + "(fee=" + creationFee + ")")) {
                return "잔액이 부족합니다! (예치금 " + config.formatMoney(escrowTotal)
                        + " + 등록 수수료 " + config.formatMoney(creationFee)
                        + " = 총 " + config.formatMoney(totalRequired) + ")";
            }

            try (PreparedStatement ins = conn.prepareStatement("""
                    INSERT INTO buy_orders (buyer_uuid, buyer_name, item_key, display_name, total_qty, filled_qty, unit_price, escrow_remaining, created_at)
                    VALUES (?, ?, ?, ?, ?, 0, ?, ?, ?)
                    """)) {
                ins.setString(1, buyerUuid.toString());
                ins.setString(2, buyerName);
                ins.setString(3, itemKey);
                ins.setString(4, safeDisplay);
                ins.setInt(5, totalQty);
                ins.setLong(6, unitPrice);
                ins.setLong(7, escrowTotal);
                ins.setLong(8, now);
                ins.executeUpdate();
            }
            db.runAfterCommit(ordersVersion::incrementAndGet);
            return null;
        });

        if (err != null) {
            return err;
        }

        // Server-wide clickable announcement
        MinecraftServer server = buyer.level().getServer();
        if (server != null) {
            Component openBtn = Component.literal("[/order 열기]")
                    .withStyle(style -> style
                            .withColor(ChatFormatting.GREEN)
                            .withBold(true)
                            .withClickEvent(new ClickEvent.RunCommand("/order"))
                            .withHoverEvent(new HoverEvent.ShowText(
                                    Component.literal("클릭하여 구매 의뢰 게시판을 엽니다"))));

            Component broadcast = Component.literal("★ [구매 의뢰] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(buyerName).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .append(Component.literal("님이 ").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(safeDisplay + " " + String.format("%,d", totalQty) + "개")
                            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .append(Component.literal("를 개당 ").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(config.formatMoney(unitPrice)).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .append(Component.literal(" (총 " + config.formatMoney(escrowTotal) + ")에 구매 의뢰했습니다! ")
                            .withStyle(ChatFormatting.GRAY))
                    .append(openBtn);
            server.getPlayerList().broadcastSystemMessage(broadcast, false);
        }

        return null;
    }

    public List<BuyOrder> getActiveOrders(SortMode sortMode) {
        String orderClause = (sortMode != null ? sortMode : SortMode.NEWEST).orderBy();
        long cutoff = config.orderExpiryHours > 0
                ? Instant.now().getEpochSecond() - (config.orderExpiryHours * 3600L)
                : 0L;
        return db.execute(conn -> {
            List<BuyOrder> list = new ArrayList<>();
            String sql = """
                    SELECT id, buyer_uuid, buyer_name, item_key, display_name, total_qty, filled_qty, unit_price, escrow_remaining, created_at
                    FROM buy_orders
                    WHERE filled_qty < total_qty
                    """ + (cutoff > 0L ? " AND created_at > ? " : "") + " ORDER BY " + orderClause;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                if (cutoff > 0L) {
                    ps.setLong(1, cutoff);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(readOrder(rs));
                    }
                }
            }
            return list;
        });
    }

    public List<BuyOrder> getBuyerOrders(UUID buyerUuid) {
        return db.execute(conn -> {
            List<BuyOrder> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT id, buyer_uuid, buyer_name, item_key, display_name, total_qty, filled_qty, unit_price, escrow_remaining, created_at
                    FROM buy_orders
                    WHERE buyer_uuid = ?
                    ORDER BY created_at DESC, id DESC
                    """)) {
                ps.setString(1, buyerUuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(readOrder(rs));
                    }
                }
            }
            return list;
        });
    }

    public int countActiveOrders() {
        long cutoff = config.orderExpiryHours > 0
                ? Instant.now().getEpochSecond() - (config.orderExpiryHours * 3600L)
                : 0L;
        return db.execute(conn -> {
            String sql = "SELECT COUNT(*) FROM buy_orders WHERE filled_qty < total_qty"
                    + (cutoff > 0L ? " AND created_at > ?" : "");
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                if (cutoff > 0L) ps.setLong(1, cutoff);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    public List<ClaimEntry> getClaimEntries(UUID ownerUuid) {
        return db.execute(conn -> {
            List<ClaimEntry> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT id, item_key, display_name, quantity
                    FROM buy_order_claims
                    WHERE owner_uuid = ? AND quantity > 0
                    ORDER BY updated_at DESC, id DESC
                    """)) {
                ps.setString(1, ownerUuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new ClaimEntry(
                                rs.getLong("id"),
                                rs.getString("item_key"),
                                rs.getString("display_name"),
                                rs.getInt("quantity")
                        ));
                    }
                }
            }
            return list;
        });
    }

    public int countClaimItemTypes(UUID ownerUuid) {
        return db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM buy_order_claims WHERE owner_uuid = ? AND quantity > 0")) {
                ps.setString(1, ownerUuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    /**
     * Partially or fully fulfills an active Buy Order using matching plain items from the seller's inventory.
     * Atomically pays seller and stores delivered items into the buyer's persistent Claim Box.
     */
    public FulfillResult fulfillOrder(ServerPlayer seller, long orderId, int maxQtyToDeliver) {
        if (seller == null || maxQtyToDeliver <= 0) {
            return new FulfillResult(FulfillStatus.NO_MATCHING_ITEMS, 0, 0L, false, "", "");
        }

        UUID sellerUuid = seller.getUUID();
        String sellerName = seller.getName().getString();
        long now = Instant.now().getEpochSecond();
        MinecraftServer server = seller.level().getServer();

        record TxOutcome(FulfillResult result, UUID buyerUuid, String itemKey) {}

        TxOutcome outcome = db.executeInTransaction(conn -> {
            BuyOrder order = null;
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT id, buyer_uuid, buyer_name, item_key, display_name, total_qty, filled_qty, unit_price, escrow_remaining, created_at
                    FROM buy_orders
                    WHERE id = ?
                    """)) {
                ps.setLong(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        order = readOrder(rs);
                    }
                }
            }
            if (order == null) {
                return new TxOutcome(new FulfillResult(FulfillStatus.NOT_FOUND, 0, 0L, false, "", ""), null, "");
            }
            if (order.buyerUuid().equals(sellerUuid)) {
                return new TxOutcome(new FulfillResult(FulfillStatus.OWN_ORDER, 0, 0L, false, order.displayName(), order.buyerName()), null, "");
            }
            if (isExpired(order.createdAt())) {
                return new TxOutcome(new FulfillResult(FulfillStatus.EXPIRED, 0, 0L, false, order.displayName(), order.buyerName()), null, "");
            }
            int remaining = order.remainingQty();
            if (remaining <= 0) {
                return new TxOutcome(new FulfillResult(FulfillStatus.ALREADY_COMPLETE, 0, 0L, false, order.displayName(), order.buyerName()), null, "");
            }

            int available = OrderItemHelper.countDeliverable(seller, order.itemKey());
            if (available <= 0) {
                return new TxOutcome(new FulfillResult(FulfillStatus.NO_MATCHING_ITEMS, 0, 0L, false, order.displayName(), order.buyerName()), null, "");
            }

            int deliverQty = Math.min(remaining, Math.min(available, maxQtyToDeliver));
            if (deliverQty <= 0) {
                return new TxOutcome(new FulfillResult(FulfillStatus.NO_MATCHING_ITEMS, 0, 0L, false, order.displayName(), order.buyerName()), null, "");
            }

            long payout = Math.min(order.escrowRemaining(), Math.multiplyExact((long) deliverQty, order.unitPrice()));
            int newFilled = order.filledQty() + deliverQty;
            long newEscrow = Math.max(0L, order.escrowRemaining() - payout);
            boolean completed = (newFilled >= order.totalQty());

            try {
                economy.depositInTx(conn, sellerUuid, sellerName, payout,
                        "ORDER_FILL:#" + orderId + ":" + order.itemKey() + "x" + deliverQty);
            } catch (ArithmeticException overflow) {
                return new TxOutcome(new FulfillResult(FulfillStatus.SELLER_BALANCE_OVERFLOW, 0, 0L, false, order.displayName(), order.buyerName()), null, "");
            }

            if (completed) {
                try (PreparedStatement del = conn.prepareStatement("DELETE FROM buy_orders WHERE id = ?")) {
                    del.setLong(1, orderId);
                    del.executeUpdate();
                }
            } else {
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE buy_orders SET filled_qty = ?, escrow_remaining = ? WHERE id = ?")) {
                    upd.setInt(1, newFilled);
                    upd.setLong(2, newEscrow);
                    upd.setLong(3, orderId);
                    upd.executeUpdate();
                }
            }

            // Deposit items into buyer's persistent SQLite Claim Box
            try (PreparedStatement claim = conn.prepareStatement("""
                    INSERT INTO buy_order_claims (owner_uuid, item_key, display_name, quantity, updated_at)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT(owner_uuid, item_key) DO UPDATE SET
                        quantity = buy_order_claims.quantity + excluded.quantity,
                        display_name = excluded.display_name,
                        updated_at = excluded.updated_at
                    """)) {
                claim.setString(1, order.buyerUuid().toString());
                claim.setString(2, order.itemKey());
                claim.setString(3, order.displayName());
                claim.setInt(4, deliverQty);
                claim.setLong(5, now);
                claim.executeUpdate();
            }

            // Record offline notification if buyer is not online right now
            ServerPlayer onlineBuyer = server != null ? server.getPlayerList().getPlayer(order.buyerUuid()) : null;
            if (onlineBuyer == null || onlineBuyer.isRemoved()) {
                try (PreparedStatement notif = conn.prepareStatement("""
                        INSERT INTO buy_order_notifications (buyer_uuid, seller_name, display_name, quantity, total_paid, created_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """)) {
                    notif.setString(1, order.buyerUuid().toString());
                    notif.setString(2, sellerName);
                    notif.setString(3, order.displayName());
                    notif.setInt(4, deliverQty);
                    notif.setLong(5, payout);
                    notif.setLong(6, now);
                    notif.executeUpdate();
                }
            }

            db.runAfterCommit(ordersVersion::incrementAndGet);
            return new TxOutcome(
                    new FulfillResult(FulfillStatus.SUCCESS, deliverQty, payout, completed, order.displayName(), order.buyerName()),
                    order.buyerUuid(),
                    order.itemKey()
            );
        });

        if (outcome.result().status() != FulfillStatus.SUCCESS) {
            return outcome.result();
        }

        // Remove exact delivered items AFTER SQLite commit succeeds
        OrderItemHelper.removeDeliverable(seller, outcome.itemKey(), outcome.result().deliveredQty());

        // Notify online buyer
        if (server != null && outcome.buyerUuid() != null) {
            ServerPlayer onlineBuyer = server.getPlayerList().getPlayer(outcome.buyerUuid());
            if (onlineBuyer != null && !onlineBuyer.isRemoved()) {
                Component claimLink = Component.literal("[/order 수령함]")
                        .withStyle(style -> style
                                .withColor(ChatFormatting.GREEN)
                                .withBold(true)
                                .withClickEvent(new ClickEvent.RunCommand("/order claim"))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 구매 의뢰 수령함을 엽니다"))));
                SoundHelper.play(onlineBuyer, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.3f);
                onlineBuyer.sendSystemMessage(Component.literal("✦ [구매 의뢰] ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal(sellerName + "님이 ").withStyle(ChatFormatting.WHITE))
                        .append(Component.literal(outcome.result().displayName() + " "
                                        + String.format("%,d", outcome.result().deliveredQty()) + "개")
                                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                        .append(Component.literal(outcome.result().completedOrder()
                                        ? "를 납품하여 의뢰가 완료되었습니다! "
                                        : "를 납품했습니다! ")
                                .withStyle(ChatFormatting.GREEN))
                        .append(claimLink));
            }
        }

        return outcome.result();
    }

    public static final long CANCEL_OVERFLOW = -2L;

    /**
     * Cancels an active or expired order owned by `buyer` and refunds remaining unfilled escrow Gold.
     * @return refunded Gold amount (>= 0), -1L if not found / not owned, or CANCEL_OVERFLOW (-2L) if buyer balance would overflow.
     */
    public long cancelOrder(ServerPlayer buyer, long orderId) {
        UUID buyerUuid = buyer.getUUID();
        String buyerName = buyer.getName().getString();
        try {
            return db.executeInTransaction(conn -> {
                long refund = -1L;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT buyer_uuid, escrow_remaining FROM buy_orders WHERE id = ?")) {
                    ps.setLong(1, orderId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) return -1L;
                        if (!buyerUuid.toString().equals(rs.getString("buyer_uuid"))) return -1L;
                        refund = Math.max(0L, rs.getLong("escrow_remaining"));
                    }
                }
                try (PreparedStatement del = conn.prepareStatement("DELETE FROM buy_orders WHERE id = ?")) {
                    del.setLong(1, orderId);
                    del.executeUpdate();
                }
                if (refund > 0L) {
                    economy.depositInTx(conn, buyerUuid, buyerName, refund, "ORDER_CANCEL_REFUND:#" + orderId);
                }
                db.runAfterCommit(ordersVersion::incrementAndGet);
                return refund;
            });
        } catch (ArithmeticException e) {
            return CANCEL_OVERFLOW;
        }
    }

    /**
     * Claims as many items of `itemKey` as fit in the player's inventory without dropping anything.
     */
    public ClaimResult claimItem(ServerPlayer player, String itemKey) {
        int capacity = OrderItemHelper.computeInventoryCapacity(player, itemKey);
        UUID ownerUuid = player.getUUID();

        ClaimResult res = db.executeInTransaction(conn -> {
            int stored = 0;
            String display = OrderItemHelper.resolveDisplayName(itemKey);
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT display_name, quantity FROM buy_order_claims WHERE owner_uuid = ? AND item_key = ?")) {
                ps.setString(1, ownerUuid.toString());
                ps.setString(2, itemKey);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return new ClaimResult(0, 0, display);
                    }
                    display = rs.getString("display_name");
                    stored = rs.getInt("quantity");
                }
            }
            if (stored <= 0 || capacity <= 0) {
                return new ClaimResult(0, stored, display);
            }
            int take = Math.min(stored, capacity);
            int left = stored - take;
            if (left <= 0) {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM buy_order_claims WHERE owner_uuid = ? AND item_key = ?")) {
                    del.setString(1, ownerUuid.toString());
                    del.setString(2, itemKey);
                    del.executeUpdate();
                }
            } else {
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE buy_order_claims SET quantity = ? WHERE owner_uuid = ? AND item_key = ?")) {
                    upd.setInt(1, left);
                    upd.setString(2, ownerUuid.toString());
                    upd.setString(3, itemKey);
                    upd.executeUpdate();
                }
            }
            return new ClaimResult(take, left, display);
        });

        if (res.claimedQty() > 0) {
            OrderItemHelper.insertIntoInventory(player, itemKey, res.claimedQty());
        }
        return res;
    }

    public int claimAllFitting(ServerPlayer player) {
        List<ClaimEntry> entries = getClaimEntries(player.getUUID());
        int totalClaimed = 0;
        for (ClaimEntry e : entries) {
            ClaimResult r = claimItem(player, e.itemKey());
            totalClaimed += r.claimedQty();
        }
        return totalClaimed;
    }

    /**
     * Delivers offline fill summaries and unclaimed Claim Box reminders when a player joins.
     */
    public void notifyPlayerOnJoin(ServerPlayer player) {
        if (player == null) return;
        UUID uuid = player.getUUID();

        List<OfflineDeliveryNotif> notifs = db.executeInTransaction(conn -> {
            List<OfflineDeliveryNotif> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT seller_name, display_name, quantity, total_paid
                    FROM buy_order_notifications
                    WHERE buyer_uuid = ?
                    ORDER BY id ASC
                    """)) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new OfflineDeliveryNotif(
                                rs.getString("seller_name"),
                                rs.getString("display_name"),
                                rs.getInt("quantity"),
                                rs.getLong("total_paid")
                        ));
                    }
                }
            }
            if (!list.isEmpty()) {
                try (PreparedStatement del = conn.prepareStatement("DELETE FROM buy_order_notifications WHERE buyer_uuid = ?")) {
                    del.setString(1, uuid.toString());
                    del.executeUpdate();
                }
            }
            return list;
        });

        int unclaimedTypes = countClaimItemTypes(uuid);
        if (notifs.isEmpty() && unclaimedTypes <= 0) {
            return;
        }

        Component claimBtn = Component.literal("[/order 수령함 열기]")
                .withStyle(style -> style
                        .withColor(ChatFormatting.GREEN)
                        .withBold(true)
                        .withClickEvent(new ClickEvent.RunCommand("/order claim"))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 구매 의뢰 수령함을 엽니다"))));

        if (!notifs.isEmpty()) {
            int totalItems = 0;
            for (OfflineDeliveryNotif n : notifs) totalItems += n.quantity();
            player.sendSystemMessage(Component.literal("✦ [구매 의뢰] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("오프라인 동안 구매 의뢰 납품 " + notifs.size() + "건 (총 "
                            + String.format("%,d", totalItems) + "개)이 도착했습니다! ").withStyle(ChatFormatting.WHITE))
                    .append(claimBtn));
            int limit = Math.min(5, notifs.size());
            for (int i = 0; i < limit; i++) {
                OfflineDeliveryNotif n = notifs.get(i);
                player.sendSystemMessage(Component.literal("  • " + n.displayName() + " " + String.format("%,d", n.quantity())
                                + "개 ← " + n.sellerName() + " (" + config.formatMoney(n.totalPaid()) + ")")
                        .withStyle(ChatFormatting.GRAY));
            }
            if (notifs.size() > limit) {
                player.sendSystemMessage(Component.literal("  … 외 " + (notifs.size() - limit) + "건")
                        .withStyle(ChatFormatting.DARK_GRAY));
            }
        } else {
            player.sendSystemMessage(Component.literal("✦ [구매 의뢰] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("수령함에 미수령 아이템 " + unclaimedTypes + "종이 보관되어 있습니다! ")
                            .withStyle(ChatFormatting.YELLOW))
                    .append(claimBtn));
        }
        SoundHelper.play(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.55f, 1.35f);
    }

    private static BuyOrder readOrder(ResultSet rs) throws java.sql.SQLException {
        return new BuyOrder(
                rs.getLong("id"),
                UUID.fromString(rs.getString("buyer_uuid")),
                rs.getString("buyer_name"),
                rs.getString("item_key"),
                rs.getString("display_name"),
                rs.getInt("total_qty"),
                rs.getInt("filled_qty"),
                rs.getLong("unit_price"),
                rs.getLong("escrow_remaining"),
                rs.getLong("created_at")
        );
    }
}
