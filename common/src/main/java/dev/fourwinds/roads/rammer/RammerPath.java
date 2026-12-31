package dev.fourwinds.roads.rammer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** Horizontal road geometry. All vertical coordinates are surface heights in half blocks. */
final class RammerPath {
    private RammerPath() {}

    record Point(int x, int z, int height) {
        boolean sameColumn(Point other) { return x == other.x && z == other.z; }
    }
    record Cell(int x, int z, boolean edge) {}
    record Row(int height, List<Cell> cells) {}

    /** Count both endpoints. Marks five blocks apart give rows 0 through 5. */
    static final class Segment {
        static final int MAX_LENGTH = 96;
        private static final double EPSILON = 1e-7;
        final Point from, to;
        final int lastRow;
        private final int dx, dz, width;
        private final double lengthBlocks, directionX, directionZ;
        private int[] surveyedHeights;

        Segment(Point from, Point to, int width) {
            this.from = from;
            this.to = to;
            this.width = width;
            dx = to.x - from.x;
            dz = to.z - from.z;
            lengthBlocks = Math.hypot(dx, dz);
            lastRow = (int)Math.floor(lengthBlocks);

            // A second click on the same block is rejected by inRange after construction.
            double divisor = Math.max(1, lengthBlocks);
            directionX = dx / divisor;
            directionZ = dz / divisor;
        }

        boolean inRange() {
            return lastRow >= 1 && lengthBlocks <= MAX_LENGTH;
        }

        boolean canClimb(double slope) {
            return Math.abs(to.height - from.height) <= 2 * lengthBlocks * slope + EPSILON;
        }

        // Measure from the centre of the first block. The sideways projection tests whether the player left the
        // road. The forward projection sets how far to pave.
        boolean inside(double x, double z) {
            double across = (z - from.z - .5) * directionX - (x - from.x - .5) * directionZ;
            return Math.abs(across) <= width / 2.0 + EPSILON;
        }

        int reach(double x, double z, double lead) {
            double along = (x - from.x - .5) * directionX + (z - from.z - .5) * directionZ;
            double row = (along + lead) * lastRow / lengthBlocks;
            return Math.min(lastRow, (int)Math.floor(row));
        }

        // Plan the heights once for the preview. Walking back from the other end reuses them.
        void survey(double slope, int cut, int fill, StraightRoad.Ground ground, StraightRoad.Paved paved) {
            boolean[] existingRoad = new boolean[lastRow + 1];
            int[] terrain = new int[lastRow + 1];
            int[] plan = new int[lastRow + 1];
            for (int row = 0; row <= lastRow; row++) {
                plan[row] = terrain[row] = height(row);
                if (row == 0 || row == lastRow) continue;
                int x = (int)Math.floor(x(row));
                int z = (int)Math.floor(z(row));
                double sample = ground.height(x, z, plan[row]);
                if (Double.isNaN(sample)) continue;
                terrain[row] = (int)Math.round(sample);
                existingRoad[row] = paved.at(x, z, terrain[row]);
            }
            surveyedHeights = plan;
            double risePerRow = slope * lengthBlocks / lastRow;
            fitCrossings(existingRoad, terrain, risePerRow, cut, fill);
        }

        // Leave room for the two corners of our road. A crossing needs three feasible slopes:
        // up to the near edge, across the existing road and from the far edge to the final mark.
        private void fitCrossings(boolean[] paved, int[] terrain, double risePerRow, int cut, int fill) {
            int start = 0;
            for (int first = 1; first < lastRow; first++) {
                if (!paved[first] || paved[first - 1]) continue;
                int end = first;
                while (end + 1 < lastRow && paved[end + 1]) end++;
                int near = first - width / 2;
                int far = end + width / 2;
                if (near > start && far < lastRow
                        && climbs(terrain[first] - surveyedHeights[start], near - start, risePerRow)
                        && climbs(terrain[end] - terrain[first], far - near, risePerRow)
                        && climbs(surveyedHeights[lastRow] - terrain[end], lastRow - far, risePerRow)) {
                    fitStretch(start, near, terrain[first], terrain, risePerRow, cut, fill);
                    fitStretch(near, far, terrain[end], terrain, risePerRow, cut, fill);
                    start = far;
                }
                first = end;
            }
            fitStretch(start, lastRow, surveyedHeights[lastRow], terrain, risePerRow, cut, fill);
        }

        private static boolean climbs(int riseInSlabs, int rows, double risePerRow) {
            return Math.abs(riseInSlabs) <= 2 * risePerRow * rows + EPSILON;
        }

        private void fitStretch(int start, int end, int height, int[] terrain, double risePerRow, int cut, int fill) {
            int intervals = end - start;
            int[] plan = new int[intervals + 1];
            for (int i = 0; i <= intervals; i++) {
                plan[i] = RammerHeights.interpolate(surveyedHeights[start], height, i, intervals);
            }
            int[] ground = Arrays.copyOfRange(terrain, start, end + 1);
            int[] fitted = RammerHeights.fit(plan, ground, risePerRow, cut, fill);
            System.arraycopy(fitted, 0, surveyedHeights, start, fitted.length);
        }

        Segment reversed() {
            var back = new Segment(to, from, width);
            if (surveyedHeights != null) {
                back.surveyedHeights = new int[lastRow + 1];
                for (int i = 0; i <= lastRow; i++) back.surveyedHeights[i] = surveyedHeights[lastRow - i];
            }
            return back;
        }

        int height(int row) {
            if (surveyedHeights != null) return surveyedHeights[row];
            return RammerHeights.interpolate(from.height, to.height, row, lastRow);
        }

        double x(int row) { return from.x + .5 + (double)dx * row / lastRow; }
        double z(int row) { return from.z + .5 + (double)dz * row / lastRow; }

        Row row(int index) {
            var cells = new ArrayList<Cell>(width + 3);
            int centerX = (int)Math.floor(x(index));
            int centerZ = (int)Math.floor(z(index));
            int radius = width / 2 + 2;
            int lengthSquared = dx * dx + dz * dz;
            boolean reversed = dx < 0 || (dx == 0 && dz < 0);
            for (int x = centerX - radius; x <= centerX + radius; x++) {
                for (int z = centerZ - radius; z <= centerZ + radius; z++) {
                    int offsetX = x - from.x;
                    int offsetZ = z - from.z;
                    if (nearestRow(offsetX, offsetZ, lengthSquared, reversed) != index) continue;

                    // Include only one edge of the strip. Otherwise a four-block road gets five lanes.
                    double side = (offsetZ * dx - offsetX * dz) / lengthBlocks;
                    if (reversed) side = -side;
                    if (side > -width / 2.0 && side <= width / 2.0) {
                        cells.add(new Cell(x, z, edge(side, width)));
                    }
                }
            }
            return new Row(height(index), cells);
        }

        private int nearestRow(int offsetX, int offsetZ, int lengthSquared, boolean reversed) {
            // Project the cell onto the line. Its fraction of the whole trip is dot / lengthSquared.
            // At exactly half a row, round down on the return trip to keep the same block in the same row.
            int dot = offsetX * dx + offsetZ * dz;
            int rounding = reversed ? lengthSquared - 1 : lengthSquared;
            return Math.floorDiv(2 * dot * lastRow + rounding, 2 * lengthSquared);
        }
    }

    private static boolean edge(double side, int width) {
        return side <= 1 - width / 2.0 || side > width / 2.0 - 1;
    }

    static final int GAP = 4;

    /**
     * Nearest intact road block on one side of a gap. Heights use half blocks. For a kerb, {@code inner} points
     * toward paving (+1 east or south, -1 west or north, 0 unknown).
     */
    record Side(int height, boolean edge, int away, int inner) {}

    /** Return null when the surrounding blocks don't identify a repair. */
    static Side mend(Side n, Side s, Side e, Side w) {
        Boolean edge = null;
        if (lane(n, s) || lane(e, w)) edge = false;
        else if (kerb(n, s, e, w) || kerb(e, w, n, s)) edge = true;
        else if (n != null && s != null && e != null && w != null && n.away == 1 && s.away == 1 && e.away == 1 && w.away == 1) {
            // On a diagonal road one lane can meet a kerb. A block closed in on every side is still inside the road.
            int kerbs = (n.edge ? 1 : 0) + (s.edge ? 1 : 0) + (e.edge ? 1 : 0) + (w.edge ? 1 : 0);
            if (kerbs <= 2) edge = false;
        }
        if (edge == null) return null;
        int along = between(n, s), across = between(e, w);
        if (along == NONE && across == NONE) return null;
        // A level pair is a row across the road, so its height is exact. Otherwise follow the climb between the closer pair.
        boolean levelAlong = along != NONE && n.height == s.height, levelAcross = across != NONE && e.height == w.height;
        int height;
        if (along == NONE) height = across;
        else if (across == NONE) height = along;
        else if (levelAlong != levelAcross) height = levelAlong ? along : across;
        else height = n.away + s.away <= e.away + w.away ? along : across;
        // The paving beside a missing kerb gives the exact height of its row.
        if (edge) {
            boolean ns = kerb(n, s, e, w);
            Side a = ns ? n : e, b = ns ? s : w, left = ns ? e : n, right = ns ? w : s;
            for (Side side : new Side[]{left, right})
                if (side != null && !side.edge && side.height >= Math.min(a.height, b.height) && side.height <= Math.max(a.height, b.height))
                    height = side.height;
        }
        return new Side(height, edge, 0, 0);
    }

    private static final int NONE = Integer.MIN_VALUE;

    // Paving on both ends. A road climbs at most half a block a step.
    private static boolean lane(Side a, Side b) { return between(a, b) != NONE && !a.edge && !b.edge; }

    // Two kerbs of the same side of one road. Facing kerbs of neighbouring roads have their paving on different sides.
    private static boolean kerb(Side a, Side b, Side left, Side right) {
        if (between(a, b) == NONE || !a.edge || !b.edge) return false;
        if (a.inner != 0 && a.inner == b.inner) return true;
        if ((left == null) == (right == null)) return false;
        return !(left == null ? right : left).edge;
    }

    private static int between(Side a, Side b) {
        if (a == null || b == null) return NONE;
        int length = a.away + b.away, rise = b.height - a.height;
        if (Math.abs(rise) > length) return NONE;
        return RammerHeights.interpolate(a.height, b.height, a.away, length);
    }

    /** A short strip at the leading end of a curved road. Consecutive strips overlap at bends. */
    record Slice(double x, double z, double ux, double uz, double distance) {
        void visit(int width, Consumer<Cell> accept) {
            int bx = (int)Math.floor(x), bz = (int)Math.floor(z), r = width / 2 + 2;
            for (int i = bx - r; i <= bx + r; i++) for (int k = bz - r; k <= bz + r; k++) {
                double dx = i + .5 - x, dz = k + .5 - z;
                double along = dx * ux + dz * uz;
                // Cardinal headings have a tiny sine/cosine residue. Keep ties on the
                // same side of a four-block road for the whole run.
                double across = dz * ux - dx * uz;
                double boundary = Math.rint(across * 2) * .5;
                if (Math.abs(across - boundary) < 1e-7) across = boundary;
                if (along > .35 || along < -1.25 || across <= -width / 2.0 || across > width / 2.0) continue;
                accept.accept(new Cell(i, k, edge(across, width)));
            }
        }
    }

    /** Smooth turn mode follows footsteps. Looking around while standing still leaves the road alone. */
    static final class Guide {
        private static final double TURN_DISTANCE = 2.4;
        private static final double SIDE_DISTANCE = 1.6;
        private static final double MIN_MOVEMENT = .05;
        private static final double SLICE_SPACING = .5;
        private double x, z, heading;

        Guide(double x, double z, float yaw) {
            this.x = x;
            this.z = z;
            heading = Math.toRadians(yaw + 90);
        }

        void advance(double playerX, double playerZ, double dx, double dz, double lead, Consumer<Slice> accept) {
            double step = Math.hypot(dx, dz);
            if (step > 0) {
                double angle = Math.atan2(dz, dx) - heading;
                // Crossing from 179 to -179 degrees is a two-degree turn.
                double turn = Math.atan2(Math.sin(angle), Math.cos(angle));
                heading += turn * response(step, TURN_DISTANCE);
            }

            double ux = Math.cos(heading);
            double uz = Math.sin(heading);
            double offsetX = playerX - x;
            double offsetZ = playerZ - z;
            double forward = offsetX * ux + offsetZ * uz + lead;
            double side = (offsetZ * ux - offsetX * uz) * response(step, SIDE_DISTANCE);

            // Go the full distance ahead, but follow only part of a sideways step to smooth out jitter.
            double moveX = forward * ux - side * uz;
            double moveZ = forward * uz + side * ux;
            double distance = Math.hypot(moveX, moveZ);
            if (distance < MIN_MOVEMENT) return;

            int count = (int)Math.ceil(distance / SLICE_SPACING);
            for (int i = 1; i <= count; i++) {
                accept.accept(new Slice(x + moveX * i / count, z + moveZ * i / count, ux, uz, distance / count));
            }
            x += moveX;
            z += moveZ;
        }

        // Covering the same distance in several ticks closes the same fraction of the gap.
        private static double response(double step, double distance) {
            return 1 - Math.exp(-step / distance);
        }
    }
}
