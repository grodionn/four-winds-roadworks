package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Mountain switchbacks: a road that climbs a slope too steep to take straight in legs laid across it, each climbing
 * gently, joined by sharp bends. Only tried for a link the ordinary planner refused, to a village or landmark that has
 * no other road, so every road the ordinary planner lays stays exactly as it was.
 *
 * <p>The line is searched on an eight-block lattice, fine enough for a bend to turn through a right angle in one step.
 * No step may climb steeper than {@link #MAX_GRADE}, so the search has to wind or zigzag where the ground is steeper than
 * that. A short leg between two bends, the turning place of a hairpin, is laid level ({@link #landings}) and the legs
 * either side climb the more for it. The laid road is refused ({@link #fault}) where that cannot be done without a
 * flight of steps, a deep cutting or a high bank, or where two tiers come so close that the cutting of the upper one
 * would undermine the bank of the lower one. On an even slope steeper than about one in two no clean road is found and
 * the place stays without one. Plain Java.
 */
final class Switchbacks {
    static final int LATTICE=8;
    // No step between lattice points climbs more than two in five (and a block of rounding).
    private static final double MAX_GRADE=0.4;
    private static final double GRADE=60, WATER=9, BRIDGE=180, SHORE=4, TURN=3, BEND=12;
    private static final double HASTE=1.4, BUDGET=16, BUDGET_BASE=1600;
    private static final int MAX_EXPANSIONS=160000, MOST_TURN=91, SHARP=60;
    // Two tiers of the climb stay this far apart, centre to centre, except within SAME_BEND blocks of road of the bend
    // that joins them.
    private static final int SEPARATION=14, SAME_BEND=48;
    private static final int[][] MOVES=RouteSearch.MOVES;
    private static final int FREE=RouteSearch.FREE, H=FREE+1;

    private Switchbacks() {}

    /** The legs of a switchback road from {@code a} to {@code b}, or null where none can be laid cleanly. */
    static List<RoutePlanner.Plan> plan(Point a,Point b,int width,int heightA,int heightB,RoutePlanner.Ground ground) {
        double direct=Math.hypot(b.x()-a.x(),b.z()-a.z());
        if (direct<2*LATTICE) return null;
        var land=new SearchGround(a,b,RouteSearch.reach(direct),ground,LATTICE,null);
        var line=search(a,b,land);
        if (line==null) return null;
        line=pull(line,land);
        var legs=RoutePlanner.lay(RouteLine.round(line),b,width,heightA,heightB,land,ground,true);
        if (legs==null) return null;
        String fault=fault(legs);
        return fault==null?legs:RoutePlanner.fail(fault);
    }

    // ---- the search ---------------------------------------------------------------------------------------

    private static double distance(Point p,double x,double z) { return Math.hypot(p.x()-x,p.z()-z); }

    static List<Point> search(Point a,Point b,SearchGround land) {
        int L=land.spacing,states=land.w*land.h*H;
        double[] cost=new double[states];
        int[] parent=new int[states];
        Arrays.fill(cost,Double.POSITIVE_INFINITY);
        var open=new RouteSearch.Heap();
        int ai=Math.floorDiv(a.x(),L),aj=Math.floorDiv(a.z(),L);
        int bi=Math.floorDiv(b.x(),L),bj=Math.floorDiv(b.z(),L);
        for (int di=0;di<=1;di++) for (int dj=0;dj<=1;dj++) {
            int c=land.cell(ai+di,aj+dj);
            if (c<0) continue;
            Point q=new Point((ai+di)*L,(aj+dj)*L);
            double g=stretch(a,q,land,1);
            if (g==Double.POSITIVE_INFINITY) continue;
            int s=c*H+FREE;
            cost[s]=g; parent[s]=-1;
            open.add(g+HASTE*distance(b,q.x(),q.z()),s);
        }
        double best=Math.hypot(b.x()-a.x(),b.z()-a.z())*BUDGET+BUDGET_BASE;
        int arrival=-1,expansions=0;
        while (open.size()>0) {
            double f=open.topKey();
            int s=open.pop();
            if (f>=best) break;
            int c=s/H,h=s%H;
            int i=land.i0+c%land.w,j=land.j0+c/land.w;
            double g=cost[s];
            if (f>g+HASTE*distance(b,i*L,j*L)+1e-6) continue;
            if (++expansions>MAX_EXPANSIONS) return RoutePlanner.fail("switchback search limit");
            if ((i==bi || i==bi+1) && (j==bj || j==bj+1)) {
                double total=g+stretch(new Point(i*L,j*L),b,land,1);
                if (total<best) { best=total; arrival=s; }
            }
            for (int m=0;m<MOVES.length;m++) {
                double turn=h==FREE?0:RouteSearch.turn(h,m);
                if (turn>MOST_TURN) continue;
                double step=step(land,i,j,m,MAX_GRADE);
                if (step==Double.POSITIVE_INFINITY) continue;
                int next=land.cell(i+MOVES[m][0],j+MOVES[m][1])*H+m;
                double through=g+step+TURN*turn/22.5+(turn>=SHARP?BEND:0);
                if (through>=cost[next]) continue;
                cost[next]=through;
                parent[next]=s;
                open.add(through+HASTE*distance(b,(i+MOVES[m][0])*L,(j+MOVES[m][1])*L),next);
            }
        }
        if (arrival<0) return RoutePlanner.fail("switchback search "+(open.size()>0?"budget":"none")+" after "+expansions);
        var line=new ArrayList<Point>();
        line.add(b);
        for (int s=arrival;s>=0;s=parent[s]) {
            int c=s/H;
            var p=new Point((land.i0+c%land.w)*L,(land.j0+c/land.w)*L);
            if (!p.equals(line.get(line.size()-1))) line.add(p);
        }
        line.add(a);
        Collections.reverse(line);
        return line;
    }

    // One lattice step, priced like the ordinary planner's but refused outright where it climbs steeper than the cap.
    private static double step(SearchGround land,int i,int j,int m,double cap) {
        int ni=i+MOVES[m][0],nj=j+MOVES[m][1];
        int from=land.cell(i,j),to=land.cell(ni,nj);
        if (from<0 || to<0 || land.is(to,SearchGround.SEA)) return Double.POSITIVE_INFINITY;
        int g=land.spacing;
        double half=g*Math.hypot(MOVES[m][0],MOVES[m][1])/2;
        double mx=(i+MOVES[m][0]/2.0)*g,mz=(j+MOVES[m][1]/2.0)*g;
        boolean wetFrom=land.is(from,SearchGround.WET),wetMid=land.wetAt(mx,mz),wetTo=land.is(to,SearchGround.WET);
        int hFrom=land.heightOf(from),hMid=land.height(mx,mz),hTo=land.heightOf(to);
        // Heights are whole blocks: one block of the rise may be rounding.
        if (!wetTo && Math.abs(hTo-hFrom)>cap*2*half+1) return Double.POSITIVE_INFINITY;
        double first=half(half,wetFrom,wetMid,hFrom,hMid,land.shoreCell(mx,mz),land.occupiedCell(mx,mz),cap);
        double second=half(half,wetMid,wetTo,hMid,hTo,land.is(to,SearchGround.SHORE),land.occupiedOf(to),cap);
        return first+second;
    }

    private static double half(double length,boolean wasWet,boolean wet,int h0,int h1,boolean shore,int occupied,double cap) {
        if (wet) return length*WATER+(wasWet?0:BRIDGE);
        double grade=Math.abs(h1-h0)/length;
        if (grade>cap*1.5) return Double.POSITIVE_INFINITY;
        return length*(1+GRADE*grade*grade+(shore?SHORE:0))+occupied*length/8.0;
    }

    // A straight stretch between two points, sampled every four blocks, or infinite where it climbs steeper than the
    // cap times {@code slack}.
    static double stretch(Point p,Point q,SearchGround land,double slack) {
        double length=Math.hypot(q.x()-p.x(),q.z()-p.z());
        int pieces=Math.max(1,(int)Math.ceil(length/4));
        double cost=0,piece=length/pieces;
        boolean wasWet=land.wetAt(p.x(),p.z());
        int lastHeight=land.height(p.x(),p.z());
        for (int i=1;i<=pieces;i++) {
            double x=p.x()+(q.x()-p.x())*i/(double)pieces,z=p.z()+(q.z()-p.z())*i/(double)pieces;
            if (land.seaCell(x,z)) return Double.POSITIVE_INFINITY;
            boolean wet=land.wetAt(x,z);
            int h=land.height(x,z);
            if (wet) cost+=piece*WATER+(wasWet?0:BRIDGE);
            else {
                double grade=Math.abs(h-lastHeight)/Math.max(piece,1);
                if (grade>MAX_GRADE*slack*1.5) return Double.POSITIVE_INFINITY;
                cost+=piece*(1+GRADE*grade*grade+(land.shoreCell(x,z)?SHORE:0))+land.occupiedCell(x,z)*piece/8.0;
            }
            wasWet=wet;
            lastHeight=h;
        }
        return cost;
    }

    // The jagged lattice line straightened wherever a straight stretch climbs no steeper and costs about the same.
    private static List<Point> pull(List<Point> line,SearchGround land) {
        var out=new ArrayList<Point>();
        int i=0;
        out.add(line.get(0));
        while (i<line.size()-1) {
            int best=i+1;
            double along=0;
            for (int j=i+1;j<line.size() && j<=i+24;j++) {
                double piece=stretch(line.get(j-1),line.get(j),land,1.4);
                if (piece==Double.POSITIVE_INFINITY) break;
                along+=piece;
                if (j>i+1 && turnAt(line,j-1)<SHARP && stretch(line.get(i),line.get(j),land,1)<=along*1.04+2) best=j;
                if (turnAt(line,j)>=SHARP) break;
            }
            out.add(line.get(best));
            i=best;
        }
        return out;
    }

    // The turn of the line at point k, in degrees.
    private static double turnAt(List<Point> line,int k) {
        if (k<=0 || k>=line.size()-1) return 0;
        Point p=line.get(k-1),q=line.get(k),r=line.get(k+1);
        double a=Math.atan2(q.z()-p.z(),q.x()-p.x()),b=Math.atan2(r.z()-q.z(),r.x()-q.x());
        double d=Math.abs(Math.toDegrees(a-b))%360;
        return Math.min(d,360-d);
    }

    // ---- landings -----------------------------------------------------------------------------------------

    /**
     * The planned grade with every short leg between two bends laid level, as the turning place of a hairpin is: the
     * legs either side climb the more for it, at most {@code steep} blocks in eight. Null where they cannot.
     */
    static int[] landings(List<Point> chain,int[] stations,int[] elevations,int steep) {
        var legs=RoutePlanner.legs(chain,stations,elevations);
        if (legs.size()<3) return elevations;
        // The block of the chain where each leg ends and the next begins.
        int[] ends=new int[legs.size()+1];
        for (int i=0,e=0;i<legs.size();i++) {
            var far=legs.get(i).far();
            while (e<chain.size()-1 && !chain.get(e).equals(far)) e++;
            ends[i+1]=e;
        }
        int count=stations.length,step=RoutePlanner.STEP;
        int[] y=elevations.clone();
        boolean[] pinned=new boolean[count];
        // A landing makes the legs beside it climb the more, so one may call for the next.
        for (int round=0;round<legs.size();round++) {
            boolean levelled=false;
            for (int i=1;i<legs.size()-1;i++) {
                int s=ends[i],e=ends[i+1],rows=legs.get(i).centers().length;
                if (Math.abs(elevation(e,stations,y)-elevation(s,stations,y))<=Math.max(0,(rows-6)/2)) continue;
                // Every station that sets the grade along this leg, from the one before it to the one after.
                int first=s/step,last=Math.min(count-1,(e+step-1)/step);
                if (first==0 || last==count-1) return null;
                int level=elevation((s+e)/2,stations,y);
                for (int k=first;k<=last;k++) if (pinned[k]) { level=y[k]; break; }
                for (int k=first;k<=last;k++) {
                    if (pinned[k] && y[k]!=level) return null;
                    y[k]=level;
                    pinned[k]=true;
                }
                levelled=true;
            }
            if (!levelled) return y;
            for (int pass=0;pass<2;pass++) {
                for (int i=1;i<count;i++) if (!pinned[i]) y[i]=clamp(y[i],y[i-1]-rise(stations,i,steep),y[i-1]+rise(stations,i,steep));
                for (int i=count-2;i>=0;i--) if (!pinned[i]) y[i]=clamp(y[i],y[i+1]-rise(stations,i+1,steep),y[i+1]+rise(stations,i+1,steep));
                y[0]=elevations[0];
                y[count-1]=elevations[count-1];
            }
            for (int i=1;i<count;i++) if (Math.abs(y[i]-y[i-1])>rise(stations,i,steep)) return null;
        }
        return null;
    }

    // How far the grade may rise between station i-1 and station i, as in RoutePlanner.profile.
    private static int rise(int[] stations,int i,int steep) { return Math.max(1,((stations[i]-stations[i-1])*steep+4)/8); }

    private static String at(Point p) { return p.x()+","+p.z(); }

    private static int elevation(int k,int[] stations,int[] y) {
        int i=Arrays.binarySearch(stations,k);
        if (i>=0) return y[i];
        i=-i-2;
        return RoadSection.interpolate(y[i],y[i+1],k-stations[i],stations[i+1]-stations[i]);
    }

    // ---- judging the result -------------------------------------------------------------------------------

    /**
     * Why the laid road would not look built by anyone, or null. Two tiers of the climb must stay apart, and a short leg
     * between two bends must not have to climb more than it can at a walk, or its ends, laid level, would need a step.
     */
    static String fault(List<RoutePlanner.Plan> legs) {
        var points=new ArrayList<Point>();
        for (int i=0;i<legs.size();i++) {
            var leg=legs.get(i);
            int n=leg.centers().length;
            for (int k=i==0?0:1;k<n;k++) {
                int t=leg.reversed()?leg.end()-k:leg.start()+k;
                int c=leg.centers()[t-leg.start()];
                points.add(leg.eastWest()?new Point(t,c):new Point(c,t));
            }
            if (i>0 && i<legs.size()-1) {
                int rise=Math.abs(leg.elevations()[leg.elevations().length-1]-leg.elevations()[0]);
                if (rise>Math.max(0,(n-6)/2)) return "switchback bend climbs "+rise+" in "+n;
            }
        }
        for (int k=0;k<points.size();k+=2)
            for (int m=k+SAME_BEND;m<points.size();m+=2)
                if (points.get(k).distanceTo(points.get(m))<SEPARATION)
                    return "switchback tiers "+at(points.get(k))+" and "+at(points.get(m))+" too close";
        return null;
    }
}
