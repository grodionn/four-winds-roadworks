package dev.fourwinds.roads;

import dev.fourwinds.roads.RoadLayout.Point;
import java.util.concurrent.CompletableFuture;

/** Repeated editor searches must see exactly the same samples as a fresh survey. */
final class PreviewLatticeCheck {
    private static boolean wet(int x,int z) { return ((x*17+z*11)>>2&3)==1 || ((x^z)&16)!=0; }
    private static boolean sea(int x,int z) { return ((x+z)&32)!=0; }
    private static int column(int x,int z) { return Column.pack(Math.floorMod(x*7+z,377)-64,wet(x,z)); }

    static void check() {
        int[] reads=new int[3];
        var samples=new PreviewLattice((x,z)->{ reads[0]++; return column(x,z); },
                (x,z)->{ reads[1]++; return wet(x,z); },(x,z)->{ reads[2]++; return sea(x,z); });
        // All sixteen waterline probes, including the last pair of bits, on both sides of zero.
        int[] grid={-272,-256,-16,0,16,240,256};
        for (int pass=0;pass<3;pass++) {
            for (int x:grid) for (int z:grid) {
                if ((x&16)!=0) assert samples.sea(x,z)==sea(x,z);
                if ((z&16)!=0) assert samples.column(x,z)==column(x,z);
                for (int i=x;i<x+16;i+=4) for (int j=z;j<z+16;j+=4)
                    assert samples.wet(i,j)==wet(i,j);
                assert samples.column(x,z)==column(x,z);
                assert samples.sea(x,z)==sea(x,z);
            }
            int cells=grid.length*grid.length;
            assert reads[0]==cells && reads[1]==15*cells && reads[2]==cells;
        }

        // A second search reuses four-block probes, but the same land may be clear for
        // one approach and occupied for the next. Rounding must still be toward minus infinity.
        int probes=reads[1];
        for (int cost:new int[]{7,19}) {
            var land=new RoutePlanner.Ground() {
                public int height(int x,int z) { return Column.top(samples.column(x,z)); }
                public boolean sea(int x,int z) { return samples.sea(x,z); }
                public boolean wet(int x,int z) { return samples.wet(x,z); }
                public boolean cachesWaterline() { return true; }
                public int occupied(int x,int z,int y) { return cost; }
            };
            var search=new SearchGround(new Point(-64,0),new Point(64,0),256,land,16,null);
            assert search.occupiedCell(0,0)==cost;
            for (int x=-16;x<16;x++) for (int z=-16;z<16;z++)
                assert search.water(x,z)==wet(Math.floorDiv(x,4)*4,Math.floorDiv(z,4)*4);
        }
        assert reads[1]==probes;

        // A dry-only shortcut at a midpoint must never stand in for the height. Do not snap
        // off-grid samples to a nearby cached answer, even at negative block coordinates.
        for (int x=-16;x<=16;x++) for (int z=-16;z<=16;z++) {
            assert samples.wet(x,z)==wet(x,z);
            assert samples.column(x,z)==column(x,z);
            assert samples.sea(x,z)==sea(x,z);
        }
        var custom=new PreviewLattice((x,z)->70000+x,(x,z)->false,(x,z)->false);
        assert custom.column(0,0)==70000 && custom.column(0,0)==70000;
        assert samples.column(0,0)==column(0,0);

        // Race on the same chunks and on different pages sharing a slot. Every result must
        // match its own coordinates regardless of which page or field appeared first.
        var shared=new PreviewLattice(PreviewLatticeCheck::column,PreviewLatticeCheck::wet,PreviewLatticeCheck::sea);
        var workers=new CompletableFuture<?>[4];
        for (int i=0;i<workers.length;i++) {
            int thread=i;
            workers[i]=CompletableFuture.runAsync(()->{
                for (int n=0;n<512;n++) {
                    int x=(thread/2)*8192-16,z=(n&3)*16;
                    if ((thread&1)==0) assert shared.sea(x,z)==sea(x,z);
                    assert shared.column(x,z)==column(x,z);
                    assert shared.sea(x,z)==sea(x,z);
                    int at=x+(thread+1)%4*4;
                    assert shared.wet(at,z+12)==wet(at,z+12);
                }
            });
        }
        CompletableFuture.allOf(workers).join();
    }
}
