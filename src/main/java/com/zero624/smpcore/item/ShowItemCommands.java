package com.zero624.smpcore.item;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lets players show off their held item in global chat with a full hoverable tooltip
 * (custom name, vanilla/transcendent/custom enchants, lore, durability, etc.).
 */
public final class ShowItemCommands {
    private static final long COOLDOWN_MS = 5_000L;
    private static final int MAX_MESSAGE_LENGTH = 100;
    private static final Map<UUID, Long> LAST_SHOW_MS = new ConcurrentHashMap<>();

    private ShowItemCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var showNode = dispatcher.register(
                Commands.literal("show")
                        .executes(ctx -> executeShow(ctx.getSource().getPlayerOrException(), null))
                        .then(Commands.argument("message", StringArgumentType.greedyString())
                                .executes(ctx -> executeShow(
                                        ctx.getSource().getPlayerOrException(),
                                        StringArgumentType.getString(ctx, "message"))))
        );

        dispatcher.register(
                Commands.literal("showitem")
                        .executes(ctx -> executeShow(ctx.getSource().getPlayerOrException(), null))
                        .redirect(showNode)
        );

        dispatcher.register(
                Commands.literal("flex")
                        .executes(ctx -> executeShow(ctx.getSource().getPlayerOrException(), null))
                        .redirect(showNode)
        );
    }

    public static void onPlayerDisconnect(UUID uuid) {
        LAST_SHOW_MS.remove(uuid);
    }

    private static int executeShow(ServerPlayer player, String rawMessage) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) {
            return 0;
        }

        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty()) {
            stack = player.getOffhandItem();
        }
        if (stack.isEmpty()) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            player.sendSystemMessage(Component.literal("[자랑] 손에 보여줄 아이템을 들고 사용해 주세요!")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }

        long now = System.currentTimeMillis();
        long prev = LAST_SHOW_MS.getOrDefault(player.getUUID(), 0L);
        long remainingMs = COOLDOWN_MS - (now - prev);
        if (remainingMs > 0L) {
            long secs = Math.max(1L, (remainingMs + 999L) / 1000L);
            player.sendSystemMessage(Component.literal("[자랑] 잠시 후 다시 사용할 수 있습니다. (" + secs + "초 남음)")
                    .withStyle(ChatFormatting.YELLOW));
            return 0;
        }
        LAST_SHOW_MS.put(player.getUUID(), now);

        // ItemStack.getDisplayName() builds the bracketed, rarity/name-styled component with full HoverEvent.ShowItem
        MutableComponent itemBadge = Component.empty().append(stack.copy().getDisplayName());
        if (stack.getCount() > 1) {
            itemBadge.append(Component.literal(" ×" + stack.getCount()).withStyle(ChatFormatting.GRAY));
        }

        String note = sanitizeMessage(rawMessage);
        MutableComponent broadcast = Component.literal("[아이템] ")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal(player.getName().getString()).withStyle(ChatFormatting.AQUA));

        if (note.isEmpty()) {
            broadcast.append(Component.literal("님의 장비: ").withStyle(ChatFormatting.GRAY))
                    .append(itemBadge);
        } else {
            broadcast.append(Component.literal(": ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(note + " ").withStyle(ChatFormatting.WHITE))
                    .append(itemBadge);
        }

        var server = player.level().getServer();
        if (server != null) {
            server.getPlayerList().broadcastSystemMessage(broadcast, false);
        } else {
            player.sendSystemMessage(broadcast);
        }
        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.2f);
        return 1;
    }

    private static String sanitizeMessage(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[\\p{Cc}§]", "").trim();
        if (cleaned.length() > MAX_MESSAGE_LENGTH) {
            cleaned = cleaned.substring(0, MAX_MESSAGE_LENGTH);
        }
        return cleaned;
    }
}
