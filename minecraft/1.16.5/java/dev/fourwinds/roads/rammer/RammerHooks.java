package dev.fourwinds.roads.rammer;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** Inventory and destruction hooks missing from Minecraft 1.16.5. */
public final class RammerHooks {
    private RammerHooks() {}

    /** Return true to cancel vanilla handling of this inventory click. */
    public static boolean packClick(Slot slot, Player player) { return PavingPack.click(slot, player); }

    public static void itemDestroyed(ItemEntity entity) {
        if (entity.getItem().getItem() instanceof PavingPack) PavingPack.destroyed(entity);
    }

    /** Width in pixels, or -1 to hide the bar. */
    public static int packBar(ItemStack stack) { return stack.getItem() instanceof PavingPack ? PavingPack.bar(stack) : -1; }

    public static int packBarColour() { return PavingPack.BAR_COLOUR; }
}
