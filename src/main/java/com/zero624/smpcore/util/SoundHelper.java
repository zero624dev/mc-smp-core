package com.zero624.smpcore.util;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

public final class SoundHelper {
    private SoundHelper() {}

    /**
     * Plays a sound strictly to the given player only (never broadcast to other players).
     */
    public static void play(ServerPlayer player, SoundEvent sound, float volume, float pitch) {
        if (player == null || player.connection == null) return;
        player.connection.send(new ClientboundSoundPacket(
                BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound),
                SoundSource.MASTER,
                player.getX(),
                player.getY(),
                player.getZ(),
                volume,
                pitch,
                player.getRandom().nextLong()
        ));
    }
}
