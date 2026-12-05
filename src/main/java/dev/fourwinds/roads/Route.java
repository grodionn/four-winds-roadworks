package dev.fourwinds.roads;

import java.util.Arrays;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * One planned road between two destinations. Along its main axis it never turns back, and its centre line
 * moves at most one block across per block along, so every placement rule written for an axis-aligned road
 * still applies. Every chunk reads the same immutable plan.
 */
final class Route implements Path {
    enum Tier {
        TRUNK(5), LANE(4), TRACK(3);
        final int width;
        Tier(int width) { this.width=width; }
    }

    /**
     * What is at an end of a route. A JUNCTION is only the bend where the next leg of the same road begins. A TEE is
     * where a side road meets a trunk road and ends on it. New kinds go at the end, so the existing ones keep their
     * ordinals.
     */
    enum End {
        WAYPOINT, VILLAGE, PIXIES, JUNCTION, LANDMARK, TEE,
        /** Ruins at the end of a forgotten road; set by the routing package. Such a road is {@link RouteImportance#ANCIENT}. */
        RUIN
    }

    /**
     * Where a route stops. {@code point} is the end of the centre line. {@code target} is what a signpost
     * points at, and {@code label} names it. {@code height} is the level the road must meet there.
     */
    record Terminal(End kind,Point point,int height,Point target,String label) {
        boolean opensIntoStreet() { return kind==End.VILLAGE || kind==End.PIXIES; }
    }

    private final int id;
    private final Tier tier;
    private final boolean eastWest;
    private final int start;
    private final int[] centers;
    private final int[] stations, elevations;
    private final Terminal first, last;
    private final int minX, minZ, maxX, maxZ;
    private final RouteChain chain;

    /** A route that is a whole road on its own. */
    Route(int id,Tier tier,boolean eastWest,int start,int[] centers,int[] stations,int[] elevations,Terminal first,Terminal last) {
        this(id,tier,eastWest,start,centers,stations,elevations,first,last,null);
    }

    /** One leg of a road: the caller adds it to {@code chain} in the order of travel. */
    Route(int id,Tier tier,boolean eastWest,int start,int[] centers,int[] stations,int[] elevations,Terminal first,Terminal last,
            RouteChain chain) {
        this.id=id;
        this.tier=tier;
        this.eastWest=eastWest;
        this.start=start;
        this.centers=centers;
        this.stations=stations;
        this.elevations=elevations;
        this.first=first;
        this.last=last;
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for (int c:centers) { lo=Math.min(lo,c); hi=Math.max(hi,c); }
        int end=start+centers.length-1;
        minX=eastWest?start:lo; maxX=eastWest?end:hi;
        minZ=eastWest?lo:start; maxZ=eastWest?hi:end;
        this.chain=chain!=null?chain:RouteChain.solo(this);
    }

    Tier tier() { return tier; }
    @Override public boolean eastWest() { return eastWest; }
    @Override public int width() { return tier.width; }
    @Override public int route() { return id; }
    int start() { return start; }
    int end() { return start+centers.length-1; }
    int length() { return centers.length; }
    Terminal first() { return first; }
    Terminal last() { return last; }
    /** The whole road this route is a leg of, with the real ends of the link it was planned for. */
    RouteChain chain() { return chain; }
    /** Distance along the route to the nearer of its two ends. */
    int fromEnd(int t) { return Math.min(Math.abs(t-start),Math.abs(t-end())); }

    /** Distance along the route to the nearer end that is a real stop rather than a bend where the next leg begins. */
    int fromStop(int t) {
        int d=Integer.MAX_VALUE/2;
        if (first.kind()!=End.JUNCTION) d=Math.min(d,Math.abs(t-start));
        if (last.kind()!=End.JUNCTION) d=Math.min(d,Math.abs(t-end()));
        return d;
    }

    /** True for the last stretch of a route that runs into a village street, where it may join the street. */
    boolean entersStreet(int t) {
        return first.opensIntoStreet() && Math.abs(t-start)<=16 || last.opensIntoStreet() && Math.abs(t-end())<=16;
    }

    int along(Point p) { return p.along(eastWest); }

    /** True when the planned centre line passes within {@code margin} blocks of a point, measured across the road. */
    boolean passes(Point p,int margin) { return Math.abs(p.across(eastWest)-center(p.along(eastWest)))<=margin; }

    /** The same, allowing for how far a bridge may shift the road off its planned line. */
    boolean mayReach(Point p,int margin) { return passes(p,BridgeAlignment.MAX_SHIFT+margin); }

    @Override public boolean contains(int t) { return t>=start && t<=end(); }

    @Override public int center(int t) { return centers[RoadLayout.clamp(t-start,0,centers.length-1)]; }

    /** The planned grade before bridges, cuttings and the meeting levels at each end are applied. */
    int elevation(int t) {
        int i=Arrays.binarySearch(stations,t);
        if (i>=0) return elevations[i];
        i=RoadLayout.clamp(-i-2,0,stations.length-2);
        int a=stations[i],b=stations[i+1];
        return RoadSection.interpolate(elevations[i],elevations[i+1],RoadLayout.clamp(t-a,0,b-a),Math.max(1,b-a));
    }

    /** The planned grade without rounding, so a smooth departure from it can be added before the grade is rounded. */
    double exactElevation(int t) {
        int i=Arrays.binarySearch(stations,t);
        if (i>=0) return elevations[i];
        i=RoadLayout.clamp(-i-2,0,stations.length-2);
        int a=stations[i],b=stations[i+1];
        double f=RoadLayout.clamp(t-a,0,b-a)/(double)Math.max(1,b-a);
        return elevations[i]+(elevations[i+1]-elevations[i])*f;
    }

    /** True when a point lies within {@code margin} blocks of the route's bounding box. */
    boolean near(int x,int z,int margin) {
        return x>=minX-margin && x<=maxX+margin && z>=minZ-margin && z<=maxZ+margin;
    }

    boolean touchesChunk(int chunkX,int chunkZ,int margin) {
        int x=chunkX<<4,z=chunkZ<<4;
        return x+15>=minX-margin && x<=maxX+margin && z+15>=minZ-margin && z<=maxZ+margin;
    }

    @Override public boolean equals(Object other) {
        return other instanceof Route r && r.id==id && r.start==start && r.eastWest==eastWest && r.centers.length==centers.length;
    }
    @Override public int hashCode() { return id; }
    @Override public String toString() { return "Route#"+id+"("+tier+","+(eastWest?"EW":"NS")+","+start+".."+end()+")"; }
}
