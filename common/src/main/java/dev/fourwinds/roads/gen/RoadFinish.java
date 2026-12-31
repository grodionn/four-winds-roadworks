package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.bridge.BridgeAlignment;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteImportance;
import dev.fourwinds.roads.route.RouteSurvey;
import dev.fourwinds.roads.terrain.Column;
import java.util.Arrays;
import java.util.IdentityHashMap;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Choose the surface finish for each row. A bridge or junction can raise the paving grade of nearby rows.
 * {@link RouteSurvey} supplies the base values and {@link Rows} applies regional styles.
 */
public final class RoadFinish {
    private final RoadTerrain terrain;
    final boolean styled;
    private final IdentityHashMap<Route, Rows> rows = new IdentityHashMap<>();

    RoadFinish(RoadTerrain terrain) {
        this.terrain = terrain;
        styled = RoadConfig.styles();
    }

    private RouteSurvey row(Route route) { return terrain.survey(route); }

    /** Finish in tenths of a paving grade. */
    int quality(Route route, int t) {
        return styled ? rows(route).quality(t) : row(route).quality(t);
    }

    int level(Route route, int t, int offset) {
        return finishLevel(quality(route, t), field(salt(route), t, offset, 7, 3));
    }

    /** Depth inside the carriageway. On a diagonal row the road also covers the step toward its neighbours. */
    public int depth(Route route, int t, int offset) {
        var survey = row(route);
        int depth = laneDepth(survey, t, offset);
        // Vary the worn edge by one block without moving the field boundary.
        if (depth == -1 && quality(route, t) < PAVED * FADE
                && field(salt(route) + 211, t, Integer.signum(offset), 11, 2) > 70)
            return 0;
        return depth;
    }

    public int edge(Route route, int t, int side) {
        int offset = 0;
        while (depth(route, t, offset + side) >= 0)
            offset += side;
        return offset;
    }

    /** Field boundaries follow the edge of the road, ignoring patches of wear on the verge. */
    public int laneEdge(Route route, int t, int side) {
        var survey = row(route);
        int offset = 0;
        while (laneDepth(survey, t, offset + side) >= 0)
            offset += side;
        return offset;
    }

    private static int laneDepth(RouteSurvey survey, int t, int offset) {
        return BridgeAlignment.deckDepth(survey.width(t), offset, survey.center(t - 1), survey.center(t),
                survey.center(t + 1));
    }

    private long salt(Route route) {
        return terrain.level.getSeed() ^ (route.route() * 0x9e3779b97f4a7c15L) ^ (route.eastWest() ? 30011L : 50021L);
    }

    Rows rows(Route route) {
        var known = rows.get(route);
        if (known == null) {
            known = new Rows(route);
            rows.put(route, known);
        }
        return known;
    }

    static boolean rustic(RoadStyle style) {
        return style != RoadStyle.TEMPERATE && style != RoadStyle.CHERRY;
    }

    /**
     * Cache per-row decisions for this chunk. Read the undecorated terrain so the result doesn't depend on
     * which neighbour built first.
     */
    final class Rows {
        private static final int UNKNOWN = Integer.MIN_VALUE, REACH = 45, MARGIN = 24;
        final Route route;
        final RouteSurvey survey;
        final RouteCharacter look;
        final RouteImportance importance;
        final boolean imperial;
        private final boolean carried;
        private final long seed;
        private final int from;
        private final int[] quality;
        private final byte[] styles, others;
        private final int[] boundaries;
        private final RegionCharacter[] regions;
        private final byte[] lowlands, logs;

        Rows(Route route) {
            this.route = route;
            survey = terrain.survey(route);
            look = terrain.character(route);
            importance = look.importance();
            imperial = look.imperial();
            seed = terrain.level.getSeed();
            carried = carried();
            var chunk = RoadCompat.center(terrain.level);
            from = (route.eastWest() ? chunk.getMinBlockX() : chunk.getMinBlockZ()) - MARGIN;
            int n = 16 + 2 * MARGIN;
            quality = new int[n];
            Arrays.fill(quality, UNKNOWN);
            styles = new byte[n];
            others = new byte[n];
            boundaries = new int[n];
            regions = new RegionCharacter[n];
            lowlands = new byte[n];
            logs = new byte[n];
        }

        private int index(int t) {
            int i = t - from;
            return i >= 0 && i < quality.length ? i : -1;
        }

        int quality(int t) {
            if (!carried) return standard(t, survey.quality(t));
            int i = index(t);
            if (i < 0) return standard(t, envelope(t));
            if (quality[i] == UNKNOWN) fill();
            return quality[i];
        }

        // Main roads and wide routes need their own falloff from a paved landmark.
        // Other roads can reuse the survey.
        private boolean carried() {
            return !imperial && (importance == RouteImportance.MAIN || route.width() == 5);
        }

        // Sweep from both ends of the window. At each row keep the stronger influence from the two directions.
        private void fill() {
            int lo = from - REACH, n = quality.length + 2 * REACH;
            int fall = fall();
            var up = new int[n];
            for (int k = 0; k < n; k++)
                up[k] = anchor(lo + k);
            int run = UNKNOWN;
            var forward = new int[n];
            for (int k = 0; k < n; k++) {
                run = Math.max(up[k], run == UNKNOWN ? UNKNOWN : run - fall);
                forward[k] = run;
            }
            run = UNKNOWN;
            for (int k = n - 1; k >= 0; k--) {
                run = Math.max(up[k], run == UNKNOWN ? UNKNOWN : run - fall);
                int i = k - REACH;
                if (i >= 0 && i < quality.length) {
                    int best = Math.max(run, forward[k]);
                    quality[i] = standard(from + i, best == UNKNOWN ? UNKNOWN : best / 3);
                }
            }
        }

        private int envelope(int t) {
            int fall = fall(), best = UNKNOWN;
            for (int d = 0; d <= REACH; d++)
                for (int side = -1; side <= 1; side += 2) {
                    if (d == 0 && side < 0) continue;
                    int a = anchor(t + side * d);
                    if (a != UNKNOWN) best = Math.max(best, a - d * fall);
                }
            return best == UNKNOWN ? UNKNOWN : best / 3;
        }

        // Scale to thirtieths of a grade so the two falloff rates stay integral during both sweeps.
        private int anchor(int t) {
            int q = survey.quality(t);
            return q > base(t) ? 3 * q : UNKNOWN;
        }

        private int fall() { return importance == RouteImportance.MAIN ? 2 : 3; }

        private int base(int t) {
            return route.width() == 5 ? highwayFinish(wear(seed, route, t)) : TRODDEN * FADE;
        }

        private int standard(int t, int anchored) {
            int base = base(t), wear = wear(seed, route, t);
            int own;
            if (imperial) {
                own = Math.max(base, PAVED * FADE + clamp((230 - 2 * wear) / 10, 0, FADE));
            } else {
                own = base;
                if (importance == RouteImportance.MAIN) {
                    own = route.width() == 5 ? Math.min(base + 4, PAVED * FADE)
                            : Math.max(base, TRODDEN * FADE + clamp((130 - 2 * wear) / 10, 0, FADE));
                }
                if (rustic(style(t)))
                    own = Math.min(own, GRAVELLED * FADE);
                else if (own > GRAVELLED * FADE && BridgeLook.on() && toStyleBoundary(t) < RoadMix.REACH) {
                    // Thin out the setts gradually at a change of style.
                    var other = otherStyle(t);
                    if (other != null && rustic(other))
                        own = GRAVELLED * FADE + (own - GRAVELLED * FADE) * toStyleBoundary(t) / RoadMix.REACH;
                }
            }
            return anchored == UNKNOWN ? own : Math.max(own, anchored);
        }

        RoadStyle style(int t) {
            int i = index(t);
            if (i < 0) return look.style(t);
            if (styles[i] == 0) styles[i] = (byte) (look.style(t).ordinal() + 1);
            return RoadStyle.of(styles[i] - 1);
        }

        /** Rows from row t to the nearest change of style, MAX_VALUE if the road has one style. */
        int toStyleBoundary(int t) {
            int i = index(t);
            if (i < 0) return look.toStyleBoundary(t);
            if (boundaries[i] == 0) boundaries[i] = look.toStyleBoundary(t) + 1;
            return boundaries[i] == Integer.MIN_VALUE ? Integer.MAX_VALUE : boundaries[i] - 1;
        }

        /** The style on the far side of the nearest style boundary, or null when there is none. */
        RoadStyle otherStyle(int t) {
            int i = index(t);
            if (i >= 0 && others[i] != 0) return others[i] < 0 ? null : RoadStyle.of(others[i] - 1);
            int d = toStyleBoundary(t);
            RoadStyle own = style(t), found = null;
            if (d < Integer.MAX_VALUE / 2) {
                var ahead = look.styleAlong(t, d + 1);
                var behind = look.styleAlong(t, -d - 1);
                found = ahead != own ? ahead : behind != own ? behind : null;
            }
            if (i >= 0) others[i] = (byte) (found == null ? -1 : found.ordinal() + 1);
            return found;
        }

        RegionCharacter region(int t) {
            int i = index(t);
            if (i < 0) return look.region(t);
            if (regions[i] == null) regions[i] = look.region(t);
            return regions[i];
        }

        /**
         * Distance along the entire road to the nearest village endpoint,
         * or MAX_VALUE if neither end is a village.
         */
        int toVillage(int t) {
            var road = look.road();
            int at = look.alongRoad(t), d = Integer.MAX_VALUE;
            if (road.head().kind() == Route.End.VILLAGE) d = Math.min(d, at);
            if (road.tail().kind() == Route.End.VILLAGE) d = Math.min(d, look.roadLength() - 1 - at);
            return d;
        }

        int toLandmark(int t, String what) {
            var road = look.road();
            int at = look.alongRoad(t), d = Integer.MAX_VALUE;
            if (road.head().kind() == Route.End.LANDMARK && label(road.head()).contains(what)) d = Math.min(d, at);
            if (road.tail().kind() == Route.End.LANDMARK && label(road.tail()).contains(what))
                d = Math.min(d, look.roadLength() - 1 - at);
            return d;
        }

        private static String label(Route.Terminal end) { return end.label() == null ? "" : end.label(); }

        /** Test the original water level on both sides of the road before deciding whether to use logs. */
        boolean lowland(int t) {
            int i = index(t);
            if (i >= 0 && lowlands[i] != 0) return lowlands[i] > 0;
            boolean wet = survey.grade(t) <= terrain.level.getSeaLevel() + 1 && !survey.raised(t);
            if (wet) {
                boolean left = false, right = false;
                for (int row = t - 4; row <= t + 4; row += 4)
                    for (int off = 3; off <= 7; off += 2) {
                        left |= Column.wet(terrain.surveyed(survey.point(row, -off)));
                        right |= Column.wet(terrain.surveyed(survey.point(row, off)));
                    }
                wet = left && right;
            }
            if (i >= 0) lowlands[i] = (byte) (wet ? 1 : -1);
            return wet;
        }

        /** Use the same surface across the whole row. Keep log runs away from paved approaches. */
        boolean logs(int t) {
            int i = index(t);
            if (i >= 0 && logs[i] != 0) return logs[i] > 0;
            boolean before = atGrade(t - 1), here = atGrade(t), after = atGrade(t + 1);
            boolean laid = (here || before && after) && (before || after);
            if (i >= 0) logs[i] = (byte) (laid ? 1 : -1);
            return laid;
        }

        /** Logs in a run of at least five rows, so that a road does not change its surface every other step. */
        boolean logRun(int t) {
            if (!logs(t)) return false;
            int run = 1;
            for (int d = 1; d < 5 && logs(t + d); d++)
                run++;
            for (int d = 1; d < 5 && logs(t - d); d++)
                run++;
            return run >= 5;
        }

        private boolean atGrade(int t) {
            if (!route.contains(t) || survey.raised(t) || quality(t) > GRAVELLED * FADE) return false;
            int y = survey.grade(t);
            for (int o = edge(route, t, -1); o <= edge(route, t, 1); o++) {
                if (Math.abs(y - Column.top(terrain.surveyed(survey.point(t, o)))) > 1) return false;
            }
            return true;
        }
    }
}
