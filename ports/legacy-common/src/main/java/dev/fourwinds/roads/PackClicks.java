package dev.fourwinds.roads;

import java.util.function.Consumer;

/**
 * A paving pack in an inventory screen, filled and emptied like a bundle: right-click the pack with paving, or paving
 * with the pack, to put it in; right-click with an empty hand to take a stack out. On the newer versions these are the
 * item's {@code overrideStackedOnOther} and {@code overrideOtherStackedOnMe}; Minecraft 1.16.5 and 1.12.2 have no such
 * hooks, so each version calls these from its own click handling, on the server.
 */
final class PackClicks {
    private PackClicks() {}

    /** A slot of the screen. */
    interface Slot<I> {
        I get();
        /** Puts as much of the stack in as the slot takes; what is left. */
        I insert(I stack);
        /** Takes up to {@code count} out, at most {@code max}; what was taken. */
        I take(int count, int max);
        boolean mayModify();
    }

    /** The pack carried on the cursor, right-clicked on a slot. True when the click was the pack's. */
    static <I, K> boolean packOnSlot(RammerPlatform<?, ?, ?, ?, I, K> mc, I pack, Slot<I> slot, Consumer<Boolean> sound) {
        if (mc.count(pack) != 1) return false;
        I other = slot.get();
        if (mc.empty(other)) {
            I out = Paving.removeOne(mc, pack);
            if (out != null) {
                Paving.putBack(mc, pack, slot.insert(out));
                sound.accept(false);
            }
        } else if (Paving.fits(mc, other)) {
            int room = Paving.CAPACITY - mc.contents(pack).total();
            if (room > 0) {
                I taken = slot.take(mc.count(other), room);
                Paving.insert(mc, pack, taken);
                if (!mc.empty(taken)) slot.insert(taken);   // never happens: what was taken fitted
                sound.accept(true);
            }
        }
        return true;
    }

    /** Something carried on the cursor, right-clicked on the pack in its slot. True when the click was the pack's. */
    static <I, K> boolean stackOnPack(RammerPlatform<?, ?, ?, ?, I, K> mc, I pack, I other, Slot<I> packSlot,
                                      Consumer<I> setCursor, Consumer<Boolean> sound) {
        if (mc.count(pack) != 1 || !packSlot.mayModify()) return false;
        if (mc.empty(other)) {
            I out = Paving.removeOne(mc, pack);
            if (out != null) {
                setCursor.accept(out);
                sound.accept(false);
            }
            return true;
        }
        if (!Paving.fits(mc, other)) return false;
        if (Paving.insert(mc, pack, other) > 0) sound.accept(true);
        return true;
    }
}
