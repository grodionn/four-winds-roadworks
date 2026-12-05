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

    /** A map key for the column at these block coordinates. */
    static long key(int x,int z) { return ((long)x<<32)|Integer.toUnsignedLong(z); }
}
