package dev.fourwinds.roads.route;

import dev.fourwinds.roads.terrain.Column;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Cache terrain at search nodes on first use. A narrow stream can fall entirely between nodes, so the final
 * crossing check samples water separately.
 */
public final class SearchGround {
    static final byte WET = 1, SEA = 2, SHORE = 4;
    private static final byte OUTSIDE = 8, KNOWN = 16, SOUNDED = 32, IN_CORRIDOR = 64, OFF_CORRIDOR = -128;
    private static final int CORRIDOR = 96;
    private final RoutePlanner.Ground ground;
    final int i0, j0, w, h, spacing;
    final boolean detour, shaped;
    boolean sawSea;
    // Check for small ponds between route samples.
    boolean close;
    // Use the exact height between nodes where interpolation could hide a cliff.
    boolean exact;
    boolean scenic;
    private byte[] views;
    private final Point a, b;
    private final double reach;
    private final List<Point> corridor;
    private final int[] height, occupied, barred;
    private final byte[] flags;
    private final Map<Long, Boolean> waterline;

    public SearchGround(Point a, Point b, double reach, RoutePlanner.Ground ground, int spacing, List<Point> corridor) {
        this(a, b, reach, ground, spacing, corridor, false);
    }

    SearchGround(Point a, Point b, double reach, RoutePlanner.Ground ground, int spacing, List<Point> corridor,
            boolean detour) {
        this.detour = detour;
        this.ground = ground;
        shaped = ground.shaped();
        // The editor already shares every four-block probe across searches.
        waterline = ground.cachesWaterline() ? null : new HashMap<>();
        this.a = a;
        this.b = b;
        this.reach = reach;
        this.spacing = spacing;
        this.corridor = corridor;
        double cx = (a.x() + b.x()) / 2.0, cz = (a.z() + b.z()) / 2.0, r = reach / 2 + 2 * spacing;
        i0 = (int) Math.floor((cx - r) / spacing);
        j0 = (int) Math.floor((cz - r) / spacing);
        w = (int) Math.ceil(2 * r / spacing) + 2;
        h = w;
        height = new int[w * h];
        occupied = new int[w * h];
        barred = new int[w * h];
        flags = new byte[w * h];
    }

    // A lattice point is sounded the first time the search reaches it. Most of the ellipse never is.
    private byte known(int k) {
        byte f = flags[k];
        if ((f & KNOWN) != 0) return f;
        int x = (i0 + k % w) * spacing, z = (j0 + k / w) * spacing;
        if (Math.hypot(x - a.x(), z - a.z()) + Math.hypot(x - b.x(), z - b.z()) > reach + 2 * spacing)
            f = OUTSIDE;
        else {
            int column = ground.column(x, z);
            boolean wet = Column.wet(column);
            height[k] = Column.top(column);
            f = (byte) ((wet ? WET : 0) | (wet && ground.sea(x, z) ? SEA : 0));
            if ((f & SEA) != 0) sawSea = true;
            barred[k] = ground.barred(x, z);
            // Ignore individual buildings on the coarse pass. The fine search can route around them.
            if (!wet && spacing <= RouteSearch.LATTICE) occupied[k] = ground.occupied(x, z, height[k]);
        }
        flags[k] = f |= KNOWN;
        return f;
    }

    private byte flags(int k) {
        byte f = known(k);
        if ((f & (SOUNDED | WET | OUTSIDE)) != 0 || spacing > RouteSearch.LATTICE) return f;
        int i = k % w, j = k / w;
        // Height interpolation and neighbouring cells only need the centre. Look for
        // narrow streams between points when the search asks about this shore itself.
        int x = (i0 + i) * spacing, z = (j0 + j) * spacing, half = spacing / 2;
        // A previously sampled wet neighbour already proves a shore. Skip
        // three more height probes. The unconstrained crossing check also
        // observes sawSea, so keep its original sequence of soundings.
        if (corridor != null)
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++) {
                    int xx = i + dx, zz = j + dz;
                    if (xx >= 0 && xx < w && zz >= 0 && zz < h && (flags[zz * w + xx] & WET) != 0)
                        return flags[k] = (byte) (f | SHORE | SOUNDED);
                }
        if (ground.wet(x + half, z) || ground.wet(x, z + half) || ground.wet(x + half, z + half)) f |= SHORE;
        for (int dj = -1; dj <= 1 && (f & SHORE) == 0; dj++)
            for (int di = -1; di <= 1; di++) {
                int ii = i + di, jj = j + dj;
                if (ii < 0 || jj < 0 || ii >= w || jj >= h) continue;
                if ((known(jj * w + ii) & WET) != 0) {
                    f |= SHORE;
                    break;
                }
            }
        flags[k] = f |= SOUNDED;
        return f;
    }

    int heightOf(int k) {
        known(k);
        return height[k];
    }

    int occupiedOf(int k) {
        known(k);
        return occupied[k];
    }

    int barredOf(int k) {
        known(k);
        return barred[k];
    }

    boolean is(int k, byte flag) {
        // Water and open sea are known from this column. Only a shore
        // query needs its neighbours. The full search observes sawSea.
        byte state = corridor != null && (flag & SHORE) == 0 ? known(k) : flags(k);
        return (state & flag) != 0;
    }

    /** Extra cost for leaving the scenery on a scenic route. Zero on ordinary roads. */
    double dull(double x, double z) {
        return scenic && !view(nearest(x, z)) ? DULL : 0;
    }

    private static final double DULL = 1.1;
    private static final int HILLSIDE = 9, HIGH = 84;

    private boolean view(int k) {
        if (views == null) views = new byte[w * h];
        if (views[k] != 0) return views[k] == 1;
        boolean fine = spacing <= RouteSearch.LATTICE, seen = fine && is(k, SHORE);
        if (!seen) {
            int i = k % w, j = k / w, low = heightOf(k), high = low;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int ii = i + d[0], jj = j + d[1];
                if (ii < 0 || jj < 0 || ii >= w || jj >= h) continue;
                int n = jj * w + ii;
                if (!fine && is(n, WET)) seen = true;
                low = Math.min(low, heightOf(n));
                high = Math.max(high, heightOf(n));
            }
            seen |= heightOf(k) >= HIGH && high - low >= (fine ? HILLSIDE : 3 * HILLSIDE);
        }
        views[k] = (byte) (seen ? 1 : 2);
        return seen;
    }

    int cell(int i, int j) {
        int ii = i - i0, jj = j - j0;
        if (ii < 0 || jj < 0 || ii >= w || jj >= h) return -1;
        int k = jj * w + ii;
        // A* approaches the same point from several directions. The coarse line is fixed for this
        // search, so test it only once. OFF_CORRIDOR must not hide this point from shore sampling.
        if (corridor != null) {
            if ((flags[k] & (IN_CORRIDOR | OFF_CORRIDOR)) == 0)
                flags[k] |= inCorridor(i * spacing, j * spacing) ? IN_CORRIDOR : OFF_CORRIDOR;
            if ((flags[k] & OFF_CORRIDOR) != 0) return -1;
        }
        // Off-corridor nodes are never expanded. If the constrained
        // search fails the planner always retries on a fresh full grid.
        return (known(k) & OUTSIDE) == 0 ? k : -1;
    }

    boolean within(int x, int z) {
        return Math.hypot(x - a.x(), z - a.z()) + Math.hypot(x - b.x(), z - b.z()) <= reach + 2 * spacing;
    }

    private boolean inCorridor(int x, int z) {
        for (int k = 1; k < corridor.size(); k++) {
            Point p = corridor.get(k - 1), q = corridor.get(k);
            double dx = q.x() - p.x(), dz = q.z() - p.z(), len = dx * dx + dz * dz;
            if (x < Math.min(p.x(), q.x()) - CORRIDOR || x > Math.max(p.x(), q.x()) + CORRIDOR
                    || z < Math.min(p.z(), q.z()) - CORRIDOR || z > Math.max(p.z(), q.z()) + CORRIDOR)
                continue;
            double f = len == 0 ? 0 : Math.max(0, Math.min(1, ((x - p.x()) * dx + (z - p.z()) * dz) / len));
            if (Math.hypot(x - (p.x() + f * dx), z - (p.z() + f * dz)) <= CORRIDOR) return true;
        }
        return false;
    }

    private int nearest(double x, double z) {
        int i = (int) Math.round(x / spacing), j = (int) Math.round(z / spacing);
        int ii = Math.max(0, Math.min(w - 1, i - i0)), jj = Math.max(0, Math.min(h - 1, j - j0));
        return jj * w + ii;
    }

    boolean wetAt(double x, double z) {
        byte terrain = flags(nearest(x, z));
        if ((terrain & WET) != 0) return true;
        if ((terrain & SHORE) == 0) return false;
        // A dry sample next to water can still hide a stream between search nodes.
        return water((int) Math.round(x), (int) Math.round(z));
    }

    boolean seaCell(double x, double z) { return is(nearest(x, z), SEA); }

    boolean shoreCell(double x, double z) { return is(nearest(x, z), SHORE); }

    public int occupiedCell(double x, double z) { return occupiedOf(nearest(x, z)); }

    int barredCell(double x, double z) { return barredOf(nearest(x, z)); }

    int height(double x, double z) {
        if (exact) return Column.top(ground.column((int) Math.round(x), (int) Math.round(z)));
        double fx = x / spacing - i0, fz = z / spacing - j0;
        int ii = Math.max(0, Math.min(w - 2, (int) Math.floor(fx))),
                jj = Math.max(0, Math.min(h - 2, (int) Math.floor(fz)));
        double u = Math.max(0, Math.min(1, fx - ii)), v = Math.max(0, Math.min(1, fz - jj));
        int k = jj * w + ii;
        if (corridor != null) {
            if (u == 0 && v == 0) return heightOf(k);
            if (u == 0) return (int) Math.round(heightOf(k) * (1 - v) + heightOf(k + w) * v);
            if (v == 0) return (int) Math.round(heightOf(k) * (1 - u) + heightOf(k + 1) * u);
        }
        double top = heightOf(k) * (1 - u) + heightOf(k + 1) * u,
                bottom = heightOf(k + w) * (1 - u) + heightOf(k + w + 1) * u;
        return (int) Math.round(top * (1 - v) + bottom * v);
    }

    /** Skip the generator query when nearby grid samples rule out a shoreline. */
    boolean wet(int x, int z) {
        int k = nearest(x, z);
        if (!is(k, WET) && !is(k, SHORE)) return false;
        return water(x, z);
    }

    /**
     * Probe the generator even between dry nodes. Use this for final crossings where a narrow stream matters.
     */
    public boolean water(int x, int z) {
        int fx = Math.floorDiv(x, 4) * 4, fz = Math.floorDiv(z, 4) * 4;
        if (waterline == null) return ground.wet(fx, fz);
        return waterline.computeIfAbsent(Column.key(fx, fz), key -> ground.wet(fx, fz));
    }
}
