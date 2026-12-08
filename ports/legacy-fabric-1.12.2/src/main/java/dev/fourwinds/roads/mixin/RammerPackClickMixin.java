package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricPack;
import java.util.List;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.slot.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.util.ItemAction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A right-click on a slot that fills or empties a paving pack. The client foresees the click as the server does it,
 * so both answer the same and the server keeps the client's slots.
 */
@Mixin(ScreenHandler.class)
abstract class RammerPackClickMixin {
    @Shadow public List<Slot> slots;

    @Inject(method = "method_3252", at = @At("HEAD"), cancellable = true)
    private void fourwinds$packClick(int slot, int button, ItemAction action, PlayerEntity player, CallbackInfoReturnable<ItemStack> ci) {
        if (action != ItemAction.PICKUP || button != 1 || slot < 0 || slot >= slots.size()) return;
        if (FabricPack.click(slots.get(slot), player)) ci.setReturnValue(ItemStack.EMPTY);
    }
}
