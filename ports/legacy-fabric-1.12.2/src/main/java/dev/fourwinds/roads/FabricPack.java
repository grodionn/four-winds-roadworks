package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.client.TooltipContext;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.slot.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.Sounds;
import net.minecraft.util.Formatting;
import net.minecraft.world.World;

/**
 * The paving pack: nine stacks of paving in one slot, filled and emptied like a bundle (right-click in an inventory
 * screen, {@link PackClicks}); the rammers take their paving from it. Minecraft 1.12.2 has no bundle sounds: a pack
 * rustles like leather. Its fullness shows as a bar under it ({@code FabricPackBarMixin}).
 */
public final class FabricPack extends Item {
    public static final int BAR_COLOUR = 0x9c7a48;

    FabricPack() { setMaxCount(1); }

    static void sound(PlayerEntity player, boolean in) {
        player.playSound(Sounds.ITEM_ARMOR_EQUIP_LEATHER, 0.8f, 0.8f + player.world.random.nextFloat() * 0.4f);
    }

    /**
     * A right-click on a slot of an inventory screen, on the server and the client alike (the client foresees what
     * the server does): true when the pack took it.
     */
    public static boolean click(Slot slot, PlayerEntity player) {
        ItemStack carried = player.inventory.getCursorStack();
        if (!claims(carried, slot.getStack())) return false;
        PackClicks.Slot<ItemStack> target = slot(slot, player);
        if (carried.getItem() instanceof FabricPack)
            return PackClicks.packOnSlot(FabricToolApi.MC, carried, target, in -> sound(player, in));
        return PackClicks.stackOnPack(FabricToolApi.MC, slot.getStack(), carried, target, player.inventory::setCursorStack,
                in -> sound(player, in));
    }

    /** Whether a right-click with {@code carried} on {@code inSlot} is the pack's. */
    static boolean claims(ItemStack carried, ItemStack inSlot) {
        if (carried.getItem() instanceof FabricPack) return carried.getCount() == 1;
        return inSlot.getItem() instanceof FabricPack && inSlot.getCount() == 1
                && (carried.isEmpty() || Paving.fits(FabricToolApi.MC, carried));
    }

    /** A slot as {@link PackClicks} sees it, with the rules of 1.17's {@code safeInsert} and {@code safeTake}. */
    static PackClicks.Slot<ItemStack> slot(Slot slot, PlayerEntity player) {
        return new PackClicks.Slot<ItemStack>() {
            @Override public ItemStack get() { return slot.getStack(); }

            @Override public ItemStack insert(ItemStack stack) {
                if (stack.isEmpty() || !slot.canInsert(stack)) return stack;
                ItemStack here = slot.getStack();
                int n = Math.min(stack.getCount(), slot.getMaxStackAmount(stack) - here.getCount());
                n = Math.min(n, stack.getMaxCount() - here.getCount());
                if (here.isEmpty()) slot.setStack(stack.split(n));
                else if (ItemStack.equalsIgnoreNbt(here, stack) && ItemStack.equalsIgnoreDamage(here, stack) && n > 0) {
                    stack.decrement(n);
                    here.increment(n);
                    slot.setStack(here);
                }
                return stack;
            }

            @Override public ItemStack take(int count, int max) {
                if (!slot.canTakeItems(player)) return ItemStack.EMPTY;
                if (!mayModify() && count < slot.getStack().getCount()) return ItemStack.EMPTY;
                ItemStack taken = slot.takeStack(Math.min(count, max));
                if (taken.isEmpty()) return taken;
                if (slot.getStack().isEmpty()) slot.setStack(ItemStack.EMPTY);
                slot.method_3298(player, taken);
                return taken;
            }

            @Override public boolean mayModify() { return slot.canTakeItems(player) && slot.canInsert(slot.getStack()); }
        };
    }

    /** Burnt or blown up: what it held falls out where it was. */
    public static void destroyed(ItemEntity entity) {
        if (entity.world.isClient || !(entity.getItemStack().getItem() instanceof FabricPack)) return;
        for (ItemStack stack : Paving.emptyOut(FabricToolApi.MC, entity.getItemStack()))
            entity.world.spawnEntity(new ItemEntity(entity.world, entity.x, entity.y, entity.z, stack));
    }

    /** How full the bar under the pack is, 0 to 1; none when it is empty. */
    public static double fullness(ItemStack pack) {
        return Math.min(1.0, (double)FabricToolApi.MC.contents(pack).total() / Paving.CAPACITY);
    }

    @Override public void appendTooltips(ItemStack pack, World world, List<String> lines, TooltipContext flag) {
        Paving.Contents<Item> contents = FabricToolApi.MC.contents(pack);
        for (Paving.Stored<Item> s : contents.stored)
            lines.add(Formatting.GRAY + I18n.translate("item.fourwindsroadworks.paving_pack.holds", s.count,
                    I18n.translate(s.item.getTranslationKey() + ".name")));
        lines.add(Formatting.GRAY + I18n.translate("item.fourwindsroadworks.paving_pack.fullness", contents.total(), Paving.CAPACITY));
        lines.add(Formatting.DARK_GRAY + I18n.translate("item.fourwindsroadworks.paving_pack.use"));
    }
}
