package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * What a paving pack holds and how paving goes in and out, the same as on the newer versions
 * ({@code src/main/java/dev/fourwinds/roads/Paving.java}); where on the stack the contents are kept, and what a kind
 * of item is, are the version's ({@link RammerPlatform}).
 *
 * <p>It makes nothing out of nothing. What a pack holds is kept on the pack's own item as an item and a count, and
 * only plain paving goes in (nothing named, enchanted or otherwise changed), so nothing is lost on the way in or out.
 * Every move takes from one side exactly what it gives to the other, on the server; a pack never goes into a pack.
 */
final class Paving {
    /** Blocks of paving one pack holds, all kinds together: nine stacks. */
    static final int CAPACITY = 9 * 64;

    private Paving() {}

    /** One kind of paving in a pack and how many. */
    static final class Stored<K> {
        final K item;
        final int count;
        Stored(K item, int count) { this.item = item; this.count = count; }
    }

    /** What a pack holds, the kind put in last at the end. Never empty of count: an emptied kind is dropped. */
    static final class Contents<K> {
        final List<Stored<K>> stored;

        Contents(List<Stored<K>> stored) { this.stored = Collections.unmodifiableList(new ArrayList<>(stored)); }

        static <K> Contents<K> empty() { return new Contents<>(Collections.<Stored<K>>emptyList()); }

        int total() {
            int sum = 0;
            for (Stored<K> s : stored) sum += s.count;
            return sum;
        }

        Contents<K> add(K item, int count) {
            List<Stored<K>> list = new ArrayList<>(stored.size() + 1);
            for (Stored<K> s : stored) if (!s.item.equals(item)) list.add(s); else count += s.count;
            list.add(new Stored<>(item, count));
            return new Contents<>(list);
        }

        Contents<K> remove(int index, int count) {
            List<Stored<K>> list = new ArrayList<>(stored);
            Stored<K> s = list.get(index);
            if (s.count > count) list.set(index, new Stored<>(s.item, s.count - count));
            else list.remove(index);
            return new Contents<>(list);
        }
    }

    /** Goes into a pack: plain paving, as it comes from the crafting table. */
    static <I> boolean fits(RammerPlatform<?, ?, ?, ?, I, ?> mc, I stack) {
        return !mc.empty(stack) && mc.packable(stack) && !mc.isPack(stack) && mc.plain(stack);
    }

    /** Puts as much of {@code stack} in as there is room for, taking it from the stack; how much went in. */
    static <I, K> int insert(RammerPlatform<?, ?, ?, ?, I, K> mc, I pack, I stack) {
        if (!fits(mc, stack)) return 0;
        Contents<K> contents = mc.contents(pack);
        int moved = Math.min(mc.count(stack), CAPACITY - contents.total());
        if (moved <= 0) return 0;
        mc.setContents(pack, contents.add(mc.kind(stack), moved));
        mc.shrink(stack, moved);
        return moved;
    }

    /** Takes out one stack of the kind put in last, or null. */
    static <I, K> I removeOne(RammerPlatform<?, ?, ?, ?, I, K> mc, I pack) {
        Contents<K> contents = mc.contents(pack);
        if (contents.stored.isEmpty()) return null;
        int last = contents.stored.size() - 1;
        Stored<K> s = contents.stored.get(last);
        int count = Math.min(s.count, mc.maxStack(s.item));
        mc.setContents(pack, contents.remove(last, count));
        return mc.stack(s.item, count);
    }

    /** Puts back what did not fit where it was taken to. */
    static <I, K> void putBack(RammerPlatform<?, ?, ?, ?, I, K> mc, I pack, I left) {
        if (!mc.empty(left)) mc.setContents(pack, mc.contents(pack).add(mc.kind(left), mc.count(left)));
    }

    /** Empties the pack and returns what it held, in stacks. */
    static <I, K> List<I> emptyOut(RammerPlatform<?, ?, ?, ?, I, K> mc, I pack) {
        Contents<K> contents = mc.contents(pack);
        List<I> stacks = new ArrayList<>();
        if (contents.stored.isEmpty()) return stacks;
        mc.setContents(pack, Contents.<K>empty());
        for (Stored<K> s : contents.stored) {
            int max = mc.maxStack(s.item);
            for (int left = s.count; left > 0; left -= max) stacks.add(mc.stack(s.item, Math.min(left, max)));
        }
        return stacks;
    }

    /** Somewhere in the player's inventory there is paving for this grade, loose or in a pack. */
    static <P> boolean has(RammerPlatform<?, P, ?, ?, ?, ?> mc, P player, RoadGrade grade) {
        return take(mc, player, grade, true);
    }

    /** Takes one paving for this grade from the player: loose first, then from a pack. Whether there was one. */
    static <P, I, K> boolean take(RammerPlatform<?, P, ?, ?, I, K> mc, P player, RoadGrade grade, boolean simulate) {
        List<List<I>> lists = Arrays.asList(mc.mainItems(player), mc.offhand(player));
        for (List<I> list : lists) {
            for (I s : list) {
                if (!mc.empty(s) && mc.isPaving(s, grade) && !mc.isPack(s)) {
                    if (!simulate) mc.shrink(s, 1);
                    return true;
                }
            }
        }
        for (List<I> list : lists) {
            for (I s : list) {
                if (mc.empty(s) || !mc.isPack(s)) continue;
                Contents<K> contents = mc.contents(s);
                for (int i = contents.stored.size() - 1; i >= 0; i--) {
                    if (!mc.kindIsPaving(contents.stored.get(i).item, grade)) continue;
                    if (!simulate) mc.setContents(s, contents.remove(i, 1));
                    return true;
                }
            }
        }
        return false;
    }
}
