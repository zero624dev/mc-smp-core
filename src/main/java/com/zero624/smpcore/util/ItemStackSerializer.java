package com.zero624.smpcore.util;

import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;

public final class ItemStackSerializer {
    private ItemStackSerializer() {}

    public static String encode(ItemStack stack, RegistryAccess registries) throws Exception {
        Tag encoded = ItemStack.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), stack)
                .getOrThrow();
        CompoundTag wrapper = new CompoundTag();
        wrapper.put("item", encoded);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        NbtIo.writeCompressed(wrapper, baos);
        return Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    public static ItemStack decode(String base64, RegistryAccess registries) throws Exception {
        if (base64 == null || base64.isEmpty()) {
            return ItemStack.EMPTY;
        }
        byte[] bytes = Base64.getDecoder().decode(base64);
        CompoundTag wrapper = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
        Tag tag = wrapper.get("item");
        if (tag == null) {
            return ItemStack.EMPTY;
        }
        return ItemStack.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), tag)
                .result()
                .orElse(ItemStack.EMPTY);
    }
}
