package com.zero624.smpcore.auction;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.db.DatabaseManager;
import com.zero624.smpcore.economy.EconomyService;
import net.minecraft.ChatFormatting;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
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

public class AuctionService {
    public record AuctionListing(
            long id,
            UUID sellerUuid,
            String sellerName,
            long price,
            ItemStack item,
            long createdAt
    ) {}

    public enum BuyStatus { SUCCESS, NOT_FOUND, OWN_ITEM, INSUFFICIENT_FUNDS }
    public record BuyResult(BuyStatus status, AuctionListing listing, long feeBurned) {}

    private final DatabaseManager db;
    private final EconomyService economy;
    private final SmpConfig config;

    public AuctionService(DatabaseManager db, EconomyService economy, SmpConfig config) {
        this.db = db;
        this.economy = economy;
        this.config = config;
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
        if (stack.isEmpty()) {
            return "등록할 아이템을 슬롯에 넣어주세요.";
        }

        int currentCount = countPlayerListings(seller.getUUID());
        if (currentCount >= config.auctionMaxListingsPerPlayer) {
            return "최대 " + config.auctionMaxListingsPerPlayer + "개까지만 동시에 등록할 수 있습니다.";
        }

        long listingFee = computeListingFee(price);
        if (listingFee > 0) {
            boolean paid = economy.withdraw(
                    seller.getUUID(), seller.getName().getString(), listingFee,
                    "AH_LISTING_FEE:price=" + price
            );
            if (!paid) {
                return "등록 수수료가 부족합니다. (필요: " + config.formatMoney(listingFee) + ")";
            }
        }

        String encoded;
        try {
            encoded = encodeStack(stack.copy(), seller.level().registryAccess());
        } catch (Exception e) {
            if (listingFee > 0) {
                economy.deposit(seller.getUUID(), seller.getName().getString(), listingFee, "AH_LISTING_FEE_REFUND");
            }
            SmpCoreMod.LOGGER.error("Failed to serialize ItemStack for auction", e);
            return "아이템 직렬화에 실패했습니다.";
        }

        db.execute(conn -> {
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

        return null; // success
    }

    public BuyResult buyListing(ServerPlayer buyer, long listingId) {
        RegistryAccess registries = buyer.level().registryAccess();

        AuctionListing listing = db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, seller_uuid, seller_name, price, item_nbt, created_at FROM auction_listings WHERE id = ?")) {
                ps.setLong(1, listingId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    ItemStack decoded = decodeStack(rs.getString("item_nbt"), registries);
                    if (decoded.isEmpty()) return null;
                    return new AuctionListing(
                            rs.getLong("id"),
                            UUID.fromString(rs.getString("seller_uuid")),
                            rs.getString("seller_name"),
                            rs.getLong("price"),
                            decoded,
                            rs.getLong("created_at")
                    );
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        if (listing == null) {
            return new BuyResult(BuyStatus.NOT_FOUND, null, 0L);
        }
        if (listing.sellerUuid().equals(buyer.getUUID())) {
            return new BuyResult(BuyStatus.OWN_ITEM, listing, 0L);
        }

        // Delete listing first atomically to prevent double-buy race condition
        boolean deleted = db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM auction_listings WHERE id = ?")) {
                ps.setLong(1, listingId);
                return ps.executeUpdate() > 0;
            }
        });
        if (!deleted) {
            return new BuyResult(BuyStatus.NOT_FOUND, null, 0L);
        }

        boolean paid = economy.withdraw(
                buyer.getUUID(), buyer.getName().getString(), listing.price(),
                "AH_BUY:#" + listing.id() + ":from=" + listing.sellerName()
        );
        if (!paid) {
            // Rollback listing if buyer lacked funds
            try {
                String reEncoded = encodeStack(listing.item(), registries);
                db.execute(conn -> {
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO auction_listings (id, seller_uuid, seller_name, price, item_nbt, created_at)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """)) {
                        ps.setLong(1, listing.id());
                        ps.setString(2, listing.sellerUuid().toString());
                        ps.setString(3, listing.sellerName());
                        ps.setLong(4, listing.price());
                        ps.setString(5, reEncoded);
                        ps.setLong(6, listing.createdAt());
                        ps.executeUpdate();
                    }
                    return null;
                });
            } catch (Exception e) {
                SmpCoreMod.LOGGER.error("Failed to restore listing #{} after insufficient funds", listingId, e);
            }
            return new BuyResult(BuyStatus.INSUFFICIENT_FUNDS, listing, 0L);
        }

        long fee = Math.max(0L, Math.round(listing.price() * config.auctionFeeRate));
        long sellerNet = Math.max(0L, listing.price() - fee);
        if (sellerNet > 0) {
            economy.deposit(listing.sellerUuid(), listing.sellerName(), sellerNet,
                    "AH_SELL:#" + listing.id() + ":to=" + buyer.getName().getString() + ":fee=" + fee);
        }

        giveItemOrDrop(buyer, listing.item().copy());

        // Notify online seller
        MinecraftServer server = buyer.level().getServer();
        if (server != null) {
            ServerPlayer sellerOnline = server.getPlayerList().getPlayer(listing.sellerUuid());
            if (sellerOnline != null) {
                sellerOnline.sendSystemMessage(Component.literal("[거래소] ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal(buyer.getName().getString() + "님이 등록 물품을 구매했습니다! ")
                                .withStyle(ChatFormatting.WHITE))
                        .append(Component.literal("+" + config.formatMoney(sellerNet))
                                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                        .append(Component.literal(" (수수료 " + config.formatMoney(fee) + ")")
                                .withStyle(ChatFormatting.GRAY)));
            }
        }

        return new BuyResult(BuyStatus.SUCCESS, listing, fee);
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

            try (PreparedStatement del = conn.prepareStatement(
                    "DELETE FROM auction_listings WHERE id = ? AND seller_uuid = ?")) {
                del.setLong(1, listingId);
                del.setString(2, seller.getUUID().toString());
                if (del.executeUpdate() <= 0) return ItemStack.EMPTY;
            }
            try {
                return decodeStack(nbt, registries);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        if (reclaimed.isEmpty()) return false;
        giveItemOrDrop(seller, reclaimed);
        return true;
    }

    public List<AuctionListing> getAllListings(RegistryAccess registries) {
        return queryListings("SELECT id, seller_uuid, seller_name, price, item_nbt, created_at FROM auction_listings ORDER BY created_at DESC", null, registries);
    }

    public List<AuctionListing> getPlayerListings(UUID sellerUuid, RegistryAccess registries) {
        return queryListings("SELECT id, seller_uuid, seller_name, price, item_nbt, created_at FROM auction_listings WHERE seller_uuid = ? ORDER BY created_at DESC", sellerUuid.toString(), registries);
    }

    private List<AuctionListing> queryListings(String sql, String param, RegistryAccess registries) {
        return db.execute(conn -> {
            List<AuctionListing> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                if (param != null) ps.setString(1, param);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        try {
                            ItemStack stack = decodeStack(rs.getString("item_nbt"), registries);
                            if (!stack.isEmpty()) {
                                list.add(new AuctionListing(
                                        rs.getLong("id"),
                                        UUID.fromString(rs.getString("seller_uuid")),
                                        rs.getString("seller_name"),
                                        rs.getLong("price"),
                                        stack,
                                        rs.getLong("created_at")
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

    private int countPlayerListings(UUID uuid) {
        return db.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM auction_listings WHERE seller_uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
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

    private void giveItemOrDrop(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack)) {
            player.level().addFreshEntity(new ItemEntity(player.level(), player.getX(), player.getY() + 0.5, player.getZ(), stack));
        }
    }
}
