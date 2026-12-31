package dev.fourwinds.roads.route;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Weighted A* between two marks. A cell reached from the east can have different exits from
 * the same cell reached from the south. Keep both until we know which leads to a better road.
 */
public final class RouteSearch {
    public static final int LATTICE = 16;
    public static final String BLOCKED_EXIT = "fine search budget at first step";
    static final int COARSE = 64;
    public static final int DETOUR = 512;
    private static final int MAX_EXPANSIONS = 40_000;
    private static final double MAX_TURN = 50;
    private static final double TURN = 3;
    private static final double ASKEW = 160;
    private static final double STRAY = 256;

    // Prefer a route that is getting closer to the goal, even if a longer search might find a cheaper one.
    private static final double DISTANCE_WEIGHT = 1.5;
    private static final double BUDGET = 8;
    private static final double BUDGET_BASE = 900;

    // Preserve this order. Equal prices must still pick the same side of an obstacle in an existing world.
    static final int[][] MOVES = {
            {1, 0}, {0, 1}, {-1, 0}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1},
            {2, 1}, {2, -1}, {-2, 1}, {-2, -1},
            {1, 2}, {1, -2}, {-1, 2}, {-1, -2}
    };
    static final int FREE = MOVES.length;
    // One integer in the queue identifies both the cell and the direction of arrival.
    // The starting cell has one extra option, FREE, when it can leave in any direction.
    private static final int HEADINGS = FREE + 1;
    private static final double[] HEADING = new double[FREE];
    private static final double[] LENGTH = new double[FREE];
    private static final int[][] EXITS = new int[HEADINGS][];
    private static final double[][] TURN_COST = new double[HEADINGS][FREE];

    static {
        for (int move = 0; move < FREE; move++) {
            HEADING[move] = Math.toDegrees(Math.atan2(MOVES[move][1], MOVES[move][0]));
            LENGTH[move] = Math.hypot(MOVES[move][0], MOVES[move][1]);
        }
        for (int heading = 0; heading < HEADINGS; heading++) {
            int[] exits = new int[FREE];
            int count = 0;
            for (int move = 0; move < FREE; move++) {
                double angle = heading == FREE ? 0 : turn(heading, move);
                if (angle > MAX_TURN) continue;
                exits[count++] = move;
                TURN_COST[heading][move] = TURN * angle / 22.5;
            }
            EXITS[heading] = Arrays.copyOf(exits, count);
        }
    }

    /**
     * Bound the search by an ellipse with a focus at each end. At its widest point,
     * the distance to each focus is the hypotenuse of this right triangle.
     */
    static double reach(double direct) {
        double half = direct / 2;
        double sideways = Math.min(STRAY, direct * .45 + 96);
        return 2 * Math.sqrt(half * half + sideways * sideways);
    }

    /** Half-width of the ellipse plus the margin used when collecting nearby routes. */
    public static int wander(double direct) {
        double toFocus = reach(direct) / 2;
        double half = direct / 2;
        return (int)Math.ceil(Math.sqrt(toFocus * toFocus - half * half)) + 3 * LATTICE;
    }

    private final SearchGround land;
    private final Point goal;
    private final int spacing;
    private final Visit[] visits;
    private final Heap open = new Heap();

    private RouteSearch(SearchGround land, Point goal) {
        this.land = land;
        this.goal = goal;
        spacing = land.spacing;
        visits = new Visit[land.w * land.h];
    }

    // Most of the grid is never reached. Allocate the per-heading arrays on the first visit to a cell.
    private static final class Visit {
        final double remaining;
        final double[] cost = new double[HEADINGS];
        final int[] parent = new int[HEADINGS];
        final double[] incoming = new double[FREE];

        Visit(int x, int z, Point goal) {
            remaining = Math.hypot(goal.x() - x, goal.z() - z);
            Arrays.fill(cost, Double.POSITIVE_INFINITY);
        }
    }

    static List<Point> search(Point start, Point goal, SearchGround land) {
        return search(start, goal, land, null, null);
    }

    /** Optional street directions keep the road from doubling back as it enters or leaves a village. */
    static List<Point> search(Point start, Point goal, SearchGround land, double[] departure, double[] arrival) {
        var search = new RouteSearch(land, goal);
        search.addStarts(start, departure);
        return search.findPath(start, arrival);
    }

    // Marks rarely sit on the grid. Try all four corners of the square containing the first mark.
    private void addStarts(Point start, double[] departure) {
        int west = Math.floorDiv(start.x(), spacing);
        int north = Math.floorDiv(start.z(), spacing);
        int heading = departure == null ? FREE : nearest(departure);
        for (int x = west; x <= west + 1; x++) {
            for (int z = north; z <= north + 1; z++) {
                int cell = land.cell(x, z);
                if (cell < 0) continue;
                var corner = new Point(x * spacing, z * spacing);
                if (departure != null && behind(corner.x() - start.x(), corner.z() - start.z(), departure)) continue;
                double cost = RouteCost.stretch(start, corner, land);
                if (cost == Double.POSITIVE_INFINITY) continue;
                var visit = new Visit(corner.x(), corner.z(), goal);
                visits[cell] = visit;
                visit.cost[heading] = cost;
                visit.parent[heading] = -1;
                open.add(cost + DISTANCE_WEIGHT * visit.remaining, cell * HEADINGS + heading);
            }
        }
    }

    private double budget(Point start) {
        double direct = Math.hypot(goal.x() - start.x(), goal.z() - start.z());
        double limit = direct * BUDGET + BUDGET_BASE;
        if (land.detour) limit = limit * 2 + 1200;
        if (land.shaped) limit *= 1.15;
        return limit;
    }

    private List<Point> findPath(Point start, double[] arrival) {
        int goalX = Math.floorDiv(goal.x(), spacing);
        int goalZ = Math.floorDiv(goal.z(), spacing);
        int limit = land.detour ? 3 * MAX_EXPANSIONS : MAX_EXPANSIONS;
        double budget = budget(start);
        double best = budget;
        int lastState = -1;
        int expansions = 0;
        boolean overBudget = false;
        double closest = Double.POSITIVE_INFINITY;
        double spent = 0;

        while (open.size() > 0) {
            double estimate = open.topKey();
            int state = open.pop();
            if (estimate >= best) {
                overBudget = true;
                break;
            }
            int cell = state / HEADINGS;
            int heading = state % HEADINGS;
            int x = land.i0 + cell % land.w;
            int z = land.j0 + cell / land.w;
            var visit = visits[cell];
            double cost = visit.cost[heading];
            // A cheaper path may have reached the same state since it was put on the heap.
            if (estimate > cost + DISTANCE_WEIGHT * visit.remaining + 1e-6) continue;
            if (++expansions > limit) {
                if (land.detour && lastState >= 0) break;
                return RoutePlanner.fail("search limit");
            }
            if (visit.remaining < closest) {
                closest = visit.remaining;
                spent = cost;
            }

            if ((x == goalX || x == goalX + 1) && (z == goalZ || z == goalZ + 1)) {
                double total = finish(cost, x * spacing, z * spacing, heading, arrival);
                if (total < best) {
                    best = total;
                    lastState = state;
                }
            }
            tryExits(state, x, z, cost);
        }

        if (lastState >= 0) return traceBack(start, lastState);
        if (expansions == 0 && overBudget && spacing == LATTICE) return RoutePlanner.fail(BLOCKED_EXIT);
        String reason = overBudget ? "search budget" : land.sawSea ? "search none at sea" : "search none";
        return RoutePlanner.fail((spacing > LATTICE ? "coarse " : "fine ") + reason
                + " closest " + (int)closest + " at cost " + (int)spent + " of " + (int)budget + " after " + expansions);
    }

    private double finish(double spent, int x, int z, int heading, double[] arrival) {
        double total = spent + RouteCost.stretch(new Point(x, z), goal, land);
        if (arrival != null) {
            if (heading < FREE && turn(heading, nearest(arrival)) > MAX_TURN) total += ASKEW;
            if (behind(goal.x() - x, goal.z() - z, arrival)) total += ASKEW;
        }
        return total;
    }

    private static boolean behind(int dx, int dz, double[] direction) {
        return dx * direction[0] + dz * direction[1] < 0;
    }

    private void tryExits(int state, int x, int z, double cost) {
        int cell = state / HEADINGS;
        int heading = state % HEADINGS;
        for (int move : EXITS[heading]) {
            int nextX = x + MOVES[move][0];
            int nextZ = z + MOVES[move][1];
            int to = land.cell(nextX, nextZ);
            if (to < 0 || land.is(to, SearchGround.SEA)) continue;
            var next = visits[to];
            if (next == null) {
                next = new Visit(nextX * spacing, nextZ * spacing, goal);
                visits[to] = next;
            }
            // The terrain price is the same from any approach. Only the turn depends on the previous heading.
            if (next.cost[move] == Double.POSITIVE_INFINITY) {
                next.incoming[move] = RouteCost.step(land, cell, to, x, z, MOVES[move], LENGTH[move]);
            }
            double through = cost + next.incoming[move] + TURN_COST[heading][move];
            if (through >= next.cost[move]) continue;
            next.cost[move] = through;
            next.parent[move] = state;
            open.add(through + DISTANCE_WEIGHT * next.remaining, to * HEADINGS + move);
        }
    }

    private List<Point> traceBack(Point start, int state) {
        var line = new ArrayList<Point>();
        line.add(goal);
        while (state >= 0) {
            int cell = state / HEADINGS;
            int x = (land.i0 + cell % land.w) * spacing;
            int z = (land.j0 + cell / land.w) * spacing;
            var point = new Point(x, z);
            if (!point.equals(line.get(line.size() - 1))) line.add(point);
            state = visits[cell].parent[state % HEADINGS];
        }
        line.add(start);
        Collections.reverse(line);
        return line;
    }

    /** A min-heap of estimated costs paired with their search states. Shared with the switchback search. */
    static final class Heap {
        private double[] keys = new double[1024];
        private int[] values = new int[1024];
        private int size;

        int size() { return size; }
        double topKey() { return keys[0]; }

        void add(double key, int value) {
            if (size == keys.length) {
                keys = Arrays.copyOf(keys, size * 2);
                values = Arrays.copyOf(values, size * 2);
            }
            int slot = size++;
            while (slot > 0) {
                int parent = (slot - 1) / 2;
                if (keys[parent] <= key) break;
                keys[slot] = keys[parent];
                values[slot] = values[parent];
                slot = parent;
            }
            keys[slot] = key;
            values[slot] = value;
        }

        int pop() {
            int first = values[0];
            double lastKey = keys[--size];
            int lastValue = values[size];
            int slot = 0;
            while (true) {
                int child = 2 * slot + 1;
                if (child >= size) break;
                // Prefer the left child on ties to preserve the layout of existing worlds.
                if (child + 1 < size && keys[child + 1] < keys[child]) child++;
                if (keys[child] >= lastKey) break;
                keys[slot] = keys[child];
                values[slot] = values[child];
                slot = child;
            }
            keys[slot] = lastKey;
            values[slot] = lastValue;
            return first;
        }
    }

    // The unit move with the largest projection points closest to the requested heading.
    private static int nearest(double[] heading) {
        int best = 0;
        double most = Double.NEGATIVE_INFINITY;
        for (int move = 0; move < FREE; move++) {
            double along = (MOVES[move][0] * heading[0] + MOVES[move][1] * heading[1]) / LENGTH[move];
            if (along > most + 1e-9) {
                most = along;
                best = move;
            }
        }
        return best;
    }

    static double turn(int from, int to) {
        double degrees = Math.abs(HEADING[from] - HEADING[to]) % 360;
        return Math.min(degrees, 360 - degrees);
    }
}
