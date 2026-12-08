package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.RammerHooks;
import java.util.List;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A right-click on a slot with a paving pack, or on a paving pack: filled and emptied like a bundle. */
@Mixin(AbstractContainerMenu.class)
abstract class PackClickMixin {
    @Inject(method = "doClick", at = @At("HEAD"), cancellable = true)
    private void fourwinds$pack(int slotId, int button, ClickType type, Player player, CallbackInfoReturnable<ItemStack> ci) {
        List<Slot> slots = ((AbstractContainerMenu)(Object)this).slots;
        if (type != ClickType.PICKUP || button != 1 || slotId < 0 || slotId >= slots.size()) return;
        if (RammerHooks.packClick(slots.get(slotId), player)) ci.setReturnValue(ItemStack.EMPTY);
    }
}
