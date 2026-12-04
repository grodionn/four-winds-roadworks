package dev.fourwinds.roads;

import java.util.function.IntBinaryOperator;
import java.util.stream.IntStream;
import static dev.fourwinds.roads.RoadLayout.*;

/** A straight deck between two full-width seats in the terrain. Coordinates are along and across the road. */
record BridgeAlignment(int left, int right, Line line) {
    static final int BANK_SEARCH = 18;
    static final int MAX_SHIFT = 18;
    private static final int[] SKEWS = {0,-2,2,-4,4,-6,6,-8,8};

    record Line(int origin,int across,int skew) {
        int at(int t) { return across+Math.floorDiv((t-origin)*skew+4,8); }
        int edge(int t,int side) {
            return outside(side,at(t-1),at(t),at(t+1));
        }
    }
    int center(int t) { return line.at(t); }

    static BridgeAlignment fit(Path path, int firstBank, int lastBank, int deck, int junction,
                               int leftTie,int rightTie,IntBinaryOperator terrain) {
        int middle=Math.floorDiv(firstBank+lastBank,2);
        int bestCost=Integer.MAX_VALUE;
        BridgeAlignment best=null;
        int[] skews=SKEWS;
        int shift=MAX_SHIFT;
        if (path instanceof Route) {
            // A planned route already crosses the water on a straight line. Try that bearing and its neighbours only.
            int run=Math.max(1,lastBank-firstBank);
            int own=RoadLayout.clamp(Math.round((path.center(lastBank)-path.center(firstBank))*8f/run),-8,8);
            skews=IntStream.of(own,own-2,own+2).filter(k->k>=-8 && k<=8).toArray();
            shift=6;
        }
        for (int skew:skews) {
            int middleAcross=path.center(middle);
            for (int across=middleAcross-shift;across<=middleAcross+shift;across++) {
                var direction=new Line(middle,across,skew);
                int inset=lastBank-firstBank>=48?BANK_SEARCH:0;
                int left=seat(path,terrain,firstBank,-1,direction,deck,inset);
                int right=seat(path,terrain,lastBank,1,direction,deck,inset);
                if (left==Integer.MIN_VALUE || right==Integer.MIN_VALUE || left<leftTie || right>rightTie) continue;
                var candidate=new BridgeAlignment(left,right,direction);
                if (!candidate.reaches(path,junction) || !candidate.reaches(path,Math.max(leftTie,left-24))
                        || !candidate.reaches(path,Math.min(rightTie,right+24))) continue;
                int cost=candidate.cost(path,deck,terrain,inset>0);
                if (cost<bestCost) { bestCost=cost;best=candidate; }
            }
            // Prefer square masonry on the block grid wherever both cliff seats fit.
            if (skew==skews[0] && best!=null && lastBank-firstBank<48) break;
        }
        return best;
    }

    private int cost(Path path,int deck,IntBinaryOperator terrain,boolean wide) {
        // Count the length of masonry along the actual bearing, including diagonal steps.
        int length=right-left;
        int cost=length+3*Math.abs(line.skew);
        if (wide) cost+=length*3+length*line.skew*line.skew/38;
        for (int side:new int[]{-1,1}) {
            int end=side<0?left:right,c=center(end);
            cost+=5*Math.abs(path.center(end)-c)+2*Math.abs(path.center(end+side*8)-c);
        }
        boolean wet=false;
        for (int t=left;t<=right;t++) {
            int c=center(t);
            if (Math.abs(path.center(t)-c)>MAX_SHIFT || path instanceof Road road && Math.abs(road.index()*SPACING-c)>64)
                return Integer.MAX_VALUE;
            int cut=Math.min(t-left,right-t)<=1?7:4;
            for (int offset=line.edge(t,-1);offset<=line.edge(t,1);offset++) {
                int ground=terrain.applyAsInt(t,c+offset);
                if (ground==Integer.MIN_VALUE || Column.top(ground)>deck+cut) return Integer.MAX_VALUE;
                wet|=offset==0 && Column.wet(ground);
                cost+=Math.max(0,Column.top(ground)-deck);
            }
        }
        return wet?cost:Integer.MAX_VALUE;
    }

    private static int seat(Path path,IntBinaryOperator terrain,int bank,int side,Line line,int deck,int inset) {
        boolean previous=false;
        for (int d=-inset;d<=BANK_SEARCH;d++) {
            int t=bank+side*d;
            int c=line.at(t);
            if (!path.contains(t) || Math.abs(path.center(t)-c)>MAX_SHIFT) {previous=false;continue;}
            boolean solid=true;
            for (int offset=line.edge(t,-1);offset<=line.edge(t,1);offset++) {
                int ground=terrain.applyAsInt(t,c+offset);
                if (ground==Integer.MIN_VALUE || Column.wet(ground) || Column.top(ground)<deck-3) { solid=false;break; }
            }
            if (solid && previous && (d>=1 || dryLanding(path,terrain,t-side,bank,side,line))) return t-side;
            previous=solid;
        }
        return Integer.MIN_VALUE;
    }

    // The road may leave a surveyed river early only if the returning carriageway stays on land.
    private static boolean dryLanding(Path path,IntBinaryOperator terrain,int end,int bank,int side,Line line) {
        for (int t=end+side;(t-bank)*side<=1;t+=side) {
            int distance=Math.abs(t-end),c=approach(path.center(t),line.at(end),distance);
            for (int off=RoadLayout.edge(path.width(),-1);off<=RoadLayout.edge(path.width(),1);off++) {
                int sample=terrain.applyAsInt(t,c+off);
                if (sample==Integer.MIN_VALUE || Column.wet(sample)) return false;
            }
        }
        return true;
    }

    BridgeBay timberBanks(int width,int y,IntBinaryOperator terrain) {
        int first=right+1,last=left-1;
        for (int t=left;t<=right;t++) {
            int c=center(t);
            for (int off=-3;off<=3;off++) {
                if (deckDepth(width,off,center(t-1),c,center(t+1))<0) continue;
                int bed=terrain.applyAsInt(t,c+off);
                if (bed==Integer.MIN_VALUE) return new BridgeBay(left,right);
                if (Column.wet(bed) || Column.top(bed)<y-2) {
                    first=Math.min(first,t);
                    last=t;
                    break;
                }
            }
        }
        return first>last?null:new BridgeBay(Math.max(left,first-1),Math.min(right,last+1));
    }

    int distance(int t) { return Math.max(0,Math.max(left-t,t-right)); }

    private boolean reaches(Path path,int t) {
        int distance=distance(t);
        return distance>24 || Math.abs(path.center(t)-center(RoadLayout.clamp(t,left,right)))<=Math.max(0,distance-2);
    }

    /** Leave a straight landing. The road can move at most one block sideways per row after it. */
    static int approach(int course,int axis,int distance) {
        int reach=Math.max(0,distance-2);
        return RoadLayout.clamp(course,axis-reach,axis+reach);
    }

    // Across a diagonal voxel row the cart also occupies the adjacent row. Put the rail outside that envelope.
    static int deckDepth(int offset,int previous,int center,int next) {
        return deckDepth(5,offset,previous,center,next);
    }

    static int deckDepth(int width,int offset,int previous,int center,int next) {
        int left=RoadLayout.edge(width,-1)+Integer.compare(Math.min(center,Math.min(previous,next)),center);
        int right=RoadLayout.edge(width,1)+Integer.compare(Math.max(center,Math.max(previous,next)),center);
        return Math.min(offset-left,right-offset);
    }

    // Hold the deck level at its seats and release it back to the land as soon as the grade allows.
    static int approachGrade(int ground,int left,Integer leftY,int right,Integer rightY) {
        int low=Integer.MIN_VALUE,high=Integer.MAX_VALUE;
        if (leftY!=null) { low=leftY-availableRise(left);high=leftY+availableRise(left); }
        if (rightY!=null) {
            low=Math.max(low,rightY-availableRise(right));high=Math.min(high,rightY+availableRise(right));
        }
        return low<=high?RoadLayout.clamp(ground,low,high):RoadSection.interpolate(leftY,rightY,left,left+right);
    }

    static int availableRise(int distance) { return Math.max(0,distance-1)/2; }
    private static int outside(int side,int previous,int center,int next) {
        int outer=side<0?Math.min(center,Math.min(previous,next)):Math.max(center,Math.max(previous,next));
        return 2*side+Integer.compare(outer,center);
    }
}
