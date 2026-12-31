package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteChain;
import dev.fourwinds.roads.route.RouteImportance;
import dev.fourwinds.roads.route.StyleRuns;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import static dev.fourwinds.roads.RoadLayout.Point;

public final class RoadStyleCheck {
    private RoadStyleCheck() {}

    public static void check() {
        checkEndOrdinals();
        checkSmoothing();
        checkRuns();
        checkImportance();
        checkImperialGrid();
        checkRegions();
    }

    // Append new endpoint kinds. Existing ordinals can appear in saved data.
    private static void checkEndOrdinals() {
        var names = Arrays.stream(Route.End.values()).map(Enum::name).toList();
        assert names.equals(List.of("WAYPOINT", "VILLAGE", "PIXIES", "JUNCTION", "LANDMARK", "TEE", "RUIN")) : names;
    }

    private static int[] runs(int... valueThenCount) {
        var out = new ArrayList<Integer>();
        for (int i = 0; i < valueThenCount.length; i += 2)
            for (int k = 0; k < valueThenCount[i + 1]; k++)
                out.add(valueThenCount[i]);
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    private static void checkSmoothing() {
        int min = StyleRuns.STYLE_SAMPLES;
        // A short island is absorbed by the run it interrupts.
        assert Arrays.equals(StyleRuns.smooth(runs(1, 20, 0, 3, 1, 20), min), runs(1, 43));
        // A short end joins its neighbour.
        assert Arrays.equals(StyleRuns.smooth(runs(0, 3, 2, 30), min), runs(2, 33));
        // A short road is one run of its main value.
        assert Arrays.equals(StyleRuns.smooth(runs(3, 4, 0, 2), min), runs(3, 6));
        // An island between two different runs goes to the longer one.
        assert Arrays.equals(StyleRuns.smooth(runs(1, 20, 0, 3, 2, 9), min), runs(1, 23, 2, 9));
        // Long runs stay as they are.
        assert Arrays.equals(StyleRuns.smooth(runs(1, 8, 2, 8, 1, 8), min), runs(1, 8, 2, 8, 1, 8));
        var random = new Random(7);
        for (int n = 0; n < 500; n++) {
            int[] samples = new int[1 + random.nextInt(200)];
            for (int i = 0; i < samples.length; i++)
                samples[i] = random.nextInt(4);
            int[] smooth = StyleRuns.smooth(samples, min);
            assert Arrays.equals(smooth, StyleRuns.smooth(samples.clone(), min)) : "smoothing is not deterministic";
            int run = 1;
            for (int i = 1; i <= smooth.length; i++) {
                if (i < smooth.length && smooth[i] == smooth[i - 1]) {
                    run++;
                    continue;
                }
                assert run >= min || run == smooth.length : "run of " + run + " samples";
                run = 1;
            }
        }
    }

    private static void checkRuns() {
        var random = new Random(38473917);
        int[] residue8 = new int[8], residue16 = new int[16];
        int boundaries = 0;
        for (int n = 0; n < 3000; n++) {
            int length = 1 + random.nextInt(1600);
            int[] at = StyleRuns.positions(length);
            int[] samples = new int[at.length];
            int value = random.nextInt(RoadStyle.values().length), left = 0;
            for (int j = 0; j < samples.length; j++) {
                if (left-- <= 0) {
                    value = random.nextInt(RoadStyle.values().length);
                    left = random.nextInt(random.nextBoolean() ? 4 : 30);
                }
                samples[j] = value;
            }
            // Keep bends at least a few rows apart, as the planner does.
            int[] bends = new int[random.nextInt(4)];
            for (int i = 0, row = 0; i < bends.length; i++)
                bends[i] = row += 2 + random.nextInt(Math.max(1, length / 3));
            long salt = random.nextLong();
            var runs = StyleRuns.of(samples, length, StyleRuns.STYLE_SAMPLES, salt, bends);
            var again = StyleRuns.of(samples.clone(), length, StyleRuns.STYLE_SAMPLES, salt, bends.clone());
            assert runs.count() == again.count() : "runs are not deterministic";
            assert at[0] == 0 && at[at.length - 1] == Math.max(0, length - 1);
            for (int k = 0; k < runs.count(); k++) {
                assert runs.start(k) == again.start(k) && runs.value(k) == again.value(k)
                        : "runs are not deterministic";
                int rows = runs.end(k) - runs.start(k) + 1;
                assert runs.count() == 1 || rows >= StyleRuns.MIN_STYLE_RUN
                        : "a style run of " + rows + " rows on a road of " + length;
                assert runs.valueAt(runs.start(k)) == runs.value(k) && runs.valueAt(runs.end(k)) == runs.value(k);
                if (k == 0) continue;
                int b = runs.start(k);
                assert b > runs.start(k - 1) && b < length;
                assert runs.value(k) != runs.value(k - 1);
                assert runs.boundaryAt(b) && !runs.boundaryAt(b - 1) && runs.toBoundary(b) == 0
                        && runs.toBoundary(b - 1) == 0;
                for (int bend : bends)
                    assert b != bend || bendAtEdge(at, bend) : "a boundary on the bend at " + bend;
                residue8[Math.floorMod(b, 8)]++;
                residue16[Math.floorMod(b, 16)]++;
                boundaries++;
            }
            if (runs.count() == 1) assert runs.toBoundary(length / 2) == Integer.MAX_VALUE;
        }
        // Distribute boundaries between sample rows. Snapping all transitions to samples would reveal the grid.
        assert boundaries > 1000 : boundaries;
        for (int r = 0; r < 8; r++)
            assert residue8[r] > boundaries / 16 && residue8[r] < boundaries / 4
                    : "boundaries line up: " + Arrays.toString(residue8);
        for (int r = 0; r < 16; r++)
            assert residue16[r] > boundaries / 40 && residue16[r] < boundaries / 6
                    : "boundaries line up: " + Arrays.toString(residue16);
    }

    // A boundary can only stay on a bend when the gap between two samples has a single row.
    private static boolean bendAtEdge(int[] at, int bend) {
        for (int j = 1; j < at.length; j++)
            if (at[j] == bend && at[j - 1] + 1 == bend) return true;
        return false;
    }

    private static Route leg(int id, Route.Tier tier, boolean eastWest, int start, int across, int length,
            Route.Terminal first, Route.Terminal last, RouteChain road) {
        var centers = new int[length];
        Arrays.fill(centers, across);
        return new Route(id, tier, eastWest, start, centers, new int[]{start, start + length - 1}, new int[]{70, 70},
                first, last, road);
    }

    private static Route.Terminal end(Route.End kind, Point p, Point target) {
        return new Route.Terminal(kind, p, 70, target, kind.name().toLowerCase(Locale.ROOT));
    }

    // Three legs turn east, south and east. Row indices on the middle leg run backwards.
    private static RouteChain road(Route.Tier tier, Route.End from, Route.End to, Point a, Point b, int id) {
        var head = end(from, a, a);
        var tail = end(to, b, b);
        var road = new RouteChain(head, tail, tier);
        int midX = (a.x() + b.x()) / 2;
        var bend1 = new Point(midX, a.z());
        var bend2 = new Point(midX, b.z());
        var j1 = end(Route.End.JUNCTION, bend1, b);
        var j0 = end(Route.End.JUNCTION, bend1, a);
        var j3 = end(Route.End.JUNCTION, bend2, b);
        var j2 = end(Route.End.JUNCTION, bend2, a);
        var first = leg(id, tier, true, a.x(), a.z(), midX - a.x() + 1, head, j1, road);
        road.add(first, false);
        boolean down = b.z() < a.z();
        var middle = leg(id + 1, tier, false, Math.min(a.z(), b.z()), midX, Math.abs(b.z() - a.z()) + 1, down ? j3 : j0,
                down ? j0 : j3, road);
        road.add(middle, down);
        var last = leg(id + 2, tier, true, midX, b.z(), b.x() - midX + 1, j2, tail, road);
        road.add(last, false);
        return road;
    }

    private static void checkImportance() {
        var a = new Point(100, 200);
        var b = new Point(900, -300);
        Object[][] cases = {
                {Route.Tier.TRUNK, Route.End.WAYPOINT, Route.End.WAYPOINT, RouteImportance.MAIN},
                {Route.Tier.LANE, Route.End.VILLAGE, Route.End.VILLAGE, RouteImportance.MAIN},
                {Route.Tier.LANE, Route.End.VILLAGE, Route.End.WAYPOINT, RouteImportance.ORDINARY},
                {Route.Tier.LANE, Route.End.VILLAGE, Route.End.TEE, RouteImportance.ORDINARY},
                {Route.Tier.TRACK, Route.End.VILLAGE, Route.End.LANDMARK, RouteImportance.MINOR},
                {Route.Tier.TRACK, Route.End.VILLAGE, Route.End.PIXIES, RouteImportance.MINOR},
                {Route.Tier.TRACK, Route.End.RUIN, Route.End.TEE, RouteImportance.ANCIENT},
                {Route.Tier.TRACK, Route.End.WAYPOINT, Route.End.RUIN, RouteImportance.ANCIENT}};
        int id = 1000;
        for (Object[] c : cases)
            for (long seed : new long[]{0, 38473917, -5}) {
                var road = road((Route.Tier) c[0], (Route.End) c[1], (Route.End) c[2], a, b, id += 10);
                int[] samples = new int[StyleRuns.positions(road.length()).length];
                var made = RouteCharacter.build(road, seed, false, samples);
                for (var look : made) {
                    assert look.importance() == c[3] : c[0] + " " + c[1] + "-" + c[2] + " is " + look.importance();
                    assert look.imperial() == made[0].imperial() && look.road() == road;
                }
                assert !made[0].imperial() || made[0].importance() == RouteImportance.MAIN;
                // Query the cached result out of order to catch accidental dependence on the first leg visited.
                var stored = road.remember(made);
                for (int i = road.legCount() - 1; i >= 0; i--)
                    assert stored[road.index(road.leg(i))].importance() == c[3];
                assert road.along(0, road.leg(0).end()) == road.from(1);
                assert made[1].alongRoad(made[1].route().end()) == road.from(1)
                        : "the middle leg runs back toward its lower rows";
                assert made[2].alongRoad(made[2].route().end()) == road.length() - 1;
                // Convert each row to a distance along the whole road and back.
                for (int s = 0; s < road.length(); s += 7) {
                    int i = road.legAt(s);
                    assert road.along(i, road.row(i, s)) == s;
                }
            }
    }

    // Crossroads in a jittered grid, linked to their neighbours east, south and south-east, as trunk roads.
    private static void checkImperialGrid() {
        for (long seed : new long[]{38473917, 1, -77, 123456789}) {
            var random = new Random(seed);
            int n = 40;
            var nodes = new Point[n][n];
            for (int i = 0; i < n; i++)
                for (int j = 0; j < n; j++)
                    nodes[i][j] = new Point(i * 640 + 160 + random.nextInt(320), j * 640 + 160 + random.nextInt(320));
            int roads = 0, imperial = 0;
            for (int j = 0; j < n; j++) {
                Boolean rowImperial = null;
                for (int i = 0; i + 1 < n; i++) {
                    boolean east = imperial(seed, nodes[i][j], nodes[i + 1][j]);
                    roads++;
                    if (east) imperial++;
                    // An imperial highway should continue through each junction in the selected row.
                    if (rowImperial == null) rowImperial = east;
                    assert rowImperial == east : "an imperial row is broken at crossroads " + i + "," + j;
                    if (j + 1 < n) {
                        roads += 2;
                        if (imperial(seed, nodes[i][j], nodes[i][j + 1])) imperial++;
                        if (imperial(seed, nodes[i][j], nodes[i + 1][j + 1])) imperial++;
                    }
                }
            }
            double share = imperial / (double) roads;
            // About one trunk road in seven: a fifth of the rows and columns, and only roads along them.
            assert share >= 0.07 && share <= 0.25 : "imperial share " + share + " of " + roads + " trunk roads";
        }
    }

    private static boolean imperial(long seed, Point a, Point b) {
        var road = new RouteChain(end(Route.End.WAYPOINT, a, a), end(Route.End.WAYPOINT, b, b), Route.Tier.TRUNK);
        boolean eastWest = Math.abs(b.x() - a.x()) >= Math.abs(b.z() - a.z());
        int from = eastWest ? Math.min(a.x(), b.x()) : Math.min(a.z(), b.z()),
                to = eastWest ? Math.max(a.x(), b.x()) : Math.max(a.z(), b.z());
        road.add(leg(1, Route.Tier.TRUNK, eastWest, from, eastWest ? a.z() : a.x(), to - from + 1, road.head(),
                road.tail(), road), false);
        return RouteImportance.imperial(seed, road);
    }

    private static void checkRegions() {
        var kerbs = new EnumMap<RegionCharacter.Kerb, Integer>(RegionCharacter.Kerb.class);
        int classic = 0, total = 0;
        for (long seed : new long[]{38473917, 0, 99})
            for (int ax = -30; ax < 30; ax++)
                for (int az = -30; az < 30; az++) {
                    var r = RegionCharacter.of(seed, ax, az, false);
                    assert r.equals(RegionCharacter.of(seed, ax, az, false)) : "area habits are not deterministic";
                    total++;
                    if (r.classic()) classic++;
                    kerbs.merge(r.kerb(), 1, Integer::sum);
                    var tfc = RegionCharacter.of(seed, ax, az, true);
                    assert tfc.kerb() == RegionCharacter.Kerb.ANDESITE
                            : "TerraFirmaCraft has no substitute for " + tfc.kerb();
                    for (var wood : new RegionCharacter.Wood[]{tfc.fence(), tfc.otherFence()})
                        assert wood == RegionCharacter.Wood.OAK || wood == RegionCharacter.Wood.SPRUCE
                                : "TerraFirmaCraft fence " + wood;
                    assert tfc.timber() == RegionCharacter.Wood.SPRUCE || tfc.timber() == RegionCharacter.Wood.DARK_OAK
                            : "TerraFirmaCraft timber " + tfc.timber();
                    if (r.classic())
                        assert r.fence() == RegionCharacter.Wood.OAK && r.otherFence() == RegionCharacter.Wood.SPRUCE
                                && r.wall() == RegionCharacter.Wall.COBBLE && r.kerb() == RegionCharacter.Kerb.ANDESITE
                                && r.wall().mossy == 35;
                }
        // Classic regions should account for roughly half of the sample.
        // Andesite should remain the most common kerb.
        assert classic > total * 0.4 && classic < total * 0.65 : classic + " of " + total;
        int andesite = kerbs.get(RegionCharacter.Kerb.ANDESITE);
        for (var e : kerbs.entrySet())
            assert e.getKey() == RegionCharacter.Kerb.ANDESITE || e.getValue() * 3 < andesite : kerbs.toString();
        assert andesite > total * 0.6 : kerbs.toString();
        // Check that borders wander within the allowed distance of the crossroads grid.
        long seed = 38473917;
        int wandering = 0;
        for (int x = -2000; x < 2000; x += 37)
            for (int z = -2000; z < 2000; z += 41) {
                long key = RegionCharacter.areaKey(seed, x, z);
                int ex = Math.floorMod(x, RegionCharacter.SIZE), ez = Math.floorMod(z, RegionCharacter.SIZE);
                boolean inside = ex > RegionCharacter.WARP + 1 && ex < RegionCharacter.SIZE - RegionCharacter.WARP - 1
                        && ez > RegionCharacter.WARP + 1 && ez < RegionCharacter.SIZE - RegionCharacter.WARP - 1;
                if (inside)
                    assert key == RegionCharacter.pack(Math.floorDiv(x, RegionCharacter.SIZE),
                            Math.floorDiv(z, RegionCharacter.SIZE));
                else if (key != RegionCharacter.pack(Math.floorDiv(x, RegionCharacter.SIZE),
                        Math.floorDiv(z, RegionCharacter.SIZE)))
                    wandering++;
            }
        assert wandering > 20 : "area borders run along the grid lines";
    }
}
