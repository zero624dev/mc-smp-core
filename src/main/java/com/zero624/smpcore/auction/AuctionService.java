package com.zero624.smpcore.auction;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.item.SpecialItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public class AuctionService {
    public record AuctionListing(
            long id,
            UUID sellerUuid,
            String sellerName,
            long price,
            ItemStack item,
            long createdAt
    ) {}

    public static final long MAX_LISTING_PRICE = 1_000_000_000_000L; // 1T G cap to prevent overflow abuse

    public enum BuyStatus { SUCCESS, NOT_FOUND, EXPIRED, OWN_ITEM, INSUFFICIENT_FUNDS, SELLER_BALANCE_OVERFLOW }
    public record BuyResult(BuyStatus status, AuctionListing listing, long feeBurned) {}

    public enum SortMode {
        NEWEST("최신순", "created_at DESC, id DESC"),
        PRICE_ASC("낮은 가격순", "price ASC, id DESC"),
        PRICE_DESC("높은 가격순", "price DESC, id DESC");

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

    private record OfflineSaleNotif(String buyerName, String itemName, long netAmount, long fee) {}

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;
    private final AtomicLong listingsVersion = new AtomicLong(0);

    public AuctionService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
    }

    public long getListingsVersion() {
        return listingsVersion.get();
    }

    public boolean isExpired(long createdAt) {
        if (config.auctionExpiryHours <= 0) return false;
        long expirySecs = config.auctionExpiryHours * 3600L;
        return Instant.now().getEpochSecond() - createdAt >= expirySecs;
    }

    public long getRemainingSeconds(long createdAt) {
        if (config.auctionExpiryHours <= 0) return -1L;
        long expiryAt = createdAt + (config.auctionExpiryHours * 3600L);
        return Math.max(0L, expiryAt - Instant.now().getEpochSecond());
    }

    public String listHeldItem(ServerPlayer seller, long price) {
        ItemStack held = seller.getMainHandItem();
        if (held.isEmpty()) {
            return "등록할 아이템을 주 손에 들어주세요.";
        }
        String err = listItemStack(seller, held.copy(), price);
        if (err == null) {
            seller.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        return err;
    }

    public long computeListingFee(long price) {
        if (config.auctionListingFeeRate <= 0.0 && config.auctionListingFeeMin <= 0L) {
            return 0L;
        }
        return Math.max(config.auctionListingFeeMin, Math.round(price * config.auctionListingFeeRate));
    }

    public String listItemStack(ServerPlayer seller, ItemStack stack, long price) {
        if (price <= 0) {
            return "가격은 1G 이상이어야 합니다.";
        }
        if (price > MAX_LISTING_PRICE) {
            return "최대 등록 가격은 " + config.formatMoney(MAX_LISTING_PRICE) + "입니다.";
        }
        if (stack.isEmpty()) {
            return "등록할 아이템을 슬롯에 넣어주세요.";
        }
        if (com.zero624.smpcore.challenge.ChallengeService.isBombTag(stack)) {
            return "챌린지 폭탄 아이템은 거래소에 등록할 수 없습니다.";
        }

        String encoded;
        try {
            encoded = encodeStack(stack.copy(), seller.level().registryAccess());
        } catch (Exception e) {
            SmpCoreMod.LOGGER.error("Failed to serialize ItemStack for auction", e);
            return "아이템 직렬화에 실패했습니다.";
        }

        long listingFee = computeListingFee(price);

        // Single atomic transaction: check count + withdraw listing fee + insert listing
        String err = db.executeInTransaction(conn -> {
            int currentCount = 0;
            try (PreparedStatement cnt = conn.prepareStatement("SELECT COUNT(*) FROM auction_listings WHERE seller_uuid = ?")) {
                cnt.setString(1, seller.getUUID().toString());
                try (ResultSet rs = cnt.executeQuery()) {
                    if (rs.next()) currentCount = rs.getInt(1);
                }
            }
            if (currentCount >= config.auctionMaxListingsPerPlayer) {
                return "최대 " + config.auctionMaxListingsPerPlayer + "개까지만 동시에 등록할 수 있습니다.";
            }

            if (listingFee > 0) {
                boolean paid = economy.withdrawInTx(
                        conn, seller.getUUID(), seller.getName().getString(), listingFee,
                        "AH_LISTING_FEE:price=" + price
                );
                if (!paid) {
                    return "등록 수수료가 부족합니다. (필요: " + config.formatMoney(listingFee) + ")";
                }
            }

            long now = Instant.now().getEpochSecond();
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO auction_listings (seller_uuid, seller_name, price, item_nbt, created_at)
                    VALUES (?, ?, ?, ?, ?)
                    """)) {
                ps.setString(1, seller.getUUID().toString());
                ps.setString(2, seller.getName().getString());
                ps.setLong(3, price);
                ps.setString(4, encoded);
                ps.setLong(5, now);
                ps.executeUpdate();
            }
            return null;
        });

        if (err == null) {
            listingsVersion.incrementAndGet();
        }
        return err;
    }

    public BuyResult buyListing(ServerPlayer buyer, long listingId) {
        RegistryAccess registries = buyer.level().registryAccess();

        // Single atomic transaction: load + validate + withdraw buyer + delete listing + deposit seller
        BuyResult result;
        try {
            result = db.executeInTransaction(conn -> {
                AuctionListing listing = null;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT id, seller_uuid, seller_name, price, item_nbt, created_at FROM auction_listings WHERE id = ?")) {
                    ps.setLong(1, listingId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            ItemStack decoded = decodeStack(rs.getString("item_nbt"), registries);
                            if (!decoded.isEmpty()) {
                                listing = new AuctionListing(
                                        rs.getLong("id"),
                                        UUID.fromString(rs.getString("seller_uuid")),
                                        rs.getString("seller_name"),
                                        rs.getLong("price"),
                                        decoded,
                                        rs.getLong("created_at")
                                );
                            }
                        }
                    }
                } catch (Exception e) {
                    SmpCoreMod.LOGGER.warn("Failed to decode auction listing #{} during buy", listingId, e);
                    return new BuyResult(BuyStatus.NOT_FOUND, null, 0L);
                }

                if (listing == null) {
                    return new BuyResult(BuyStatus.NOT_FOUND, null, 0L);
                }
                if (listing.sellerUuid().equals(buyer.getUUID())) {
                    return new BuyResult(BuyStatus.OWN_ITEM, listing, 0L);
                }
                if (isExpired(listing.createdAt())) {
                    return new BuyResult(BuyStatus.EXPIRED, listing, 0L);
                }

                boolean paid = economy.withdrawInTx(
                        conn, buyer.getUUID(), buyer.getName().getString(), listing.price(),
                        "AH_BUY:#" + listing.id() + ":from=" + listing.sellerName()
                );
                if (!paid) {
                    return new BuyResult(BuyStatus.INSUFFICIENT_FUNDS, listing, 0L);
                }

                try (PreparedStatement del = conn.prepareStatement("DELETE FROM auction_listings WHERE id = ?")) {
                    del.setLong(1, listingId);
                    if (del.executeUpdate() <= 0) {
                        throw new IllegalStateException("Auction listing disappeared inside transaction");
                    }
                }

                long fee = Math.max(0L, Math.round(listing.price() * config.auctionFeeRate));
                long sellerNet = Math.max(0L, listing.price() - fee);
                if (sellerNet > 0) {
                    economy.depositInTx(
                            conn, listing.sellerUuid(), listing.sellerName(), sellerNet,
                            "AH_SELL:#" + listing.id() + ":to=" + buyer.getName().getString() + ":fee=" + fee
                    );
                }

                return new BuyResult(BuyStatus.SUCCESS, listing, fee);
            });
        } catch (ArithmeticException e) {
            return new BuyResult(BuyStatus.SELLER_BALANCE_OVERFLOW, null, 0L);
        }

        if (result.status() != BuyStatus.SUCCESS) {
            return result;
        }

        listingsVersion.incrementAndGet();
        AuctionListing listing = result.listing();
        long fee = result.feeBurned();
        long sellerNet = Math.max(0L, listing.price() - fee);

        SpecialItems.giveOrDrop(buyer, listing.item().copy());

        String itemName = listing.item().getHoverName().getString();
        if (listing.item().getCount() > 1) {
            itemName = itemName + " x" + listing.item().getCount();
        }

        // Notify online seller, or queue an offline notification for next login
        MinecraftServer server = buyer.level().getServer();
        ServerPlayer sellerOnline = server != null ? server.getPlayerList().getPlayer(listing.sellerUuid()) : null;
        // Distribute guild share bonus to online guildmates of the seller (strictly skipped if buyer & seller share a guild)
        if (sellerNet > 0L && SmpCoreMod.getGuilds() != null) {
            SmpCoreMod.getGuilds().distributeActivityBonus(
                    server,
                    listing.sellerUuid(),
                    listing.sellerName(),
                    buyer.getUUID(),
                    sellerNet,
                    com.zero624.smpcore.guild.GuildService.BonusSource.AUCTION
            );
        }

        if (sellerOnline != null) {
            sellerOnline.sendSystemMessage(Component.literal("[거래소] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(buyer.getName().getString() + "님이 ")
                            .withStyle(ChatFormatting.WHITE))
                    .append(Component.literal("[" + itemName + "]")
                            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .append(Component.literal("을(를) 구매했습니다! ")
                            .withStyle(ChatFormatting.WHITE))
                    .append(Component.literal("+" + config.formatMoney(sellerNet))
                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .append(Component.literal(" (수수료 " + config.formatMoney(fee) + ")")
                            .withStyle(ChatFormatting.GRAY)));
        } else {
            recordOfflineSaleNotification(listing.sellerUuid(), buyer.getName().getString(), itemName, sellerNet, fee);
        }

        return result;
    }

    private void recordOfflineSaleNotification(UUID sellerUuid, String buyerName, String itemName, long netAmount, long fee) {
        try {
            db.execute(conn -> {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO auction_notifications (seller_uuid, buyer_name, item_name, net_amount, fee, sold_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """)) {
                    ps.setString(1, sellerUuid.toString());
                    ps.setString(2, buyerName);
                    ps.setString(3, itemName);
                    ps.setLong(4, netAmount);
                    ps.setLong(5, fee);
                    ps.setLong(6, Instant.now().getEpochSecond());
                    ps.executeUpdate();
                }
                return null;
            });
        } catch (RuntimeException e) {
            SmpCoreMod.LOGGER.warn("Failed to store offline auction sale notification for {}", sellerUuid, e);
        }
    }

    public void notifyPlayerOnJoin(ServerPlayer player) {
        UUID uuid = player.getUUID();
        List<OfflineSaleNotif> sales = db.executeInTransaction(conn -> {
            List<OfflineSaleNotif> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT buyer_name, item_name, net_amount, fee FROM auction_notifications WHERE seller_uuid = ? ORDER BY sold_at ASC")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new OfflineSaleNotif(
                                rs.getString("buyer_name"),
                                rs.getString("item_name"),
                                rs.getLong("net_amount"),
                                rs.getLong("fee")
                        ));
                    }
                }
            }
            if (!list.isEmpty()) {
                try (PreparedStatement del = conn.prepareStatement("DELETE FROM auction_notifications WHERE seller_uuid = ?")) {
                    del.setString(1, uuid.toString());
                    del.executeUpdate();
                }
            }
            return list;
        });

        Component ahBtn = Component.literal("[/ah 열기]")
                .withStyle(style -> style
                        .withColor(ChatFormatting.YELLOW)
                        .withBold(true)
                        .withClickEvent(new ClickEvent.RunCommand("/ah"))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 유저 거래소를 엽니다"))));

        if (!sales.isEmpty()) {
            long totalNet = 0L;
            for (OfflineSaleNotif s : sales) {
                try {
                    totalNet = Math.addExact(totalNet, s.netAmount());
                } catch (ArithmeticException e) {
                    totalNet = Long.MAX_VALUE;
                }
            }
            player.sendSystemMessage(Component.literal("[거래소] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("오프라인 중 물품 " + sales.size() + "건이 판매되어 ")
                            .withStyle(ChatFormatting.WHITE))
                    .append(Component.literal("+" + config.formatMoney(totalNet))
                            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .append(Component.literal("이(가) 입금되었습니다! ").withStyle(ChatFormatting.WHITE))
                    .append(ahBtn));
            int shown = Math.min(3, sales.size());
            for (int i = 0; i < shown; i++) {
                OfflineSaleNotif s = sales.get(i);
                player.sendSystemMessage(Component.literal("  • " + s.itemName() + " (" + s.buyerName() + "님 구매 → +"
                        + config.formatMoney(s.netAmount()) + ")")
                        .withStyle(ChatFormatting.GRAY));
            }
            if (sales.size() > shown) {
                player.sendSystemMessage(Component.literal("  … 외 " + (sales.size() - shown) + "건")
                        .withStyle(ChatFormatting.DARK_GRAY));
            }
        }

        int expiredCount = countExpiredPlayerListings(uuid);
        if (expiredCount > 0) {
            player.sendSystemMessage(Component.literal("[거래소] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("기간 만료된 등록 물품이 " + expiredCount + "개 있습니다! '내 등록 물품 관리'에서 회수하세요. ")
                            .withStyle(ChatFormatting.YELLOW))
                    .append(ahBtn));
        }
    }

    public int countPlayerListings(UUID sellerUuid) {
        return db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM auction_listings WHERE seller_uuid = ?")) {
                ps.setString(1, sellerUuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    public int countExpiredPlayerListings(UUID sellerUuid) {
        if (config.auctionExpiryHours <= 0) return 0;
        long cutoff = Instant.now().getEpochSecond() - (config.auctionExpiryHours * 3600L);
        return db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM auction_listings WHERE seller_uuid = ? AND created_at <= ?")) {
                ps.setString(1, sellerUuid.toString());
                ps.setLong(2, cutoff);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    public boolean cancelListing(ServerPlayer seller, long listingId) {
        RegistryAccess registries = seller.level().registryAccess();
        ItemStack reclaimed = db.executeInTransaction(conn -> {
            String nbt = null;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT item_nbt FROM auction_listings WHERE id = ? AND seller_uuid = ?")) {
                ps.setLong(1, listingId);
                ps.setString(2, seller.getUUID().toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) nbt = rs.getString("item_nbt");
                }
            }
            if (nbt == null) return ItemStack.EMPTY;

            // Decode BEFORE deleting the DB row so an undecodable/unloaded mod item is never silently destroyed
            ItemStack decoded;
            try {
                decoded = decodeStack(nbt, registries);
            } catch (Exception e) {
                SmpCoreMod.LOGGER.warn("Failed to decode auction listing #{} during cancel; preserving DB row", listingId, e);
                return ItemStack.EMPTY;
            }
            if (decoded.isEmpty()) {
                SmpCoreMod.LOGGER.warn("Decoded empty ItemStack for auction listing #{} during cancel; preserving DB row", listingId);
                return ItemStack.EMPTY;
            }

            try (PreparedStatement del = conn.prepareStatement(
                    "DELETE FROM auction_listings WHERE id = ? AND seller_uuid = ?")) {
                del.setLong(1, listingId);
                del.setString(2, seller.getUUID().toString());
                if (del.executeUpdate() <= 0) return ItemStack.EMPTY;
            }
            return decoded;
        });

        if (reclaimed.isEmpty()) return false;
        listingsVersion.incrementAndGet();
        SpecialItems.giveOrDrop(seller, reclaimed);
        return true;
    }

    public int countActiveListings() {
        long minCreatedAt = config.auctionExpiryHours > 0
                ? Instant.now().getEpochSecond() - (config.auctionExpiryHours * 3600L)
                : Long.MIN_VALUE;
        return db.execute(conn -> {
            String sql = config.auctionExpiryHours > 0
                    ? "SELECT COUNT(*) FROM auction_listings WHERE created_at > ?"
                    : "SELECT COUNT(*) FROM auction_listings";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                if (config.auctionExpiryHours > 0) {
                    ps.setLong(1, minCreatedAt);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    public List<AuctionListing> getActiveListingsPage(RegistryAccess registries, int limit, int offset) {
        return getActiveListingsPage(registries, limit, offset, SortMode.NEWEST);
    }

    public List<AuctionListing> getActiveListingsPage(RegistryAccess registries, int limit, int offset, SortMode sortMode) {
        SortMode mode = sortMode != null ? sortMode : SortMode.NEWEST;
        long minCreatedAt = config.auctionExpiryHours > 0
                ? Instant.now().getEpochSecond() - (config.auctionExpiryHours * 3600L)
                : Long.MIN_VALUE;
        return db.execute(conn -> {
            List<AuctionListing> list = new ArrayList<>();
            String sql = config.auctionExpiryHours > 0
                    ? "SELECT id, seller_uuid, seller_name, price, item_nbt, created_at FROM auction_listings WHERE created_at > ? ORDER BY " + mode.orderBy() + " LIMIT ? OFFSET ?"
                    : "SELECT id, seller_uuid, seller_name, price, item_nbt, created_at FROM auction_listings ORDER BY " + mode.orderBy() + " LIMIT ? OFFSET ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                int idx = 1;
                if (config.auctionExpiryHours > 0) {
                    ps.setLong(idx++, minCreatedAt);
                }
                ps.setInt(idx++, limit);
                ps.setInt(idx, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        try {
                            long createdAt = rs.getLong("created_at");
                            ItemStack stack = decodeStack(rs.getString("item_nbt"), registries);
                            if (!stack.isEmpty()) {
                                list.add(new AuctionListing(
                                        rs.getLong("id"),
                                        UUID.fromString(rs.getString("seller_uuid")),
                                        rs.getString("seller_name"),
                                        rs.getLong("price"),
                                        stack,
                                        createdAt
                                ));
                            }
                        } catch (Exception ex) {
                            SmpCoreMod.LOGGER.warn("Skipping corrupted auction listing #{}", rs.getLong("id"), ex);
                        }
                    }
                }
            }
            return list;
        });
    }

    public List<AuctionListing> getAllListings(RegistryAccess registries) {
        return queryListings("SELECT id, seller_uuid, seller_name, price, item_nbt, created_at FROM auction_listings ORDER BY created_at DESC, id DESC", null, registries, true);
    }

    public List<AuctionListing> getPlayerListings(UUID sellerUuid, RegistryAccess registries) {
        return queryListings("SELECT id, seller_uuid, seller_name, price, item_nbt, created_at FROM auction_listings WHERE seller_uuid = ? ORDER BY created_at DESC, id DESC", sellerUuid.toString(), registries, false);
    }

    private List<AuctionListing> queryListings(String sql, String param, RegistryAccess registries, boolean excludeExpired) {
        return db.execute(conn -> {
            List<AuctionListing> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                if (param != null) ps.setString(1, param);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        try {
                            long createdAt = rs.getLong("created_at");
                            if (excludeExpired && isExpired(createdAt)) continue;
                            ItemStack stack = decodeStack(rs.getString("item_nbt"), registries);
                            if (!stack.isEmpty()) {
                                list.add(new AuctionListing(
                                        rs.getLong("id"),
                                        UUID.fromString(rs.getString("seller_uuid")),
                                        rs.getString("seller_name"),
                                        rs.getLong("price"),
                                        stack,
                                        createdAt
                                ));
                            }
                        } catch (Exception ex) {
                            SmpCoreMod.LOGGER.warn("Skipping corrupted auction listing #{}", rs.getLong("id"), ex);
                        }
                    }
                }
            }
            return list;
        });
    }

    private String encodeStack(ItemStack stack, RegistryAccess registries) throws Exception {
        Tag encoded = ItemStack.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), stack)
                .getOrThrow();
        CompoundTag wrapper = new CompoundTag();
        wrapper.put("item", encoded);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        NbtIo.writeCompressed(wrapper, baos);
        return Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    private ItemStack decodeStack(String base64, RegistryAccess registries) throws Exception {
        byte[] bytes = Base64.getDecoder().decode(base64);
        CompoundTag wrapper = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
        Tag tag = wrapper.get("item");
        if (tag == null) return ItemStack.EMPTY;
        return ItemStack.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), tag)
                .result()
                .orElse(ItemStack.EMPTY);
    }
}
