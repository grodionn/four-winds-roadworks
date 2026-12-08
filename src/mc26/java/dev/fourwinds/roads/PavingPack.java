package dev.fourwinds.roads;

import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

/**
 * A pack for paving: it holds up to {@link Paving#CAPACITY} blocks of paving and nothing else, and a rammer takes its
 * paving from a pack in the player's inventory when there is none loose. It is filled and emptied like a bundle:
 * right-click the pack with paving, or paving with the pack, to put it in; right-click with an empty hand to take a
 * stack out. It has no screen of its own that could be left open. A pack burnt in lava or blown up drops what it held.
 * What goes in and out is {@link Paving}'s.
 */
final class PavingPack extends Item {
    PavingPack(Properties properties) { super(properties.stacksTo(1)); }

    private static void sound(Player player, boolean in) {
        player.playSound(in ? SoundEvents.BUNDLE_INSERT : SoundEvents.BUNDLE_REMOVE_ONE, 0.8f,
                0.8f + player.level().getRandom().nextFloat() * 0.4f);
    }

    // The pack carried on the cursor, right-clicked on a slot.
    @Override public boolean overrideStackedOnOther(ItemStack pack, Slot slot, ClickAction action, Player player) {
        if (action != ClickAction.SECONDARY || pack.getCount() != 1) return false;
        ItemStack other = slot.getItem();
        if (other.isEmpty()) {
            Paving.removeOne(pack).ifPresent(out -> {
                Paving.putBack(pack, slot.safeInsert(out));
                sound(player, false);
            });
        } else if (Paving.fits(other)) {
            int room = Paving.CAPACITY - Paving.contents(pack).total();
            if (room > 0) {
                ItemStack taken = slot.safeTake(other.getCount(), room, player);
                Paving.insert(pack, taken);
                if (!taken.isEmpty()) slot.safeInsert(taken);   // never happens: what was taken fitted
                sound(player, true);
            }
        }
        return true;
    }

    // Something carried on the cursor, right-clicked on the pack in its slot.
    @Override public boolean overrideOtherStackedOnMe(ItemStack pack, ItemStack other, Slot slot, ClickAction action,
                                                     Player player, SlotAccess access) {
        if (action != ClickAction.SECONDARY || pack.getCount() != 1 || !slot.allowModification(player)) return false;
        if (other.isEmpty()) {
            Paving.removeOne(pack).ifPresent(out -> {
                access.set(out);
                sound(player, false);
            });
            return true;
        }
        if (!Paving.fits(other)) return false;
        if (Paving.insert(pack, other) > 0) sound(player, true);
        return true;
    }

    @Override public void onDestroyed(ItemEntity entity) {
        var stacks = Paving.emptyOut(entity.getItem());
        if (!stacks.isEmpty()) ItemUtils.onContainerDestroyed(entity, stacks.stream());
    }

    @Override public boolean isBarVisible(ItemStack pack) { return Paving.contents(pack).total() > 0; }

    @Override public int getBarWidth(ItemStack pack) { return Math.min(13, Mth.ceil(13f * Paving.contents(pack).total() / Paving.CAPACITY)); }

    @Override public int getBarColor(ItemStack pack) { return 0x9c7a48; }

    @Override public void appendHoverText(ItemStack pack, TooltipContext context, TooltipDisplay display, Consumer<Component> lines,
                                          TooltipFlag flag) {
        Paving.Contents contents = Paving.contents(pack);
        for (Paving.Stored s : contents.stored())
            lines.accept(Component.translatable("item.fourwindsroadworks.paving_pack.holds", s.count(),
                    Component.translatable(s.item().getDescriptionId())).withStyle(ChatFormatting.GRAY));
        lines.accept(Component.translatable("item.fourwindsroadworks.paving_pack.fullness", contents.total(), Paving.CAPACITY)
                .withStyle(ChatFormatting.GRAY));
        lines.accept(Component.translatable("item.fourwindsroadworks.paving_pack.use").withStyle(ChatFormatting.DARK_GRAY));
    }
}
