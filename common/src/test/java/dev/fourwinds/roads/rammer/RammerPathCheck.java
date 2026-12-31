package dev.fourwinds.roads.rammer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/** Arbitrary bearings, stable endpoint picks, kerbs and smoothing independent of the game clock. */
public final class RammerPathCheck {
    public static void main(String[] args) { check(); }

    public static void check() {
        savedMode();
        lengthLimit();
        halfBlockSteps();
        evenWidthKerbs();
        var a = new RammerPath.Point(-33, -3, -8);
        for (int width = 3; width <= 5; width++) {
            for (int dx = -15; dx <= 15; dx += 3)
                for (int dz = -16; dz <= 16; dz += 4) {
                    var b = new RammerPath.Point(a.x() + dx, a.z() + dz, -8 + (int) (Math.hypot(dx, dz) / 2));
                    var forward = new RammerPath.Segment(a, b, width);
                    var back = new RammerPath.Segment(b, a, width);
                    if (dx == 0 && dz == 0) {
                        assert !forward.inRange();
                        continue;
                    }
                    assert forward.inRange() && forward.canClimb(.25);
                    assert forward.reach(b.x() + .5, b.z() + .5, 1.5) == forward.lastRow;
                    assert forward.height(0) == a.height() && forward.height(forward.lastRow) == b.height();
                    var points = new HashMap<Long, Integer>();
                    for (int i = 0; i <= forward.lastRow; i++) {
                        var row = forward.row(i);
                        var other = back.row(back.lastRow - i);
                        assert row.height() == other.height();
                        assert !row.cells().isEmpty()
                                && new HashSet<>(row.cells()).equals(new HashSet<>(other.cells()));
                        for (var cell : row.cells()) {
                            assert points.put(key(cell.x(), cell.z()), row.height()) == null;
                            assert forward.inside(cell.x() + .5, cell.z() + .5);
                        }
                    }
                    assert points.get(key(a.x(), a.z())) == a.height() && points.get(key(b.x(), b.z())) == b.height();
                    for (var entry : points.entrySet()) {
                        int x = (int) (entry.getKey() >> 32), z = entry.getKey().intValue();
                        for (long n : new long[]{key(x + 1, z), key(x, z + 1)}) {
                            if (points.containsKey(n)) assert Math.abs(points.get(n) - entry.getValue()) <= 1;
                        }
                    }
                }
        }
        assert !new RammerPath.Segment(a, new RammerPath.Point(64, -3, -8), 3).inRange();
        assert !new RammerPath.Segment(a, new RammerPath.Point(-31, -3, -5), 5).canClimb(.5);
        // A rise between marks needs later steps. Either confirmation must match the preview.
        var landing = new RammerPath.Segment(new RammerPath.Point(0, 0, -4), new RammerPath.Point(20, 0, -6), 3);
        landing.survey(.5, 1, 1, (x, z, h) -> x < 5 ? -4 : x < 14 ? -2 : -6, (x, z, h) -> false);
        var reverse = landing.reversed();
        assert landing.height(13) == -4 && landing.height(20) == -6;
        for (int i = 0; i <= 20; i++) {
            assert landing.row(i).height() == reverse.row(20 - i).height();
            if (i > 0) assert Math.abs(landing.height(i) - landing.height(i - 1)) <= 1;
        }
        // Cross the existing road at its own height in either direction, keeping the two marked heights fixed.
        var crossing = new RammerPath.Segment(new RammerPath.Point(0, 0, 100), new RammerPath.Point(40, 0, 108), 5);
        crossing.survey(.25, 4, 4, (x, z, h) -> x < 20 ? 100 : 100 + Math.min(8, x - 19),
                (x, z, h) -> x >= 12 && x <= 16);
        assert crossing.height(0) == 100 && crossing.height(40) == 108;
        for (int i = 10; i <= 18; i++)
            assert crossing.height(i) == 100;
        for (int i = 1; i <= 40; i++)
            assert Math.abs(crossing.height(i) - crossing.height(i - 1)) <= 1
                    && crossing.height(i) == crossing.reversed().height(40 - i);
        mending();
        for (int yaw = -180; yaw <= 180; yaw += 90) {
            var cardinal = new RammerPath.Guide(.5, .5, yaw);
            var cells = new HashSet<RammerPath.Cell>();
            cardinal.advance(.5, .5, 0, 0, 1.5, slice -> slice.visit(4, cells::add));
            assert cells.size() == 8 && cells.stream().filter(RammerPath.Cell::edge).count() == 4;
        }
        var guide = new RammerPath.Guide(.5, .5, -90);
        List<RammerPath.Slice> slices = new ArrayList<>();
        guide.advance(.5, .5, 0, 0, 1.5, slices::add);
        for (int i = 1; i <= 32; i++) {
            double jitter = .3 * Math.sin(i * Math.PI / 2);
            double old = .3 * Math.sin((i - 1) * Math.PI / 2);
            guide.advance(.5 + .5 * i, .5 + jitter, .5, jitter - old, 1.5, slices::add);
        }
        for (var slice : slices)
            assert Math.abs(slice.z() - .5) < .3 && slice.distance() <= .500001;
        for (int i = 1; i <= 24; i++)
            guide.advance(16.5, .5 + .5 * i, 0, .5, 1.5, slices::add);
        assert slices.get(slices.size() - 1).uz() > .98;
        var seen = new HashSet<Long>();
        for (var slice : slices)
            slice.visit(5, cell -> seen.add(key(cell.x(), cell.z())));
        for (int i = 1; i < 12; i++) {
            assert seen.contains(key(i, 0));
            assert seen.contains(key(16, i));
        }
    }

    private static void lengthLimit() {
        var start = new RammerPath.Point(-33, 12, 140);
        var atLimit = new RammerPath.Segment(start, new RammerPath.Point(63, 12, 140), 3);
        var pastLimit = new RammerPath.Segment(start, new RammerPath.Point(63, 13, 140), 3);

        // Both previews end at row 96. Only the second mark has moved a block sideways.
        assert atLimit.lastRow == 96 && pastLimit.lastRow == 96;
        assert atLimit.inRange();
        assert !pastLimit.inRange() : "a diagonal just beyond 96 blocks must be refused";
    }

    private static void halfBlockSteps() {
        // A path two blocks long can rise one slab at a one-in-four grade.
        var high = new RammerPath.Point(0, 0, -2);
        var low = new RammerPath.Point(2, 0, -3);
        var path = new RammerPath.Segment(high, low, 3);
        assert path.canClimb(.25);
        assert !path.canClimb(.24);
        assert path.height(1) == -2 : "a tie below zero rounds toward the higher slab";
        assert path.reversed().height(1) == -2;
    }

    private static void evenWidthKerbs() {
        var west = new RammerPath.Point(-4, 0, 120);
        var east = new RammerPath.Point(4, 0, 120);
        var path = new RammerPath.Segment(west, east, 4);
        var expected = List.of(
                new RammerPath.Cell(0, -1, true),
                new RammerPath.Cell(0, 0, false),
                new RammerPath.Cell(0, 1, false),
                new RammerPath.Cell(0, 2, true));
        assert path.row(4).cells().equals(expected);
        assert path.reversed().row(4).cells().equals(expected) : "placing the marks backwards moved the kerb";
    }

    // A straight highway along x, kerbs at z 0 and 4, turf beyond, climbing half a block every other step.
    private static int top(int x) { return 40 + Math.floorDiv(x, 2); }

    private static RammerPath.Side look(HashSet<Long> holes, int x, int z, int dx, int dz) {
        for (int away = 1; away <= RammerPath.GAP; away++) {
            int i = x + dx * away, k = z + dz * away;
            if (k < 0 || k > 4) return null;
            if (holes.contains(key(i, k))) continue;
            boolean edge = k == 0 || k == 4;
            // The paving beside this kerb can be missing too.
            int inner = !edge || dx == 0 ? 0 : k == 0 ? 1 : -1;
            for (int reach = 1; inner != 0 && holes.contains(key(i, k + inner * reach)); reach++)
                if (reach == 3) inner = 0;
            return new RammerPath.Side(top(i), edge, away, inner);
        }
        return null;
    }

    // Repair the damaged blocks in arbitrary order. The result must match the original paving.
    private static void mending() {
        var random = new java.util.Random(80);
        for (int round = 0; round < 4000; round++) {
            var holes = new HashSet<Long>();
            var list = new ArrayList<int[]>();
            int count = 1 + random.nextInt(8);
            for (int i = 0; i < count; i++) {
                int x = 20 + random.nextInt(3), z = random.nextInt(5);
                if (holes.add(key(x, z))) list.add(new int[]{x, z});
            }
            java.util.Collections.shuffle(list, random);
            for (var hole : list) {
                int x = hole[0], z = hole[1];
                var fixed = RammerPath.mend(look(holes, x, z, 0, -1), look(holes, x, z, 0, 1), look(holes, x, z, 1, 0),
                        look(holes, x, z, -1, 0));
                assert fixed != null : "refused " + x + "," + z + " of " + holes.size();
                assert fixed.edge() == (z == 0 || z == 4) : "kerb at " + x + "," + z;
                assert Math.abs(fixed.height() - top(x)) <= 1 : "height at " + x + "," + z;
                holes.remove(key(x, z));
            }
        }
        var paving = new RammerPath.Side(40, false, 1, 0);
        var kerb = new RammerPath.Side(40, true, 1, 0);
        // Don't fill gaps between separate roads, enclosed planters, road ends or cliffs.
        assert RammerPath.mend(null, null, new RammerPath.Side(40, true, 2, 0),
                new RammerPath.Side(40, true, 2, 0)) == null;
        assert RammerPath.mend(kerb, kerb, kerb, kerb) == null;
        assert RammerPath.mend(paving, null, null, null) == null && RammerPath.mend(paving, null, paving, null) == null;
        assert RammerPath.mend(paving, new RammerPath.Side(43, false, 1, 0), null, null) == null;
        assert !RammerPath.mend(paving, kerb, kerb, paving).edge();
    }

    private static void savedMode() {
        // Older stacks have only a straight flag. An explicit mode on an upgraded stack wins.
        assert RammerMode.read("", true) == RammerMode.STRAIGHT : "legacy straight rammer";
        assert RammerMode.read("", false) == RammerMode.FREE : "unconfigured rammer";
        assert RammerMode.read("unknown", false) == RammerMode.FREE : "unknown mode";
        assert RammerMode.read("flat", true) == RammerMode.LEVEL : "saved id for level mode";
        assert RammerMode.read("points", true) == RammerMode.POINTS : "legacy flag overrides two points";
        for (var mode : RammerMode.values()) {
            assert RammerMode.read(mode.id, true) == mode : mode;
        }
    }

    private static long key(int x, int z) { return (long) x << 32 | z & 0xffffffffL; }
}
