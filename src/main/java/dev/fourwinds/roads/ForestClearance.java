package dev.fourwinds.roads;

/** Bounds relative to the centre of a huge mushroom's roof. The red skirt
 * touches the roof diagonally. Following adjacent blocks would both miss
 * those panels and cross into the cap of another mushroom. */
final class ForestClearance {
    private ForestClearance() {}

    static boolean cap(boolean red,int dx,int below,int dz) {
        int x=Math.abs(dx),z=Math.abs(dz);
        if (!red) return below==0 && x<=3 && z<=3 && (x<3 || z<3);
        if (below==0) return x<=1 && z<=1;
        return below>=1 && below<=3 && (x==2 && z<2 || z==2 && x<2);
    }

    static boolean aboveRider(int h,boolean raised) {
        return h>(raised?4:3);
    }
}
