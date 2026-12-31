package dev.fourwinds.roads;

import dev.fourwinds.roads.bridge.BridgeCheck;
import dev.fourwinds.roads.bridge.EasyGradeCheck;
import dev.fourwinds.roads.client.WaypostSway;
import dev.fourwinds.roads.config.SettingsCheck;
import dev.fourwinds.roads.gen.RoadStyleCheck;
import dev.fourwinds.roads.network.PlanningJobsCheck;
import dev.fourwinds.roads.network.RoadForkCheck;
import dev.fourwinds.roads.network.RoadNetworkCheck;
import dev.fourwinds.roads.network.VillagePredictionCheck;
import dev.fourwinds.roads.preview.PreviewBranchCheck;
import dev.fourwinds.roads.preview.PreviewBuffersCheck;
import dev.fourwinds.roads.preview.PreviewDraftsCheck;
import dev.fourwinds.roads.preview.PreviewLatticeCheck;
import dev.fourwinds.roads.preview.PreviewLinkQueueCheck;
import dev.fourwinds.roads.preview.PreviewMapCheck;
import dev.fourwinds.roads.preview.PreviewMotionCheck;
import dev.fourwinds.roads.preview.PreviewRouteCheck;
import dev.fourwinds.roads.preview.PreviewSaveCheck;
import dev.fourwinds.roads.rammer.RammerPathCheck;
import dev.fourwinds.roads.rammer.StraightRoadCheck;
import dev.fourwinds.roads.roadside.RoadsideCheck;
import dev.fourwinds.roads.route.RouteMendingCheck;
import dev.fourwinds.roads.route.RoutePlannerCheck;
import dev.fourwinds.roads.route.RouteStabilityCheck;
import dev.fourwinds.roads.route.SwitchbackCheck;
import dev.fourwinds.roads.route.WindingClimbsCheck;
import dev.fourwinds.roads.structure.SiteCheck;
import dev.fourwinds.roads.terrain.ForestClearanceCheck;
import dev.fourwinds.roads.terrain.TerrainProbeCheck;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntBinaryOperator;
import java.util.function.IntUnaryOperator;
import static dev.fourwinds.roads.RoadLayout.*;

public class RoadLayoutCheck {
    public static Road testRoad(long seed, boolean eastWest, IntUnaryOperator center) {
        return new Road(seed, eastWest, 0, center);
    }

    // A collision should push the plaque past its resting angle, then settle.
    private static void checkWaypostSway() {
        var sway = WaypostSway.village();
        double z = -0.8, most = 0, least = 0;
        boolean knocked = false;
        for (int tick = 0; tick < 600; tick++) {
            var heads = new ArrayList<WaypostSway.Head>();
            if (tick < 14) heads.add(new WaypostSway.Head(1.28, 0.55, z, 1.28, 0.55, z += 0.216, 0.25));
            knocked |= sway.tick(heads) > 1;
            most = Math.max(most, sway.swing(1));
            least = Math.min(least, sway.swing(1));
        }
        assert knocked && most > 0.8 && least < -0.4 && sway.still() : most + " " + least;
    }

    private static void checkHighwayVerge() {
        for (int ground = 60; ground <= 78; ground++) {
            for (int d = 1; d <= 6; d++) {
                int normal = bankHeight(d, ground, 70, true), bank = highwayBank(d, ground, 70);
                if (ground < 66 || ground >= 70 || d > 4)
                    assert bank == normal;
                else {
                    assert bank >= normal && bank <= normal + 1 && bank >= ground;
                    assert d != 1 || bank == 70 : "a groove alongside the kerb";
                    int next = highwayBank(d + 1, ground, 70);
                    assert next <= bank && next >= bank - 1;
                }
            }
        }
        var materials = EnumSet.noneOf(Tread.class);
        int changes = 0;
        for (int t = -256; t <= 256; t++)
            for (int side : new int[]{-1, 1}) {
                Tread edge = highwayVerge(42, t, side, 1), outer = highwayVerge(42, t, side, 2);
                materials.add(edge);
                if (highwayVerge(42, t - 1, side, 1) != edge) changes++;
                assert outer == Tread.TURF || outer == Tread.EARTH && edge == Tread.GRAVEL;
                assert highwayVerge(42, t, side, 3) == Tread.TURF;
            }
        assert changes > 0 && changes < 513 : "wear alternates from block to block";
        assert materials.equals(EnumSet.of(Tread.TURF, Tread.EARTH, Tread.GRAVEL));
    }

    private static void checkWheelOffsets() {
        // The old formula drifted by less than half a block. Cover every input to its rounding rule.
        boolean[] seen = new boolean[100];
        long salt = 38473917L;
        for (int row = -21000; row <= 21000; row += 21) {
            int value = field(salt + 51, row, 0, 21, 4);
            seen[value] = true;
            for (int width = 3; width <= 5; width++) {
                double middle = width == 4 ? -0.5 : 0;
                int expected = (int) Math.round(middle + (value - 50) / 110.0 - 1);
                assert leftWheelOffset(salt, row, width) == expected;
            }
        }
        for (int value = 0; value < seen.length; value++)
            assert seen[value] : value;
    }

    private static void checkDistances() {
        Point from = new Point(-1, -2);
        Point to = new Point(2, 2);
        assert from.gridStepsTo(to) == 4;
        assert from.straightDistanceTo(to) == 5;
        assert from.distanceSquared(to) == 25;
    }

    public static void main(String[] args) throws java.io.IOException {
        checkSerial();
        PreviewLinkQueueCheck.joinRunning();
        PreviewLatticeCheck.checkSharedPages();
        PlanningJobsCheck.check();
        SettingsCheck.checkConcurrentChanges();
        System.out.println("Road layout, editor, save and concurrency checks passed.");
    }

    static void checkSerial() throws java.io.IOException {
        checkDistances();
        RoadNetworkCheck.checkRoadTiles();
        checkWheelOffsets();
        PreviewMapCheck.checkLighting();
        StraightRoadCheck.check();
        EasyGradeCheck.check();
        // A valley deck must meet both banks without climbing more than half a block per row.
        for (int rows = 8; rows <= 140; rows++)
            for (int rise = -(rows - 3) / 2; rise <= (rows - 3) / 2; rise++) {
                int[] half = BridgeBay.slope(rows, rise);
                if (half[0] != 0 || half[1] != 0 || half[rows - 2] != 2 * rise || half[rows - 1] != 2 * rise)
                    throw new AssertionError("a valley bridge misses its bank: " + rows + " rows, " + rise + " up");
                for (int i = 1; i < rows; i++)
                    if (Math.abs(half[i] - half[i - 1]) > 1)
                        throw new AssertionError("a step of a whole block on a valley bridge");
                // Keep the shipping channel clear without exceeding the ramp grade.
                int a = rows / 3, b = rows - 1 - rows / 3, lift = Math.min(a - 1, rows - 2 - b + 2 * rise);
                int[] high = BridgeBay.lifted(half, lift, a, b);
                for (int i = a; i <= b; i++)
                    if (high[i] < lift) throw new AssertionError("a bridge for ships is too low over the water");
                if (high[0] != 0 || high[1] != 0 || high[rows - 1] != 2 * rise || high[rows - 2] != 2 * rise)
                    throw new AssertionError("a ramp misses its bank");
                for (int i = 1; i < rows; i++)
                    if (Math.abs(high[i] - high[i - 1]) > 1)
                        throw new AssertionError("a step of a whole block on a ramp");
                // Test both higher and lower junctions just beyond the deck.
                for (int l = -6; l <= 4; l += 2)
                    for (int r = -6; r <= 4; r += 2) {
                        int[] met = BridgeBay.meeting(new int[rows], l, r);
                        if (met == null) {
                            if (Math.abs(l - r) <= rows - 3)
                                throw new AssertionError("a deck long enough did not meet its banks");
                            continue;
                        }
                        if (met[0] != l || met[rows - 1] != r)
                            throw new AssertionError("a deck stands off the road at its end");
                        for (int i = 1; i < rows; i++)
                            if (Math.abs(met[i] - met[i - 1]) > 1)
                                throw new AssertionError("a step of a whole block at the end of a deck");
                    }
            }
        RammerPathCheck.check();
        PreviewMapCheck.checkPreviewTiles();
        PreviewRouteCheck.check();
        TerrainProbeCheck.checkWaterTests();
        BridgeCheck.checkBridgeHeights();
        BridgeCheck.checkBridgeApproach();
        SettingsCheck.checkBridgeDefaults();
        RoadNetworkCheck.checkOldPavingRecord();
        SettingsCheck.checkRoadProfiles();
        PreviewMapCheck.checkPreviewRoads();
        PreviewBuffersCheck.check();
        PreviewLinkQueueCheck.check();
        PreviewMotionCheck.check();
        PreviewBranchCheck.check();
        dev.fourwinds.roads.client.MapScaleCheck.check();
        PreviewLatticeCheck.check();
        VillagePredictionCheck.check();
        PreviewDraftsCheck.check();
        TerrainProbeCheck.check();
        RoutePlannerCheck.shorelineProbes();
        ForestClearanceCheck.check();
        PreviewSaveCheck.check();
        checkTerrainRoutes();
        checkCountryTracks();
        checkDiagonalTracks();
        RoutePlannerCheck.checkRoutePlanner();
        PreviewMapCheck.checkRelief();
        RoadNetworkCheck.checkVillageStreets();
        RouteStabilityCheck.check();
        RouteMendingCheck.check();
        SettingsCheck.check();
        SwitchbackCheck.check();
        WindingClimbsCheck.check();
        RoadForkCheck.check();
        RoadStyleCheck.check();
        RoadsideCheck.check();
        SiteCheck.check();
        RoutePlannerCheck.checkRoadHeights();
        RoutePlannerCheck.checkGroundFollowing();
        checkFinishFade();
        checkFloodplainRoute();
        SiteCheck.checkWaysideStops();
        checkVillageBypass();
        checkHillsideJunction();
        checkWaypostSway();
        BridgeCheck.checkSharedBridge();
        checkHighwayVerge();
        int lastBank = 70;
        for (int d = 1; d <= 6; d++) {
            int bank = bankHeight(d, 75, 70, true);
            assert bank >= lastBank && bank <= lastBank + 1 && bank <= 75;
            assert bankHeight(d, 75, 70, false) == 75;
            assert bankHeight(d, 70, 70, true) == 70;
            for (int fill = 1; fill <= 4; fill++)
                assert bankHeight(d, 70, 70 + fill, true) == 70 + Math.max(0, fill - d);
            assert bankHeight(d, 70, 75, true) == 70;
            assert bankHeight(d, 70, 74, false) == 70;
            lastBank = bank;
        }
        checkBridgeBays();
        BridgeCheck.checkBridgeSeats();
        BridgeCheck.checkBridgeRounding();
        BridgeCheck.checkDiagonalStone();
        for (long seed : new long[]{-91, 0, 97, Long.MAX_VALUE}) {
            for (int i = -5; i <= 5; i++) {
                for (boolean eastWest : new boolean[]{true, false}) {
                    Road road = new Road(seed, eastWest, i);
                    for (int group = -64; group <= 64; group++) {
                        int t = stopStation(seed, road, group), phase = Math.floorMod(t, SPACING);
                        assert Math.floorDiv(t, 2 * SPACING) == group && Math.min(phase, SPACING - phase) >= 55;
                        assert Math.floorMod(t, 16) == 7 && t - stopStation(seed, road, group - 1) >= 112;
                    }
                    assert road.width() == (Math.floorMod(i, 3) == 0 ? 5 : 4);
                    assert edge(road.width(), 1) - edge(road.width(), -1) + 1 == road.width();
                    for (int start = -SPACING * 2; start <= SPACING; start += SPACING) {
                        int bend = 0;
                        for (int t = start; t < start + SPACING; t++)
                            bend = Math.max(bend, Math.abs(road.center(t) - i * SPACING));
                        assert bend >= 16 && bend <= MAX_BEND;
                    }
                    for (int t = -600; t <= 600; t++) {
                        assert Math.abs(road.center(t) - road.center(t - 1)) <= 1;
                        if (t % SPACING == 0) assert road.center(t) == i * SPACING;
                        Point door = road.point(t, Math.floorMod(t, 161) - 80);
                        Spur spur = toRoad(seed, door, !eastWest, door, false);
                        assert spur.width() == 3;
                        assert Math.abs(wear(seed, road, t) - wear(seed, road, t - 1)) <= 3;
                        assert Math.abs(wear(seed, spur, t) - wear(seed, spur, t - 1)) <= 5;
                        assert spur.point(spur.end(), 0).equals(door);
                        assert spur.sign().gridStepsTo(spur.point(spur.signTurn(), 2)) == 1;
                        assert spur.point(spur.signTurn(), 2)
                                .gridStepsTo(spur.point(spur.signTurn(), edge(spur.width(), 1))) == 1;
                        Point turn = spur.point(spur.turn(), 0);
                        assert nearest(seed, eastWest, turn).center(turn.along(eastWest)) == turn.across(eastWest);
                        assert turn.gridStepsTo(door) <= 101;
                        assert spur.contains(spur.turn()) && spur.contains(spur.end());
                        for (int s = Math.min(spur.turn(), spur.end()); s < Math.max(spur.turn(), spur.end()); s++) {
                            assert Math.abs(spur.center(s) - spur.center(s + 1)) <= 1;
                        }
                    }
                }
            }
        }
    }

    private static void checkCountryTracks() {
        var tufts = EnumSet.noneOf(Tread.class);
        for (boolean ew : new boolean[]{false, true}) {
            Road lane = new Road(117, ew, -2);
            Spur spur = new Spur(ew, -80, 60, 11, -7, new Point(60, 11), false);
            for (Path path : new Path[]{lane, spur}) {
                var seen = EnumSet.noneOf(Tread.class);
                int[] previous = null;
                int[] run = new int[5];
                Tread[] last = new Tread[5];
                boolean anyRutted = false, anyOpen = false;
                for (int t = -80; t <= 60; t++) {
                    boolean rutted = rutted(117, path, t) && straight(path, t);
                    if (rutted)
                        anyRutted = true;
                    else
                        anyOpen = true;
                    int first = rut(117, path, t);
                    int[] ruts = {path.center(t) + first, path.center(t) + first + 2};
                    int walking = 0;
                    int left = edge(path.width(), -1), right = edge(path.width(), 1);
                    Tread[] row = new Tread[right - left + 1];
                    for (int off = left; off <= right; off++)
                        row[off - left] = track(117, path, t, off);
                    for (int off = left; off <= right; off++) {
                        Tread tread = row[off - left];
                        seen.add(tread);
                        if (tread != Tread.TURF) walking++;
                        // Ignore the wheel tracks when checking for stripes one block wide.
                        int column = off + 2;
                        boolean wheel = rutted && off >= first && off <= first + 2;
                        // Turf on the edge can narrow the lane without forming a stripe.
                        boolean verge = tread == Tread.TURF && (off == left || off == right);
                        boolean alone = tread != Tread.EARTH && !verge && (off == left || row[off - left - 1] != tread)
                                && (off == right || row[off - left + 1] != tread);
                        run[column] = !wheel && alone && tread == last[column] ? run[column] + 1 : 1;
                        last[column] = wheel || !alone ? null : tread;
                        if (!wheel && alone) assert run[column] <= 8 : path + " " + t + " " + off + " " + tread;
                    }
                    assert walking >= 2;
                    // A wheel line can drift sideways, but only one block between rows.
                    if (rutted && previous != null)
                        for (int r : ruts)
                            assert Math.abs(r - previous[0]) <= 1 || Math.abs(r - previous[1]) <= 1;
                    previous = rutted ? ruts : null;
                }
                // Include worn and unworn stretches on the same lane.
                for (int t = -600; t <= 600 && path.width() > 3; t++)
                    if (rutted(117, path, t))
                        anyRutted = true;
                    else
                        anyOpen = true;
                assert path.width() == 3 || anyRutted && anyOpen;
                assert seen.containsAll(EnumSet.of(Tread.PATH, Tread.EARTH, Tread.GRAVEL));
                tufts.addAll(seen);
            }
        }
        assert tufts.contains(Tread.TURF);
        assert groundedKnot(78, 78, 78, 70) == 71;
        assert groundedKnot(78, 84, 78, 55) == 76;
        assert groundedKnot(78, 68, 78, 81) == 78;
        BridgeCheck.checkApproachGrade();
    }

    // A lane that steps sideways every row must not turn its cross-section into a chequerboard.
    private static void checkDiagonalTracks() {
        for (int width : new int[]{3, 4, 5}) {
            Path diagonal = new Path() {
                public boolean eastWest() { return true; }

                public int center(int along) { return along; }

                public int width() { return width; }

                public int route() { return 41 + width; }
            };
            Map<Point, Tread> ground = new HashMap<>();
            for (int t = -400; t <= 400; t++)
                for (int off = edge(width, -1); off <= edge(width, 1); off++)
                    ground.put(diagonal.point(t, off), track(117, diagonal, t, off));
            int windows = 0, chequers = 0;
            for (var entry : ground.entrySet()) {
                Point p = entry.getKey();
                Tread a = entry.getValue(), b = ground.get(new Point(p.x() + 1, p.z()));
                Tread c = ground.get(new Point(p.x(), p.z() + 1)), d = ground.get(new Point(p.x() + 1, p.z() + 1));
                if (b == null || c == null || d == null) continue;
                windows++;
                if (a == d && b == c && a != b) chequers++;
            }
            // Patches can meet corner to corner now and then. A repeating cross-section does so everywhere.
            assert chequers * 12 < windows : "chequered " + chequers + " of " + windows;
            for (int t = -400; t <= 400; t++)
                assert !straight(diagonal, t);
        }
    }

    private static void checkFinishFade() {
        // A tile takes one of the two grades nearest its finish, and the finish falls one point per block.
        // Neighbouring rows can therefore never differ by more than one grade, whatever the noise.
        for (int q = TRODDEN * FADE; q <= DRESSED_STONE * FADE; q++) {
            for (int a = 0; a < 100; a += 3) {
                int level = finishLevel(q, a);
                assert level >= TRODDEN && level <= DRESSED_STONE && level >= q / FADE && level <= q / FADE + 1;
                assert a == 0 || level >= finishLevel(q, a - 3);
                for (int b = 0; b < 100; b += 3)
                    if (q > TRODDEN * FADE) assert Math.abs(level - finishLevel(q - 1, b)) <= 1;
            }
        }
        assert finishLevel(DRESSED_STONE * FADE, 0) == DRESSED_STONE && finishLevel(TRODDEN * FADE, 99) == TRODDEN;
        // The transition from a stone deck to a lane passes through setts and gravel.
        for (int d = 0; d + FADE <= 3 * FADE; d++) {
            int here = finishLevel(DRESSED_STONE * FADE - d, 50),
                    later = finishLevel(DRESSED_STONE * FADE - d - FADE, 50);
            assert here - later == 1 : "row " + d;
        }
        assert finishLevel(DRESSED_STONE * FADE - 3 * FADE + 1, 99) == TRODDEN + 1
                && finishLevel(DRESSED_STONE * FADE - 3 * FADE, 99) == TRODDEN;
        for (int wear = 0; wear < 100; wear++) {
            int q = highwayFinish(wear);
            assert q >= GRAVELLED * FADE && q <= PAVED * FADE && (wear == 0 || q <= highwayFinish(wear - 1));
        }
        for (int width : new int[]{3, 4, 5}) {
            int last = 5;
            for (int d = 0; d <= 3 * WIDTH_TAPER; d++) {
                int w = taperedWidth(width, d);
                assert w >= width && w <= last && last - w <= 1 && (d % WIDTH_TAPER != 0 || d == 0 || w >= width);
                last = w;
            }
            assert taperedWidth(width, 0) == 5 && taperedWidth(width, (5 - width) * WIDTH_TAPER) == width;
        }
    }

    private static void checkFloodplainRoute() {
        for (boolean ew : new boolean[]{true, false}) {
            Road road = new Road(21, ew, 1);
            IntBinaryOperator pool = (x, z) -> {
                int t = ew ? x : z, c = ew ? z : x;
                return t >= 36 && t <= 132 && Math.abs(c - road.seedCenter(t)) <= 8 ? 1 : 0;
            };
            var first = new RoadSection.Junction(road.point(0, 0), 64);
            var last = new RoadSection.Junction(road.point(SPACING, 0), 64);
            var section = new RoadSection(road, first, last, 62, (x, z) -> 64, List.of(), pool);
            int wet = 0;
            for (int t = 0; t <= SPACING; t++) {
                int c = section.center(road, t);
                wet += pool.applyAsInt(ew ? t : c, ew ? c : t);
                if (t > 0) assert Math.abs(c - section.center(road, t - 1)) <= 1;
            }
            assert wet < 10 : "lane stayed in the flooded channel for " + wet + " rows";
        }
    }

    private static void checkBridgeBays() {
        for (int left = -36; left <= 5; left++)
            for (int length = 4; length <= 98; length++) {
                int right = left + length;
                for (int phase = 0; phase < 11; phase++) {
                    int lastSupport = left;
                    for (int t = left + 1; t < right; t++) {
                        var bay = BridgeBay.at(t, Math.max(left, t - 25), Math.min(right, t + 25), length <= 25,
                                length <= 16, phase);
                        assert bay.left() >= left && bay.right() <= right && bay.left() <= t && t <= bay.right();
                        assert bay.soffit(t) >= 1;
                        if (!bay.masonryPier(t)) {
                            int inward = Integer.compare(bay.right() - t + 1, t - bay.left());
                            int outerDepth = 2 * bay.soffit(t), innerDepth = outerDepth - (bay.bevel(t) ? 1 : 0);
                            assert innerDepth >= 2 * bay.soffit(t + inward);
                        }
                        if (bay.support(t)) {
                            assert length <= 25 || Math.min(t - left, right - t) >= 5;
                            assert t - lastSupport <= 16;
                            lastSupport = t;
                        } else
                            assert bay.left() == lastSupport;
                    }
                    assert right - lastSupport <= 16;
                }
            }
    }

    private static void checkVillageBypass() {
        var corner = new RoadSection.Parcel(-8, -8, 8, 8, 60, 80, false);
        var junction = RoadSection.survey(0, 0, 62, (x, z) -> 65, List.of(corner));
        assert !corner.intersects(junction.point().x() - 3, junction.point().z() - 3, junction.point().x() + 3,
                junction.point().z() + 3);
        for (boolean ew : new boolean[]{false, true}) {
            Road road = new Road(38473917L, ew, 0);
            int from = 48, to = 88;
            var town = ew ? new RoadSection.Parcel(from, -18, to, 18, 60, 80, false)
                    : new RoadSection.Parcel(-18, from, 18, to, 60, 80, false);
            var first = new RoadSection.Junction(road.point(0, 0), 65);
            var last = new RoadSection.Junction(road.point(SPACING, 0), 65);
            var section = new RoadSection(road, first, last, 62, (x, z) -> 65, List.of(town));
            for (int t = 1; t < SPACING; t++) {
                int c = section.center(road, t);
                assert Math.abs(c - section.center(road, t - 1)) <= 1;
                if (t >= from && t <= to) assert Math.abs(c) >= 21;
            }
        }
    }

    private static void checkTerrainRoutes() {
        for (boolean eastWest : new boolean[]{true, false}) {
            Road road = new Road(98147L, eastWest, -2);
            for (int start : new int[]{-2 * SPACING, 0, SPACING}) {
                RoadSection plain = new RoadSection(road, start, 62, 75, 75, (x, z) -> 75);
                var ridge = (IntBinaryOperator) (x, z) -> {
                    int t = eastWest ? x : z, across = eastWest ? z : x;
                    int along = Math.max(0, 30 - Math.abs(t - start - 88));
                    return 75 + Math.min(along, Math.max(0, 18 - Math.abs(across - road.seedCenter(t))));
                };
                RoadSection hill = new RoadSection(road, start, 62, 75, 75, ridge);
                RoadSection coast = new RoadSection(road, start, 62, 64, 64, (x, z) -> 64);
                int untouched = 0, rerouted = 0, prev = hill.center(road, start), last = 75;
                for (int t = start; t < start + SPACING; t++) {
                    int natural = road.seedCenter(t), chosen = hill.center(road, t), deck = hill.elevation(t);
                    assert plain.center(road, t) == natural && plain.elevation(t) == 75;
                    assert coast.center(road, t) == natural && coast.elevation(t) == 64;
                    assert Math.abs(chosen - prev) <= 1 && Math.abs(deck - last) <= 1;
                    assert Math.abs(chosen - natural) <= RoadSection.SHIFT + 1;
                    if (t - start < 8 || start + SPACING - t < 8) assert chosen == natural && deck == 75;
                    untouched += ridge.applyAsInt(eastWest ? t : natural, eastWest ? natural : t) - 75;
                    rerouted += ridge.applyAsInt(eastWest ? t : chosen, eastWest ? chosen : t) - 75;
                    prev = chosen;
                    last = deck;
                }
                assert rerouted * 2 < untouched : "road should skirt the ridge";
                RoadSection gorge = new RoadSection(road, start, 62, 86, 86, (x, z) -> {
                    int t = (eastWest ? x : z) - start;
                    if (t < 24 || t > SPACING - 24) return 86;
                    return t >= 72 && t <= 104 ? 64 : 145;
                });
                assert gorge.elevation(start + 88) <= 67 : "do not carry the high bank across a river";
                for (int t = start + 1; t < start + SPACING; t++)
                    assert Math.abs(gorge.elevation(t) - gorge.elevation(t - 1)) <= 1;
            }
        }
    }

    private static void checkHillsideJunction() {
        // A flat summit has four drops. The lower bench has room to enter and leave in both axes.
        IntBinaryOperator hill = (x, z) -> 82
                + Math.max(0, 23 - Math.max(0, Math.max(Math.abs(x), Math.abs(z)) - 4) * 2);
        var shared = RoadSection.survey(0, 0, 62, hill);
        assert shared.y() == 82 && shared.point().gridStepsTo(new Point(0, 0)) <= RoadSection.JUNCTION_SHIFT;
        for (boolean ew : new boolean[]{false, true}) {
            Road road = new Road(7319041, ew, 0);
            int cross = shared.point().along(ew);
            var left = new RoadSection(road, new RoadSection.Junction(road.point(-SPACING, 0), 82), shared, 62, hill);
            var right = new RoadSection(road, shared, new RoadSection.Junction(road.point(SPACING, 0), 82), 62, hill);
            assert left.center(road, cross) == shared.point().across(ew)
                    && right.center(road, cross) == left.center(road, cross);
            for (int t = cross - 3; t <= cross + 3; t++)
                assert (t < cross ? left : right).elevation(t) == shared.y();
            for (int t = -SPACING; t < SPACING - 12; t++) {
                int before = (t < cross ? left : right).elevation(t),
                        after = (t + 12 < cross ? left : right).elevation(t + 12);
                assert Math.abs(after - before) <= 4;
            }
        }
    }
}
