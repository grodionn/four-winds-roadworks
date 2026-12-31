package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.bridge.BridgeSurvey;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RoutePlanner;
import dev.fourwinds.roads.route.RouteSurvey;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.level.block.Blocks;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Plan one world column. The row runs along the road and the offset runs across it from the centre. At a
 * junction, several roads can claim the column but only one supplies the surface.
 */
public record RoadCell(Point point, Route route, int row, int offset, int width, boolean edgeTile,
                int y, int rise, boolean half, RoadTerrain.RoadColumn ground,
                boolean bridge, boolean junction, boolean joined, boolean arcade, boolean streetVerge,
                BridgeSurvey.Span span) {
    public boolean raised() {
        return bridge || arcade;
    }

    public boolean parapet() {
        if (!raised() || !edgeTile || junction || joined) return false;
        // A narrow track only has room for one rail.
        return width >= 4 || offset < 0;
    }

    int headroom() {
        return !raised() && ground.water() && ground.y() > y ? RoadTerrain.TUNNEL_HEIGHT : 0;
    }

    static RoadCell plan(RoadTerrain terrain, Lanes lanes, Point point) {
        Lane lane = lanes.built(point);
        if (lane == null) return null;
        Route route = lane.route;
        int row = lane.row;
        var survey = terrain.survey(route);
        var ground = terrain.column(point);
        if (!ground.valid() && lane.raised()) {
            var planks = terrain.plankStreet(point, lane.y);
            if (planks != null) ground = planks;
        }
        // An elevated road along the coast can overhang the sea, provided its centre stays on land.
        if (!ground.valid() || !lane.raised() && ground.sea()) return null;
        if (lane.span == null && terrain.column(survey.point(row, 0)).sea()) return null;

        int y = lane.y;
        int rise = lane.hits == 1 ? lane.rise : 0;
        boolean half = lane.half;
        if (!lane.raised() && !lane.stairs() && RoadConfig.GENTLE_CLIMBS.get()) {
            rise = lanes.above(lane, point);
            half = rise != 0;
            y = lane.floor() + (half ? 1 : 0);
        }

        var mini = lane.arcade && lane.hits == 1 ? terrain.mini(route, row) : null;
        if (mini != null && mini.shaped()) {
            y = mini.level(survey, row);
            half = mini.slab(row);
            rise = 0;
        } else if (!lane.raised() && lane.hits == 1 && (shaped(terrain, route, row - 1) || shaped(terrain, route, row + 1))) {
            // Hold the bank level with the start of the deck.
            y = survey.grade(row);
            half = false;
            rise = 0;
        }

        if (y < RoadGame.minY(terrain.level) + 1 || y + 6 >= RoadGame.maxY(terrain.level)) return null;
        boolean streetVerge = lane.raised() && terrain.openStreetVerge(point, ground, y);
        if (blocked(terrain, point, lane, ground, y, streetVerge)) return null;
        if (lane.hits == 1 && rise == 0 && lowerVerge(terrain, lanes, point, lane, survey, ground, y)) y--;

        int width;
        if (lane.span != null && !lane.span.timber()) width = 5;
        else if (lane.raised()) width = route.width();
        else width = survey.width(row);
        return new RoadCell(point, route, row, lane.offset, width, lane.depth == 0, y, rise, half, ground,
                lane.span != null, lane.hits > 1, lanes.joined(lane, point), lane.arcade, streetVerge, lane.span);
    }

    private static boolean blocked(RoadTerrain terrain, Point point, Lane lane, RoadTerrain.RoadColumn ground,
                                   int y, boolean streetVerge) {
        boolean tunnel = ground.water() && ground.y() > y;
        int bottom = tunnel ? y - 1 : Math.min(y - 2, ground.y());
        int top = tunnel ? y + RoadTerrain.TUNNEL_HEIGHT + 1 : Math.max(y + 6, ground.y());

        // Taiga streets include unbuilt grass banks beside the actual village path.
        boolean naturalBank = ground.state().is(Blocks.GRASS_BLOCK) || ground.state().is(Blocks.PODZOL);
        boolean villagePath = ground.state().is(RoadCompat.DIRT_PATH) && !tunnel && !streetVerge;
        boolean clearOfStreet = naturalBank || streetVerge || tunnel && ground.y() >= top + 1;
        boolean protectedTile = villagePath || terrain.protectedAt(point, bottom, top,
                lane.route.entersStreet(lane.row), clearOfStreet);
        return protectedTile && !terrain.crossesAboveStreet(point, bottom, y);
    }

    // Let a soft verge meet the downhill grass. Never lower a paving stone or the top of a step.
    private static boolean lowerVerge(RoadTerrain terrain, Lanes lanes, Point point, Lane lane, RouteSurvey survey,
                                      RoadTerrain.RoadColumn ground, int y) {
        int next = survey.grade(lane.row + 1);
        int previous = survey.grade(lane.row - 1);
        if (lane.raised() || previous != y || next != y || lane.route.width() < 4 || lane.depth != 0) return false;
        if (terrain.finish.quality(lane.route, lane.row) >= PAVED * FADE) return false;
        if (ground.y() != y - 1 || ground.water() || !RoadBlocks.softVerge(ground.state())) return false;
        return !RoadConfig.GENTLE_CLIMBS.get() || !lanes.climbedTo(lane, point);
    }

    private record Lane(Route route, int row, int offset, int depth, int hits, boolean arcade,
                        BridgeSurvey.Span span, int y, int rise, boolean half) {
        boolean raised() { return span != null || arcade; }
        boolean stairs() { return rise != 0 && !half; }

        // A slab sits on the lower of the two floors it joins.
        int floor() { return rise != 0 && half ? y - 1 : y; }
    }

    /** Neighbour queries can look past a chunk edge. They must see the same plan on both sides. */
    static final class Lanes {
        private final RoadTerrain terrain;
        private final List<Route> routes;
        private final Map<Point, Lane> known = new HashMap<>();

        Lanes(RoadTerrain terrain, List<Route> routes) {
            this.terrain = terrain;
            this.routes = routes;
        }

        private Lane at(Point point) {
            Lane result = known.get(point);
            if (result == null && !known.containsKey(point)) {
                result = lane(terrain, routes, point);
                known.put(point, result);
            }
            return result;
        }

        // Opposite neighbours form a pair. Check east and west before south and north.
        private static Point neighbour(Point point, int side) {
            return switch (side) {
                case 0 -> new Point(point.x() + 1, point.z());
                case 1 -> new Point(point.x() - 1, point.z());
                case 2 -> new Point(point.x(), point.z() + 1);
                default -> new Point(point.x(), point.z() - 1);
            };
        }

        private Lane built(Point point) {
            Lane result = at(point);
            if (result != null || !BridgeLook.on()) return result;
            for (int side = 0; side < 4; side += 2) {
                Lane first = at(neighbour(point, side));
                if (first == null) continue;
                Lane second = at(neighbour(point, side + 1));
                if (second == null || first.route == second.route) continue;
                if (Math.abs(first.floor() - second.floor()) > 1) continue;

                Lane source;
                if (first.raised() != second.raised()) source = first.raised() ? first : second;
                else source = first.floor() <= second.floor() ? first : second;
                if (!source.raised() && terrain.column(point).water()) continue;
                return new Lane(source.route, source.row, source.offset, 0, 1, source.arcade,
                        source.span, source.floor(), 0, false);
            }
            return null;
        }

        // Leave a gap in the parapet where another road joins the deck from the side.
        private boolean joined(Lane lane, Point point) {
            if (!BridgeLook.on() || !lane.raised()) return false;
            boolean onDeck = lane.route.along(point) == lane.row
                    && terrain.survey(lane.route).offset(point) == lane.offset;
            for (int side = 0; side < 4; side++) {
                Point neighbour = neighbour(point, side);
                if (onDeck && lane.route.along(neighbour) != lane.row) continue;
                Lane next = at(neighbour);
                if (next == null) {
                    if (built(neighbour) != null) return true;
                    continue;
                }
                if (next.route != lane.route && Math.abs(next.floor() - lane.floor()) <= 1) return true;
            }
            return false;
        }

        // Prefer a rise along the route. At a bend, a higher tile beside the road can also need a slab.
        private int above(Lane lane, Point point) {
            int sideways = 0;
            for (int side = 0; side < 4; side++) {
                Point neighbour = neighbour(point, side);
                Lane next = at(neighbour);
                if (next == null || next.stairs() || next.floor() != lane.floor() + 1) continue;
                if (next.raised() && next.route != lane.route) continue;
                int along = lane.route.along(neighbour) - lane.row;
                if (along != 0) return along;
                sideways = 1;
            }
            return sideways;
        }

        private boolean climbedTo(Lane lane, Point point) {
            for (int side = 0; side < 4; side++) {
                Lane next = at(neighbour(point, side));
                if (next != null && !next.raised() && next.floor() < lane.floor()) return true;
            }
            return false;
        }
    }

    /** Several roads can cover a block. Count them all, but only one supplies the paving. */
    private static Lane lane(RoadTerrain terrain, List<Route> routes, Point point) {
        Route selected = null;
        BridgeSurvey.Span span = null;
        int bestDepth = Integer.MIN_VALUE;
        int bestStructure = -1;
        int bestRank = -1;
        int selectedOffset = 0;
        int hits = 0;
        boolean arcade = false;

        for (Route route : routes) {
            int row = route.along(point);
            if (!route.contains(row) || !route.mayReach(point, 4)) continue;
            var survey = terrain.survey(route);
            var crossing = survey.built(row);
            if (!terrain.network.profile.bridges && (crossing != null || survey.surveyedWet(row)
                    || terrain.column(point).water())) continue;

            // An abutment can be on dry land one row away from the water it must cross.
            if (crossing != null || survey.surveyedWet(row)) {
                int river = waterRow(survey, row);
                if (!survey.reachesLand(river) && (crossing != null || terrain.ravine(route, row) == null)) {
                    if (survey.span(row) != null || survey.surveyedWet(row) || terrain.column(point).water()) continue;
                    crossing = null;
                }
            }

            int offset = survey.offset(point);
            if (Math.abs(offset) > 4) continue;
            boolean elevated = crossing == null && (survey.viaduct(row) != null || terrain.ravine(route, row) != null);
            int depth;
            if (crossing != null && crossing.diagonalStone() != null) {
                depth = crossing.diagonalStone().depth(row, offset);
            } else if (crossing != null || elevated) {
                depth = survey.deckDepth(row, offset);
            } else {
                depth = terrain.finish.depth(route, row, offset);
            }
            if (depth < 0 && route.width() < 5 && survey.landingTrack(row, offset)) depth = 0;
            if (depth < 0) continue;
            hits++;

            int structure = priority(crossing, elevated);
            int rank = terrain.finish.styled && terrain.finish.rows(route).imperial ? 1 : 0;
            if (!takesTile(structure, rank, depth, bestStructure, bestRank, bestDepth)) continue;
            selected = route;
            selectedOffset = offset;
            span = crossing;
            arcade = elevated;
            bestStructure = structure;
            bestRank = rank;
            bestDepth = depth;
        }
        if (selected == null) return BridgeLook.on() ? bend(terrain, routes, point) : null;
        return fitStep(terrain, routes, point, selected, selectedOffset, bestDepth, hits, arcade, span);
    }

    private static int waterRow(RouteSurvey survey, int row) {
        if (survey.span(row) != null || survey.surveyedWet(row)) return row;
        return survey.span(row - 1) != null ? row - 1 : row + 1;
    }

    private static int priority(BridgeSurvey.Span crossing, boolean elevated) {
        if (crossing != null) return crossing.timber() ? 2 : 3;
        return elevated ? 1 : 0;
    }

    // Preserve the deck first, then the imperial road, then the tile furthest from the edge.
    // A complete tie leaves the earlier road in place.
    public static boolean takesTile(int structure, int rank, int depth, int bestStructure, int bestRank, int bestDepth) {
        if (structure != bestStructure) return structure > bestStructure;
        if (rank != bestRank) return rank > bestRank;
        return depth > bestDepth;
    }

    private static Lane fitStep(RoadTerrain terrain, List<Route> routes, Point point, Route route,
                                int offset, int depth, int hits, boolean arcade, BridgeSurvey.Span span) {
        int row = route.along(point);
        var survey = terrain.survey(route);
        int y = survey.grade(row);
        int next = survey.grade(row + 1);
        int previous = survey.grade(row - 1);
        int rise = stepDirection(previous, y, next);

        // A shoulder may climb one row earlier or later than the centre, especially round a bend.
        if (offset != 0 && hits == 1 && span == null && !arcade) {
            int turned = survey.turnedFloor(row, offset, routes);
            if (turned != RoutePlanner.UNKNOWN) {
                y = turned;
                rise = 0;
            } else {
                int shift = survey.stepShift(row, offset, point, rise, routes);
                if (shift < 0) y--;
                if (shift != 0) rise = 0;
            }
        }
        boolean half = rise != 0 && (rise > 0 ? next : previous) == y;
        return new Lane(route, row, offset, depth, hits, arcade, span, y, rise, half);
    }

    // Stairs occupy the higher tile. A crest has a drop on both sides, so neither direction wins.
    public static int stepDirection(int previous, int current, int next) {
        if (previous < current && next >= current) return 1;
        if (next < current && previous >= current) return -1;
        return 0;
    }

    // Extend the last row around the bend to close the gap between perpendicular legs.
    private static Lane bend(RoadTerrain terrain, List<Route> routes, Point point) {
        for (Route route : routes) {
            for (int side = -1; side <= 1; side += 2) {
                var end = side < 0 ? route.first() : route.last();
                int row = side < 0 ? route.start() : route.end();
                int past = (route.along(point) - row) * side;
                if (end.kind() != Route.End.JUNCTION || past < 1 || past > 4) continue;
                var survey = terrain.survey(route);
                boolean elevated = terrain.ravine(route, row) != null;
                if (survey.built(row) != null || survey.viaduct(row) != null) continue;
                if (survey.surveyedWet(row) && !elevated) continue;

                int across = point.across(route.eastWest()) - survey.center(row);
                int radius = (int) Math.round(Math.hypot(across, past));
                if (radius > 4) continue;
                int offset = across < 0 ? -radius : radius;
                int depth = elevated ? survey.deckDepth(row, offset) : terrain.finish.depth(route, row, offset);
                if (depth >= 0) return new Lane(route, row, offset, depth, 1, elevated, null, survey.grade(row), 0, false);
            }
        }
        return null;
    }

    private static boolean shaped(RoadTerrain terrain, Route route, int row) {
        if (!BridgeLook.on()) return false;
        var bridge = terrain.mini(route, row);
        return bridge != null && bridge.shaped();
    }
}
