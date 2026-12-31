package dev.fourwinds.roads.route;

import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * What the planner is willing to walk around. One unit pays for one block of level, dry road.
 * A bridge costs 180 units to start and 9 more per block, so a small pond is worth going around.
 */
final class RouteCost {
    private static final double WATER = 9;
    private static final double DETOUR_WATER = 24;
    private static final double BRIDGE_START = 180;
    private static final double SHORE = 4;
    private static final double STEEP_GRADE = .25;
    private static final double COARSE_GRADE_LIMIT = .35;
    private static final double SAMPLE_SPACING = 8;

    private RouteCost() {}

    /** A grade of .25 means one block of rise in four. Steeper slopes pay an additional linear penalty. */
    static double gradeCost(double grade) {
        double base = 1 + 60 * grade * grade;
        double steep = grade > STEEP_GRADE ? 400 * (grade - STEEP_GRADE) : 0;
        return base + steep;
    }

    static double crossing(double length, boolean alreadyOnWater, boolean detour) {
        return length * (detour ? DETOUR_WATER : WATER) + (alreadyOnWater ? 0 : BRIDGE_START);
    }

    private static double dryBlock(SearchGround land, double grade, boolean shore, double sceneryPenalty) {
        // The coarse search may miss a shallow pass between two high samples. Leave that decision to the fine grid.
        if (land.spacing > RouteSearch.LATTICE) grade = Math.min(grade, COARSE_GRADE_LIMIT);
        double bankCost = !shore ? 0 : land.scenic ? SHORE / 16 : SHORE;
        return gradeCost(grade) + bankCost + sceneryPenalty;
    }

    static double stretch(Point start, Point end, SearchGround land) {
        int dx = end.x() - start.x();
        int dz = end.z() - start.z();
        double length = Math.hypot(dx, dz);
        int pieces = Math.max(1, (int)Math.ceil(length / SAMPLE_SPACING));
        double piece = length / pieces;
        boolean wasWet = land.wetAt(start.x(), start.z());
        int lastHeight = land.height(start.x(), start.z());
        double cost = 0;
        for (int i = 1; i <= pieces; i++) {
            double x = start.x() + dx * i / (double)pieces;
            double z = start.z() + dz * i / (double)pieces;
            if (land.seaCell(x, z)) return Double.POSITIVE_INFINITY;

            boolean wet = land.wetAt(x, z);
            if (!wet && land.close) {
                wet = land.wetAt(start.x() + dx * (i - .5) / pieces, start.z() + dz * (i - .5) / pieces);
            }
            int height = land.height(x, z);
            if (wet) {
                cost += crossing(piece, wasWet, land.detour);
            } else {
                double grade = Math.abs(height - lastHeight) / Math.max(piece, 1);
                double dry = dryBlock(land, grade, land.shoreCell(x, z), land.dull(x, z));
                cost += piece * dry + land.occupiedCell(x, z) * piece / SAMPLE_SPACING;
            }
            cost += land.barredCell(x, z) * piece / SAMPLE_SPACING;
            wasWet = wet;
            lastHeight = height;
        }
        return cost;
    }

    /** A move on the search grid. Split it in half to catch rivers running between dry grid points. */
    static double step(SearchGround land, int from, int to, int gridX, int gridZ, int[] move, double moveLength) {
        int spacing = land.spacing;
        double halfLength = spacing * moveLength / 2;
        double midX = (gridX + move[0] / 2.0) * spacing;
        double midZ = (gridZ + move[1] / 2.0) * spacing;
        boolean wetFrom = land.is(from, SearchGround.WET);
        boolean wetMid = land.wetAt(midX, midZ);
        boolean wetTo = land.is(to, SearchGround.WET);
        if (land.close) {
            // Even a wet midpoint still needs the quarter check. The search remembers sea found during a probe.
            double dx = move[0] * spacing / 4.0;
            double dz = move[1] * spacing / 4.0;
            wetMid |= land.wetAt(midX - dx, midZ - dz) || land.wetAt(midX + dx, midZ + dz);
        }

        int startHeight = land.heightOf(from);
        int midHeight = land.height(midX, midZ);
        int endHeight = land.heightOf(to);
        double endX = (gridX + move[0]) * (double)spacing;
        double endZ = (gridZ + move[1]) * (double)spacing;
        double first = half(land, halfLength, wetFrom, wetMid, startHeight, midHeight,
                land.shoreCell(midX, midZ), land.occupiedCell(midX, midZ), land.dull(midX, midZ));
        double second = half(land, halfLength, wetMid, wetTo, midHeight, endHeight,
                land.is(to, SearchGround.SHORE), land.occupiedOf(to), land.dull(endX, endZ));
        double obstacles = (land.barredCell(midX, midZ) + land.barredOf(to)) * halfLength / SAMPLE_SPACING;
        return first + second + obstacles;
    }

    private static double half(SearchGround land, double length, boolean wasWet, boolean wet, int start, int end,
                               boolean shore, int occupied, double sceneryPenalty) {
        if (wet) return crossing(length, wasWet, land.detour);
        double grade = Math.abs(end - start) / length;
        return length * dryBlock(land, grade, shore, sceneryPenalty) + occupied * length / SAMPLE_SPACING;
    }
}
