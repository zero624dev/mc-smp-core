package com.zero624.smpcore.order;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.enchant.CustomEnchantHelper;
import com.zero624.smpcore.enchant.EnchantSecurityHelper;
import com.zero624.smpcore.item.SpecialItems;
import com.zero624.smpcore.shop.DynamicShopService;
import com.zero624.smpcore.shop.ShopItemDef;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves Buy Order item keys, enforces strict plain-item matching (never pulling enchanted,
 * damaged, named, or filled container items), computes exact inventory fit capacity,
 * and powers bilingual Korean+English item search.
 */
public final class OrderItemHelper {
    public static final String SPECIAL_BOOK_PREFIX = "special_book:";

    public record SearchEntry(String itemKey, String displayName, ItemStack previewIcon) {}

    // Operator / creative-only / non-fungible items disallowed from Buy Orders
    private static final Set<String> DISALLOWED_IDS = Set.of(
            "minecraft:air",
            "minecraft:bedrock",
            "minecraft:barrier",
            "minecraft:light",
            "minecraft:command_block",
            "minecraft:chain_command_block",
            "minecraft:repeating_command_block",
            "minecraft:command_block_minecart",
            "minecraft:structure_block",
            "minecraft:structure_void",
            "minecraft:jigsaw",
            "minecraft:debug_stick",
            "minecraft:knowledge_book",
            "minecraft:spawner",
            "minecraft:trial_spawner",
            "minecraft:vault",
            "minecraft:reinforced_deepslate",
            "minecraft:end_portal_frame",
            "minecraft:budding_amethyst",
            "minecraft:petrified_oak_slab",
            "minecraft:player_head",
            "minecraft:enchanted_book",
            "minecraft:written_book",
            "minecraft:writable_book",
            "minecraft:filled_map",
            "minecraft:potion",
            "minecraft:splash_potion",
            "minecraft:lingering_potion",
            "minecraft:tipped_arrow",
            "minecraft:firework_rocket",
            "minecraft:firework_star",
            "minecraft:suspicious_stew",
            "minecraft:ominous_bottle",
            "minecraft:goat_horn"
    );

    // Common Korean survival item names for convenient Anvil search (supplementing DynamicShopService Korean names)
    private static final Map<String, String> KOREAN_ALIASES = new LinkedHashMap<>();
    static {
        KOREAN_ALIASES.put("minecraft:elytra", "겉날개");
        KOREAN_ALIASES.put("minecraft:ancient_debris", "고대 잔해");
        KOREAN_ALIASES.put("minecraft:netherite_scrap", "네더라이트 파편");
        KOREAN_ALIASES.put("minecraft:netherite_ingot", "네더라이트 주괴");
        KOREAN_ALIASES.put("minecraft:netherite_upgrade_smithing_template", "네더라이트 강화 형판");
        KOREAN_ALIASES.put("minecraft:shulker_shell", "셜커 껍데기");
        KOREAN_ALIASES.put("minecraft:shulker_box", "셜커 상자");
        KOREAN_ALIASES.put("minecraft:nether_star", "네더의 별");
        KOREAN_ALIASES.put("minecraft:beacon", "신호기");
        KOREAN_ALIASES.put("minecraft:totem_of_undying", "불사의 토템");
        KOREAN_ALIASES.put("minecraft:trident", "삼지창");
        KOREAN_ALIASES.put("minecraft:heavy_core", "무거운 코어");
        KOREAN_ALIASES.put("minecraft:mace", "철퇴");
        KOREAN_ALIASES.put("minecraft:heart_of_the_sea", "바다의 심장");
        KOREAN_ALIASES.put("minecraft:conduit", "전달체");
        KOREAN_ALIASES.put("minecraft:dragon_breath", "드래곤의 숨결");
        KOREAN_ALIASES.put("minecraft:echo_shard", "메아리 조각");
        KOREAN_ALIASES.put("minecraft:experience_bottle", "경험치 병");
        KOREAN_ALIASES.put("minecraft:golden_apple", "황금 사과");
        KOREAN_ALIASES.put("minecraft:enchanted_golden_apple", "마법이 부여된 황금 사과");
        KOREAN_ALIASES.put("minecraft:golden_carrot", "황금 당근");
        KOREAN_ALIASES.put("minecraft:obsidian", "흑요석");
        KOREAN_ALIASES.put("minecraft:crying_obsidian", "우는 흑요석");
        KOREAN_ALIASES.put("minecraft:sand", "모래");
        KOREAN_ALIASES.put("minecraft:red_sand", "붉은 모래");
        KOREAN_ALIASES.put("minecraft:gravel", "자갈");
        KOREAN_ALIASES.put("minecraft:glass", "유리");
        KOREAN_ALIASES.put("minecraft:clay_ball", "점토 덩이");
        KOREAN_ALIASES.put("minecraft:brick", "벽돌");
        KOREAN_ALIASES.put("minecraft:quartz_block", "석영 블록");
        KOREAN_ALIASES.put("minecraft:sea_lantern", "바다 랜턴");
        KOREAN_ALIASES.put("minecraft:shroomlight", "버섯불");
        KOREAN_ALIASES.put("minecraft:glowstone", "발광석");
        KOREAN_ALIASES.put("minecraft:ice", "얼음");
        KOREAN_ALIASES.put("minecraft:packed_ice", "꽁꽁 언 얼음");
        KOREAN_ALIASES.put("minecraft:blue_ice", "푸른 얼음");
        KOREAN_ALIASES.put("minecraft:sponge", "스펀지");
        KOREAN_ALIASES.put("minecraft:oak_log", "참나무 원목");
        KOREAN_ALIASES.put("minecraft:spruce_log", "가문비나무 원목");
        KOREAN_ALIASES.put("minecraft:birch_log", "자작나무 원목");
        KOREAN_ALIASES.put("minecraft:jungle_log", "정글 나무 원목");
        KOREAN_ALIASES.put("minecraft:acacia_log", "아카시아나무 원목");
        KOREAN_ALIASES.put("minecraft:dark_oak_log", "짙은 참나무 원목");
        KOREAN_ALIASES.put("minecraft:cherry_log", "벚나무 원목");
        KOREAN_ALIASES.put("minecraft:mangrove_log", "맹그로브나무 원목");
        KOREAN_ALIASES.put("minecraft:pale_oak_log", "창백한 참나무 원목");
        KOREAN_ALIASES.put("minecraft:bamboo_block", "대나무 블록");
        KOREAN_ALIASES.put("minecraft:cobblestone", "조약돌");
        KOREAN_ALIASES.put("minecraft:stone", "돌");
        KOREAN_ALIASES.put("minecraft:deepslate", "심층암");
        KOREAN_ALIASES.put("minecraft:cobbled_deepslate", "심층암 조약돌");
        KOREAN_ALIASES.put("minecraft:blackstone", "흑암");
        KOREAN_ALIASES.put("minecraft:tuff", "응회암");
        KOREAN_ALIASES.put("minecraft:calcite", "방해석");
        KOREAN_ALIASES.put("minecraft:prismarine", "프리즈머린");
        KOREAN_ALIASES.put("minecraft:end_stone", "엔드 돌");
        KOREAN_ALIASES.put("minecraft:netherrack", "네더랙");
        KOREAN_ALIASES.put("minecraft:soul_sand", "영혼 모래");
        KOREAN_ALIASES.put("minecraft:soul_soil", "영혼 흙");
        KOREAN_ALIASES.put("minecraft:arrow", "화살");
        KOREAN_ALIASES.put("minecraft:wind_charge", "돌풍구");
        KOREAN_ALIASES.put("minecraft:tnt", "TNT");
        KOREAN_ALIASES.put("minecraft:name_tag", "이름표");
        KOREAN_ALIASES.put("minecraft:saddle", "안장");
        KOREAN_ALIASES.put("minecraft:lead", "끈");
        KOREAN_ALIASES.put("minecraft:book", "책");
        KOREAN_ALIASES.put("minecraft:paper", "종이");
        KOREAN_ALIASES.put("minecraft:sugar_cane", "사탕수수");
        KOREAN_ALIASES.put("minecraft:wither_skeleton_skull", "위더 스켈레톤 해골");
        KOREAN_ALIASES.put("minecraft:diamond_block", "다이아몬드 블록");
        KOREAN_ALIASES.put("minecraft:iron_block", "철 블록");
        KOREAN_ALIASES.put("minecraft:gold_block", "금 블록");
        KOREAN_ALIASES.put("minecraft:emerald_block", "에메랄드 블록");
        KOREAN_ALIASES.put("minecraft:coal_block", "석탄 블록");
        KOREAN_ALIASES.put("minecraft:redstone_block", "레드스톤 블록");
        KOREAN_ALIASES.put("minecraft:lapis_block", "청금석 블록");
        KOREAN_ALIASES.put("minecraft:copper_block", "구리 블록");
    }

    private OrderItemHelper() {}

    public static boolean isSpecialBookKey(String itemKey) {
        return itemKey != null && itemKey.startsWith(SPECIAL_BOOK_PREFIX);
    }

    public static String specialBookEnchantKey(String itemKey) {
        if (!isSpecialBookKey(itemKey)) return "";
        return itemKey.substring(SPECIAL_BOOK_PREFIX.length());
    }

    public static String specialBookOrderKey(String enchantKey) {
        return SPECIAL_BOOK_PREFIX + enchantKey;
    }

    public static boolean isOrderableItem(Item item) {
        if (item == null || item == Items.AIR) return false;
        Identifier id = BuiltInRegistries.ITEM.getKey(item);
        if (id == null) return false;
        String idStr = id.toString();
        if (DISALLOWED_IDS.contains(idStr)) return false;
        if (idStr.endsWith("_spawn_egg")) return false;
        return true;
    }

    /**
     * Converts a sample ItemStack dropped into the Create Order slot into an orderable (itemKey, displayName).
     * Supports plain items AND [특수 강화서] Special Upgrade Books.
     */
    public static Optional<SearchEntry> fromSampleStack(ItemStack sample) {
        if (sample == null || sample.isEmpty()) return Optional.empty();

        // Check Special Upgrade Book first
        if (EnchantSecurityHelper.isAnySpecialBook(sample)) {
            for (String enchKey : EnchantSecurityHelper.TREASURE_WORLD_ENCHANTS) {
                if (EnchantSecurityHelper.isSpecialBook(sample, enchKey)) {
                    String orderKey = specialBookOrderKey(enchKey);
                    return Optional.of(new SearchEntry(orderKey, resolveDisplayName(orderKey), createIconStack(orderKey, 1)));
                }
            }
            return Optional.empty();
        }

        // Reject other special SMP items (Cash Checks, Keep-Inv Tickets, Graded Crops)
        if (SpecialItems.isProtectedSpecialItem(sample)) {
            return Optional.empty();
        }

        Item item = sample.getItem();
        if (!isOrderableItem(item)) {
            return Optional.empty();
        }
        Identifier id = BuiltInRegistries.ITEM.getKey(item);
        if (id == null) return Optional.empty();
        String key = id.toString();
        return Optional.of(new SearchEntry(key, resolveDisplayName(key), createIconStack(key, 1)));
    }

    public static String resolveDisplayName(String itemKey) {
        if (isSpecialBookKey(itemKey)) {
            String ench = specialBookEnchantKey(itemKey);
            return switch (ench) {
                case "minecraft:soul_speed" -> "[특수 강화서] 영혼 가속";
                case "minecraft:swift_sneak" -> "[특수 강화서] 신속한 잠행";
                case "minecraft:wind_burst" -> "[특수 강화서] 돌풍";
                default -> "[특수 강화서] " + ench;
            };
        }
        // 1. Prefer DynamicShopService Korean name if registered (covers all 85 shop & Gone Fishing! items)
        DynamicShopService shop = SmpCoreMod.getShop();
        if (shop != null) {
            Item item = resolveItem(itemKey);
            if (item != null) {
                ShopItemDef def = shop.getByItem(item);
                if (def != null) {
                    return def.displayName();
                }
            }
        }
        // 2. Check Korean survival alias table
        String alias = KOREAN_ALIASES.get(itemKey);
        if (alias != null) {
            return alias;
        }
        // 3. Fallback to vanilla item hover name
        Item item = resolveItem(itemKey);
        if (item != null && item != Items.AIR) {
            return new ItemStack(item).getHoverName().getString();
        }
        return itemKey;
    }

    public static Item resolveItem(String itemKey) {
        if (itemKey == null || isSpecialBookKey(itemKey)) return null;
        Identifier id = Identifier.tryParse(itemKey);
        if (id == null) return null;
        return BuiltInRegistries.ITEM.getOptional(id).orElse(null);
    }

    public static ItemStack createIconStack(String itemKey, int count) {
        int safeCount = Math.max(1, count);
        if (isSpecialBookKey(itemKey)) {
            return EnchantSecurityHelper.createSpecialBook(specialBookEnchantKey(itemKey), Math.min(64, safeCount));
        }
        Item item = resolveItem(itemKey);
        if (item == null || item == Items.AIR) {
            return new ItemStack(Items.BARRIER, 1);
        }
        return new ItemStack(item, Math.min(item.getDefaultMaxStackSize(), safeCount));
    }

    public static int getMaxStackSize(String itemKey) {
        if (isSpecialBookKey(itemKey)) {
            return Items.BOOK.getDefaultMaxStackSize();
        }
        Item item = resolveItem(itemKey);
        if (item == null || item == Items.AIR) return 64;
        return Math.max(1, item.getDefaultMaxStackSize());
    }

    /**
     * Strict plain-item matching for fulfilling a Buy Order:
     * Never matches enchanted items, renamed items, damaged tools, non-empty containers,
     * or protected special items (except exact [특수 강화서] matches for special_book orders).
     */
    public static boolean matchesOrder(ItemStack stack, String itemKey) {
        if (stack == null || stack.isEmpty() || itemKey == null) return false;

        if (isSpecialBookKey(itemKey)) {
            return EnchantSecurityHelper.isSpecialBook(stack, specialBookEnchantKey(itemKey));
        }

        Item target = resolveItem(itemKey);
        if (target == null || !stack.is(target)) return false;

        if (SpecialItems.isProtectedSpecialItem(stack)) return false;
        if (CustomEnchantHelper.hasAnyEnchant(stack)) return false;
        if (stack.isDamaged()) return false;
        if (stack.has(DataComponents.CUSTOM_NAME)) return false;

        ItemEnchantments enchs = stack.get(DataComponents.ENCHANTMENTS);
        if (enchs != null && !enchs.isEmpty()) return false;

        ItemContainerContents container = stack.get(DataComponents.CONTAINER);
        if (container != null && container.nonEmptyItems().iterator().hasNext()) return false;

        BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (bundle != null && !bundle.isEmpty()) return false;

        return true;
    }

    /**
     * Counts matching deliverable items across main inventory + hotbar (slots 0..35; excludes armor & offhand).
     */
    public static int countDeliverable(ServerPlayer player, String itemKey) {
        Inventory inv = player.getInventory();
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (matchesOrder(s, itemKey)) {
                total += s.getCount();
            }
        }
        return total;
    }

    /**
     * Removes up to `amount` matching items from the seller's inventory (main inventory 9..35 first, then hotbar 0..8).
     * Returns actual number removed.
     */
    public static int removeDeliverable(ServerPlayer player, String itemKey, int amount) {
        if (amount <= 0) return 0;
        Inventory inv = player.getInventory();
        int remaining = amount;

        // Pass 1: main inventory (slots 9..35)
        for (int i = 9; i < 36 && remaining > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (matchesOrder(s, itemKey)) {
                int take = Math.min(remaining, s.getCount());
                s.shrink(take);
                remaining -= take;
            }
        }
        // Pass 2: hotbar (slots 0..8)
        for (int i = 0; i < 9 && remaining > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (matchesOrder(s, itemKey)) {
                int take = Math.min(remaining, s.getCount());
                s.shrink(take);
                remaining -= take;
            }
        }
        inv.setChanged();
        player.inventoryMenu.broadcastChanges();
        return amount - remaining;
    }

    /**
     * Computes exact max count of `itemKey` that can fit into the player's 36-slot inventory
     * WITHOUT dropping anything on the ground.
     */
    public static int computeInventoryCapacity(ServerPlayer player, String itemKey) {
        ItemStack template = createIconStack(itemKey, 1);
        if (template.isEmpty() || template.is(Items.BARRIER)) return 0;
        int maxStack = template.getMaxStackSize();
        Inventory inv = player.getInventory();
        int capacity = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack existing = inv.getItem(i);
            if (existing.isEmpty()) {
                capacity += maxStack;
            } else if (ItemStack.isSameItemSameComponents(existing, template) && existing.getCount() < maxStack) {
                capacity += (maxStack - existing.getCount());
            }
        }
        return capacity;
    }

    /**
     * Inserts exact `quantity` of `itemKey` into player's inventory (caller must cap by computeInventoryCapacity).
     * Returns actual number inserted.
     */
    public static int insertIntoInventory(ServerPlayer player, String itemKey, int quantity) {
        if (quantity <= 0) return 0;
        int maxStack = getMaxStackSize(itemKey);
        int left = quantity;
        int inserted = 0;
        while (left > 0) {
            int batch = Math.min(maxStack, left);
            ItemStack stack = createIconStack(itemKey, batch);
            if (!player.getInventory().add(stack)) {
                inserted += (batch - stack.getCount());
                break;
            }
            inserted += batch;
            left -= batch;
        }
        player.inventoryMenu.broadcastChanges();
        return inserted;
    }

    /**
     * Bilingual Korean + English keyword search across [특수 강화서] 3종 + all orderable vanilla/modded items.
     */
    public static List<SearchEntry> search(String rawQuery, int maxResults) {
        String q = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
        List<SearchEntry> exactMatches = new ArrayList<>();
        List<SearchEntry> partialMatches = new ArrayList<>();

        // 1. Special Upgrade Books (always searchable by Korean or English)
        for (String enchKey : EnchantSecurityHelper.TREASURE_WORLD_ENCHANTS) {
            String orderKey = specialBookOrderKey(enchKey);
            String display = resolveDisplayName(orderKey);
            String haystack = (display + " " + enchKey + " 특수 강화서 book").toLowerCase(Locale.ROOT);
            if (q.isEmpty() || haystack.contains(q)) {
                SearchEntry entry = new SearchEntry(orderKey, display, createIconStack(orderKey, 1));
                if (!q.isEmpty() && (display.toLowerCase(Locale.ROOT).startsWith(q) || enchKey.contains(q))) {
                    exactMatches.add(entry);
                } else {
                    partialMatches.add(entry);
                }
            }
        }

        // 2. All registered orderable items (vanilla + modded like Gone Fishing!)
        for (Item item : BuiltInRegistries.ITEM) {
            if (!isOrderableItem(item)) continue;
            Identifier id = BuiltInRegistries.ITEM.getKey(item);
            if (id == null) continue;
            String key = id.toString();
            String path = id.getPath().toLowerCase(Locale.ROOT);
            String pathSpaces = path.replace('_', ' ');
            String display = resolveDisplayName(key);
            String displayLower = display.toLowerCase(Locale.ROOT);
            String hoverLower = new ItemStack(item).getHoverName().getString().toLowerCase(Locale.ROOT);

            boolean matches = q.isEmpty()
                    || displayLower.contains(q)
                    || hoverLower.contains(q)
                    || path.contains(q)
                    || pathSpaces.contains(q);
            if (!matches) continue;

            SearchEntry entry = new SearchEntry(key, display, createIconStack(key, 1));
            if (!q.isEmpty() && (displayLower.equals(q) || path.equals(q) || displayLower.startsWith(q) || path.startsWith(q))) {
                exactMatches.add(entry);
            } else {
                partialMatches.add(entry);
            }
            if (exactMatches.size() + partialMatches.size() >= maxResults * 3) {
                break;
            }
        }

        List<SearchEntry> out = new ArrayList<>(Math.min(maxResults, exactMatches.size() + partialMatches.size()));
        for (SearchEntry e : exactMatches) {
            if (out.size() >= maxResults) break;
            out.add(e);
        }
        for (SearchEntry e : partialMatches) {
            if (out.size() >= maxResults) break;
            out.add(e);
        }
        return out;
    }
}
