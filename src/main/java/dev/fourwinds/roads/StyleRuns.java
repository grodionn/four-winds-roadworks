package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Arrays;
import static dev.fourwinds.roads.RoadLayout.roll;

/**
 * A road divided into runs of one value each (a {@link RoadStyle} ordinal, or an area index), from samples taken
 * every {@link #STEP} rows along it. Runs shorter than a minimum are absorbed by their neighbours, and each boundary
 * falls at a seeded row between its two samples, so boundaries never line up on a grid. Positions are rows along the
 * whole road, from 0 at its start ({@link RouteChain#along}). Immutable.
 *
 * <p>Plain Java: the build-time checks run it without the game.
 */
final class StyleRuns {
    /** Rows between two samples. */
    static final int STEP=8;
    /** Every style run is at least this many rows long, unless the whole road is shorter. */
    static final int MIN_STYLE_RUN=48;
    /** Samples a style run needs: 8 samples keep a run with jittered ends at 50 rows or more. */
    static final int STYLE_SAMPLES=8;
    /** Samples an area run needs, so a road along an area border does not flip from one to the other. */
    static final int AREA_SAMPLES=10;

    private final int length;
    private final int[] starts, values;

    private StyleRuns(int length,int[] starts,int[] values) {
        this.length=length;
        this.starts=starts;
        this.values=values;
    }

    /** Where the samples of a road of {@code length} rows are taken: every STEP rows, and at its last row. */
    static int[] positions(int length) {
        int last=Math.max(0,length-1);
        int n=(last+STEP-1)/STEP+1;
        var at=new int[n];
        for (int j=0;j<n;j++) at[j]=Math.min(j*STEP,last);
        return at;
    }

    /**
     * The runs of a road from one sample per {@link #positions} entry. {@code avoid} lists rows no boundary may fall
     * on (the bends where one leg of the road meets the next, so that a boundary row belongs to one leg only).
     */
    static StyleRuns of(int[] samples,int length,int minSamples,long salt,int[] avoid) {
        int[] at=positions(length);
        if (samples.length!=at.length) throw new IllegalArgumentException(samples.length+" samples for "+at.length+" positions");
        int[] smooth=smooth(samples,minSamples);
        var starts=new ArrayList<Integer>();
        var values=new ArrayList<Integer>();
        starts.add(0);
        values.add(smooth[0]);
        for (int i=1;i<smooth.length;i++) {
            if (smooth[i]==smooth[i-1]) continue;
            int lo=at[i-1]+1,hi=at[i];
            int b=lo+roll(salt,i,0x5717,hi-lo+1);
            // Move off a bend to the nearest free row between the same two samples.
            for (int d=1;contains(avoid,b) && d<=hi-lo;d++) {
                if (b+d<=hi && !contains(avoid,b+d)) b+=d;
                else if (b-d>=lo && !contains(avoid,b-d)) b-=d;
            }
            starts.add(b);
            values.add(smooth[i]);
        }
        return new StyleRuns(Math.max(1,length),starts.stream().mapToInt(Integer::intValue).toArray(),
                values.stream().mapToInt(Integer::intValue).toArray());
    }

    private static boolean contains(int[] rows,int row) {
        if (rows!=null) for (int r:rows) if (r==row) return true;
        return false;
    }

    /**
     * The samples with every run shorter than {@code minSamples} absorbed: the shortest run goes first; an island
     * between two runs of one value joins them, otherwise it goes to its longer neighbour (the earlier one on a tie).
     * A road with fewer samples than the minimum ends up as one run of its dominant value.
     */
    static int[] smooth(int[] samples,int minSamples) {
        var value=new ArrayList<Integer>();
        var count=new ArrayList<Integer>();
        for (int v:samples) {
            int last=value.size()-1;
            if (last>=0 && value.get(last)==v) count.set(last,count.get(last)+1);
            else { value.add(v); count.add(1); }
        }
        while (value.size()>1) {
            int pick=-1;
            for (int i=0;i<value.size();i++)
                if (count.get(i)<minSamples && (pick<0 || count.get(i)<count.get(pick))) pick=i;
            if (pick<0) break;
            int left=pick-1,right=pick+1;
            boolean hasLeft=left>=0,hasRight=right<value.size();
            if (hasLeft && hasRight && value.get(left).equals(value.get(right))) {
                count.set(left,count.get(left)+count.get(pick)+count.get(right));
                value.remove(right); count.remove(right);
                value.remove(pick); count.remove(pick);
                continue;
            }
            int into=!hasLeft?right:!hasRight?left:count.get(left)>=count.get(right)?left:right;
            count.set(into,count.get(into)+count.get(pick));
            value.remove(pick); count.remove(pick);
        }
        var out=new int[samples.length];
        int i=0;
        for (int r=0;r<value.size();r++) for (int k=0;k<count.get(r);k++) out[i++]=value.get(r);
        return out;
    }

    // ---- queries; positions outside the road are clamped to it ------------------------------------------

    /** Rows in the road. */
    int length() { return length; }
    /** Number of runs. */
    int count() { return starts.length; }
    /** First row of run k. */
    int start(int k) { return starts[k]; }
    /** Last row of run k. */
    int end(int k) { return k+1<starts.length?starts[k+1]-1:length-1; }
    /** Value of run k. */
    int value(int k) { return values[k]; }

    /** The run holding a row. */
    int run(int s) {
        int i=Arrays.binarySearch(starts,RoadLayout.clamp(s,0,length-1));
        return i>=0?i:-i-2;
    }

    int valueAt(int s) { return values[run(s)]; }

    /** True for the first row of every run but the first: the row where the value changes. */
    boolean boundaryAt(int s) { return s>0 && s<length && Arrays.binarySearch(starts,s)>0; }

    /**
     * Rows between this row and the nearest boundary: 0 on both rows that meet at a boundary, 1 on the next ones out,
     * and so on. {@link Integer#MAX_VALUE} on a road of one run.
     */
    int toBoundary(int s) {
        s=RoadLayout.clamp(s,0,length-1);
        int best=Integer.MAX_VALUE;
        for (int k=1;k<starts.length;k++) {
            int b=starts[k];
            best=Math.min(best,s>=b?s-b:b-1-s);
        }
        return best;
    }
}
