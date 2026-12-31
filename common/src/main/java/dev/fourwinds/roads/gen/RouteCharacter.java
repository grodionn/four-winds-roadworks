package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteChain;
import dev.fourwinds.roads.route.RouteImportance;
import dev.fourwinds.roads.route.StyleRuns;
import java.util.ArrayList;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * Sample all legs together so styles and region boundaries continue through bends. Row numbers belong to the
 * current leg. Distances follow the whole {@link RouteChain}.
 */
public final class RouteCharacter {
    private record Road(RouteImportance importance, boolean imperial, StyleRuns styles, StyleRuns areas,
            RegionCharacter[] regions) {}

    private final RouteChain road;
    private final int leg;
    private final Road shared;

    private RouteCharacter(RouteChain road, int leg, Road shared) {
        this.road = road;
        this.leg = leg;
        this.shared = shared;
    }

    public static RouteCharacter of(RoadNetwork network, Route route) {
        var road = route.chain();
        var made = road.characters();
        if (made == null) synchronized (road) {
            made = road.characters();
            if (made == null) made = road.remember(
                    build(road, network.seed, network.tfc, network.imperialShare, StyleBiomes.sample(network, road)));
        }
        int i = road.index(route);
        return made[Math.max(0, i)];
    }

    static RouteCharacter[] build(RouteChain road, long seed, boolean tfc, int[] styleSamples) {
        return build(road, seed, tfc, RouteImportance.IMPERIAL_SHARE, styleSamples);
    }

    static RouteCharacter[] build(RouteChain road, long seed, boolean tfc, int imperialShare, int[] styleSamples) {
        int length = road.length();
        long id = road.leg(0).route();
        int[] bends = road.bends();
        var styles = StyleRuns.of(styleSamples, length, StyleRuns.STYLE_SAMPLES, salt(seed, id, 0x57), bends);
        // The areas along the road, numbered in the order they are met.
        int[] at = StyleRuns.positions(length);
        var keys = new ArrayList<Long>();
        var areaSamples = new int[at.length];
        for (int j = 0; j < at.length; j++) {
            int i = road.legAt(at[j]);
            Point p = road.leg(i).point(road.row(i, at[j]), 0);
            long key = RegionCharacter.areaKey(seed, p.x(), p.z());
            int index = keys.indexOf(key);
            if (index < 0) {
                index = keys.size();
                keys.add(key);
            }
            areaSamples[j] = index;
        }
        var areas = StyleRuns.of(areaSamples, length, StyleRuns.AREA_SAMPLES, salt(seed, id, 0xa7), bends);
        var regions = new RegionCharacter[keys.size()];
        for (int i = 0; i < regions.length; i++)
            regions[i] = RegionCharacter.of(seed, RegionCharacter.areaX(keys.get(i)),
                    RegionCharacter.areaZ(keys.get(i)), tfc);
        var shared = new Road(RouteImportance.of(road), RouteImportance.imperial(seed, road, imperialShare), styles,
                areas, regions);
        var made = new RouteCharacter[road.legCount()];
        for (int i = 0; i < made.length; i++)
            made[i] = new RouteCharacter(road, i, shared);
        return made;
    }

    private static long salt(long seed, long id, long kind) {
        return seed ^ (id * 0x9e3779b97f4a7c15L) ^ (kind * 0xc2b2ae3d27d4eb4fL);
    }

    Route route() { return road.leg(leg); }

    public RouteChain road() { return road; }

    public RouteImportance importance() { return shared.importance(); }

    public boolean imperial() { return shared.imperial(); }

    /** Rows from the start of the whole road ({@link RouteChain#head}) to row t of this leg. */
    public int alongRoad(int t) {
        return road.along(leg, t);
    }

    int roadLength() { return road.length(); }

    public RoadStyle style(int t) { return RoadStyle.of(shared.styles().valueAt(alongRoad(t))); }

    /** A positive offset follows the direction of travel, across bends and reversed legs. */
    RoadStyle styleAlong(int t, int rows) {
        return RoadStyle.of(shared.styles().valueAt(alongRoad(t) + rows));
    }

    /** Rows from row t to the nearest change of style: 0 on the two rows that meet there. MAX_VALUE if none. */
    int toStyleBoundary(int t) {
        return shared.styles().toBoundary(alongRoad(t));
    }

    /** Pick the roadside style with the same border blend as the paving. Pass a roll from 0 to 99. */
    public RoadStyle mixedStyle(int t, int pick) {
        var own = style(t);
        int d = toStyleBoundary(t);
        if (d >= RoadMix.REACH || pick >= 50 * (RoadMix.REACH - d) / RoadMix.REACH) return own;
        var ahead = styleAlong(t, d + 1);
        return ahead != own ? ahead : styleAlong(t, -d - 1);
    }

    public RegionCharacter region(int t) { return shared.regions()[shared.areas().valueAt(alongRoad(t))]; }

    /** Only the first row in the new region reports a border. Style runs keep it clear of shared bends. */
    public boolean regionBorder(int t) {
        return route().contains(t) && shared.areas().boundaryAt(alongRoad(t));
    }

    /** Rows from row t to the nearest area border: 0 on the two rows that meet there. MAX_VALUE if none. */
    int toRegionBorder(int t) {
        return shared.areas().toBoundary(alongRoad(t));
    }

    StyleRuns styleRuns() { return shared.styles(); }

    StyleRuns areaRuns() { return shared.areas(); }

    RegionCharacter regionOfRun(int k) { return shared.regions()[shared.areas().value(k)]; }
}
