package com.zero624.smpcore.mixin;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.cosmetic.CosmeticService;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public abstract class ServerPlayerTabListMixin {
    @Inject(method = "getTabListDisplayName", at = @At("HEAD"), cancellable = true)
    private void smpcore$applyCosmeticsAndGuildTabName(CallbackInfoReturnable<Component> cir) {
        CosmeticService cosmetics = SmpCoreMod.getCosmetics();
        if (cosmetics == null) return;
        MutableComponent formatted = cosmetics.buildFormattedName((ServerPlayer) (Object) this);
        if (formatted != null) {
            cir.setReturnValue(formatted);
        }
    }
}
