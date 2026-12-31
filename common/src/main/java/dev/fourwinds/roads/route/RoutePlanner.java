package dev.fourwinds.roads.route;

import dev.fourwinds.roads.preview.PreviewDrafts;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Plans one link, from choosing a path on the map to checking every rise and river crossing.
 * The result is a list of legs in travel order, or null if the road cannot be built here.
 */
public final class RoutePlanner {
    /** The undecorated ground. Heights of water columns are the water surface. */
    public interface Ground {
        int height(int x, int z);

        boolean wet(int x, int z);

        default boolean cachesWaterline() { return false; }

        /** Older worlds skip the fine terrain and village street checks to preserve existing routes. */
        default boolean careful() {
            return false;
        }

        /** Allow winding climbs only on routes with fine terrain checks. */
        default boolean winding() { return false; }

        /** Broader dry bends for generated roads with the new styles. */
        default boolean softBends() { return false; }

        default boolean scenic(long salt, int width) { return false; }

        /** First point clear of the street, or the endpoint itself if any heading is allowed. */
        default Point lead(Point end) {
            return end;
        }

        /** A full lattice sample. A survey can supply both answers in one lookup. */
        default int column(int x, int z) {
            boolean water = wet(x, z);
            return Column.pack(height(x, z), water);
        }

        /** Open sea or ocean: never laid across. Called only for a known wet column. */
        boolean sea(int x, int z);

        /** Extra cost for a tile, for example a building or another road's river crossing. */
        default int occupied(int x, int z, int y) {
            return 0;
        }

        /** Extra cost for modded terrain, including wet cells on the coarse grid. */
        default int barred(int x, int z) {
            return 0;
        }

        /** Allow extra room for a detour when the route can hit a protected area. */
        default boolean shaped() {
            return false;
        }

        /** The grade of another road that already passes this block, which this one may end on, or UNKNOWN. */
        default int meet(int x, int z) {
            return UNKNOWN;
        }
    }

    public static final int STEP = 8;
    private static final int LONGEST_CROSSING = 96;
    private static final int DEEPEST_CUT = 10;
    private static final int HIGHEST_BANK = 8;
    private static final int CAREFUL_CUT = 6;
    private static final int SCENIC_FROM = 220;
    private static final int COARSE_FROM = 4 * RouteSearch.COARSE;
    private static final int STRAIGHT_BELOW = 2 * RouteSearch.LATTICE;

    private final Point from, to;
    private final int width;
    private final long salt;
    private final int fromY, toY;
    private final Ground ground;
    private final double direct, reach;

    private RoutePlanner(Point from, Point to, int width, long salt, int fromY, int toY, Ground ground) {
        this.from = from;
        this.to = to;
        this.width = width;
        this.salt = salt;
        this.fromY = fromY;
        this.toY = toY;
        this.ground = ground;
        direct = from.straightDistanceTo(to);
        reach = RouteSearch.reach(direct);
    }

    /** The heights fix the two ends. The salt makes bends repeatable for this particular road. */
    public static List<PlannedLeg> plan(Point from, Point to, int width, long salt, int fromY, int toY, Ground ground) {
        try (var draft = PreviewDrafts.begin(from, to)) {
            var planner = new RoutePlanner(from, to, width, salt, fromY, toY, ground);
            return planner.chooseRoute(draft);
        }
    }

    private List<PlannedLeg> chooseRoute(PreviewDrafts.Trace draft) {
        if (ground.careful() && direct >= SCENIC_FROM && ground.scenic(salt, width)) {
            var scenic = search(true, null);
            if (scenic != null && shortEnough(scenic)) return scenic;
        }
        return search(false, draft);
    }

    // Allow a scenic road an extra 60 percent and 60 rows. Count shared bends on both legs, as in saved worlds.
    private boolean shortEnough(List<PlannedLeg> legs) {
        int rows = 0;
        for (var leg : legs)
            rows += leg.centers().length;
        return rows <= direct * 1.6 + 60;
    }

    private List<PlannedLeg> search(boolean scenic, PreviewDrafts.Trace draft) {
        // On long links, find a corridor on a coarse grid before searching at 16-block intervals.
        List<Point> corridor = null;
        if (direct >= COARSE_FROM) {
            var coarse = new SearchGround(from, to, reach, ground, RouteSearch.COARSE, null);
            coarse.scenic = scenic;
            corridor = RouteSearch.search(from, to, coarse);
            if (corridor == null) return null;
            if (draft != null) draft.corridor(corridor);
        }
        var land = new SearchGround(from, to, reach, ground, RouteSearch.LATTICE, corridor);
        land.scenic = scenic;
        if (scenic) return followTerrain(land);
        if (ground.careful()) return tryTerrainRoutes(land, corridor != null);
        return originalRoute(land, corridor != null, draft);
    }

    // Worlds using the original routing rules keep their old bends, even after an upgrade.
    private List<PlannedLeg> originalRoute(SearchGround land, boolean narrowed, PreviewDrafts.Trace draft) {
        List<Point> line = direct < STRAIGHT_BELOW
                ? new ArrayList<>(List.of(from, to))
                : RouteSearch.search(from, to, land);
        if (line == null && narrowed) {
            if (draft != null) draft.corridor(null);
            land = new SearchGround(from, to, reach, ground, RouteSearch.LATTICE, null);
            line = RouteSearch.search(from, to, land);
        }
        if (line == null) return null;
        line = RouteLine.pull(line, land);
        line = RouteLine.meander(line, salt, land);
        return lay(RouteLine.round(line), to, width, fromY, toY, land, ground, false);
    }

    private List<PlannedLeg> tryTerrainRoutes(SearchGround land, boolean narrowed) {
        // A failed search on this worker must not decide whether the next road gets a second try.
        REFUSAL.remove();
        var legs = followTerrain(land);
        if (legs != null) return legs;

        String reason = REFUSAL.get();
        boolean tooSteep = "grade".equals(reason);
        boolean trappedInCorridor = narrowed && reason != null && reason.startsWith("fine");
        if (!tooSteep && !trappedInCorridor) return null;

        // Leave the corridor. A cliff between grid points also calls for exact ground heights.
        var full = new SearchGround(from, to, reach, ground, RouteSearch.LATTICE, null);
        full.exact = tooSteep;
        return followTerrain(full);
    }

    private List<PlannedLeg> followTerrain(SearchGround land) {
        Point first = ground.lead(from);
        Point last = ground.lead(to);
        // Adjacent streets need no extra run-up at either end.
        if (first.straightDistanceTo(last) < 4 * RouteSearch.LATTICE) {
            first = from;
            last = to;
        }
        double[] departure = streetDirection(from, first);
        double[] arrival = streetDirection(last, to);
        List<Point> line = first.straightDistanceTo(last) < STRAIGHT_BELOW
                ? new ArrayList<>(List.of(first, last))
                : RouteSearch.search(first, last, land, departure, arrival);
        if (line == null) return null;

        line = RouteLine.pull(line, land);
        line = new ArrayList<>(RouteLine.meander(line, salt, land));
        if (departure != null) line.add(0, from);
        if (arrival != null) line.add(to);
        var legs = lay(RouteLine.round(line), to, width, fromY, toY, land, ground, false);
        return legs == null ? null : RouteSway.sway(legs, land, ground);
    }

    private static double[] streetDirection(Point start, Point end) {
        return start.equals(end) ? null : new double[]{end.x() - start.x(), end.z() - start.z()};
    }

    /** A hand-drawn road can try a wider search with no decorative bends. */
    public static List<PlannedLeg> detour(Point from, Point to, int width, int fromY, int toY, Ground ground) {
        double direct = from.straightDistanceTo(to);
        double sideways = Math.min(RouteSearch.DETOUR, 0.45 * direct + 128);
        double reach = Math.hypot(direct, 2 * sideways);
        var land = new SearchGround(from, to, reach, ground, RouteSearch.LATTICE, null, true);
        return withoutBends(from, to, width, fromY, toY, ground, land);
    }

    // A road along the riverbank may have missed a shorter crossing. Stay inside the original search area.
    public static List<PlannedLeg> riverLink(Point from, Point to, int width, int fromY, int toY, Ground ground) {
        String refusal = REFUSAL.get();
        if (refusal == null || !(refusal.startsWith("slanting crossing") || refusal.equals("bridge along a shore")
                || refusal.equals("bend over water"))) return null;
        double reach = RouteSearch.reach(from.straightDistanceTo(to));
        var land = new SearchGround(from, to, reach, ground, RouteSearch.LATTICE, null);
        return withoutBends(from, to, width, fromY, toY, ground, land);
    }

    private static List<PlannedLeg> withoutBends(Point from, Point to, int width, int fromY, int toY,
            Ground ground, SearchGround land) {
        var line = RouteSearch.search(from, to, land);
        if (line == null) return null;

        var shortcut = RouteLine.round(RouteLine.pull(line, land));
        var legs = lay(shortcut, to, width, fromY, toY, land, ground, false);
        if (legs != null) return legs;
        // A shortcut can turn a short crossing into a long one along the shore.
        return lay(RouteLine.round(line), to, width, fromY, toY, land, ground, false);
    }

    /** Last chance for a hand-drawn river crossing when the search only followed the bank. */
    public static List<PlannedLeg> directCrossing(Point from, Point to, int width, int fromY, int toY, Ground ground) {
        double reach = RouteSearch.reach(from.straightDistanceTo(to));
        var land = new SearchGround(from, to, reach, ground, RouteSearch.LATTICE, null);
        var legs = lay(List.of(from, to), to, width, fromY, toY, land, ground, false);
        if (legs == null || land.sawSea) return null;

        // Straightening a bridge can move its approaches towards buildings. Check the finished line.
        int wetRows = 0;
        for (var leg : legs) {
            for (int row = leg.start(); row <= leg.end(); row++) {
                Point point = leg.point(row);
                int x = point.x();
                int z = point.z();
                if (ground.occupied(x, z, land.height(x, z)) != 0) return null;
                if (!ground.wet(x, z)) continue;
                if (ground.sea(x, z) || ++wetRows > LONGEST_CROSSING) return null;
            }
        }
        return wetRows > 0 ? legs : null;
    }

    /** Turn the search line into one point per row. Switchbacks need level landings between their bends. */
    static List<PlannedLeg> lay(List<Point> line, Point to, int width, int fromY, int toY,
            SearchGround land, Ground ground, boolean landings) {
        boolean careful = ground.careful() && !landings;
        List<Point> chain = RouteLine.raster(line);
        if (careful) chain = RouteMending.ponds(chain, land, ground);
        chain = RouteCrossings.keepAshore(chain, land);
        chain = RouteCrossings.straightenCrossings(chain, land);
        if (careful) {
            chain = RouteMending.clipped(chain, land, ground);
            chain = RouteMending.rough(chain, land, ground);
            chain = RouteLine.untangle(chain);
        }

        var legs = grade(chain, to, width, fromY, toY, land, ground, landings);
        if (!careful || !ground.winding()) return legs;
        if (legs == null && !"grade".equals(REFUSAL.get())) return null;

        // Extra bends make a long climb gentler. If they spoil a different part, keep the original route.
        var winding = WindingClimbs.wind(chain, land, ground);
        if (winding == chain) return legs;
        var bent = grade(RouteLine.untangle(winding), to, width, fromY, toY, land, ground, false);
        return bent != null ? bent : legs;
    }

    private static List<PlannedLeg> grade(List<Point> chain, Point to, int width, int fromY, int toY,
            SearchGround land, Ground ground, boolean landings) {
        boolean careful = ground.careful() && !landings;
        // Give a side road 24 rows to leave its origin. If it joins a trunk early, stop at that height.
        // Inside the last 48 blocks the two roads will meet at the crossroads anyway.
        for (int row = 24; row < chain.size(); row++) {
            Point point = chain.get(row);
            if (to.straightDistanceTo(point) <= 48) break;
            int junctionY = ground.meet(point.x(), point.z());
            if (junctionY == UNKNOWN) continue;
            chain = new ArrayList<>(chain.subList(0, row + 1));
            toY = junctionY;
            break;
        }
        if (chain.size() < 2) return null;

        IntPredicate wetBend = null;
        if (careful) {
            chain = RouteCrossings.dryBends(chain, land, ground);
            if (chain == null) return fail("bend over water");
            wetBend = RouteCrossings.nearWater(chain, land, ground);
        }
        String slant = RouteCrossings.slantingCrossing(chain, land);
        if (slant != null) return fail(slant);
        return survey(chain, width, fromY, toY, land, ground, careful, landings, wetBend);
    }

    private static List<PlannedLeg> survey(List<Point> chain, int width, int fromY, int toY, SearchGround land,
            Ground ground, boolean careful, boolean landings, IntPredicate wetBend) {
        // Include the last point even if the final interval is shorter than eight blocks.
        int last = chain.size() - 1;
        int count = (last + STEP - 1) / STEP + 1;
        int[] stations = new int[count];
        boolean[] water = new boolean[count];
        int totalWet = 0;
        int crossing = 0;
        for (int i = 0; i < count; i++) {
            int row = Math.min(i * STEP, last);
            Point point = chain.get(row);
            stations[i] = row;
            water[i] = land.wet(point.x(), point.z());
            if (!water[i]) {
                crossing = 0;
            } else if (i > 0) {
                int gap = row - stations[i - 1];
                crossing += gap;
                totalWet += gap;
                if (crossing > LONGEST_CROSSING) return fail("crossing " + crossing);
            }
        }
        // A route with many separate bridges can still be too wet overall.
        if (totalWet > Math.max(48, chain.size() * 12 / 100)) return fail("water " + totalWet + " of " + chain.size());

        int[] surface = new int[count];
        for (int i = 0; i < count; i++) {
            Point point = chain.get(stations[i]);
            surface[i] = careful ? Column.top(ground.column(point.x(), point.z())) : land.height(point.x(), point.z());
        }
        int maxRise = width >= 5 ? 3 : 4;
        int[] road = RouteHeights.profile(stations, surface, water, fromY, toY, maxRise);
        if (landings) {
            road = Switchbacks.landings(chain, stations, road, maxRise);
            if (road == null) return fail("switchback landings");
        }
        int cut = careful ? CAREFUL_CUT : DEEPEST_CUT;
        int fill = careful ? CAREFUL_CUT : HIGHEST_BANK;
        if (!RouteHeights.walkable(stations, surface, water, road, cut, fill)) return fail("grade");
        return PlannedLeg.split(chain, stations, road, wetBend);
    }

    /** A worker can use its last refusal to decide whether to retry or explain a missing road. */
    static final ThreadLocal<String> REFUSAL = new ThreadLocal<>();

    public static String lastRefusal() { return REFUSAL.get(); }

    public static void setRefusal(String reason) { REFUSAL.set(reason); }

    static <T> T fail(String why) {
        REFUSAL.set(why);
        return null;
    }

    /** No usable ground height here, for example above a river. */
    public static final int UNKNOWN = Integer.MIN_VALUE;
}
