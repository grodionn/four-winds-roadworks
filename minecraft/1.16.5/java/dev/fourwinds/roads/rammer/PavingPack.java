package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.RoadGame;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * Minecraft 1.16.5 predates bundles. PackClickMixin forwards inventory clicks, PackEntityMixin handles
 * destruction and PackBarMixin draws the fill bar. Keep capacity and item checks in {@link Paving}.
 */
final class PavingPack extends Item {
    static final int BAR_COLOUR = 0x9c7a48;

    PavingPack(Properties properties) { super(properties.stacksTo(1)); }

    // Bundle sounds don't exist yet on 1.16.5.
    private static void sound(Player player, boolean in) {
        player.playSound(SoundEvents.ARMOR_EQUIP_LEATHER, 0.8f, 0.8f + player.level.getRandom().nextFloat() * 0.4f);
    }

    /** Called on both sides. Return true only when the pack consumes the click. */
    static boolean click(Slot slot, Player player) {
        ItemStack carried = player.inventory.getCarried();
        if (carried.getItem() instanceof PavingPack) return onSlot(carried, slot, player);
        if (slot.getItem().getItem() instanceof PavingPack) return onPack(slot.getItem(), carried, slot, player);
        return false;
    }

    // With the pack on the cursor, put back anything the slot rejects.
    private static boolean onSlot(ItemStack pack, Slot slot, Player player) {
        if (pack.getCount() != 1) return false;
        ItemStack other = slot.getItem();
        if (other.isEmpty()) {
            Paving.removeOne(pack).ifPresent(out -> {
                Paving.putBack(pack, insert(slot, out));
                sound(player, false);
            });
        } else if (Paving.fits(other)) {
            int room = Paving.CAPACITY - Paving.contents(pack).total();
            if (room > 0) {
                ItemStack taken = take(slot, other.getCount(), room, player);
                Paving.insert(pack, taken);
                if (!taken.isEmpty()) insert(slot, taken);
                sound(player, true);
            }
        }
        return true;
    }

    // A pack in a locked slot must stay untouched, even with an empty cursor.
    private static boolean onPack(ItemStack pack, ItemStack other, Slot slot, Player player) {
        if (pack.getCount() != 1 || !mayModify(slot, player)) return false;
        if (other.isEmpty()) {
            Paving.removeOne(pack).ifPresent(out -> {
                player.inventory.setCarried(out);
                sound(player, false);
            });
            return true;
        }
        if (!Paving.fits(other)) return false;
        if (Paving.insert(pack, other) > 0) sound(player, true);
        return true;
    }

    // Backport the safe slot operations introduced in 1.17.

    private static boolean mayModify(Slot slot, Player player) { return slot.mayPickup(player) && slot.mayPlace(slot.getItem()); }

    private static ItemStack insert(Slot slot, ItemStack stack) {
        if (stack.isEmpty() || !slot.mayPlace(stack)) return stack;
        ItemStack here = slot.getItem();
        int n = Math.min(stack.getCount(), slot.getMaxStackSize(stack) - here.getCount());
        if (here.isEmpty()) slot.set(stack.split(n));
        else if (ItemStack.isSame(here, stack) && ItemStack.tagMatches(here, stack) && n > 0) {
            stack.shrink(n);
            here.grow(n);
            slot.set(here);
        }
        return stack;
    }

    private static ItemStack take(Slot slot, int count, int max, Player player) {
        if (!slot.mayPickup(player)) return ItemStack.EMPTY;
        if (!mayModify(slot, player) && count < slot.getItem().getCount()) return ItemStack.EMPTY;
        ItemStack taken = slot.remove(Math.min(count, max));
        if (taken.isEmpty()) return taken;
        if (slot.getItem().isEmpty()) slot.set(ItemStack.EMPTY);
        slot.onTake(player, taken);
        return taken;
    }

    static void destroyed(ItemEntity entity) {
        for (ItemStack stack : Paving.emptyOut(entity.getItem()))
            entity.level.addFreshEntity(new ItemEntity(entity.level, entity.getX(), entity.getY(), entity.getZ(), stack));
    }

    /** Fill in pixels (0 to 13), or -1 to hide the bar. */
    static int bar(ItemStack pack) {
        int total = Paving.contents(pack).total();
        return total <= 0 ? -1 : Math.min(13, (int)Math.ceil(13f * total / Paving.CAPACITY));
    }

    @Override public void appendHoverText(ItemStack pack, Level level, List<Component> lines, TooltipFlag flag) {
        Paving.Contents contents = Paving.contents(pack);
        for (Paving.Stored s : contents.stored())
            lines.add(RoadGame.translated("item.fourwindsroadworks.paving_pack.holds", s.count(),
                    RoadGame.translated(s.item().getDescriptionId())).withStyle(ChatFormatting.GRAY));
        lines.add(RoadGame.translated("item.fourwindsroadworks.paving_pack.fullness", contents.total(), Paving.CAPACITY)
                .withStyle(ChatFormatting.GRAY));
        lines.add(RoadGame.translated("item.fourwindsroadworks.paving_pack.use").withStyle(ChatFormatting.DARK_GRAY));
    }
}
