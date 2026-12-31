package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.*; // 1.16.5 defines TagKey here.
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.tags.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * A pack stores only the item and count. Reject stacks with custom data because unpacking can't restore it.
 * {@link ToolApi} handles the version-specific storage format.
 */
final class Paving {
    static final int CAPACITY = 9 * 64;
    static final TagKey<Item> HOLDS = ToolApi.itemTag("paving_pack");

    private Paving() {}

    record Stored(Item item, int count) {}

    /** The last entry is the next one to unpack. Adding more of an existing material moves it to the end. */
    record Contents(List<Stored> stored) {
        static final Contents EMPTY = new Contents(List.of());

        Contents {
            stored = List.copyOf(stored);
        }

        int total() {
            int sum = 0;
            for (Stored s : stored)
                sum += s.count();
            return sum;
        }

        Contents add(Item item, int count) {
            var list = new ArrayList<Stored>(stored.size() + 1);
            for (Stored s : stored)
                if (s.item() != item)
                    list.add(s);
                else
                    count += s.count();
            list.add(new Stored(item, count));
            return new Contents(list);
        }

        Contents remove(int index, int count) {
            var list = new ArrayList<>(stored);
            Stored s = list.get(index);
            if (s.count() > count)
                list.set(index, new Stored(s.item(), s.count() - count));
            else
                list.remove(index);
            return new Contents(list);
        }
    }

    static Contents contents(ItemStack pack) { return ToolApi.contents(pack); }

    static boolean fits(ItemStack stack) {
        return !stack.isEmpty() && RoadCompat.is(stack, HOLDS) && !(stack.getItem() instanceof PavingPack)
                && ToolApi.plain(stack);
    }

    /** Shrinks the source stack by the number of items returned. */
    static int insert(ItemStack pack, ItemStack stack) {
        if (!fits(stack)) return 0;
        Contents contents = contents(pack);
        int moved = Math.min(stack.getCount(), CAPACITY - contents.total());
        if (moved <= 0) return 0;
        ToolApi.setContents(pack, contents.add(stack.getItem(), moved));
        stack.shrink(moved);
        return moved;
    }

    static Optional<ItemStack> removeOne(ItemStack pack) {
        Contents contents = contents(pack);
        if (contents.stored().isEmpty()) return Optional.empty();
        int last = contents.stored().size() - 1;
        Stored s = contents.stored().get(last);
        var stack = new ItemStack(s.item(), Math.min(s.count(), ToolApi.maxStack(s.item())));
        ToolApi.setContents(pack, contents.remove(last, stack.getCount()));
        return Optional.of(stack);
    }

    static void putBack(ItemStack pack, ItemStack left) {
        if (!left.isEmpty()) ToolApi.setContents(pack, contents(pack).add(left.getItem(), left.getCount()));
    }

    static List<ItemStack> emptyOut(ItemStack pack) {
        Contents contents = contents(pack);
        var stacks = new ArrayList<ItemStack>();
        if (contents.stored().isEmpty()) return stacks;
        ToolApi.setContents(pack, Contents.EMPTY);
        for (Stored s : contents.stored()) {
            int max = ToolApi.maxStack(s.item());
            for (int left = s.count(); left > 0; left -= max)
                stacks.add(new ItemStack(s.item(), Math.min(left, max)));
        }
        return stacks;
    }

    static boolean has(Player player, TagKey<Item> paving) { return take(player, paving, true); }

    /** Check a whole row without reserving or moving any items, including the last stack in a pack. */
    static boolean enough(Player player, TagKey<Item> paving, int need) {
        if (need <= 1) return has(player, paving);
        for (var items : List.of(ToolApi.mainItems(player), ToolApi.offhand(player))) {
            for (ItemStack stack : items) {
                if (stack.isEmpty()) continue;
                if (stack.getItem() instanceof PavingPack) {
                    for (Stored s : contents(stack).stored()) {
                        if (RoadCompat.is(new ItemStack(s.item()), paving)) need -= s.count();
                    }
                } else if (RoadCompat.is(stack, paving)) need -= stack.getCount();
                if (need <= 0) return true;
            }
        }
        return false;
    }

    /** Consume loose paving first, then look inside packs. */
    static boolean take(Player player, TagKey<Item> paving, boolean simulate) {
        var lists = List.of(ToolApi.mainItems(player), ToolApi.offhand(player));
        for (var list : lists) {
            for (ItemStack s : list) {
                if (!s.isEmpty() && RoadCompat.is(s, paving) && !(s.getItem() instanceof PavingPack)) {
                    if (!simulate) s.shrink(1);
                    return true;
                }
            }
        }
        for (var list : lists) {
            for (ItemStack s : list) {
                if (!(s.getItem() instanceof PavingPack)) continue;
                var stored = contents(s).stored();
                for (int i = stored.size() - 1; i >= 0; i--) {
                    if (!RoadCompat.is(new ItemStack(stored.get(i).item()), paving)) continue;
                    if (!simulate) ToolApi.setContents(s, contents(s).remove(i, 1));
                    return true;
                }
            }
        }
        return false;
    }
}
