package dev.fourwinds.roads;

import static dev.fourwinds.roads.RoadLayout.roll;

/**
 * The shapes of the trees planted along an avenue: a straight trunk and a compact crown that reaches at most two
 * blocks from it, so a whole tree fits in one chunk. Plain Java: the caller turns each block into a log or a leaf.
 */
final class RoadsideTrees {
    /** One block of a tree, relative to the ground under the trunk; {@code distance} 0 is the trunk, else a leaf's distance to it. */
    interface Block { void at(int dx,int dy,int dz,int distance); }

    private RoadsideTrees() {}

    /** The number of logs in a tree of this wood and age; {@code pick} 0..5 chooses among them. */
    static int height(RoadsideFlora.Wood wood,boolean young,int pick) {
        if (young) return 3+pick%2;
        return switch (wood) {
            case SPRUCE -> 6+pick%3;
            case BIRCH -> 6+pick%2;
            default -> 5+pick%2;
        };
    }

    /** Grows a tree of {@code height} logs. A young tree has a crown one block across each way, a grown one two. */
    static void grow(RoadsideFlora.Wood wood,boolean young,int height,long salt,Block out) {
        for (int y=1;y<=height;y++) out.at(0,y,0,0);
        int top=height;
        switch (wood) {
            case SPRUCE -> {
                out.at(0,top+1,0,1);
                ring(out,top,1,true,salt);
                int lowest=Math.max(3,young?top-2:2);
                for (int y=top-1;y>=lowest;y--) ring(out,y,young || (top-y)%2==1?1:2,false,salt);
            }
            case ACACIA -> {
                if (young) { ring(out,top,1,false,salt); out.at(0,top+1,0,1); return; }
                ring(out,top,2,false,salt);
                ring(out,top+1,1,true,salt,1);
            }
            default -> {
                if (young) {
                    ring(out,top-1,1,false,salt);
                    ring(out,top,1,true,salt);
                    out.at(0,top+1,0,1);
                    return;
                }
                ring(out,top-2,2,false,salt);
                ring(out,top-1,2,false,salt);
                ring(out,top,1,false,salt);
                out.at(0,top+1,0,1);
                ring(out,top+1,1,true,salt,1);
            }
        }
    }

    private static void ring(Block out,int y,int reach,boolean cross,long salt) { ring(out,y,reach,cross,salt,0); }

    // The leaves of one layer round the trunk: a square with its corners rounded off, or a cross. {@code lift} adds to
    // the distance of a layer above the top of the trunk.
    private static void ring(Block out,int y,int reach,boolean cross,long salt,int lift) {
        for (int dx=-reach;dx<=reach;dx++) for (int dz=-reach;dz<=reach;dz++) {
            if (dx==0 && dz==0) continue;
            int ax=Math.abs(dx),az=Math.abs(dz);
            if (cross && ax+az>1) continue;
            if (reach==2 && ax==2 && az==2) continue;
            // Ragged edges: some of the outermost leaves are missing.
            boolean edge=reach==2?ax+az==3:ax+az==2;
            if (edge && roll(salt,dx*7+dz,y,100)<40) continue;
            out.at(dx,y,dz,ax+az+lift);
        }
    }
}
