package dev.fourwinds.roads;

import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/**
 * The paving pack: nine stacks of paving in one slot, filled and emptied like a bundle (right-click in an inventory
 * screen, {@link PackClicks}); the rammers take their paving from it. Minecraft 1.12.2 has no bundle sounds: a pack
 * rustles like leather.
 */
final class ClassicPack extends Item {
    static final int BAR_COLOUR = 0x9c7a48;

    ClassicPack() { setMaxStackSize(1); }

    static void sound(EntityPlayer player, boolean in) {
        player.playSound(SoundEvents.ITEM_ARMOR_EQUIP_LEATHER, 0.8f, 0.8f + player.world.rand.nextFloat() * 0.4f);
    }

    /** A right-click on a slot of an inventory screen, on the server: true when the pack took it. */
    static boolean click(Slot slot, EntityPlayer player) {
        ItemStack carried = player.inventory.getItemStack();
        PackClicks.Slot<ItemStack> target = slot(slot, player);
        if (carried.getItem() instanceof ClassicPack)
            return PackClicks.packOnSlot(ClassicToolApi.MC, carried, target, in -> sound(player, in));
        if (slot.getStack().getItem() instanceof ClassicPack)
            return PackClicks.stackOnPack(ClassicToolApi.MC, slot.getStack(), carried, target, player.inventory::setItemStack,
                    in -> sound(player, in));
        return false;
    }

    /** Whether a right-click with {@code carried} on {@code inSlot} is the pack's: the client keeps it from the screen. */
    static boolean claims(ItemStack carried, ItemStack inSlot) {
        if (carried.getItem() instanceof ClassicPack) return carried.getCount() == 1;
        return inSlot.getItem() instanceof ClassicPack && inSlot.getCount() == 1
                && (carried.isEmpty() || Paving.fits(ClassicToolApi.MC, carried));
    }

    /** A slot as {@link PackClicks} sees it, with the rules of 1.17's {@code safeInsert} and {@code safeTake}. */
    static PackClicks.Slot<ItemStack> slot(Slot slot, EntityPlayer player) {
        return new PackClicks.Slot<ItemStack>() {
            @Override public ItemStack get() { return slot.getStack(); }

            @Override public ItemStack insert(ItemStack stack) {
                if (stack.isEmpty() || !slot.isItemValid(stack)) return stack;
                ItemStack here = slot.getStack();
                int n = Math.min(stack.getCount(), slot.getItemStackLimit(stack) - here.getCount());
                n = Math.min(n, stack.getMaxStackSize() - here.getCount());
                if (here.isEmpty()) slot.putStack(stack.splitStack(n));
                else if (ItemStack.areItemsEqual(here, stack) && ItemStack.areItemStackTagsEqual(here, stack) && n > 0) {
                    stack.shrink(n);
                    here.grow(n);
                    slot.putStack(here);
                }
                return stack;
            }

            @Override public ItemStack take(int count, int max) {
                if (!slot.canTakeStack(player)) return ItemStack.EMPTY;
                if (!mayModify() && count < slot.getStack().getCount()) return ItemStack.EMPTY;
                ItemStack taken = slot.decrStackSize(Math.min(count, max));
                if (taken.isEmpty()) return taken;
                if (slot.getStack().isEmpty()) slot.putStack(ItemStack.EMPTY);
                slot.onTake(player, taken);
                return taken;
            }

            @Override public boolean mayModify() { return slot.canTakeStack(player) && slot.isItemValid(slot.getStack()); }
        };
    }

    /** Burnt or blown up: what it held falls out where it was. */
    static void destroyed(EntityItem entity) {
        for (ItemStack stack : Paving.emptyOut(ClassicToolApi.MC, entity.getItem())) {
            entity.world.spawnEntity(new EntityItem(entity.world, entity.posX, entity.posY, entity.posZ, stack));
        }
    }

    @Override public boolean showDurabilityBar(ItemStack stack) { return ClassicToolApi.MC.contents(stack).total() > 0; }

    @Override public double getDurabilityForDisplay(ItemStack stack) {
        return 1 - Math.min(1.0, (double)ClassicToolApi.MC.contents(stack).total() / Paving.CAPACITY);
    }

    @Override public int getRGBDurabilityForDisplay(ItemStack stack) { return BAR_COLOUR; }

    @SideOnly(Side.CLIENT)
    @Override public void addInformation(ItemStack pack, @Nullable World world, List<String> lines, ITooltipFlag flag) {
        Paving.Contents<Item> contents = ClassicToolApi.MC.contents(pack);
        for (Paving.Stored<Item> s : contents.stored)
            lines.add(TextFormatting.GRAY + I18n.format("item.fourwindsroadworks.paving_pack.holds", s.count,
                    I18n.format(s.item.getTranslationKey() + ".name")));
        lines.add(TextFormatting.GRAY + I18n.format("item.fourwindsroadworks.paving_pack.fullness", contents.total(), Paving.CAPACITY));
        lines.add(TextFormatting.DARK_GRAY + I18n.format("item.fourwindsroadworks.paving_pack.use"));
    }
}
