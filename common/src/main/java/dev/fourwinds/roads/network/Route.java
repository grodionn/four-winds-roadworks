package dev.fourwinds.roads.network;

import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.RoadSection;
import dev.fourwinds.roads.bridge.BridgeAlignment;
import dev.fourwinds.roads.route.RouteChain;
import java.util.Arrays;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * One leg of a {@link RouteChain}.
 * Its centre moves at most one block sideways per row and never reverses along its main axis.
 */
public final class Route implements Path {
    public enum Tier {
        TRUNK(5), LANE(4), TRACK(3);

        public final int width;

        Tier(int width) { this.width = width; }
    }

    /**
     * A JUNCTION joins two legs of the same road. A TEE ends one road on another.
     * Append new kinds to preserve existing ordinals.
     */
    public enum End {
        WAYPOINT, VILLAGE, PIXIES, JUNCTION, LANDMARK, TEE,
        RUIN
    }

    /**
     * The road ends at {@code point}. A sign can point farther on to {@code target}, for example when a feeder
     * ends on a trunk road.
     */
    public record Terminal(End kind, Point point, int height, Point target, String label, String structureKey) {
        public Terminal(End kind, Point point, int height, Point target, String label) {
            this(kind, point, height, target, label, null);
        }

        boolean opensIntoStreet() { return kind == End.VILLAGE || kind == End.PIXIES; }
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

    public Route(int id, Tier tier, boolean eastWest, int start, int[] centers, int[] stations, int[] elevations,
            Terminal first, Terminal last) {
        this(id, tier, eastWest, start, centers, stations, elevations, first, last, null);
    }

    /** One leg of a road: the caller adds it to {@code chain} in the order of travel. */
    public Route(int id, Tier tier, boolean eastWest, int start, int[] centers, int[] stations, int[] elevations,
            Terminal first, Terminal last,
            RouteChain chain) {
        this.id = id;
        this.tier = tier;
        this.eastWest = eastWest;
        this.start = start;
        this.centers = centers;
        this.stations = stations;
        this.elevations = elevations;
        this.first = first;
        this.last = last;
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int c : centers) {
            lo = Math.min(lo, c);
            hi = Math.max(hi, c);
        }
        int end = start + centers.length - 1;
        minX = eastWest ? start : lo;
        maxX = eastWest ? end : hi;
        minZ = eastWest ? lo : start;
        maxZ = eastWest ? hi : end;
        this.chain = chain != null ? chain : RouteChain.solo(this);
    }

    public Tier tier() { return tier; }

    @Override
    public boolean eastWest() { return eastWest; }

    @Override
    public int width() { return tier.width; }

    @Override
    public int route() { return id; }

    public int start() { return start; }

    public int end() { return start + centers.length - 1; }

    public int length() { return centers.length; }

    public Terminal first() { return first; }

    public Terminal last() { return last; }

    public RouteChain chain() { return chain; }

    public int fromEnd(int t) { return Math.min(Math.abs(t - start), Math.abs(t - end())); }

    /** Distance along the route to the nearer end that is a real stop rather than a bend where the next leg begins. */
    public int fromStop(int t) {
        int d = Integer.MAX_VALUE / 2;
        if (first.kind() != End.JUNCTION) d = Math.min(d, Math.abs(t - start));
        if (last.kind() != End.JUNCTION) d = Math.min(d, Math.abs(t - end()));
        return d;
    }

    public boolean entersStreet(int t) {
        return first.opensIntoStreet() && Math.abs(t - start) <= 16
                || last.opensIntoStreet() && Math.abs(t - end()) <= 16;
    }

    public int along(Point p) { return p.along(eastWest); }

    public boolean passes(Point p, int margin) { return Math.abs(p.across(eastWest) - center(p.along(eastWest))) <= margin; }

    /** Include the distance a bridge can shift the centre line. */
    public boolean mayReach(Point p, int margin) {
        return passes(p, BridgeAlignment.MAX_SHIFT + margin);
    }

    @Override
    public boolean contains(int t) { return t >= start && t <= end(); }

    @Override
    public int center(int t) { return centers[RoadLayout.clamp(t - start, 0, centers.length - 1)]; }

    /** The planned grade before bridges, cuttings and the meeting levels at each end are applied. */
    public int elevation(int t) {
        int i = Arrays.binarySearch(stations, t);
        if (i >= 0) return elevations[i];
        i = RoadLayout.clamp(-i - 2, 0, stations.length - 2);
        int a = stations[i], b = stations[i + 1];
        return RoadSection.interpolate(elevations[i], elevations[i + 1], RoadLayout.clamp(t - a, 0, b - a),
                Math.max(1, b - a));
    }

    /** Keep fractional heights until the last adjustment to avoid rounding twice. */
    public double exactElevation(int t) {
        int i = Arrays.binarySearch(stations, t);
        if (i >= 0) return elevations[i];
        i = RoadLayout.clamp(-i - 2, 0, stations.length - 2);
        int a = stations[i], b = stations[i + 1];
        double f = RoadLayout.clamp(t - a, 0, b - a) / (double) Math.max(1, b - a);
        return elevations[i] + (elevations[i + 1] - elevations[i]) * f;
    }

    /**
     * When trimming a leg for a fork, keep all original stations
     * inside the cut and interpolate a new station at each cut end.
     */
    Route cut(int from, int to, int id, Terminal first, Terminal last, RouteChain chain) {
        int[] c = Arrays.copyOfRange(centers, from - start, to - start + 1);
        int n = 0;
        int[] s = new int[stations.length + 2], e = new int[stations.length + 2];
        s[n] = from;
        e[n++] = elevation(from);
        for (int i = 0; i < stations.length; i++)
            if (stations[i] > from && stations[i] < to) {
                s[n] = stations[i];
                e[n++] = elevations[i];
            }
        if (to > from) {
            s[n] = to;
            e[n++] = elevation(to);
        }
        return new Route(id, tier, eastWest, from, c, Arrays.copyOf(s, n), Arrays.copyOf(e, n), first, last, chain);
    }

    public boolean near(int x, int z, int margin) {
        return x >= minX - margin && x <= maxX + margin && z >= minZ - margin && z <= maxZ + margin;
    }

    public int minX() { return minX; }

    public int minZ() { return minZ; }

    public int maxX() { return maxX; }

    public int maxZ() { return maxZ; }

    // Preserve the host order for ties. A near box is only a candidate, never a hit.
    public java.util.List<Route> nearby(java.util.List<Route> hosts, int margin) {
        var near = new java.util.ArrayList<Route>();
        for (Route host : hosts)
            if (maxX + margin >= host.minX && minX - margin <= host.maxX && maxZ + margin >= host.minZ
                    && minZ - margin <= host.maxZ)
                near.add(host);
        return near;
    }

    boolean touchesChunk(int chunkX, int chunkZ, int margin) {
        int x = chunkX << 4, z = chunkZ << 4;
        return x + 15 >= minX - margin && x <= maxX + margin && z + 15 >= minZ - margin && z <= maxZ + margin;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Route r && r.id == id && r.start == start && r.eastWest == eastWest
                && r.centers.length == centers.length;
    }

    @Override
    public int hashCode() { return id; }

    @Override
    public String toString() {
        return "Route#" + id + "(" + tier + "," + (eastWest ? "EW" : "NS") + "," + start + ".." + end() + ")";
    }
}
