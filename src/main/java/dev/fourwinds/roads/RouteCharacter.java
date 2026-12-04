package dev.fourwinds.roads;

import java.util.ArrayList;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * What one leg of a road should look like, row by row: the {@link RoadStyle} of the country, the
 * {@link RegionCharacter} of the area, and the road's {@link RouteImportance}. Worked out once per road (all legs of
 * one link together, see {@link RouteChain}) the first time any leg is asked, from the route plan, the seed and the
 * generator's biome source, so the answer never depends on which chunk asked first. Immutable and thread-safe.
 *
 * <pre>{@code
 * var look = RouteCharacter.of(terrain.network, route);   // or terrain.character(route)
 * if (RoadConfig.styles() && look.style(t) == RoadStyle.WETLAND && look.toStyleBoundary(t) > 3) ...
 * }</pre>
 *
 * Rows are the route's own {@code t}, as everywhere else; rows beyond the leg are read as its nearest end. Distances
 * are counted in rows along the whole road, across the bends between legs.
 */
final class RouteCharacter {
    private record Road(RouteImportance importance,boolean imperial,StyleRuns styles,StyleRuns areas,RegionCharacter[] regions) {}

    private final RouteChain road;
    private final int leg;
    private final Road shared;

    private RouteCharacter(RouteChain road,int leg,Road shared) {
        this.road=road;
        this.leg=leg;
        this.shared=shared;
    }

    /** The character of a leg, worked out for its whole road on first use and cached with the road. */
    static RouteCharacter of(RoadNetwork network,Route route) {
        var road=route.chain();
        var made=road.characters();
        if (made==null) synchronized (road) {
            made=road.characters();
            if (made==null) made=road.remember(build(road,network.seed,network.tfc,StyleBiomes.sample(network,road)));
        }
        int i=road.index(route);
        return made[Math.max(0,i)];
    }

    /** The characters of every leg of a road, from its style samples ({@link StyleBiomes#sample}). Plain Java. */
    static RouteCharacter[] build(RouteChain road,long seed,boolean tfc,int[] styleSamples) {
        int length=road.length();
        long id=road.leg(0).route();
        int[] bends=road.bends();
        var styles=StyleRuns.of(styleSamples,length,StyleRuns.STYLE_SAMPLES,salt(seed,id,0x57),bends);
        // The areas along the road, numbered in the order they are met.
        int[] at=StyleRuns.positions(length);
        var keys=new ArrayList<Long>();
        var areaSamples=new int[at.length];
        for (int j=0;j<at.length;j++) {
            int i=road.legAt(at[j]);
            Point p=road.leg(i).point(road.row(i,at[j]),0);
            long key=RegionCharacter.areaKey(seed,p.x(),p.z());
            int index=keys.indexOf(key);
            if (index<0) { index=keys.size(); keys.add(key); }
            areaSamples[j]=index;
        }
        var areas=StyleRuns.of(areaSamples,length,StyleRuns.AREA_SAMPLES,salt(seed,id,0xa7),bends);
        var regions=new RegionCharacter[keys.size()];
        for (int i=0;i<regions.length;i++)
            regions[i]=RegionCharacter.of(seed,RegionCharacter.areaX(keys.get(i)),RegionCharacter.areaZ(keys.get(i)),tfc);
        var shared=new Road(RouteImportance.of(road),RouteImportance.imperial(seed,road),styles,areas,regions);
        var made=new RouteCharacter[road.legCount()];
        for (int i=0;i<made.length;i++) made[i]=new RouteCharacter(road,i,shared);
        return made;
    }

    private static long salt(long seed,long id,long kind) {
        return seed^(id*0x9e3779b97f4a7c15L)^(kind*0xc2b2ae3d27d4eb4fL);
    }

    // ---- the road ---------------------------------------------------------------------------------------

    /** This leg. */
    Route route() { return road.leg(leg); }
    /** The whole road this leg belongs to. */
    RouteChain road() { return road; }
    RouteImportance importance() { return shared.importance(); }
    /** True for an imperial highway (always a MAIN trunk road). */
    boolean imperial() { return shared.imperial(); }

    /** Rows from the start of the whole road ({@link RouteChain#head}) to row t of this leg. */
    int alongRoad(int t) { return road.along(leg,t); }
    /** Rows in the whole road. */
    int roadLength() { return road.length(); }

    // ---- style ------------------------------------------------------------------------------------------

    RoadStyle style(int t) { return RoadStyle.of(shared.styles().valueAt(alongRoad(t))); }

    /**
     * The style {@code rows} further along the road from row t, in the direction of travel from head to tail (negative
     * goes back), across the bends into the next or previous leg. For blending toward a neighbouring style.
     */
    RoadStyle styleAlong(int t,int rows) { return RoadStyle.of(shared.styles().valueAt(alongRoad(t)+rows)); }

    /** Rows from row t to the nearest change of style: 0 on the two rows that meet there. MAX_VALUE if none. */
    int toStyleBoundary(int t) { return shared.styles().toBoundary(alongRoad(t)); }

    // ---- area ---------------------------------------------------------------------------------------------

    RegionCharacter region(int t) { return shared.regions()[shared.areas().valueAt(alongRoad(t))]; }

    /**
     * True on the single row where the road enters a new area: the first row of the new area. A border is never on a
     * bend between legs, so exactly one leg reports it.
     */
    boolean regionBorder(int t) { return route().contains(t) && shared.areas().boundaryAt(alongRoad(t)); }

    /** Rows from row t to the nearest area border: 0 on the two rows that meet there. MAX_VALUE if none. */
    int toRegionBorder(int t) { return shared.areas().toBoundary(alongRoad(t)); }

    // ---- for the dump and the checks ----------------------------------------------------------------------

    StyleRuns styleRuns() { return shared.styles(); }
    StyleRuns areaRuns() { return shared.areas(); }
    RegionCharacter regionOfRun(int k) { return shared.regions()[shared.areas().value(k)]; }
}
