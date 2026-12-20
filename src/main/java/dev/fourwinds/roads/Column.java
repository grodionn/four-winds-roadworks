package dev.fourwinds.roads;

/**
 * A column of undecorated ground packed into one int, {@code top*2+wet}: the height of its highest block, and whether
 * that block is water. Surveys keep a great many of them, so they are never objects.
 */
final class Column {
    private Column() {}

    static int pack(int top,boolean wet) { return top*2+(wet?1:0); }
    static int top(int column) { return column>>1; }
    static boolean wet(int column) { return (column&1)!=0; }

    // An even value outside the range of packed Minecraft heights. A water test can prove dry land
    // before it knows its height. Never return this entry to a caller asking for a height.
    static final short DRY_ONLY=Short.MIN_VALUE+2;

    /**
     * Follow the generator's density down in 64-block steps, then bisect the same interval as the
     * road planner. Density need not be monotone (caves and overhangs), so do not jump to sea level.
     * Once the whole interval is underwater the survey would flood every possible answer alike.
     */
    static int surface(int bottom,int top,int sea,boolean waterOnly,java.util.function.IntPredicate solid) {
        int hi=top;
        if (waterOnly) {
            // Any solid 64-block step at or above the waterline proves dry land. Try the
            // lowest such step first. If it is empty, still check every higher step for
            // overhangs before descending below it. Keep the original grid and bisection.
            int steps=(top-Math.max(bottom,sea-1))/64;
            if (steps>0) {
                hi=top-steps*64;
                for (int y=hi;y<top;y+=64) if (solid.test(y)) return DRY_ONLY;
            }
        }
        // On dry land the water-only probe above can already prove the answer.
        // A full height still starts at the top, as does the remaining overhang check.
        if (solid.test(top)) return pack(top,false);
        while (hi>bottom) {
            int lo=Math.max(bottom,hi-64);
            if (!solid.test(lo)) { hi=lo; continue; }
            while (hi-lo>1) {
                if (waterOnly && lo>=sea-1) return DRY_ONLY;
                if (hi<=sea-1) return pack(sea-1,true);
                int mid=lo+(hi-lo)/2;
                if (solid.test(mid)) lo=mid; else hi=mid;
            }
            return pack(lo,false);
        }
        return Integer.MIN_VALUE; // No solid sample. Use the generator's own heightmaps.
    }

    /** A map key for the column at these block coordinates. */
    static long key(int x,int z) { return ((long)x<<32)|Integer.toUnsignedLong(z); }
}
