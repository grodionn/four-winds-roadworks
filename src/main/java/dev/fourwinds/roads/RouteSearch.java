package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

/** Finds the cheapest line between two points: an A* search over a lattice of undecorated ground heights. */
final class RouteSearch {
    static final int LATTICE=16, COARSE=64;
    private static final int MAX_EXPANSIONS=40000;
    // The cost of a block of road: one on the level, growing with the square of the grade and steeply beyond one in
    // four. Water costs WATER a block, and every bridge begins with BRIDGE, so a road goes round a lake when it can.
    private static final double GRADE=60, STEEP_GRADE=0.25, STEEP=400, WATER=9, BRIDGE=180, SHORE=4, TURN=3;
    // The search is told the way is a little dearer than a level road. It then settles on a good line far sooner, at
    // the price of now and then missing a slightly better one.
    private static final double HASTE=1.5, BUDGET=8, BUDGET_BASE=900, STRAY=256;
    private static final int[][] MOVES={{1,0},{0,1},{-1,0},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1},
            {2,1},{2,-1},{-2,1},{-2,-1},{1,2},{1,-2},{-1,2},{-1,-2}};
    private static final int FREE=MOVES.length;
    private static final double[] HEADING=new double[MOVES.length];
    static { for (int m=0;m<MOVES.length;m++) HEADING[m]=Math.toDegrees(Math.atan2(MOVES[m][1],MOVES[m][0])); }

    private RouteSearch() {}

    /**
     * The search keeps within an ellipse round the two ends: the sum of distances to them stays below this. A short
     * link may wander well off the straight line; a long one at most STRAY blocks, which keeps the search cheap.
     */
    static double reach(double direct) {
        double half=direct/2,stray=Math.min(STRAY,direct*0.45+96);
        return 2*Math.sqrt(half*half+stray*stray);
    }

    /** How far a route between two points this far apart can stray from the straight line between them. */
    static int wander(double direct) {
        double r=reach(direct)/2,c=direct/2;
        return (int)Math.ceil(Math.sqrt(r*r-c*c))+3*LATTICE;
    }

    /** The cost of a block of road on a given grade. */
    static double gradeCost(double grade) {
        return 1+GRADE*grade*grade+(grade>STEEP_GRADE?STEEP*(grade-STEEP_GRADE):0);
    }

    // The cost of a straight stretch between any two points, sampled every eight blocks from the lattice arrays.
    static double stretch(Point p,Point q,SearchGround land) {
        double length=Math.hypot(q.x()-p.x(),q.z()-p.z());
        int pieces=Math.max(1,(int)Math.ceil(length/8));
        double cost=0,piece=length/pieces;
        boolean wasWet=land.wetAt(p.x(),p.z());
        int lastHeight=land.height(p.x(),p.z());
        for (int i=1;i<=pieces;i++) {
            double x=p.x()+(q.x()-p.x())*i/(double)pieces,z=p.z()+(q.z()-p.z())*i/(double)pieces;
            if (land.seaCell(x,z)) return Double.POSITIVE_INFINITY;
            boolean wet=land.wetAt(x,z);
            int h=land.height(x,z);
            if (wet) cost+=piece*WATER+(wasWet?0:BRIDGE);
            else cost+=piece*(land.grade(Math.abs(h-lastHeight)/Math.max(piece,1))+(land.shoreCell(x,z)?SHORE:0))
                    +land.occupiedCell(x,z)*piece/8.0;
            wasWet=wet;
            lastHeight=h;
        }
        return cost;
    }

    // One lattice step, priced from the two ends and the point halfway, which may fall between lattice points.
    private static double step(SearchGround land,int i,int j,int m) {
        int ni=i+MOVES[m][0],nj=j+MOVES[m][1];
        int from=land.cell(i,j),to=land.cell(ni,nj);
        if (from<0 || to<0 || land.is(to,SearchGround.SEA)) return Double.POSITIVE_INFINITY;
        int g=land.spacing;
        double half=g*Math.hypot(MOVES[m][0],MOVES[m][1])/2;
        double mx=(i+MOVES[m][0]/2.0)*g,mz=(j+MOVES[m][1]/2.0)*g;
        boolean wetFrom=land.is(from,SearchGround.WET),wetMid=land.wetAt(mx,mz),wetTo=land.is(to,SearchGround.WET);
        int hFrom=land.heightOf(from),hMid=land.height(mx,mz),hTo=land.heightOf(to);
        return half(land,half,wetFrom,wetMid,hFrom,hMid,land.shoreCell(mx,mz),land.occupiedCell(mx,mz))
                +half(land,half,wetMid,wetTo,hMid,hTo,land.is(to,SearchGround.SHORE),land.occupiedOf(to));
    }

    private static double half(SearchGround land,double length,boolean wasWet,boolean wet,int h0,int h1,boolean shore,int occupied) {
        if (wet) return length*WATER+(wasWet?0:BRIDGE);
        return length*(land.grade(Math.abs(h1-h0)/length)+(shore?SHORE:0))+occupied*length/8.0;
    }

    // A* over the lattice between two points that need not lie on it. The search keeps to an ellipse round the two
    // ends, so a road may wander well off the direct line, but not without limit. It remembers which way the road is
    // heading: a turn costs a little, and no step turns by more than about forty-five degrees, so a road climbing a
    // valley side doubles back in a wide hairpin rather than folding onto itself.
    static List<Point> search(Point a,Point b,SearchGround land) {
        int states=land.w*land.h*(FREE+1),L=land.spacing;
        double[] cost=new double[states];
        int[] parent=new int[states];
        Arrays.fill(cost,Double.POSITIVE_INFINITY);
        var open=new Heap();
        int ai=Math.floorDiv(a.x(),L),aj=Math.floorDiv(a.z(),L);
        int bi=Math.floorDiv(b.x(),L),bj=Math.floorDiv(b.z(),L);
        // Set out from whichever of the four lattice points round the start suits the way ahead.
        for (int di=0;di<=1;di++) for (int dj=0;dj<=1;dj++) {
            int c=land.cell(ai+di,aj+dj);
            if (c<0) continue;
            Point q=new Point((ai+di)*L,(aj+dj)*L);
            double g=stretch(a,q,land);
            if (g==Double.POSITIVE_INFINITY) continue;
            int s=c*(FREE+1)+FREE;
            cost[s]=g; parent[s]=-1;
            open.add(g+HASTE*Math.hypot(b.x()-q.x(),b.z()-q.z()),s);
        }
        // A road dearer than a few times the direct distance is not worth building, so the search gives up there.
        double best=Math.hypot(b.x()-a.x(),b.z()-a.z())*BUDGET+BUDGET_BASE;
        int arrival=-1,expansions=0;
        double closest=Double.POSITIVE_INFINITY,spent=0;
        while (open.size()>0) {
            double f=open.topKey();
            int s=open.pop();
            if (f>=best) break;
            int c=s/(FREE+1),h=s%(FREE+1);
            int i=land.i0+c%land.w,j=land.j0+c/land.w;
            double g=cost[s];
            if (f>g+HASTE*Math.hypot(b.x()-i*L,b.z()-j*L)+1e-6) continue;
            if (++expansions>MAX_EXPANSIONS) return RoutePlanner.fail("search limit");
            double left=Math.hypot(b.x()-i*L,b.z()-j*L);
            if (left<closest) { closest=left; spent=g; }
            // Arrive from whichever of the four lattice points round the end is cheapest.
            if ((i==bi || i==bi+1) && (j==bj || j==bj+1)) {
                double total=g+stretch(new Point(i*L,j*L),b,land);
                if (total<best) { best=total; arrival=s; }
            }
            for (int m=0;m<MOVES.length;m++) {
                if (h!=FREE && turn(h,m)>50) continue;
                double step=step(land,i,j,m);
                if (step==Double.POSITIVE_INFINITY) continue;
                int ni=i+MOVES[m][0],nj=j+MOVES[m][1];
                int next=land.cell(ni,nj)*(FREE+1)+m;
                double through=g+step+(h==FREE?0:TURN*turn(h,m)/22.5);
                if (through>=cost[next]) continue;
                cost[next]=through;
                parent[next]=s;
                open.add(through+HASTE*Math.hypot(b.x()-ni*L,b.z()-nj*L),next);
            }
        }
        if (arrival<0) return RoutePlanner.fail((L>LATTICE?"coarse ":"fine ")+(open.size()>0?"search budget":"search none")
                +" closest "+(int)closest+" at cost "+(int)spent+" of "+(int)(Math.hypot(b.x()-a.x(),b.z()-a.z())*BUDGET+BUDGET_BASE)+" after "+expansions);
        var line=new ArrayList<Point>();
        line.add(b);
        for (int s=arrival;s>=0;s=parent[s]) {
            int c=s/(FREE+1);
            var p=new Point((land.i0+c%land.w)*L,(land.j0+c/land.w)*L);
            if (!p.equals(line.get(line.size()-1))) line.add(p);
        }
        line.add(a);
        Collections.reverse(line);
        return line;
    }

    /** A binary min-heap of search states keyed by their estimated total cost. */
    private static final class Heap {
        private double[] keys=new double[1024];
        private int[] values=new int[1024];
        private int size;
        int size() { return size; }
        double topKey() { return keys[0]; }
        void add(double key,int value) {
            if (size==keys.length) { keys=Arrays.copyOf(keys,size*2); values=Arrays.copyOf(values,size*2); }
            int i=size++;
            while (i>0) {
                int up=(i-1)/2;
                if (keys[up]<=key) break;
                keys[i]=keys[up]; values[i]=values[up]; i=up;
            }
            keys[i]=key; values[i]=value;
        }
        int pop() {
            int top=values[0];
            double key=keys[--size];
            int value=values[size],i=0;
            while (true) {
                int child=2*i+1;
                if (child>=size) break;
                if (child+1<size && keys[child+1]<keys[child]) child++;
                if (keys[child]>=key) break;
                keys[i]=keys[child]; values[i]=values[child]; i=child;
            }
            keys[i]=key; values[i]=value;
            return top;
        }
    }

    private static double turn(int from,int to) {
        double d=Math.abs(HEADING[from]-HEADING[to])%360;
        return Math.min(d,360-d);
    }
}
