package com.zero624.smpcore.mixin;

import com.zero624.smpcore.challenge.ChallengeService;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractContainerMenu.class)
public abstract class BombContainerGuardMixin {
    @Shadow
    @Final
    public NonNullList<Slot> slots;

    @Shadow
    public abstract ItemStack getCarried();

    @Shadow
    public abstract void broadcastFullState();

    @Inject(method = "clicked", at = @At("HEAD"), cancellable = true)
    private void smpcore$blockBombTransfer(int slotId, int button, ContainerInput input, Player player, CallbackInfo ci) {
        if (!(player instanceof ServerPlayer sp)) return;
        boolean carriedBomb = ChallengeService.isBombTag(this.getCarried());
        boolean slotBomb = (slotId >= 0 && slotId < this.slots.size())
                && ChallengeService.isBombTag(this.slots.get(slotId).getItem());
        boolean hotbarBomb = (input == ContainerInput.SWAP && button >= 0 && button < 9)
                && ChallengeService.isBombTag(sp.getInventory().getItem(button));
        boolean offhandBomb = (input == ContainerInput.SWAP && button == 40)
                && ChallengeService.isBombTag(sp.getOffhandItem());

        if (!carriedBomb && !slotBomb && !hotbarBomb && !offhandBomb) {
            return;
        }

        boolean isOwnInventory = ((Object) this instanceof InventoryMenu);
        boolean isDropAttempt = (slotId == AbstractContainerMenu.SLOT_CLICKED_OUTSIDE || input == ContainerInput.THROW);

        // Block any interaction with bomb item inside non-inventory containers, or any throw/outside-drop
        if (!isOwnInventory || isDropAttempt) {
            this.broadcastFullState();
            ci.cancel();
        }
    }
}
