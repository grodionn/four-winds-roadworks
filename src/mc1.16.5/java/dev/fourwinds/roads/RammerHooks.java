package dev.fourwinds.roads;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** What the mixins call: the paving pack's hooks that Minecraft 1.16.5 lacks. */
public final class RammerHooks {
    private RammerHooks() {}

    /** A right-click on a slot of an inventory screen: true when a paving pack took it. */
    public static boolean packClick(Slot slot, Player player) { return PavingPack.click(slot, player); }

    /** An item on the ground was destroyed: a paving pack drops what it held. */
    public static void itemDestroyed(ItemEntity entity) {
        if (entity.getItem().getItem() instanceof PavingPack) PavingPack.destroyed(entity);
    }

    /** The width of a pack's fullness bar, or -1 for none. */
    public static int packBar(ItemStack stack) { return stack.getItem() instanceof PavingPack ? PavingPack.bar(stack) : -1; }

    public static int packBarColour() { return PavingPack.BAR_COLOUR; }
}
