package dev.fourwinds.roads.route;

import dev.fourwinds.roads.BridgeBay;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.terrain.Column;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * A terrain survey misses ravines carved later.
 * Sample blocks below the depth road construction can change, so neighbouring chunks still
 * find the same gap after the first one builds. Use the original water survey for brooks.
 */
public final class Ravines {
    /** The longest bridge with two banks, so that a chunk always sees both of them. */
    private static final int LONGEST = 13;
    private static final int NEAR = 3;
    private static final int UNDER = 5, DEEPER = 6;

    private Ravines() {}

    public static BridgeBay find(RoadTerrain terrain, Route route, int t) {
        if (!terrain.materials.usesLanterns() || !BridgeLook.on()) return null;
        if (open(terrain, route, t)) {
            int l = t, r = t;
            while (t - l <= LONGEST && open(terrain, route, l - 1))
                l--;
            while (r - t <= LONGEST && open(terrain, route, r + 1))
                r++;
            if (r - l + 1 > LONGEST) {
                int k = t - Math.floorMod(t, 3);
                return new BridgeBay(k - BridgeBay.ENDLESS, k + BridgeBay.ENDLESS);
            }
            return r == l ? null : new BridgeBay(l - 1, r + 1);
        }
        return brook(terrain, route, t);
    }

    private static BridgeBay brook(RoadTerrain terrain, Route route, int t) {
        if (wet(terrain, route, t) == 0) return null;
        int l = t, r = t, sides = wet(terrain, route, t);
        for (int w; t - l <= LONGEST && (w = wet(terrain, route, l - 1)) != 0; l--)
            sides |= w;
        for (int w; r - t <= LONGEST && (w = wet(terrain, route, r + 1)) != 0; r++)
            sides |= w;
        // Where the water runs under a bend or right beside one, a leg need not see it on both sides of the road.
        boolean bend = l <= route.start() + NEAR && route.first().kind() == Route.End.JUNCTION
                || r >= route.end() - NEAR && route.last().kind() == Route.End.JUNCTION;
        return sides != 7 && !(bend && (sides & 2) != 0) || r - l + 1 > LONGEST ? null : new BridgeBay(l - 1, r + 1);
    }

    // Water under the left edge, the middle and the right edge of a row: 1, 2 and 4. None beside a bridge of the survey.
    private static int wet(RoadTerrain terrain, Route route, int t) {
        if (!route.contains(t)) return 0;
        var survey = terrain.survey(route);
        if (survey.raised(t - 1) || survey.raised(t) || survey.raised(t + 1)) return 0;
        int y = survey.grade(t), found = 0, from = edge(route.width(), -1), to = edge(route.width(), 1);
        for (int o = from; o <= to; o++) {
            Point p = survey.point(t, o);
            if (!terrain.atHand(p)) return 0;
            int surveyed = terrain.surveyed(p);
            if (Column.wet(surveyed) && Column.top(surveyed) < y) found |= o == from ? 1 : o == to ? 4 : 2;
        }
        return found;
    }

    private static boolean open(RoadTerrain terrain, Route route, int t) {
        if (!route.contains(t)) return false;
        var survey = terrain.survey(route);
        if (survey.built(t) != null || survey.viaduct(t) != null || survey.surveyedWet(t)) return false;
        int y = survey.grade(t), from = edge(route.width(), -1), to = edge(route.width(), 1);
        boolean hollow = false;
        for (int o = from; o <= to; o++) {
            Point p = survey.point(t, o);
            if (!terrain.atHand(p)) return false;
            int surveyed = terrain.surveyed(p);
            if (!Column.wet(surveyed) && Column.top(surveyed) >= y - 3)
                hollow |= bare(terrain, p, y - UNDER) && bare(terrain, p, y - DEEPER);
        }
        if (!hollow) return false;
        // A ravine shows beside the road. A cave that only passes beneath it needs no bridge.
        for (int side = -1; side <= 1; side += 2) {
            Point p = survey.point(t, edge(route.width(), side) + side * 3);
            if (terrain.atHand(p) && gapes(terrain, p, y)) return true;
        }
        return false;
    }

    // A roof of solid ground can carry the road across a cave. Under an overhang, test the cave mouth itself.
    private static boolean gapes(RoadTerrain terrain, Point p, int y) {
        int ground = terrain.level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.x(), p.z()) - 1;
        return (ground < y - UNDER || ground > y) && bare(terrain, p, y - UNDER + 1) && bare(terrain, p, y - UNDER)
                && bare(terrain, p, y - DEEPER);
    }

    public static boolean hollow(RoadTerrain terrain, Point p, int y) {
        return terrain.atHand(p) && bare(terrain, p, y - UNDER) && bare(terrain, p, y - DEEPER);
    }

    public static boolean bare(RoadTerrain terrain, Point p, int y) {
        var state = terrain.level.getBlockState(new BlockPos(p.x(), y, p.z()));
        return state.isAir() || !state.getFluidState().isEmpty() || RoadBlocks.softCover(state);
    }
}
