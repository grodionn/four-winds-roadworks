package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * What a {@link PavingPack} holds and how paving goes in and out, the same in every version; the item itself, and
 * where on the stack the contents are kept ({@link ToolApi#contents}), are the version's.
 *
 * <p>It makes nothing out of nothing. What a pack holds is kept on the pack's own item as an item and a count, and
 * only plain paving goes in (nothing named, enchanted or otherwise changed), so nothing is lost on the way in or out.
 * Every move takes from one side exactly what it gives to the other, on the server, as vanilla's bundle does; a pack
 * never goes into a pack.
 */
final class Paving {
    /** Blocks of paving one pack holds, all kinds together: nine stacks. */
    static final int CAPACITY = 9 * 64;
    /** What a pack holds: {@code fourwindsroadworks:paving_pack}, the three pavings by default. */
    static final TagKey<Item> HOLDS = ToolApi.itemTag("paving_pack");

    private Paving() {}

    /** One kind of paving in a pack and how many. */
    record Stored(Item item, int count) {}

    /** What a pack holds, the kind put in last at the end. Never empty of count: an emptied kind is dropped. */
    record Contents(List<Stored> stored) {
        static final Contents EMPTY = new Contents(List.of());

        Contents { stored = List.copyOf(stored); }

        int total() {
            int sum = 0;
            for (Stored s : stored) sum += s.count();
            return sum;
        }

        Contents add(Item item, int count) {
            var list = new ArrayList<Stored>(stored.size() + 1);
            for (Stored s : stored) if (s.item() != item) list.add(s); else count += s.count();
            list.add(new Stored(item, count));
            return new Contents(list);
        }

        Contents remove(int index, int count) {
            var list = new ArrayList<>(stored);
            Stored s = list.get(index);
            if (s.count() > count) list.set(index, new Stored(s.item(), s.count() - count));
            else list.remove(index);
            return new Contents(list);
        }
    }

    static Contents contents(ItemStack pack) { return ToolApi.contents(pack); }

    /** Goes into a pack: plain paving, as it comes from the crafting table. */
    static boolean fits(ItemStack stack) {
        return !stack.isEmpty() && stack.is(HOLDS) && !(stack.getItem() instanceof PavingPack) && ToolApi.plain(stack);
    }

    /** Puts as much of {@code stack} in as there is room for, taking it from the stack; how much went in. */
    static int insert(ItemStack pack, ItemStack stack) {
        if (!fits(stack)) return 0;
        Contents contents = contents(pack);
        int moved = Math.min(stack.getCount(), CAPACITY - contents.total());
        if (moved <= 0) return 0;
        ToolApi.setContents(pack, contents.add(stack.getItem(), moved));
        stack.shrink(moved);
        return moved;
    }

    /** Takes out one stack of the kind put in last, or nothing. */
    static Optional<ItemStack> removeOne(ItemStack pack) {
        Contents contents = contents(pack);
        if (contents.stored().isEmpty()) return Optional.empty();
        int last = contents.stored().size() - 1;
        Stored s = contents.stored().get(last);
        var stack = new ItemStack(s.item(), Math.min(s.count(), ToolApi.maxStack(s.item())));
        ToolApi.setContents(pack, contents.remove(last, stack.getCount()));
        return Optional.of(stack);
    }

    /** Puts back what did not fit where it was taken to. */
    static void putBack(ItemStack pack, ItemStack left) {
        if (!left.isEmpty()) ToolApi.setContents(pack, contents(pack).add(left.getItem(), left.getCount()));
    }

    /** Empties the pack and returns what it held, in stacks. */
    static List<ItemStack> emptyOut(ItemStack pack) {
        Contents contents = contents(pack);
        var stacks = new ArrayList<ItemStack>();
        if (contents.stored().isEmpty()) return stacks;
        ToolApi.setContents(pack, Contents.EMPTY);
        for (Stored s : contents.stored()) {
            int max = ToolApi.maxStack(s.item());
            for (int left = s.count(); left > 0; left -= max) stacks.add(new ItemStack(s.item(), Math.min(left, max)));
        }
        return stacks;
    }

    /** Somewhere in the player's inventory there is paving of this tag, loose or in a pack. */
    static boolean has(Player player, TagKey<Item> paving) { return take(player, paving, true); }

    /** Takes one paving of this tag from the player: loose first, then from a pack. Whether there was one. */
    static boolean take(Player player, TagKey<Item> paving, boolean simulate) {
        var lists = List.of(ToolApi.mainItems(player), ToolApi.offhand(player));
        for (var list : lists) {
            for (ItemStack s : list) {
                if (!s.isEmpty() && s.is(paving) && !(s.getItem() instanceof PavingPack)) {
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
                    if (!new ItemStack(stored.get(i).item()).is(paving)) continue;
                    if (!simulate) ToolApi.setContents(s, contents(s).remove(i, 1));
                    return true;
                }
            }
        }
        return false;
    }
}
