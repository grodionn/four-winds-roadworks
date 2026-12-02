package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Lays a road between two points the way a surveyor would. The line is searched in any direction across a
 * sixteen-block lattice of undecorated ground heights, so a road winds round a lake or the steep side of a hill,
 * crosses a ridge at its saddle and a river where it is narrow, square to the banks. Every block of road costs
 * more the steeper it is, a block over water costs much more, and starting a bridge costs most of all, so the
 * road keeps to dry, gentle ground whenever a reasonable detour exists. The line is then cut into legs that each
 * run along one axis, the form the rest of the road works expect. It depends only on the world seed.
 */
final class RoutePlanner {
    /** The undecorated ground. Heights of water columns are the water surface. */
    interface Ground {
        int height(int x,int z);
        boolean wet(int x,int z);
        /** Open sea or ocean: never laid across. */
        boolean sea(int x,int z);
        /** Extra cost for a tile, for example a building or another road's river crossing. */
        default int occupied(int x,int z,int y) { return 0; }
        /** The grade of another road that already passes this block, which this one may end on, or UNKNOWN. */
        default int meet(int x,int z) { return UNKNOWN; }
    }

    /** One leg of a route: along its axis it never turns back, and its centre moves at most a block across per block. */
    record Plan(boolean eastWest,int start,int[] centers,int[] stations,int[] elevations,boolean reversed) {
        int end() { return start+centers.length-1; }
    }

    static final int STEP=8, LATTICE=16, COARSE=64, CORRIDOR=96;
    private static final int LONGEST_CROSSING=96, DEEPEST_CUT=10, HIGHEST_BANK=8, APPROACH=24, MAX_EXPANSIONS=40000;
    // The cost of a block of road: one on the level, growing with the square of the grade and steeply beyond one in
    // four. Water costs WATER a block, and every bridge begins with BRIDGE, so a road goes round a lake when it can.
    private static final double GRADE=60, STEEP_GRADE=0.25, STEEP=400, WATER=9, BRIDGE=180, SHORE=4, TURN=3;
    // The search is told the way is a little dearer than a level road. It then settles on a good line far sooner, at
    // the price of now and then missing a slightly better one.
    private static final double HASTE=1.5, BUDGET=8, BUDGET_BASE=900, STRAY=256, COARSE_GRADE=0.35;
    private static final int[][] MOVES={{1,0},{0,1},{-1,0},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1},
            {2,1},{2,-1},{-2,1},{-2,-1},{1,2},{1,-2},{-1,2},{-1,-2}};

    private RoutePlanner() {}

    /**
     * Plans a route from {@code a} to {@code b} as a chain of legs, in order from {@code a}. The two heights are the
     * levels the road must meet at each end. Returns null where no sensible line exists: across a sea, up a cliff,
     * or only by a long causeway, a deep cutting or a high bank.
     */
    static List<Plan> plan(Point a,Point b,int width,long salt,int heightA,int heightB,Ground ground) {
        double direct=Math.hypot(b.x()-a.x(),b.z()-a.z());
        // A rough line on a coarse lattice first: it rules out a hopeless link cheaply and marks the corridor in which
        // the fine lattice is searched.
        List<Point> corridor=null;
        if (direct>=4*COARSE) {
            corridor=search(a,b,new Land(a,b,reach(direct),ground,COARSE,null));
            if (corridor==null) return null;
        }
        var land=new Land(a,b,reach(direct),ground,LATTICE,corridor);
        List<Point> line=direct<2*LATTICE?new ArrayList<>(List.of(a,b)):search(a,b,land);
        // The rough line can lead into a valley too steep for the road. Then the fine lattice is searched in full.
        if (line==null && corridor!=null) line=search(a,b,land=new Land(a,b,reach(direct),ground,LATTICE,null));
        if (line==null) return null;
        line=pull(line,land);
        line=meander(line,salt,land);
        line=round(line);
        List<Point> chain=straightenCrossings(keepAshore(raster(line),land),land);
        // A side road ends where it first reaches the trunk road it was heading for, rather than running beside it to
        // the crossroads. Near the crossroads itself the roads meet anyway.
        for (int k=24;k<chain.size();k++) {
            Point p=chain.get(k);
            if (Math.hypot(p.x()-b.x(),p.z()-b.z())<=48) break;
            int y=ground.meet(p.x(),p.z());
            if (y==UNKNOWN) continue;
            chain=new ArrayList<>(chain.subList(0,k+1));
            heightB=y;
            break;
        }
        if (chain.size()<2) return null;
        String slant=slantingCrossing(chain,land);
        if (slant!=null) return fail(slant);
        int n=chain.size();
        // Stations every eight blocks along the line, and at its far end.
        int count=(n-1+STEP-1)/STEP+1;
        int[] stations=new int[count],levels=new int[count];
        boolean[] water=new boolean[count];
        for (int i=0;i<count;i++) {
            int k=Math.min(i*STEP,n-1);
            Point p=chain.get(k);
            stations[i]=k;
            levels[i]=land.height(p.x(),p.z());
            water[i]=land.wet(p.x(),p.z());
        }
        // A crossing longer than a good bridge, or a line that spends much of its length over water, is no road at
        // all: the two places stay unlinked rather than joined by a causeway through a lake.
        int total=0;
        for (int i=1,run=0;i<count;i++) {
            int gap=stations[i]-stations[i-1];
            run=water[i]?run+gap:0;
            if (water[i]) total+=gap;
            if (run>LONGEST_CROSSING) return fail("crossing "+run);
        }
        if (total>Math.max(48,n*12/100)) return fail("water "+total+" of "+n);
        int[] elevations=profile(stations,levels,water,heightA,heightB,width>=5?3:4);
        if (!walkable(stations,levels,water,elevations)) return fail("grade");
        return legs(chain,stations,elevations);
    }

    /** Development aid: why the last plan on this thread was refused, with -Dfourwinds.timeLinks. */
    static final ThreadLocal<String> REFUSAL=new ThreadLocal<>();
    private static <T> T fail(String why) { REFUSAL.set(why); return null; }

    // ---- search ----------------------------------------------------------------------------------------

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

    /**
     * The ground over the whole search area on the sixteen-block lattice. Every lattice point is asked of the
     * generator once, before the search, which then reads only these arrays. Near water the exact waterline is
     * asked for separately, since a narrow stream can slip between lattice points.
     */
    private static final class Land {
        private static final byte WET=1, SEA=2, SHORE=4, OUTSIDE=8, KNOWN=16, SOUNDED=32;
        final Ground ground;
        final int i0,j0,w,h,spacing;
        private final Point a,b;
        private final double reach;
        private final List<Point> corridor;
        private final int[] height,occupied;
        private final byte[] flags;
        private final Map<Long,Boolean> waterline=new HashMap<>();

        Land(Point a,Point b,double reach,Ground ground,int spacing,List<Point> corridor) {
            this.ground=ground;
            this.a=a; this.b=b; this.reach=reach; this.spacing=spacing; this.corridor=corridor;
            double cx=(a.x()+b.x())/2.0,cz=(a.z()+b.z())/2.0,r=reach/2+2*spacing;
            i0=(int)Math.floor((cx-r)/spacing); j0=(int)Math.floor((cz-r)/spacing);
            w=(int)Math.ceil(2*r/spacing)+2; h=w;
            height=new int[w*h]; occupied=new int[w*h]; flags=new byte[w*h];
        }

        // A lattice point is sounded the first time the search reaches it. Most of the ellipse never is.
        private byte known(int k) {
            byte f=flags[k];
            if ((f&KNOWN)!=0) return f;
            int x=(i0+k%w)*spacing,z=(j0+k/w)*spacing;
            if (Math.hypot(x-a.x(),z-a.z())+Math.hypot(x-b.x(),z-b.z())>reach+2*spacing) f=OUTSIDE;
            else {
                boolean wet=ground.wet(x,z);
                height[k]=ground.height(x,z);
                f=(byte)((wet?WET:0)|(wet && ground.sea(x,z)?SEA:0));
                // A stream or a strait narrower than the lattice can pass between its points. Halfway to the next
                // points on the fine lattice, water puts this point on the shore, where crossings are priced block
                // by block.
                int half=spacing/2;
                if (!wet && spacing==LATTICE && (ground.wet(x+half,z) || ground.wet(x,z+half) || ground.wet(x+half,z+half))) f|=SHORE;
                // Buildings are a detail for the fine lattice; the coarse one only looks for water and sea.
                if (!wet && spacing==LATTICE) occupied[k]=ground.occupied(x,z,height[k]);
            }
            flags[k]=f|=KNOWN;
            return f;
        }

        // Water beside a lattice point puts it on the shore, where the waterline may run between lattice points.
        private byte flags(int k) {
            byte f=known(k);
            if ((f&(SOUNDED|WET|OUTSIDE))!=0 || spacing!=LATTICE) return f;
            int i=k%w,j=k/w;
            for (int dj=-1;dj<=1 && (f&SHORE)==0;dj++) for (int di=-1;di<=1;di++) {
                int ii=i+di,jj=j+dj;
                if (ii<0 || jj<0 || ii>=w || jj>=h) continue;
                if ((known(jj*w+ii)&WET)!=0) { f|=SHORE; break; }
            }
            flags[k]=f|=SOUNDED;
            return f;
        }

        int heightOf(int k) { known(k); return height[k]; }
        // Between coarse lattice points a slope says little about the line a road would take between the hills, so it
        // is charged as no steeper than COARSE_GRADE.
        double grade(double grade) { return gradeCost(spacing>LATTICE?Math.min(grade,COARSE_GRADE):grade); }
        int occupiedOf(int k) { known(k); return occupied[k]; }
        boolean is(int k,byte flag) { return (flags(k)&flag)!=0; }

        /** The array slot of a lattice point, or -1 off the search area. */
        int cell(int i,int j) {
            int ii=i-i0,jj=j-j0;
            if (ii<0 || jj<0 || ii>=w || jj>=h || (known(jj*w+ii)&OUTSIDE)!=0) return -1;
            if (corridor!=null && away(i*spacing,j*spacing)>CORRIDOR) return -1;
            return jj*w+ii;
        }

        // Distance from a point to the coarse line.
        private double away(int x,int z) {
            double best=Double.POSITIVE_INFINITY;
            for (int k=1;k<corridor.size();k++) {
                Point p=corridor.get(k-1),q=corridor.get(k);
                double dx=q.x()-p.x(),dz=q.z()-p.z(),len=dx*dx+dz*dz;
                double f=len==0?0:Math.max(0,Math.min(1,((x-p.x())*dx+(z-p.z())*dz)/len));
                best=Math.min(best,Math.hypot(x-(p.x()+f*dx),z-(p.z()+f*dz)));
            }
            return best;
        }
        private int nearest(double x,double z) {
            int i=(int)Math.round(x/spacing),j=(int)Math.round(z/spacing);
            int ii=Math.max(0,Math.min(w-1,i-i0)),jj=Math.max(0,Math.min(h-1,j-j0));
            return jj*w+ii;
        }
        boolean wetCell(double x,double z) { return is(nearest(x,z),WET); }
        /** Water at a point between lattice points: the nearest point's own water, or on the shore, the ground's. */
        boolean wetAt(double x,double z) {
            int k=nearest(x,z);
            return is(k,WET) || is(k,SHORE) && water((int)Math.round(x),(int)Math.round(z));
        }
        boolean seaCell(double x,double z) { return is(nearest(x,z),SEA); }
        boolean shoreCell(double x,double z) { return is(nearest(x,z),SHORE); }
        int occupiedCell(double x,double z) { return occupiedOf(nearest(x,z)); }

        /** Ground height between lattice points. */
        int height(double x,double z) {
            double fx=x/spacing-i0,fz=z/spacing-j0;
            int ii=Math.max(0,Math.min(w-2,(int)Math.floor(fx))),jj=Math.max(0,Math.min(h-2,(int)Math.floor(fz)));
            double u=Math.max(0,Math.min(1,fx-ii)),v=Math.max(0,Math.min(1,fz-jj));
            double top=heightOf(jj*w+ii)*(1-u)+heightOf(jj*w+ii+1)*u,bottom=heightOf((jj+1)*w+ii)*(1-u)+heightOf((jj+1)*w+ii+1)*u;
            return (int)Math.round(top*(1-v)+bottom*v);
        }

        /** Water at a block. Away from any wet or shore lattice point the answer is dry without asking the ground. */
        boolean wet(int x,int z) {
            int k=nearest(x,z);
            if (!is(k,WET) && !is(k,SHORE)) return false;
            return water(x,z);
        }

        /**
         * Water at a block, asked of the ground wherever it is. A stream or a strait narrower than the lattice can lie
         * between its points, so the crossings of a finished line are drawn from this.
         */
        boolean water(int x,int z) {
            int fx=Math.floorDiv(x,4)*4,fz=Math.floorDiv(z,4)*4;
            return waterline.computeIfAbsent(((long)fx<<32)|Integer.toUnsignedLong(fz),key->ground.wet(fx,fz));
        }
    }

    /** The cost of a block of road on a given grade. */
    static double gradeCost(double grade) {
        return 1+GRADE*grade*grade+(grade>STEEP_GRADE?STEEP*(grade-STEEP_GRADE):0);
    }

    // The cost of a straight stretch between any two points, sampled every eight blocks from the lattice arrays.
    private static double stretch(Point p,Point q,Land land) {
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
    private static double step(Land land,int i,int j,int m) {
        int ni=i+MOVES[m][0],nj=j+MOVES[m][1];
        int from=land.cell(i,j),to=land.cell(ni,nj);
        if (from<0 || to<0 || land.is(to,Land.SEA)) return Double.POSITIVE_INFINITY;
        int g=land.spacing;
        double half=g*Math.hypot(MOVES[m][0],MOVES[m][1])/2;
        double mx=(i+MOVES[m][0]/2.0)*g,mz=(j+MOVES[m][1]/2.0)*g;
        boolean wetFrom=land.is(from,Land.WET),wetMid=land.wetAt(mx,mz),wetTo=land.is(to,Land.WET);
        int hFrom=land.heightOf(from),hMid=land.height(mx,mz),hTo=land.heightOf(to);
        return half(land,half,wetFrom,wetMid,hFrom,hMid,land.shoreCell(mx,mz),land.occupiedCell(mx,mz))
                +half(land,half,wetMid,wetTo,hMid,hTo,land.is(to,Land.SHORE),land.occupiedOf(to));
    }

    private static double half(Land land,double length,boolean wasWet,boolean wet,int h0,int h1,boolean shore,int occupied) {
        if (wet) return length*WATER+(wasWet?0:BRIDGE);
        return length*(land.grade(Math.abs(h1-h0)/length)+(shore?SHORE:0))+occupied*length/8.0;
    }

    // A* over the lattice between two points that need not lie on it. The search keeps to an ellipse round the two
    // ends, so a road may wander well off the direct line, but not without limit. It remembers which way the road is
    // heading: a turn costs a little, and no step turns by more than about forty-five degrees, so a road climbing a
    // valley side doubles back in a wide hairpin rather than folding onto itself.
    private static List<Point> search(Point a,Point b,Land land) {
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
            if (++expansions>MAX_EXPANSIONS) return fail("search limit");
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
        if (arrival<0) return fail((L>LATTICE?"coarse ":"fine ")+(open.size()>0?"search budget":"search none")+" closest "+(int)closest+" at cost "+(int)spent
                +" of "+(int)(Math.hypot(b.x()-a.x(),b.z()-a.z())*BUDGET+BUDGET_BASE)+" after "+expansions);
        var line=new ArrayList<Point>();
        line.add(b);
        for (int s=arrival;s>=0;s=parent[s]) {
            int c=s/(FREE+1);
            var p=new Point((land.i0+c%land.w)*L,(land.j0+c/land.w)*L);
            if (!p.equals(line.get(line.size()-1))) line.add(p);
        }
        line.add(a);
        java.util.Collections.reverse(line);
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

    private static final int FREE=MOVES.length;
    private static final double[] HEADING=new double[MOVES.length];
    static { for (int m=0;m<MOVES.length;m++) HEADING[m]=Math.toDegrees(Math.atan2(MOVES[m][1],MOVES[m][0])); }

    private static double turn(int from,int to) {
        double d=Math.abs(HEADING[from]-HEADING[to])%360;
        return Math.min(d,360-d);
    }

    // Lattice steps make a jagged line. Join each point to the furthest one ahead that a straight stretch reaches for
    // about the same cost, so the road runs straight where the land allows and bends only where it must.
    private static List<Point> pull(List<Point> line,Land land) {
        var out=new ArrayList<Point>();
        int i=0;
        out.add(line.get(0));
        while (i<line.size()-1) {
            int best=i+1;
            double along=0;
            for (int j=i+1;j<line.size() && j<=i+24;j++) {
                along+=stretch(line.get(j-1),line.get(j),land);
                if (j>i+1 && stretch(line.get(i),line.get(j),land)<=along*1.04+2) best=j;
            }
            out.add(line.get(best));
            i=best;
        }
        return out;
    }

    // Over open level country a long straight stretch gets a gentle seeded bend, as old roads have.
    private static List<Point> meander(List<Point> line,long salt,Land land) {
        var out=new ArrayList<Point>();
        out.add(line.get(0));
        for (int i=1;i<line.size();i++) {
            Point p=line.get(i-1),q=line.get(i);
            double length=Math.hypot(q.x()-p.x(),q.z()-p.z());
            int bends=length>=112?(int)(length/96):0;
            for (int k=1;k<=bends;k++) {
                double f=k/(double)(bends+1);
                int amplitude=(int)Math.min(14,length/12);
                int off=roll(salt,p.x()+k,q.z()-k,2*amplitude+1)-amplitude;
                double nx=-(q.z()-p.z())/length,nz=(q.x()-p.x())/length;
                var straight=new Point((int)Math.round(p.x()+(q.x()-p.x())*f),(int)Math.round(p.z()+(q.z()-p.z())*f));
                var bent=new Point((int)Math.round(straight.x()+nx*off),(int)Math.round(straight.z()+nz*off));
                Point prev=out.get(out.size()-1);
                if (stretch(prev,bent,land)<=stretch(prev,straight,land)*1.1+4) out.add(bent);
            }
            out.add(q);
        }
        return out;
    }

    // Each bend is eased: the corner is cut a quarter of the way along each side, at most a dozen blocks.
    private static List<Point> round(List<Point> line) {
        if (line.size()<3) return line;
        var out=new ArrayList<Point>();
        out.add(line.get(0));
        for (int i=1;i<line.size()-1;i++) {
            Point p=line.get(i-1),v=line.get(i),q=line.get(i+1);
            out.add(toward(v,p));
            out.add(toward(v,q));
        }
        out.add(line.get(line.size()-1));
        return out;
    }

    private static Point toward(Point v,Point to) {
        double length=Math.hypot(to.x()-v.x(),to.z()-v.z());
        if (length<1) return v;
        double cut=Math.min(length/4,12)/length;
        return new Point((int)Math.round(v.x()+(to.x()-v.x())*cut),(int)Math.round(v.z()+(to.z()-v.z())*cut));
    }

    /** The line as a chain of blocks, each one step (straight or diagonal) from the last. */
    static List<Point> raster(List<Point> line) {
        var chain=new ArrayList<Point>();
        chain.add(line.get(0));
        for (int i=1;i<line.size();i++) {
            Point p=line.get(i-1),q=line.get(i);
            int dx=q.x()-p.x(),dz=q.z()-p.z(),steps=Math.max(Math.abs(dx),Math.abs(dz));
            for (int k=1;k<=steps;k++) {
                var next=new Point(p.x()+(int)Math.round(dx*k/(double)steps),p.z()+(int)Math.round(dz*k/(double)steps));
                if (!next.equals(chain.get(chain.size()-1))) chain.add(next);
            }
        }
        return chain;
    }

    // A road that runs along a shore with its edge in the water keeps to the land beside it, instead of becoming a
    // bridge laid along the waterline. The parts of each wet stretch that have land close beside them are pushed
    // sideways onto it, and the push eases in and out along the road. Where the road really crosses, with water far
    // out to both sides, it is left alone.
    private static final int ASHORE=16, ASHORE_GAP=6, ASHORE_STRETCH=8;

    private static List<Point> keepAshore(List<Point> chain,Land land) {
        int n=chain.size();
        var runs=new ArrayList<int[]>();
        int k=0;
        while (k<n) {
            if (!land.water(chain.get(k).x(),chain.get(k).z())) { k++; continue; }
            int end=k;
            for (int next=k+1;next<n && next<=end+ASHORE_GAP;next++)
                if (land.water(chain.get(next).x(),chain.get(next).z())) end=next;
            runs.add(new int[]{k,end});
            k=end+1;
        }
        // From the far end back, so that a stretch already moved leaves the places of those before it as they were.
        var result=chain;
        for (int r=runs.size()-1;r>=0;r--) {
            var shifted=ashore(result,runs.get(r)[0],runs.get(r)[1],land);
            if (shifted!=null) result=shifted;
        }
        return result;
    }

    private static List<Point> ashore(List<Point> chain,int first,int last,Land land) {
        int n=chain.size();
        if (first<4 || last>n-5) return null;
        // How far each point would move to reach land on either side, or -1 when there is none within reach. The
        // waterline is known to four blocks, so the road keeps that far in from where the land begins.
        int[][] off=new int[2][n];
        for (int s=0;s<2;s++) {
            java.util.Arrays.fill(off[s],-1);
            for (int i=first;i<=last;i++) {
                double[] normal=normal(chain,i,s==0?-1:1);
                Point p=chain.get(i);
                for (int d=0;d<=ASHORE && off[s][i]<0;d++) {
                    boolean dry=true;
                    for (int e=0;e<3 && dry;e++)
                        dry=!land.water((int)Math.round(p.x()+normal[0]*(d+e)),(int)Math.round(p.z()+normal[1]*(d+e)));
                    if (dry) off[s][i]=d+4;
                }
            }
        }
        // Each point leans to the nearer land. A stretch leaning the same way for at least ASHORE_STRETCH points
        // moves over; the rest, out where the road really crosses, stays put. The push eases in and out: a block
        // sideways for every two along.
        double[][] eased=new double[2][n];
        boolean moved=false;
        int i=first;
        while (i<=last) {
            int side=lean(off,i);
            if (side<0) { i++; continue; }
            int j=i;
            while (j+1<=last && lean(off,j+1)==side) j++;
            if (j-i+1>=ASHORE_STRETCH || i==first && j==last) {
                moved=true;
                for (int k=i;k<=j;k++) {
                    int spread=off[side][k]*2;
                    for (int m=Math.max(0,k-spread);m<=Math.min(n-1,k+spread);m++)
                        eased[side][m]=Math.max(eased[side][m],off[side][k]-Math.abs(m-k)/2.0);
                }
            }
            i=j+1;
        }
        if (!moved || eased[0][0]>0 || eased[1][0]>0 || eased[0][n-1]>0 || eased[1][n-1]>0) return null;
        int from=-1,to=-1;
        for (int k=0;k<n;k++) {
            if (eased[0][k]<=0 && eased[1][k]<=0) continue;
            if (from<0) from=k;
            to=k;
        }
        from=Math.max(0,from-1);
        to=Math.min(n-1,to+1);
        var points=new ArrayList<Point>();
        for (int k=from;;k+=Math.min(4,to-k)) {
            double[] normal=normal(chain,k,1);
            double shift=eased[1][k]-eased[0][k];
            Point p=chain.get(k);
            points.add(new Point((int)Math.round(p.x()+normal[0]*shift),(int)Math.round(p.z()+normal[1]*shift)));
            if (k==to) break;
        }
        var line=raster(points);
        if (overWater(line,land)*2>overWater(chain.subList(from,to+1),land)) return null;
        var out=new ArrayList<Point>(chain.subList(0,from));
        out.addAll(line);
        out.addAll(chain.subList(to+1,n));
        return out;
    }

    // The side (0 left, 1 right) with land nearer to point i, or -1 with none in reach.
    private static int lean(int[][] off,int i) {
        if (off[0][i]<0) return off[1][i]<0?-1:1;
        if (off[1][i]<0) return 0;
        return off[1][i]<off[0][i]?1:0;
    }

    // The unit sideways direction of the chain at k, to the left for side -1 and to the right for side 1.
    private static double[] normal(List<Point> chain,int k,int side) {
        Point p=chain.get(Math.max(0,k-4)),q=chain.get(Math.min(chain.size()-1,k+4));
        double dx=q.x()-p.x(),dz=q.z()-p.z(),length=Math.max(1e-9,Math.hypot(dx,dz));
        return new double[]{-dz/length*side,dx/length*side};
    }

    // A bridge runs straight from bank to bank and a little beyond, so each crossing and its approaches are redrawn as
    // one straight line. That also keeps every crossing inside a single leg. A straight line is only taken when it keeps
    // the road over water no longer than the line found by the search: a road that skirts a shore and dips into the
    // water here and there would otherwise be redrawn as one long bridge running along the waterline.
    private static List<Point> straightenCrossings(List<Point> chain,Land land) {
        int n=chain.size();
        boolean[] wet=new boolean[n];
        for (int k=0;k<n;k++) {
            Point p=chain.get(k);
            wet[k]=(k%2==0 || k==n-1) && land.water(p.x(),p.z());
        }
        for (int k=1;k<n-1;k++) if (k%2==1 && wet[k-1] && wet[k+1]) wet[k]=true;
        var out=new ArrayList<Point>();
        int k=0;
        while (k<n) {
            if (!wet[k]) { out.add(chain.get(k)); k++; continue; }
            int end=k;
            while (end+1<n && wet[end+1]) end++;
            // A road meeting a river or a strait at a slant swings round to cross it square, as a builder would.
            var square=squareCrossing(chain,k,end,out,land);
            if (square!=null) {
                int keep=Math.max(0,out.size()-(k-square.from()));
                while (out.size()>keep) out.remove(out.size()-1);
                for (int s=out.isEmpty()?0:1;s<square.line().size();s++) out.add(square.line().get(s));
                k=square.to()+1;
                continue;
            }
            boolean straightened=false;
            for (int approach:new int[]{APPROACH,APPROACH*2/3,APPROACH/3,0}) {
                int from=Math.max(0,k-approach),to=Math.min(n-1,end+approach);
                int keep=Math.max(0,out.size()-(k-from));
                Point origin=keep>0?out.get(keep-1):chain.get(from);
                var straight=raster(List.of(origin,chain.get(to)));
                if (overWater(straight,land)>overWater(chain.subList(Math.max(0,from-1),to+1),land) || alongShore(straight,land)) continue;
                // Drop what was already laid past the start of the approach, then run straight to its far end.
                while (out.size()>keep) out.remove(out.size()-1);
                for (int s=out.isEmpty()?0:1;s<straight.size();s++) out.add(straight.get(s));
                k=to+1;
                straightened=true;
                break;
            }
            if (straightened) continue;
            for (int s=k;s<=end;s++) out.add(chain.get(s));
            k=end+1;
        }
        return out;
    }

    // A bridge that still runs along a shore, or crosses water at so long a slant that it is far longer than the
    // water is wide, is no crossing anyone would build: the link is given up, as one across a lake would be.
    private static String slantingCrossing(List<Point> chain,Land land) {
        int n=chain.size(),k=0;
        while (k<n) {
            if (!land.water(chain.get(k).x(),chain.get(k).z())) { k++; continue; }
            int end=k;
            for (int next=k+1;next<n && next<=end+4;next++) if (land.water(chain.get(next).x(),chain.get(next).z())) end=next;
            int length=end-k+1;
            if (length>=12) {
                if (alongShore(chain.subList(Math.max(0,k-2),Math.min(n,end+3)),land)) return "bridge along a shore";
                Point middle=chain.get((k+end)/2);
                int narrowest=Integer.MAX_VALUE;
                for (int step=0;step<12;step++) {
                    double angle=Math.PI*step/12;
                    int fore=waterTo(middle,Math.cos(angle),Math.sin(angle),land),back=waterTo(middle,-Math.cos(angle),-Math.sin(angle),land);
                    if (fore>=0 && back>=0) narrowest=Math.min(narrowest,fore+back);
                }
                if (narrowest<Integer.MAX_VALUE && length>narrowest*1.8+6) return "slanting crossing "+length+" over "+narrowest;
            }
            k=end+1;
        }
        return null;
    }

    private record Square(int from,int to,List<Point> line) {}
    private static final int BANK=8, SQUARE_REACH=64, WIDEST=96;

    /**
     * The crossing of the wet run chain[first..last] redrawn across the water at a much shorter width, through the
     * middle of the crossing, with a straight run onto dry land on either bank and dry connecting stretches back to
     * the line on both sides. Null when the line already crosses about as short as it can, or when no dry way round
     * to a shorter crossing exists.
     */
    private static Square squareCrossing(List<Point> chain,int first,int last,List<Point> laid,Land land) {
        int n=chain.size();
        if (first==0 || last>=n-1) return null;
        Point middle=chain.get((first+last)/2);
        if (!land.water(middle.x(),middle.z())) return null;
        int along=overWater(raster(List.of(chain.get(first-1),chain.get(last+1))),land);
        // Every direction across that is clearly shorter than the line's own crossing, the one nearest the line's
        // heading first: a road swings no further round than it must.
        Point before=chain.get(first-1),after=chain.get(last+1);
        double heading=Math.atan2(after.z()-before.z(),after.x()-before.x());
        var options=new ArrayList<double[]>();
        for (int step=0;step<12;step++) {
            double angle=Math.PI*step/12;
            int fore=waterTo(middle,Math.cos(angle),Math.sin(angle),land),back=waterTo(middle,-Math.cos(angle),-Math.sin(angle),land);
            if (fore<0 || back<0 || fore+back+4>along*0.7) continue;
            double turn=Math.abs(Math.IEEEremainder(angle-heading,Math.PI));
            options.add(new double[]{turn,angle,back,fore});
        }
        options.sort((p,q)->Double.compare(p[0],q[0]));
        for (double[] option:options) {
            var square=squareAt(chain,first,last,laid,land,middle,option[1],(int)option[2],(int)option[3]);
            if (square!=null) return square;
        }
        return null;
    }

    private static Square squareAt(List<Point> chain,int first,int last,List<Point> laid,Land land,Point middle,double angle,int back,int fore) {
        int n=chain.size();
        double ux=Math.cos(angle),uz=Math.sin(angle);
        int from=-1,to=-1;
        Point bankA=null,bankB=null;
        // The road leaves its line on dry ground and rejoins it beyond the far bank, at least an approach away. A
        // connecting stretch that runs along the shore may brush a block or two of water at the edge.
        for (int bank:new int[]{BANK,BANK*3/2,BANK*2}) {
            Point a=new Point((int)Math.round(middle.x()-ux*(back+bank)),(int)Math.round(middle.z()-uz*(back+bank)));
            Point b=new Point((int)Math.round(middle.x()+ux*(fore+bank)),(int)Math.round(middle.z()+uz*(fore+bank)));
            Point before=chain.get(first-1);
            if (Math.hypot(b.x()-before.x(),b.z()-before.z())<Math.hypot(a.x()-before.x(),a.z()-before.z())) { Point swap=a; a=b; b=swap; }
            if (land.water(a.x(),a.z()) || land.water(b.x(),b.z())) continue;
            int f=-1,g=-1;
            int earliest=Math.max(0,first-SQUARE_REACH),latest=Math.min(n-1,last+SQUARE_REACH);
            // Neither turn, off the line onto the approach and from the approach onto the bridge, may be sharper than
            // a road would take at a walk.
            for (int i=Math.max(0,first-APPROACH);i>=earliest && f<0;i--) {
                Point at=chain.get(i),behind=chain.get(Math.max(0,i-8));
                if (!land.water(at.x(),at.z()) && gentle(behind,at,a) && gentle(at,a,b)
                        && overWater(raster(List.of(at,a)),land)<=2) f=i;
            }
            for (int j=Math.min(n-1,last+APPROACH);j<=latest && g<0;j++) {
                Point at=chain.get(j),ahead=chain.get(Math.min(n-1,j+8));
                if (!land.water(at.x(),at.z()) && gentle(a,b,at) && gentle(b,at,ahead)
                        && overWater(raster(List.of(b,at)),land)<=2) g=j;
            }
            if (f>=0 && g>=0) { from=f; to=g; bankA=a; bankB=b; break; }
        }
        if (from<0 || to<0 || from<first-laid.size()) return null;
        var line=raster(List.of(chain.get(from),bankA,bankB,chain.get(to)));
        int before=overWater(chain.subList(from,to+1),land);
        if (overWater(line,land)>before*0.7 || line.size()>(to-from+1)*1.5 || alongShore(line,land)) return null;
        return new Square(from,to,line);
    }

    // The turn at q, coming from p and going on to r, is no sharper than fifty degrees.
    private static boolean gentle(Point p,Point q,Point r) {
        double ax=q.x()-p.x(),az=q.z()-p.z(),bx=r.x()-q.x(),bz=r.z()-q.z();
        double la=Math.hypot(ax,az),lb=Math.hypot(bx,bz);
        if (la<1 || lb<1) return true;
        return (ax*bx+az*bz)/(la*lb)>=Math.cos(Math.toRadians(50));
    }

    // Blocks of water from a point along a direction until dry ground, or -1 when no bank comes within reach.
    private static int waterTo(Point from,double dx,double dz,Land land) {
        int dry=0;
        for (int d=0;d<=WIDEST;d++) {
            int x=(int)Math.round(from.x()+dx*d),z=(int)Math.round(from.z()+dz*d);
            if (land.water(x,z)) dry=0;
            else if (++dry==3) return d-2;
        }
        return -1;
    }

    // Whether a line runs along a shore over the water: most of its wet blocks have dry ground just off one side.
    private static boolean alongShore(List<Point> line,Land land) {
        int wet=0,oneSided=0;
        for (int k=0;k<line.size();k+=2) {
            Point p=line.get(k);
            if (!land.water(p.x(),p.z())) continue;
            wet++;
            double[] side=normal(line,k,1);
            boolean right=land.water((int)Math.round(p.x()+side[0]*6),(int)Math.round(p.z()+side[1]*6));
            boolean left=land.water((int)Math.round(p.x()-side[0]*6),(int)Math.round(p.z()-side[1]*6));
            if (right!=left) oneSided++;
        }
        return wet>=6 && oneSided*5>=wet*3;
    }

    private static int overWater(List<Point> line,Land land) {
        int count=0;
        for (Point p:line) if (land.water(p.x(),p.z())) count++;
        return count;
    }

    // Nobody builds a viaduct over a meadow or bores a hill for a country road. The finished grade eases toward the
    // ground (see follow), so the line is judged by the cutting or bank left after that.
    private static boolean walkable(int[] stations,int[] levels,boolean[] water,int[] elevations) {
        int count=stations.length;
        int[] departures=new int[count];
        for (int i=0;i<count;i++) departures[i]=water[i]?UNKNOWN:levels[i]-elevations[i];
        java.util.function.IntUnaryOperator rows=t->{
            if (t<stations[0] || t>stations[count-1]) return UNKNOWN;
            int k=Arrays.binarySearch(stations,t);
            if (k>=0) return departures[k];
            k=-k-2;
            if (departures[k]==UNKNOWN || departures[k+1]==UNKNOWN) return UNKNOWN;
            return RoadSection.interpolate(departures[k],departures[k+1],t-stations[k],stations[k+1]-stations[k]);
        };
        for (int i=2;i<count-2;i++) {
            if (water[i] || water[i-1] || water[i+1]) continue;
            double left=departures[i]-follow(rows,stations[i]);
            if (left>DEEPEST_CUT || left< -HIGHEST_BANK) return false;
        }
        return true;
    }

    // ---- legs ------------------------------------------------------------------------------------------

    /**
     * Cuts the chain wherever it turns past a diagonal, so every leg runs along one axis without turning back. Two
     * legs share the block where they meet, and the grade is planned over the whole chain, so they meet level.
     */
    static List<Plan> legs(List<Point> chain,int[] stations,int[] elevations) {
        var plans=new ArrayList<Plan>();
        int n=chain.size(),s=0,sign=0;
        Boolean ew=null;
        for (int k=0;k<n-1;k++) {
            int dx=chain.get(k+1).x()-chain.get(k).x(),dz=chain.get(k+1).z()-chain.get(k).z();
            if (ew==null) {
                int look=k;
                while (look<n-1 && Math.abs(chain.get(look+1).x()-chain.get(look).x())==1
                        && Math.abs(chain.get(look+1).z()-chain.get(look).z())==1) look++;
                ew=look==n-1 || chain.get(look+1).z()==chain.get(look).z();
                if (ew && dx==0 || !ew && dz==0) ew=!ew;
                sign=ew?dx:dz;
            }
            if (ew?dx!=sign:dz!=sign) {
                plans.add(leg(chain,s,k,ew,stations,elevations));
                s=k;
                ew=null;
                k--;
            }
        }
        plans.add(leg(chain,s,n-1,ew==null || ew,stations,elevations));
        return plans;
    }

    private static Plan leg(List<Point> chain,int s,int e,boolean ew,int[] stations,int[] elevations) {
        int a=chain.get(s).along(ew),b=chain.get(e).along(ew);
        int start=Math.min(a,b),length=Math.abs(b-a)+1;
        int[] centers=new int[length];
        for (int k=s;k<=e;k++) centers[chain.get(k).along(ew)-start]=chain.get(k).across(ew);
        var rows=new ArrayList<int[]>();
        for (int k=s;k<=e;k++)
            if (k==s || k==e || k%STEP==0) rows.add(new int[]{chain.get(k).along(ew),elevation(k,stations,elevations)});
        rows.sort((u,v)->Integer.compare(u[0],v[0]));
        int[] at=new int[rows.size()],y=new int[rows.size()];
        for (int i=0;i<rows.size();i++) { at[i]=rows.get(i)[0]; y[i]=rows.get(i)[1]; }
        return new Plan(ew,start,centers,at,y,b<a);
    }

    /** The planned grade at a block of the chain, between the stations either side of it. */
    static int elevation(int k,int[] stations,int[] elevations) {
        int i=Arrays.binarySearch(stations,k);
        if (i>=0) return elevations[i];
        i=-i-2;
        return RoadSection.interpolate(elevations[i],elevations[i+1],k-stations[i],stations[i+1]-stations[i]);
    }

    // ---- grade -----------------------------------------------------------------------------------------

    /**
     * The planned grade: close to the ground and level with the water surface plus a deck's clearance across a
     * crossing. Between stations it rises at most {@code steep} blocks in eight: three on a main road and four on
     * a lane. The line itself was chosen to keep to gentle ground, so a steeper climb is rare.
     */
    static int[] profile(int[] stations,int[] ground,boolean[] water,int yFrom,int yTo,int steep) {
        int count=stations.length;
        int[] y=new int[count];
        for (int i=0;i<count;i++) {
            int lo=ground[Math.max(0,i-1)],hi=ground[Math.min(count-1,i+1)];
            int g=ground[i];
            if (water[i]) g+=2;
            // A single high or low station is smoothed into its neighbours.
            int median=Math.max(Math.min(lo,hi),Math.min(Math.max(lo,hi),g));
            y[i]=water[i]?g:median;
        }
        y[0]=yFrom; y[count-1]=yTo;
        for (int pass=0;pass<2;pass++) {
            for (int i=1;i<count;i++) {
                int rise=Math.max(1,((stations[i]-stations[i-1])*steep+4)/8);
                y[i]=clamp(y[i],y[i-1]-rise,y[i-1]+rise);
            }
            y[count-1]=yTo;
            for (int i=count-2;i>=0;i--) {
                int rise=Math.max(1,((stations[i+1]-stations[i])*steep+4)/8);
                y[i]=clamp(y[i],y[i+1]-rise,y[i+1]+rise);
            }
            y[0]=yFrom;
        }
        return y;
    }

    /** Marks a row whose ground is unknown, for example over water, in {@link #follow}. */
    static final int UNKNOWN=Integer.MIN_VALUE;
    /** How far the finished grade may depart from the planned one, and how fast that departure may change. */
    static final int FOLLOW_LIMIT=10, FOLLOW_RISE=2, FOLLOW_RUN=8;

    /**
     * How far the finished grade departs from the planned grade at row {@code t}. {@code departure} gives the
     * ground less the planned grade at a row, or {@link #UNKNOWN}. The road dips into a hollow and rises over a
     * knoll by about half their depth, and the departure changes by at most two blocks in eight. The planned
     * grade itself climbs at most four in eight, so the finished grade rises at most six blocks in eight and
     * every step can be walked. Only rows within a fixed distance matter, so any stretch of the route that is
     * surveyed on its own gets the same answer.
     */
    static double follow(java.util.function.IntUnaryOperator departure,int t) {
        double slope=FOLLOW_RISE/(double)FOLLOW_RUN;
        int window=(int)Math.ceil(2*FOLLOW_LIMIT/slope);
        double upper=Double.NEGATIVE_INFINITY,lower=Double.POSITIVE_INFINITY;
        for (int i=t-window;i<=t+window;i++) {
            int d=departure.applyAsInt(i);
            if (d==UNKNOWN) continue;
            int e=clamp(d,-FOLLOW_LIMIT,FOLLOW_LIMIT);
            upper=Math.max(upper,e-slope*Math.abs(i-t));
            lower=Math.min(lower,e+slope*Math.abs(i-t));
        }
        if (upper==Double.NEGATIVE_INFINITY) return 0;
        return (Math.max(-FOLLOW_LIMIT,upper)+Math.min(FOLLOW_LIMIT,lower))/2;
    }
}
