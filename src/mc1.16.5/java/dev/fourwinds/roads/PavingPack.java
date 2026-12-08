package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * A pack for paving: it holds up to {@link Paving#CAPACITY} blocks of paving and nothing else, and a rammer takes its
 * paving from a pack in the player's inventory when there is none loose. It is filled and emptied like a bundle
 * ({@link PackClicks}, called from {@code PackClickMixin}); a pack burnt in lava or blown up drops what it held
 * ({@code PackEntityMixin}); how full it is shows as a bar ({@code PackBarMixin}).
 */
final class PavingPack extends Item {
    PavingPack(Properties properties) { super(properties.stacksTo(1)); }

    /**
     * Minecraft 1.16.5 has no bundle and no bundle sounds: a pack rustles like leather.
     */
    static void sound(Player player, boolean in) {
        player.playSound(SoundEvents.ARMOR_EQUIP_LEATHER, 0.8f, 0.8f + player.level.getRandom().nextFloat() * 0.4f);
    }

    /** A right-click in an inventory screen: true when the pack took it. Both sides run it, as the screen does. */
    static boolean click(Slot slot, Player player) {
        ItemStack carried = player.inventory.getCarried();
        PackClicks.Slot<ItemStack> target = slot(slot, player);
        if (carried.getItem() instanceof PavingPack)
            return PackClicks.packOnSlot(ToolApi.MC, carried, target, in -> sound(player, in));
        if (slot.getItem().getItem() instanceof PavingPack)
            return PackClicks.stackOnPack(ToolApi.MC, slot.getItem(), carried, target, player.inventory::setCarried, in -> sound(player, in));
        return false;
    }

    /** A slot as {@link PackClicks} sees it, with the rules of 1.17's {@code safeInsert} and {@code safeTake}. */
    static PackClicks.Slot<ItemStack> slot(Slot slot, Player player) {
        return new PackClicks.Slot<ItemStack>() {
            @Override public ItemStack get() { return slot.getItem(); }

            @Override public ItemStack insert(ItemStack stack) {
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

            @Override public ItemStack take(int count, int max) {
                if (!slot.mayPickup(player)) return ItemStack.EMPTY;
                if (!mayModify() && count < slot.getItem().getCount()) return ItemStack.EMPTY;
                ItemStack taken = slot.remove(Math.min(count, max));
                if (taken.isEmpty()) return taken;
                if (slot.getItem().isEmpty()) slot.set(ItemStack.EMPTY);
                slot.onTake(player, taken);
                return taken;
            }

            @Override public boolean mayModify() { return slot.mayPickup(player) && slot.mayPlace(slot.getItem()); }
        };
    }

    /** Burnt or blown up: what it held falls out where it was. */
    static void destroyed(ItemEntity entity) {
        for (ItemStack stack : Paving.emptyOut(ToolApi.MC, entity.getItem())) {
            entity.level.addFreshEntity(new ItemEntity(entity.level, entity.getX(), entity.getY(), entity.getZ(), stack));
        }
    }

    @Override public void appendHoverText(ItemStack pack, Level level, List<Component> lines, TooltipFlag flag) {
        Paving.Contents<Item> contents = ToolApi.MC.contents(pack);
        for (Paving.Stored<Item> s : contents.stored)
            lines.add(new TranslatableComponent("item.fourwindsroadworks.paving_pack.holds", s.count,
                    new TranslatableComponent(s.item.getDescriptionId())).withStyle(ChatFormatting.GRAY));
        lines.add(new TranslatableComponent("item.fourwindsroadworks.paving_pack.fullness", contents.total(), Paving.CAPACITY)
                .withStyle(ChatFormatting.GRAY));
        lines.add(new TranslatableComponent("item.fourwindsroadworks.paving_pack.use").withStyle(ChatFormatting.DARK_GRAY));
    }

    /** How full the pack is, 0 to 13 pixels of the bar under it, or -1 for no bar. */
    static int bar(ItemStack pack) {
        int total = ToolApi.MC.contents(pack).total();
        return total <= 0 ? -1 : Math.min(13, (int)Math.ceil(13f * total / Paving.CAPACITY));
    }

    static final int BAR_COLOUR = 0x9c7a48;
}
