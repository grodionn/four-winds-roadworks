package dev.fourwinds.roads;

import java.util.HashSet;

/** Build-time checks of the roadside pieces that need no game: the shapes of the avenue trees. */
final class RoadsideCheck {
    private RoadsideCheck() {}

    static void check() {
        checkTrees();
    }

    // Every tree fits within its reach of the trunk, so a tree planted that far from a chunk border lies wholly in the
    // chunk; no leaf sits in the trunk; every leaf's distance is its real distance to the trunk and short enough that
    // it never decays; the crown has no leaf hanging at head height.
    private static void checkTrees() {
        for (var wood:RoadsideFlora.Wood.values()) for (boolean young:new boolean[]{false,true}) for (int pick=0;pick<6;pick++)
            for (long salt=0;salt<40;salt++) {
                int height=RoadsideTrees.height(wood,young,pick),reach=young?1:2,top=height;
                var seen=new HashSet<Long>();
                int[] leaves={0};
                RoadsideTrees.grow(wood,young,height,salt*0x9e3779b97f4a7c15L,(dx,dy,dz,distance)->{
                    assert seen.add(((long)dx<<40)^((long)dy<<20)^dz):wood+" twice at "+dx+","+dy+","+dz;
                    assert Math.abs(dx)<=reach && Math.abs(dz)<=reach:wood+" reaches "+dx+","+dz;
                    if (distance==0) { assert dx==0 && dz==0 && dy>=1 && dy<=top:wood+" trunk at "+dx+","+dy+","+dz; return; }
                    leaves[0]++;
                    assert !(dx==0 && dz==0 && dy<=top):wood+" leaf in the trunk at "+dy;
                    assert dy>=2:wood+" leaf at head height "+dy;
                    int real=Math.abs(dx)+Math.abs(dz)+Math.max(0,dy-top);
                    assert distance==real && distance<=6:wood+" leaf distance "+distance+" for "+real;
                });
                assert leaves[0]>=4:wood+" has a bare crown";
            }
    }
}
