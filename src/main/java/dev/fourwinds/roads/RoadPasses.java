package dev.fourwinds.roads;

import java.util.ArrayList;

/**
 * Where a road tops a pass: the planned level at that point is the highest within 150 rows either way and lies at least
 * twelve blocks above the lowest point on each side. Passes on one road lie at least 300 rows apart and 100 rows from its
 * ends, so a cairn never stands in a village. Plain Java, read from the route plan alone, so the checks can run it
 * without the game.
 */
final class RoadPasses {
    static final int RISE=12, REACH=150, STEP=4, FROM_ENDS=100;

    private RoadPasses() {}

    static int[] find(RouteChain road) {
        int length=road.length();
        if (length<2*REACH/3) return new int[0];
        int n=length/STEP+1;
        int[] level=new int[n];
        for (int j=0;j<n;j++) {
            int s=Math.min(j*STEP,length-1),i=road.legAt(s);
            level[j]=road.leg(i).elevation(road.row(i,s));
        }
        var found=new ArrayList<Integer>();
        int reach=REACH/STEP,last=-1;
        for (int j=0;j<n;j++) {
            int s=j*STEP;
            if (s<FROM_ENDS || s>length-FROM_ENDS) continue;
            int lowBefore=Integer.MAX_VALUE,lowAfter=Integer.MAX_VALUE;
            boolean top=true;
            for (int k=Math.max(0,j-reach);k<=Math.min(n-1,j+reach) && top;k++) {
                if (level[k]>level[j] || level[k]==level[j] && k<j) top=false;
                if (k<j) lowBefore=Math.min(lowBefore,level[k]);
                if (k>j) lowAfter=Math.min(lowAfter,level[k]);
            }
            if (!top || level[j]-lowBefore<RISE || level[j]-lowAfter<RISE) continue;
            if (last>=0 && s-last<2*REACH) continue;
            found.add(s);
            last=s;
        }
        int[] out=new int[found.size()];
        for (int k=0;k<out.length;k++) out[k]=found.get(k);
        return out;
    }
}
