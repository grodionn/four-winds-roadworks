package dev.fourwinds.roads;

import dev.fourwinds.roads.RoadLayout.Point;
import java.util.List;

/** Count terrain requests as well as checking their results. */
final class TerrainProbeCheck {
    static void check() {
        // Two dry samples must not turn the lower step into a cached height.
        assert Column.surface(-64,319,63,true,y->{ assert y==63; return true; })==Column.DRY_ONLY;
        assert Column.surface(-64,319,63,false,y->y==63 || y==319)==Column.pack(319,false);
        // An isolated overhang can be the only solid sample above a flooded cave.
        for (int ledge:new int[]{63,127,191,255,319}) {
            java.util.function.IntPredicate solid=y->y==ledge || y<=-1;
            int wet=Column.surface(-64,319,63,true,solid);
            assert wet==(ledge==319?Column.pack(319,false):Column.DRY_ONLY):ledge;
            assert Column.surface(-64,319,63,false,solid)==Column.pack(ledge,false);
        }
        // Jumping straight to sea level would mistake this thin ledge for dry ground.
        var seen=new boolean[384];
        int flooded=Column.surface(-64,319,63,true,y->{
            assert !seen[y+64]:"duplicate density probe "+y;
            seen[y+64]=true;
            return y==62 || y<=-1;
        });
        assert flooded==Column.pack(62,true);

        // A solid half-space has a known exact answer, including the last partial 64-block interval.
        for (int sea:new int[]{-88,0,63,320}) for (int surface=-97;surface<=319;surface++) {
            int level=surface;
            int[] probes={0,0};
            for (int pass=0;pass<2;pass++) {
                int p=pass;
                int value=Column.surface(-96,319,sea,pass==1,y->{
                    assert y>=-96 && y<=319:y;
                    probes[p]++;
                    return y<=level;
                });
                if (surface< -96) {
                    assert value==Integer.MIN_VALUE;
                } else if (value==Column.DRY_ONLY) {
                    assert pass==1 && surface>=sea-1;
                } else {
                    assert value==(short)value && value!=Short.MIN_VALUE;
                    int height=Column.top(value);
                    assert (Column.wet(value) || height<sea-1)==(surface<sea-1);
                    assert Math.max(height,sea-1)==Math.max(surface,sea-1);
                }
            }
            assert probes[1]<=probes[0] && probes[0]<=14:surface;
        }
        for (int x:new int[]{Integer.MIN_VALUE,-1,0,1,Integer.MAX_VALUE})
            for (int z:new int[]{Integer.MIN_VALUE,-1,0,1,Integer.MAX_VALUE}) {
                long key=Column.key(x,z);
                assert (int)(key>>32)==x && (int)key==z;
            }

        // A wet cell just outside the search corridor still makes its inside neighbour a shore.
        for (boolean outsideFirst:new boolean[]{true,false}) {
            var land=new Land();
            var grid=grid(land,16);
            if (outsideFirst) assert grid.cell(0,7)==-1;
            int bank=grid.cell(0,6);
            assert bank>=0 && grid.heightOf(bank)==-16 && grid.occupiedOf(bank)==3;
            assert grid.is(bank,SearchGround.SHORE);
            assert grid.cell(0,7)==-1 && grid.sawSea && grid.seaCell(0,112);
            int queries=land.queries;
            assert grid.is(bank,SearchGround.SHORE) && grid.heightOf(bank)==-16;
            assert land.queries==queries:"shore was sounded twice";
        }

        var land=new Land();
        var grid=grid(land,16);
        assert grid.height(-8,8)==-112;
        assert land.heights==4 && land.waters==4:"interpolation probed extra neighbours";
        assert grid.shoreCell(-16,0) && !grid.seaCell(-16,0):"narrow stream between dry cells";
        int before=land.waters;
        for (int x=-8;x< -4;x++) for (int z=0;z<4;z++) assert grid.water(x,z);
        assert land.waters==before+1:"waterline was not cached";
        assert !grid.water(-4,0) && !grid.water(-8,-1);
        assert land.waters==before+3:"waterline cache crossed a signed boundary";

        var coarse=new Land();
        grid=grid(coarse,64);
        assert !grid.shoreCell(0,0) && grid.occupiedCell(0,0)==0;
        assert coarse.queries==2 && coarse.heights==1 && coarse.waters==1;

        // A real survey returns both values in one lookup, even for wet cells.
        var combined=new Land() {
            int columns;
            public int column(int x,int z) { columns++; return Column.pack(x+z-112,z==112); }
        };
        grid=grid(combined,16);
        assert grid.height(-8,8)==-112 && combined.columns==4;
        assert grid.seaCell(0,112) && grid.seaCell(0,112) && combined.columns==5;
        assert combined.heights==0 && combined.waters==0;
    }

    private static SearchGround grid(Land land,int spacing) {
        Point a=new Point(-128,0),b=new Point(128,0);
        return new SearchGround(a,b,512,land,spacing,List.of(a,b));
    }

    private static class Land implements RoutePlanner.Ground {
        int queries,heights,waters;
        public int height(int x,int z) { queries++; heights++; return x+z-112; }
        public boolean wet(int x,int z) { queries++; waters++; return z==112 || x==-8 && z==0; }
        public boolean sea(int x,int z) { queries++; return z==112; }
        public int occupied(int x,int z,int y) { queries++; return 3; }
    }
}
