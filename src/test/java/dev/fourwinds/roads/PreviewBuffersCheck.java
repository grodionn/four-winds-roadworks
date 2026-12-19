package dev.fourwinds.roads;

import java.util.Arrays;
import java.util.HashSet;
import static dev.fourwinds.roads.PreviewRoads.Style;

/** Reuse the actual pixels and coverage from a previous view, including a change of selection. */
final class PreviewBuffersCheck {
    static void check() {
        checkStraightRuns();
        assert !PreviewTerrain.canAssist(3,2,false);
        assert PreviewTerrain.canAssist(4,2,false);
        assert !PreviewTerrain.canAssist(4,2,true);
        assert !PreviewTerrain.canAssist(8,4,false);
        int width=71,height=47,edge=8,unknown=0xff00ffff;
        int[] pixels=new int[width*height];
        byte[] mask=new byte[pixels.length];
        Arrays.fill(mask,(byte)255);
        for (double scale:new double[]{0.125,1,3.75,12,0.125}) for (boolean selected:new boolean[]{true,false}) {
            double left=-width*scale/2,top=-height*scale/2;
            var reads=new HashSet<Long>();
            PreviewTerrain.draw(pixels,width,edge,left,top,scale,unknown,(tx,tz)->{
                assert reads.add(Column.key(tx,tz)):"tile was fetched twice";
                if (tx==0 || tz==-1) return null;
                int[] tile=new int[edge*edge];
                for (int i=0;i<tile.length;i++) tile[i]=colour(tx*edge+i%edge,tz*edge+i/edge);
                return tile;
            });
            int[] fresh=new int[pixels.length];
            for (int i=0;i<fresh.length;i++) {
                int x=(int)Math.floor(left+(i%width+0.5)*scale),z=(int)Math.floor(top+(i/width+0.5)*scale);
                fresh[i]=(x>=0 && x<edge || z>=-edge && z<0)?unknown:colour(x,z);
            }
            assert Arrays.equals(pixels,fresh):"stale pixels after zoom";
            overlay(new PreviewRoads(pixels,width,left,top,1/scale,2,mask),selected);
            overlay(new PreviewRoads(fresh,width,left,top,1/scale,2),selected);
            assert Arrays.equals(pixels,fresh):"previous view leaked into the road mask";
            assert pixels[pixels.length/2]!=unknown;
        }

        // Unknown heights and deep water must not bias lighting along a shore.
        int[] heightmap=new int[25];
        boolean[] wet=new boolean[25],known=new boolean[25];
        Arrays.fill(heightmap,17);
        Arrays.fill(known,true);
        wet[7]=true;
        known[13]=false;
        heightmap[7]=-1000;
        heightmap[13]=1000;
        float[] surface=PreviewTerrain.smooth(heightmap,wet,known,5);
        assert surface[7]==0 && surface[13]==0 && surface[12]==17;
    }

    // Fingerprint of the original segment-by-segment rasterizer. Include reversals,
    // a repeated point, offscreen ends, dash phase and a selected road crossing.
    private static void checkStraightRuns() {
        long hash=1;
        for (double zoom:new double[]{0.15625,0.625,1,2.5,8}) {
            int[] out=new int[117*77];
            byte[] mask=new byte[out.length];
            var ink=new PreviewRoads(out,117,-10.75,-6.25,zoom,2,mask);
            ink.line(new float[]{-80,1,-4,1,-2,1,1,1,5,1,2,1,2,9,2,11,2,25,1,24,1,24},4,PreviewRoads.Style.LANE);
            ink.line(new float[]{7,-80,7,-5,7,5,7,22,7,80,7,100,9,18},5,PreviewRoads.Style.TRUNK);
            ink.line(new float[]{-30,14,-4,14,-2,14,1,14,9,14,21,14,28,12,31,9,120,1},3,PreviewRoads.Style.TRACK);
            ink.line(new float[]{-30,-10,0,0,16,16,16,21,16,41},5,PreviewRoads.Style.SELECTED);
            ink.paint();
            hash=31*hash+Arrays.hashCode(mask);
            hash=31*hash+Arrays.hashCode(out);
        }
        assert hash==-1818377837337417925L:"coverage changed at a straight run, cap or dash";
    }

    private static int colour(int x,int z) { return 0xff000000|((x*1024+z)&0xffffff); }

    private static void overlay(PreviewRoads roads,boolean selected) {
        roads.line(new float[]{-32,0,0,0,0,0,16,16},3,selected?Style.SELECTED:Style.LANE);
        roads.line(new float[]{0,-32,0,32},5,Style.TRUNK);
        roads.paint();
    }
}
