package com.zero624.smpcore.mixin;

import com.zero624.smpcore.SmpCoreMod;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public abstract class LivingEntityConsumeMixin {
    @Shadow
    protected ItemStack useItem;

    @Inject(
            method = "completeUsingItem",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/ItemStack;finishUsingItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;"
            )
    )
    private void smpcore$onCompleteUsingItem(CallbackInfo ci) {
        if (!((Object) this instanceof ServerPlayer sp)) return;
        if (this.useItem == null || this.useItem.isEmpty()) return;
        FoodProperties food = this.useItem.get(DataComponents.FOOD);
        if (food == null) return;
        if (SmpCoreMod.getChallenges() != null) {
            SmpCoreMod.getChallenges().onFoodConsumed(sp, this.useItem.getItem(), food);
        }
    }
}
