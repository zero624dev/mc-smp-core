package com.zero624.smpcore.item;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.enchant.EnchantSecurityHelper;
import com.zero624.smpcore.farming.CropGrade;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;

public final class SpecialItems {
    public static final String ITEM_TYPE_KEY = "smpcore_item_type";
    public static final String TYPE_KEEP_INV_TICKET = "keep_inv_ticket";
    public static final String TYPE_CASH_CHECK = "cash_check";
    public static final String CHECK_AMOUNT_KEY = "smpcore_check_amount";

    private SpecialItems() {}

    public static ItemStack createKeepInvTicket(int count) {
        ItemStack stack = new ItemStack(Items.PAPER, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("✦ [인벤세이브권] 아이템 보호 부적")
                .withStyle(style -> style.withColor(ChatFormatting.GOLD).withBold(true).withItalic(false)));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("인벤토리에 소지한 채 사망하면 자동 발동!").withStyle(style -> style.withColor(ChatFormatting.YELLOW).withItalic(false)),
                Component.literal("모든 아이템(갑옷·보조손 포함)과 경험치를 보호합니다.").withStyle(style -> style.withColor(ChatFormatting.GREEN).withItalic(false)),
                Component.literal("발동 시 인벤세이브권 1장이 소모됩니다.").withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false))
        )));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        CompoundTag tag = new CompoundTag();
        tag.putString(ITEM_TYPE_KEY, TYPE_KEEP_INV_TICKET);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    public static ItemStack createCashCheck(long amount, SmpConfig config) {
        ItemStack stack = new ItemStack(Items.PAPER, 1);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("✦ [수표] " + config.formatMoney(amount))
                .withStyle(style -> style.withColor(ChatFormatting.GREEN).withBold(true).withItalic(false)));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("현금 금액: " + config.formatMoney(amount)).withStyle(style -> style.withColor(ChatFormatting.YELLOW).withItalic(false)),
                Component.literal("우클릭하여 내 계좌에 즉시 입금할 수 있습니다.").withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false))
        )));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        CompoundTag tag = new CompoundTag();
        tag.putString(ITEM_TYPE_KEY, TYPE_CASH_CHECK);
        tag.putLong(CHECK_AMOUNT_KEY, amount);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    public static String getItemType(ItemStack stack) {
        if (stack.isEmpty()) return "";
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return "";
        return data.copyTag().getStringOr(ITEM_TYPE_KEY, "");
    }

    /**
     * Returns true for special SMP items that must never be consumed in vanilla crafting, cartography, crafters, or villager trades.
     */
    public static boolean isProtectedSpecialItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null || data.isEmpty()) return false;
        CompoundTag tag = data.copyTag();
        if (!tag.getStringOr(ITEM_TYPE_KEY, "").isEmpty()) return true;
        String grade = tag.getStringOr(CropGrade.NBT_KEY, "");
        if (CropGrade.SPECIAL.id().equals(grade) || CropGrade.GOLDEN.id().equals(grade)) return true;
        return stack.is(Items.BOOK) && !tag.getStringOr(EnchantSecurityHelper.SPECIAL_BOOK_TAG, "").isEmpty();
    }

    public static long getCheckAmount(ItemStack stack) {
        if (!TYPE_CASH_CHECK.equals(getItemType(stack))) return 0L;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return 0L;
        return data.copyTag().getLongOr(CHECK_AMOUNT_KEY, 0L);
    }

    public static int countType(ServerPlayer player, String type) {
        Inventory inv = player.getInventory();
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (type.equals(getItemType(s))) {
                total += s.getCount();
            }
        }
        return total;
    }

    public static boolean consumeType(ServerPlayer player, String type) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (type.equals(getItemType(s))) {
                s.shrink(1);
                return true;
            }
        }
        return false;
    }

    public static void giveOrDrop(ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty()) return;
        if (!player.isAlive() || player.isRemoved()) {
            player.level().addFreshEntity(new ItemEntity(
                    player.level(), player.getX(), player.getY() + 0.5, player.getZ(), stack
            ));
            return;
        }
        if (!player.getInventory().add(stack)) {
            player.level().addFreshEntity(new ItemEntity(
                    player.level(), player.getX(), player.getY() + 0.5, player.getZ(), stack
            ));
            player.sendSystemMessage(Component.literal("[안내] 인벤토리가 가득 차 아이템이 발밑에 드롭되었습니다!")
                    .withStyle(ChatFormatting.YELLOW));
        }
    }
}
