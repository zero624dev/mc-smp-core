package com.zero624.smpcore.mixin;

import com.zero624.smpcore.SmpCoreMod;
import com.zero624.smpcore.cosmetic.CosmeticService;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
public abstract class PlayerDisplayNameMixin {
    @Shadow
    protected abstract MutableComponent decorateDisplayNameComponent(MutableComponent mutableComponent);

    @Inject(method = "getDisplayName", at = @At("RETURN"), cancellable = true)
    private void smpcore$applyCosmeticsAndGuildDisplayName(CallbackInfoReturnable<Component> cir) {
        if ((Object) this instanceof ServerPlayer sp) {
            CosmeticService cosmetics = SmpCoreMod.getCosmetics();
            if (cosmetics == null) return;
            MutableComponent formatted = cosmetics.buildFormattedName(sp);
            if (formatted != null) {
                cir.setReturnValue(this.decorateDisplayNameComponent(formatted));
            }
        }
    }
}
