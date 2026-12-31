package dev.fourwinds.roads.network;

import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.RoadSection;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

/** A village's path blocks as runs along X. No structure pieces or world references survive the survey. */
public final class VillageStreets {
    public record Row(int x1, int x2, int z) {}

    private final int west, north, east, south;
    public final List<Row> rows;

    public VillageStreets(ArrayList<Point> blocks) {
        var occupied = new HashSet<>(blocks);
        blocks.sort(Comparator.comparingInt(Point::z).thenComparingInt(Point::x));
        int left = Integer.MAX_VALUE, right = Integer.MIN_VALUE;
        var runs = new ArrayList<Row>();
        for (int i = 0; i < blocks.size();) {
            Point p = blocks.get(i++);
            int end = p.x();
            while (i < blocks.size() && blocks.get(i).z() == p.z()) {
                int next = blocks.get(i).x();
                // Hide an isolated dirt fleck surrounded on all four sides. Keep gaps between separate paths.
                if (next > end + 1 && !(next == end + 2 && occupied.contains(new Point(end + 1, p.z() - 1))
                        && occupied.contains(new Point(end + 1, p.z() + 1))))
                    break;
                end = next;
                i++;
            }
            runs.add(new Row(p.x(), end, p.z()));
            left = Math.min(left, p.x());
            right = Math.max(right, end);
        }
        rows = List.copyOf(runs);
        west = left;
        east = right;
        north = rows.isEmpty() ? 0 : rows.get(0).z();
        south = rows.isEmpty() ? 0 : rows.get(rows.size() - 1).z();
    }

    /** The last paved block and the direction out of the village. */
    public record Exit(Point at, int dx, int dz) {}

    private static final int WIDEST = 7, INWARD = 6, CLEAR = 14;

    /**
     * Look for paving just inside a street piece. A short run behind the edge rules out isolated path blocks.
     * Leave room ahead for the road to join.
     */
    public List<Exit> exits(List<RoadSection.Parcel> parcels) {
        var paved = new HashSet<Point>();
        for (Row row : rows)
            for (int x = row.x1(); x <= row.x2(); x++)
                paved.add(new Point(x, row.z()));
        var found = new ArrayList<Exit>();
        for (var piece : parcels) {
            if (!piece.street()) continue;
            for (int side = 0; side < 4; side++) {
                int dx = side == 0 ? -1 : side == 1 ? 1 : 0, dz = side == 2 ? -1 : side == 3 ? 1 : 0;
                boolean alongZ = dx != 0;
                int lo = alongZ ? piece.z1() : piece.x1(), hi = alongZ ? piece.z2() : piece.x2();
                int edge = side == 0 ? piece.x1() : side == 1 ? piece.x2() : side == 2 ? piece.z1() : piece.z2();
                // The paving often stops a block or two short of the edge.
                boolean any = false;
                for (int back = 0; back <= 2 && !any; back++) {
                    int line = edge - back * (dx + dz), run = 0;
                    for (int c = lo; c <= hi + 1; c++) {
                        if (c <= hi && paved.contains(alongZ ? new Point(line, c) : new Point(c, line))) {
                            run++;
                            continue;
                        }
                        if (run >= 2 && run <= WIDEST) {
                            any = true;
                            int middle = c - (run + 1) / 2;
                            var at = alongZ ? new Point(line, middle) : new Point(middle, line);
                            if (open(at, dx, dz, paved, piece, parcels)) found.add(new Exit(at, dx, dz));
                        }
                        run = 0;
                    }
                }
            }
        }
        return List.copyOf(found);
    }

    private static boolean open(Point at, int dx, int dz, HashSet<Point> paved, RoadSection.Parcel own,
            List<RoadSection.Parcel> parcels) {
        int behind = 0;
        for (int d = 0; d < INWARD; d++)
            if (paved.contains(new Point(at.x() - dx * d, at.z() - dz * d))) behind++;
        if (behind < INWARD - 2) return false;
        for (int d = 1; d <= 5; d++)
            for (int side = -2; side <= 2; side++)
                if (paved.contains(new Point(at.x() + dx * d - dz * side, at.z() + dz * d + dx * side))) return false;
        for (var other : parcels) {
            if (other == own) continue;
            int reach = other.street() ? 5 : CLEAR, half = other.street() ? 1 : 3;
            int x1 = at.x() + dx, z1 = at.z() + dz, x2 = at.x() + dx * reach, z2 = at.z() + dz * reach;
            if (other.intersects(Math.min(x1, x2) - Math.abs(dz) * half, Math.min(z1, z2) - Math.abs(dx) * half,
                    Math.max(x1, x2) + Math.abs(dz) * half, Math.max(z1, z2) + Math.abs(dx) * half))
                return false;
        }
        return true;
    }

    public boolean intersects(int x1, int z1, int x2, int z2) {
        return west <= x2 && east >= x1 && north <= z2 && south >= z1;
    }

    public boolean contains(int x, int z) {
        if (!intersects(x, z, x, z)) return false;
        for (Row row : rows) {
            if (row.z() > z) break;
            if (row.z() == z && x >= row.x1() && x <= row.x2()) return true;
        }
        return false;
    }
}
