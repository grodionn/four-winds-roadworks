package dev.fourwinds.roads.network;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.MapMaker;
import dev.fourwinds.roads.Caches;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.RoadLog;
import dev.fourwinds.roads.WorldRef;
import dev.fourwinds.roads.bridge.BridgeDress;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.bridge.BridgeSharing;
import dev.fourwinds.roads.bridge.BridgeSurvey;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.config.RoadProfile;
import dev.fourwinds.roads.config.WorldSettings;
import dev.fourwinds.roads.gen.RoadGeneration;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.network.Places.Hub;
import dev.fourwinds.roads.network.Places.Kind;
import dev.fourwinds.roads.preview.PreviewGraph;
import dev.fourwinds.roads.preview.PreviewLinkQueue;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.route.RouteChain;
import dev.fourwinds.roads.route.RoutePlanner;
import dev.fourwinds.roads.route.RouteSearch;
import dev.fourwinds.roads.route.RouteSurvey;
import dev.fourwinds.roads.terrain.Column;
import dev.fourwinds.roads.travel.ForkSigns;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.DebugLevelSource;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.Heightmap;
import static dev.fourwinds.roads.RoadLayout.*;
import static dev.fourwinds.roads.network.SettlementLinks.CROSSROADS_REACH;
import static dev.fourwinds.roads.network.SettlementLinks.distanceSquared;

/**
 * {@link SettlementLinks} chooses neighbours and {@link LinkPlanner} tries to connect them. Resolve failed
 * links, forks and player edits here without loading chunks.
 */
public final class RoadNetwork {
    public static final int TILE = RoadArea.TILE;
    private final SettlementLinks settlements;
    private final int roadSearchRadius, trackSearchRadius;
    private static final Map<ServerLevel, RoadNetwork> WORLDS = new WeakHashMap<>();
    private static final boolean TIMING = Boolean.getBoolean("fourwinds.timeLinks");

    public final long seed;
    public final int imperialShare;
    public final GroundSurvey ground;
    public final Places places;
    public final boolean tfc;
    public final RoadProfile profile;
    // Frozen in this world’s settings at creation. Upgraded worlds keep the original network.
    private final boolean merging;
    private final boolean oneBridge;
    final boolean villageLinks;
    private final Cache<Long, Optional<Hub>> villageRoads = CacheBuilder.newBuilder().maximumSize(2048).build();
    private final com.google.common.base.Supplier<Boolean> open;
    private final LinkPlanner planner;
    private final NetworkDump dump;

    private record Link(long a, long b) {}

    private record Planned(List<Route> legs, String refusal) {}

    private static final Planned REMOVED = new Planned(List.of(), "removed");
    private final Cache<Link, Planned> links = CacheBuilder.newBuilder().maximumSize(4096).build();
    // These fallback searches depend on the ordinary network.
    // Never feed their results back into the base links.
    private final Cache<Long, List<Route>> climbs = CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long, List<Route>> forgotten = CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long, List<Route>> onwards = CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long, List<Route>> onwardsBuilt = CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long, Heading> headings = CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long, List<Route>> distant = CacheBuilder.newBuilder().maximumSize(2048).build();
    // Replace this cache as a unit when the preview publishes new edits.
    private volatile Cache<Long, List<Route>> tiles = CacheBuilder.newBuilder().maximumSize(8192).build();
    private final Cache<Route, RouteSurvey> surveys = CacheBuilder.newBuilder().maximumSize(2048).build();
    // A failed candidate does not decide the next candidate. Cache the common
    // prerequisite separately from the first fallback that actually works.
    private final Cache<Long, Boolean> naturallyConnected = CacheBuilder.newBuilder().maximumSize(4096).build();

    // A completed natural arm proves that this place needs no rescue.
    // Two distinct arms also rule out an onward road from a crossroads.
    // This evidence belongs to one plan, never to the shared geometry.
    record NaturalEnds(long first, boolean multiple) {
        NaturalEnds another(NaturalEnds end) {
            return multiple || first == end.first ? this : new NaturalEnds(first, true);
        }
    }

    private final Cache<Long, NaturalEnds> ends = CacheBuilder.newBuilder().maximumSize(2048).build();
    // The built road can differ from the planned link after either end forks.
    private final Cache<Link, List<Route>> roads = CacheBuilder.newBuilder().maximumSize(4096).build();

    private record At(long place, Link link) {}

    private final Cache<At, Optional<RoadForks.Fork>> forks = CacheBuilder.newBuilder().maximumSize(8192).build();
    // The bridge dump tracks plan identity.
    // Two equal plans can differ in whether their spans actually get built.
    private final Set<RouteChain> phantoms = Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());
    private final Map<RouteChain, Link> plans = new MapMaker().weakKeys().makeMap();
    private final Map<RouteChain, Boolean> forked = new MapMaker().weakKeys().makeMap();
    private final Map<RouteChain, List<String[]>> waiting = new MapMaker().weakKeys().makeMap();

    private final Cache<String, List<Route>> branches = CacheBuilder.newBuilder().maximumSize(1024).build();
    // A missing branch target reports "road" instead of a terrain refusal.
    private final Cache<String, String> branchRefusals = CacheBuilder.newBuilder().maximumSize(1024).build();
    private final Cache<String, List<Route>> paths = CacheBuilder.newBuilder().maximumSize(1024).build();
    private final Cache<String, String> pathRefusals = CacheBuilder.newBuilder().maximumSize(1024).build();
    private volatile PlanEdits edits;

    public PlanEdits planEdits() { return edits; }

    /** Where each road came from, kept only while the preview shows the plan. */
    public record Origin(String line, Hub a, Hub b, PlanEdits.Edit edit) {}

    private volatile Map<Route, Origin> origins;

    // Geometry only. A cut, a forced road and the result of a search are deliberately
    // absent from these caches. A change of places or density creates a new network.
    private static final class Neighbours {
        final PreviewGraph.Window graph;
        final Cache<Route, BridgeSurvey> probes = CacheBuilder.newBuilder().maximumSize(48).build();

        Neighbours(Places.Villages villages) { graph = villages.graph.new Window(); }

        final Cache<Hub, List<Hub>> near = CacheBuilder.newBuilder().maximumSize(1024).build();
        final Cache<Hub, List<Hub>> alternatives = CacheBuilder.newBuilder().maximumSize(1024).build();
        final Cache<Link, Boolean> natural = CacheBuilder.newBuilder().maximumSize(8192).build();
        final Cache<Hub, Optional<Hub>> homes = CacheBuilder.newBuilder().maximumSize(1024).build();
    }

    private volatile Neighbours neighbours;

    public void previewDetails(Places.Villages villages) {
        boolean enable = villages != null;
        if (!enable)
            neighbours = null;
        else if (neighbours == null) neighbours = new Neighbours(villages);
        if (!enable)
            origins = null;
        else if (origins == null) origins = new MapMaker().weakKeys().makeMap();
        places.previewStreets(villages);
        planner.previewTerrain(enable);
    }

    public boolean previewRoads() { return RoadConfig.ROADS.get() && open.get(); }

    private RoadNetwork(ServerLevel level) {
        this(level, null, null);
    }

    private RoadNetwork(ServerLevel level, RoadNetwork previous, PlanEdits next) {
        if (next == null) {
            var settings = WorldSettings.open(level.getServer());
            edits = settings == null ? PlanEdits.NONE : PlanEdits.read(settings.folder);
        } else
            edits = next;
        if (previous != null) neighbours = previous.neighbours;
        profile = new RoadProfile();
        int extraLinks = RoadConfig.EXTRA_LINKS.get();
        imperialShare = RoadConfig.IMPERIAL_SHARE.get();
        settlements = new SettlementLinks(RoadConfig.CROSSROADS_SHARE.get(), extraLinks);
        merging = RoadConfig.MERGE_ROADS.get();
        villageLinks = RoadConfig.VILLAGE_LINKS.get();
        oneBridge = merging && RoadConfig.NATURAL_ROUTES.get();
        roadSearchRadius = searchRadius(settlements.villageReach);
        trackSearchRadius = searchRadius(settlements.trackReach);
        seed = level.getSeed();
        ground = GroundSurvey.of(level);
        tfc = RoadMaterials.isTfc(level);
        open = previous == null ? landCheck(new WorldRef(level)) : previous.open;
        places = previous == null ? new Places(level, ground, edits.nodes()) : previous.places;
        planner = new LinkPlanner(this, RoadGame.minY(level) + 1, level.getSeaLevel(),
                previous == null ? null : previous.planner);
        dump = new NetworkDump(this, level.getSeaLevel());
        if (TIMING)
            System.out.println("SPAWN " + places.spawn.x() + " " + places.spawn.z() + (open.get() ? "" : " closed"));
    }

    // A road can bend into the tile even when both endpoints are outside it.
    private int searchRadius(int direct) {
        int fork = merging ? RoadForks.REACH : 0;
        return direct + RouteSearch.wander(direct) + fork;
    }

    // Opening a map needs its centre and edits, but no generated columns.
    // Share one decision across road workers. Never capture the weak world
    // map's key in the supplier, even when no road is requested at all.
    private static com.google.common.base.Supplier<Boolean> landCheck(WorldRef world) {
        return com.google.common.base.Suppliers.memoize(() -> {
            var level = world.get();
            var session = WorldPreview.shown;
            if (session != null && session.level == level)
                return new HeightMemo().preview(true).during(null, () -> countryside(level));
            return countryside(level);
        });
    }

    // A custom generator can produce a void Overworld. Probe a few columns before committing to a network.
    private static boolean countryside(ServerLevel level) {
        var generator = level.getChunkSource().getGenerator();
        if (generator instanceof FlatLevelSource || generator instanceof DebugLevelSource) return false;
        int land = 0, empty = 0;
        for (int i = -2; i <= 2; i++)
            for (int j = -2; j <= 2; j++) {
                if (RoadGame.baseHeight(level, i * Places.CELL, j * Places.CELL,
                        Heightmap.Types.WORLD_SURFACE_WG) > RoadGame.minY(level) + 8) {
                    if (++land == 8) return true;
                } else if (++empty == 18) return false; // Fewer than eight possible successes out of 25.
            }
        return false;
    }

    public static RoadNetwork of(ServerLevel level) {
        synchronized (WORLDS) {
            return WORLDS.computeIfAbsent(level, RoadNetwork::new);
        }
    }

    // An added road can change a refusal, a feeder and the choice of a
    // fork. Give those jobs their own caches even if workers of the previous
    // plan are still returning results. Sites, terrain and independent
    // lines before the detour or fork are the same in both networks.
    public static RoadNetwork reconnect(ServerLevel level, RoadNetwork previous, PlanEdits next) {
        synchronized (WORLDS) {
            if (previous == null || WORLDS.get(level) != previous || previous.neighbours == null
                    || !previous.edits.nodes().equals(next.nodes()))
                return null;
            var network = new RoadNetwork(level, previous, next);
            WORLDS.put(level, network);
            return network;
        }
    }

    /** Drop the current plan. The next request reads the world's settings again. */
    public static void forget(ServerLevel level) {
        synchronized (WORLDS) {
            WORLDS.remove(level);
        }
    }

    /**
     * Reuse a plan for path and cut edits. A change to the nodes or links requires a fresh plan. Return false
     * to tell the editor to rebuild it.
     */
    public static boolean takeDrawnRoads(ServerLevel level, PlanEdits next) {
        RoadNetwork network;
        synchronized (WORLDS) {
            network = WORLDS.get(level);
        }
        if (network == null || !network.edits.besidesPathsAndCuts().equals(next.besidesPathsAndCuts())) return false;
        boolean cuts = !network.edits.suppressed().equals(next.suppressed());
        // Publish edits first so a worker using the new tile cache sees the new paths.
        network.edits = next;
        if (cuts) {
            // A cut or replacement can remove a feeder's trunk.
            // Invalidate the derived routes as well as the link.
            for (var cache : List.of(network.naturallyConnected, network.ends, network.climbs, network.forgotten,
                    network.onwards, network.headings, network.distant, network.villageRoads,
                    network.links, network.roads, network.forks, network.onwardsBuilt,
                    network.branches, network.branchRefusals, network.paths, network.pathRefusals))
                cache.invalidateAll();
        }
        network.tiles = CacheBuilder.newBuilder().maximumSize(8192).build();
        return true;
    }

    /** Let in-flight chunks finish with their original plan. New requests pick up the changed settings. */
    public static void forgetAll() {
        synchronized (WORLDS) {
            WORLDS.clear();
        }
    }

    private List<Route> cachedTile(int tileX, int tileZ) {
        long key = RoadGame.chunkKey(tileX, tileZ);
        return Caches.once(tiles, key, () -> routesFor(tileX, tileZ));
    }

    /** The tile already includes a 32-block border, so a 24-block lookup needs just one tile. */
    public List<Route> near(ChunkPos chunk) {
        if (!open.get()) return List.of();
        dump.write();
        int chunkX = RoadGame.chunkX(chunk);
        int chunkZ = RoadGame.chunkZ(chunk);
        var routes = cachedTile(RoadArea.tileAt(chunkX * 16), RoadArea.tileAt(chunkZ * 16));
        if (routes.isEmpty()) return List.of();

        var result = new ArrayList<Route>();
        for (Route route : routes) {
            if (route.touchesChunk(chunkX, chunkZ, 24)) result.add(route);
        }
        return result;
    }

    /** Wider searches can see the same road in two or more neighbouring tiles. */
    public List<Route> near(ChunkPos chunk, int reach) {
        if (!open.get()) return List.of();
        int chunkX = RoadGame.chunkX(chunk);
        int chunkZ = RoadGame.chunkZ(chunk);
        int firstX = RoadArea.tileAt(chunkX * 16 - reach);
        int firstZ = RoadArea.tileAt(chunkZ * 16 - reach);
        int lastX = RoadArea.tileAt(chunkX * 16 + 15 + reach);
        int lastZ = RoadArea.tileAt(chunkZ * 16 + 15 + reach);

        var found = new LinkedHashSet<Route>();
        for (int x = firstX; x <= lastX; x++) {
            for (int z = firstZ; z <= lastZ; z++) {
                for (Route route : cachedTile(x, z)) {
                    if (route.touchesChunk(chunkX, chunkZ, reach)) found.add(route);
                }
            }
        }
        return List.copyOf(found);
    }

    // Use the tile of the junction even when the verge is in another tile.
    public List<Route> approaches(Point junction) {
        var tile = cachedTile(RoadArea.tileAt(junction.x()), RoadArea.tileAt(junction.z()));
        return tile.stream().filter(r -> r.near(junction.x(), junction.z(), RoadArea.MARGIN)).toList();
    }

    public List<ForkSigns.Exit> exits(Route.Terminal end, List<Route> roads) {
        return ForkSigns.exits(end, roads, lanes);
    }

    public List<ForkSigns.Arm> arms(Point p, List<ForkSigns.Exit> exits, ForkSigns.Post post) {
        return ForkSigns.arms(exits, approaches(p), lanes, post, end -> {
            Point next = end.point();
            // Query the roads at the turn without planning every landmark and roadside site in a new tile.
            return exits(end, ordinaryNear(next.x(), next.z(), next.x(), next.z()));
        });
    }

    // Lake placement tests the existing ground, which a road may already have cut. Reserve the road footprint
    // first so decoration order can't decide whether the lake fits.
    private static final int LAKE_REACH = 8, LAKE_CLEARANCE = 12;

    public static boolean keepsLakeOff(WorldGenLevel region, BlockPos origin) {
        var level = region.getLevel();
        if (level.dimension() != Level.OVERWORLD || !RoadConfig.ROADS.get() || !RoadGeneration.allowed(level))
            return false;
        int minX = origin.getX() - LAKE_REACH, maxX = origin.getX() + LAKE_REACH - 1, minZ = origin.getZ() - LAKE_REACH,
                maxZ = origin.getZ() + LAKE_REACH - 1;
        for (Route route : of(level).near(RoadGame.chunkAt(origin))) {
            int from = route.eastWest() ? minX : minZ, to = route.eastWest() ? maxX : maxZ;
            int lo = (route.eastWest() ? minZ : minX) - LAKE_CLEARANCE - route.width(),
                    hi = (route.eastWest() ? maxZ : maxX) + LAKE_CLEARANCE + route.width();
            for (int t = from - LAKE_CLEARANCE; t <= to + LAKE_CLEARANCE; t++)
                if (route.contains(t) && route.center(t) >= lo && route.center(t) <= hi) return true;
        }
        return false;
    }

    private static final int TREE_CLEARANCE = 2, TREE_UNDER = 10, TREE_OVER = 8;

    /** Reject trees that could grow across a completed road from a neighbouring chunk. */
    public static boolean keepsTreeOff(WorldGenLevel region, BlockPos origin) {
        return keepsOff(region, origin, TREE_CLEARANCE, TREE_OVER);
    }

    /** How far from the edge of a road no boulder is dropped: it drifts up to three blocks and is two blocks thick. */
    private static final int BOULDER_CLEARANCE = 5;

    /**
     * Road placement treats boulders as potential buildings. Test their footprint here because the feature
     * starts at treetop height and can leave holes in a deck.
     */
    public static boolean keepsBoulderOff(WorldGenLevel region, BlockPos origin) {
        return keepsOff(region, origin, BOULDER_CLEARANCE, Integer.MAX_VALUE / 2);
    }

    private static boolean keepsOff(WorldGenLevel region, BlockPos origin, int clearance, int over) {
        // A sapling grows wherever a player plants it.
        if (!(region instanceof net.minecraft.server.level.WorldGenRegion) || !BridgeLook.on()) return false;
        var level = region.getLevel();
        if (level.dimension() != Level.OVERWORLD || !RoadConfig.ROADS.get() || !RoadGeneration.allowed(level))
            return false;
        var network = of(level);
        var p = new Point(origin.getX(), origin.getZ());
        for (Route route : network.near(RoadGame.chunkAt(origin))) {
            int t = route.along(p);
            if (!route.contains(t) || !route.mayReach(p, clearance + 4)) continue;
            var survey = network.survey(route);
            int offset = survey.offset(p), grade = survey.grade(t);
            if (offset >= RoadLayout.edge(route.width(), -1) - clearance
                    && offset <= RoadLayout.edge(route.width(), 1) + clearance
                    && origin.getY() >= grade - TREE_UNDER && origin.getY() <= grade + over)
                return true;
        }
        return false;
    }

    // Most junction candidates ask about just a few rows. Keep these probes
    // only for the open editor. A world always uses its immutable segments.
    public BridgeSurvey previewProbe(Route route) {
        var cache = neighbours;
        return cache == null || BridgeDress.dumping() ? null
                : Caches.once(cache.probes, route, () -> new BridgeSurvey(this, route, true));
    }

    public RouteSurvey survey(Route route) {
        return Caches.once(surveys, route, () -> new RouteSurvey(this, route));
    }

    // Use the same endpoint order as routesFor. Starting with a rescue can block on the ordinary link it needs.
    public List<Route> firstLink(Point centre, BooleanSupplier needed) {
        var near = new ArrayList<>(places.hubs(centre, 2 * TILE));
        near.removeIf(h -> !h.settlement());
        if (near.size() < 2 || !needed.getAsBoolean()) return List.of();
        near.sort(Comparator.comparingLong(h -> Places.distance2(centre, h.center())));
        Hub a = near.get(0), b = near.get(1);
        if (a.key() > b.key()) {
            a = near.get(1);
            b = near.get(0);
        }
        return settlements.withinMaxReach(a, b) && linked(a, b) ? road(a, b) : List.of();
    }

    private enum Part { SITES, RUINS, LAYOUT, LINK, CLIMB, TRACK_CLIMB, HEADING, ONWARD, DISTANT, FORGOTTEN }

    private record WorkKey(Part part, long site, long other) {}

    private record Answer(List<Route> roads, List<Hub> destinations) {}

    private interface StyleSink {
        void add(Part part, Hub site, Predicate<Hub> within, Supplier<List<Route>> make);
    }

    // The map and world generation must try the same links, in the same endpoint order.
    private void candidatesFor(RoadArea tile, List<Supplier<List<Route>>> work,
            BiConsumer<Hub, Hub> pair, StyleSink shared) {
        Point middle = tile.surveyCenter();
        int radius = roadSearchRadius + TILE;
        var candidates = places.hubs(middle, radius);
        var cache = neighbours;
        if (cache != null) cache.graph.offer(middle, radius, candidates, settlements.extraLinks);
        ordinaryPairs(tile, candidates, middle, TILE, pair);

        if (RoadConfig.styles()) {
            StyleSink local = (part, site, within, make) -> work.add(within == null ? make : () -> {
                for (Hub to : heading(site).places())
                    if (within.test(to)) return make.get();
                return List.of();
            });
            additions(candidates, middle, tile, shared == null ? local : shared);
        }
        edited(tile, work);
    }

    private void ordinaryPairs(RoadArea area, List<Hub> candidates, Point middle, int padding,
            BiConsumer<Hub, Hub> pair) {
        // Visit each pair once. The smaller key goes first so the same road keeps its direction.
        for (Hub start : candidates) {
            if (!start.settlement()) continue;
            for (Hub end : candidates) {
                if (!end.settlement() || end.key() <= start.key()) continue;
                if (!settlements.withinMaxReach(start, end)) continue;
                if (area.mayContainLink(start.center(), end.center(), merging)) pair.accept(start, end);
            }
        }

        // A track always starts at its settlement, regardless of the landmark's key.
        for (Hub landmark : places.hubs(middle, trackSearchRadius + padding)) {
            if (landmark.settlement()) continue;
            Hub home = nearestSettlement(landmark);
            if (home != null && area.mayContainLink(landmark.center(), home.center(), merging)) {
                pair.accept(home, landmark);
            }
        }
    }

    public List<Route> routesFor(int tileX, int tileZ) {
        RoadArea tile = RoadArea.tile(tileX, tileZ);
        int x = tile.centerX();
        int z = tile.centerZ();
        var work = new ArrayList<Supplier<List<Route>>>();
        candidatesFor(tile, work, (start, end) -> work.add(() -> {
            if (end.settlement() && !wanted(start, end)) return List.of();
            return roadNear(start, end, x, z, RoadArea.TILE_RADIUS);
        }), null);

        // Neighbouring chunks often need the same links. Shuffle the jobs so workers start on
        // different links, then sort the finished roads before anyone can use them.
        Collections.shuffle(work, ThreadLocalRandom.current());
        var found = new HashSet<Route>();
        for (var routes : PlanningJobs.all(work))
            found.addAll(routes);
        return sortedNear(found, x, z, RoadArea.TILE_RADIUS);
    }

    private static List<Route> sortedNear(Set<Route> found, int x, int z, int margin) {
        var result = new ArrayList<Route>();
        for (Route r : found)
            if (r.near(x, z, margin)) result.add(r);
        result.sort(
                Comparator.comparingInt(Route::route).thenComparingInt(Route::start).thenComparing(Route::eastWest));
        return List.copyOf(result);
    }

    // Discarded as a unit on replan. Natural links run lower key first, tracks settlement
    // first. Each tile still applies its own heading, junction and exact distance tests.
    public final class PreviewBatch {
        private final PreviewLinkQueue<WorkKey, Answer> links = new PreviewLinkQueue<>(4096);
        private final Set<Long> waiting = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private volatile Runnable notifyHelpers;
        private volatile Point focus;
        private volatile Set<Long> preferred = Set.of();

        private volatile Set<Long> visible = Set.of();

        public void scheduling(Runnable notify, Set<Long> clicks, Set<Long> visible, int cx, int cz) {
            this.visible = visible;
            var at = focus;
            if (notify == null)
                focus = null;
            else if (at == null || at.x() != cx || at.z() != cz) focus = new Point(cx, cz);
            notifyHelpers = notify;
            preferred = clicks;
            links.prefer(clicks);
        }

        public int queued() { return links.queued(); }

        public boolean urgent() { return links.urgent(); }

        public void helpClicks(BooleanSupplier available) { links.help(4, available, true); }

        public int help(int count, BooleanSupplier available) { return links.help(count, available); }

        public boolean waiting(long key) { return waiting.contains(key); }

        // Never wait on a future queued to this pool. A clicked tile can occupy the only worker able to
        // register the links it needs.
        private void project(long key, int tileX, int tileZ, BooleanSupplier requested, Runnable notify) {
            int x = tileX * TILE + TILE / 2, z = tileZ * TILE + TILE / 2, r = roadSearchRadius + TILE;
            for (int cx = Math.floorDiv(x - r, Places.CELL); cx <= Math.floorDiv(x + r, Places.CELL); cx++)
                for (int cz = Math.floorDiv(z - r, Places.CELL); cz <= Math.floorDiv(z + r, Places.CELL); cz++) {
                    var known = places.knownSites(cx, cz);
                    if (known != null) {
                        layouts(key, x, z, known, requested);
                        continue;
                    }
                    int i = cx, j = cz;
                    long dx = cx * Places.CELL + Places.CELL / 2 - x, dz = cz * Places.CELL + Places.CELL / 2 - z;
                    links.submit(key, new WorkKey(Part.SITES, cx, cz), dx * dx + dz * dz,
                            () -> new Answer(List.of(), places.sites(i, j)), requested,
                            answer -> {
                                if (answer != null) layouts(key, x, z, answer.destinations(), requested);
                            });
                }
            // Forgotten roads consult a separate, smaller projection. A
            // neighbouring tile can be enumerating it in a different order.
            if (RoadConfig.styles() && RoadConfig.FORGOTTEN_ROADS.get() > 0) {
                r = FORGOTTEN_REACH + RouteSearch.wander(FORGOTTEN_REACH) + TILE;
                for (int cx = Math.floorDiv(x - r, Places.CELL); cx <= Math.floorDiv(x + r, Places.CELL); cx++)
                    for (int cz = Math.floorDiv(z - r, Places.CELL); cz <= Math.floorDiv(z + r, Places.CELL); cz++) {
                        if (!places.needsRuins(cx, cz)) continue;
                        int i = cx, j = cz;
                        links.submit(key, new WorkKey(Part.RUINS, i, j), Long.MAX_VALUE, () -> {
                            places.ruinSites(i, j);
                            return new Answer(List.of(), null);
                        }, requested, unused -> {});
                    }
            }
            if (links.urgent()) notify.run();
        }

        // Warm the village cache near the click so rescues, forks and onward roads can reuse the same street
        // layout.
        // This is a cache warm-up, never a prerequisite for completing a tile.
        private void layouts(long key, int x, int z, List<Hub> sites, BooleanSupplier requested) {
            if (visible.isEmpty() || !preferred.contains(key)) return;
            for (Hub h : sites) {
                if (h.kind() != Kind.VILLAGE) continue;
                var centre = h.center();
                long dx = centre.x() - x, dz = centre.z() - z, d2 = dx * dx + dz * dz;
                if (d2 > (long) CROSSROADS_REACH * CROSSROADS_REACH) continue;
                long home = Column.key(Math.floorDiv(centre.x(), TILE), Math.floorDiv(centre.z(), TILE));
                if (!visible.contains(home)) continue;
                links.submit(key, new WorkKey(Part.LAYOUT, h.key(), 0), Long.MIN_VALUE / 3 + d2, () -> {
                    places.layout(h);
                    return new Answer(List.of(), null);
                }, () -> requested.getAsBoolean() && visible.contains(home), unused -> {});
            }
        }

        public void tile(long key, int tileX, int tileZ, BooleanSupplier requested, Consumer<Route> ready,
                Consumer<List<Route>> complete) {
            if (!waiting.add(key)) return;
            RoadArea area = RoadArea.tile(tileX, tileZ);
            int x = area.centerX(), z = area.centerZ(), margin = RoadArea.TILE_RADIUS;
            Point camera = focus;
            Point middle = camera == null ? new Point(x, z) : camera;
            class Tile {
                final Set<Route> found = new HashSet<>();
                // One extra share until all subscriptions, styles and edits have been submitted.
                int remaining = 1;
                boolean cancelled;

                void pair(Hub a, Hub b) {
                    synchronized (this) {
                        remaining++;
                    }
                    // Prefer short, nearby links over distant candidates whose search box just
                    // grazes this tile. This rank never participates in routing or fork choice.
                    long rank = Places.distance2(middle, a.center()) + Places.distance2(middle, b.center());
                    // Submit trunks first. Feeders and fallback searches may need their results.
                    if (preferred.contains(key) && a.kind() == Kind.WAYPOINT && b.kind() == Kind.WAYPOINT
                            && linked(a, b))
                        rank = Long.MIN_VALUE / 2 + distanceSquared(a, b);
                    links.submit(key, new WorkKey(Part.LINK, a.key(), b.key()), rank,
                            () -> new Answer(!b.settlement() || wanted(a, b) ? link(a, b) : List.of(), null),
                            requested,
                            answer -> receive(answer == null ? null : roadNear(a, b, x, z, margin, answer.roads())));
                }

                // Share the expensive work for one site, never a tile-specific rejection.
                // A continuation needs a direction first. Its single share transfers from
                // the heading to the road only if at least one target can reach this tile.
                void style(Part part, Hub site, Predicate<Hub> within, Supplier<List<Route>> make) {
                    synchronized (this) {
                        remaining++;
                    }
                    // Check existing village connections while trunks are being planned. Keep the original
                    // order when ranking fallback destinations.
                    long rank = preferred.contains(key) && part == Part.CLIMB
                            ? Long.MIN_VALUE / 4 + Places.distance2(middle, site.center())
                            : 2 * Places.distance2(middle, site.center()) + (long) TILE * TILE;
                    Runnable submit = () -> links.submit(key, new WorkKey(part, site.key(), 0), rank,
                            () -> new Answer(make.get(), null), requested,
                            answer -> receive(answer == null ? null : answer.roads()));
                    if (within == null) {
                        submit.run();
                        return;
                    }
                    // Registering onward roads can itself project distant places.
                    // The ordinary links are ready to be claimed before that.
                    var signal = notifyHelpers;
                    if (signal != null && preferred.contains(key) && links.urgent()) signal.run();
                    if (!mayHeadFor(site, within)) {
                        receive(List.of());
                        return;
                    }
                    links.submit(key, new WorkKey(Part.HEADING, site.key(), 0), rank,
                            () -> new Answer(null, heading(site).places()), requested, answer -> {
                                if (answer == null) {
                                    receive(null);
                                    return;
                                }
                                for (Hub to : answer.destinations())
                                    if (within.test(to)) {
                                        submit.run();
                                        return;
                                    }
                                receive(List.of());
                            });
                }

                void receive(List<Route> routes) {
                    synchronized (this) {
                        if (routes == null || !requested.getAsBoolean()) cancelled = true;
                        if (!cancelled)
                            for (Route r : routes)
                                if (found.add(r) && ready != null && r.near(x, z, margin)) ready.accept(r);
                        if (--remaining != 0) return;
                    }
                    try {
                        if (!cancelled && requested.getAsBoolean()) complete.accept(sortedNear(found, x, z, margin));
                    } finally {
                        waiting.remove(key);
                    }
                }
            }
            var tile = new Tile();
            var extra = new ArrayList<Supplier<List<Route>>>();
            var notify = notifyHelpers;
            if (notify != null && preferred.contains(key)) project(key, tileX, tileZ, requested, notify);
            candidatesFor(area, extra, tile::pair, notify == null ? null : tile::style);
            if (notify == null)
                links.drain();
            else if (links.queued() > 0) notify.run();
            // Include the tile's own edits in the registration, then close it before
            // helping other tiles. Only the subscriptions above can delay completion.
            for (var task : extra) {
                if (!requested.getAsBoolean()) {
                    tile.receive(null);
                    return;
                }
                synchronized (tile) {
                    tile.remaining++;
                }
                tile.receive(task.get());
            }
            tile.receive(List.of());
            if (notify != null) links.help(2, requested);
        }
    }

    // Natural neighbours always qualify.
    // Only a few nearby alternatives can rescue a place if all its ordinary connections fail.
    private boolean wanted(Hub a, Hub b) {
        if (ordinary(a, b)) return true;
        if (!villageLinks || a.kind() != Kind.VILLAGE || b.kind() != Kind.VILLAGE || edits.cut("link", a, b))
            return false;
        return extraRoad(a, b) || extraRoad(b, a);
    }

    private boolean ordinary(Hub a, Hub b) {
        return linked(a, b) || edits.forced(a, b) || rescuedBy(a, b) || rescuedBy(b, a);
    }

    private boolean extraRoad(Hub from, Hub to) {
        // Only count successful ordinary plans. Calling wanted() from here could wait for our own cache entry.
        var selected = Caches.once(villageRoads, from.key(), () -> VillageLinks.choose(from, this::settlementsNear,
                (a, b) -> ordinary(a, b) && !built(a, b).isEmpty(),
                candidate -> !edits.cut("link", from, candidate) && !built(from, candidate).isEmpty()));
        return selected.isPresent() && selected.get().key() == to.key();
    }

    private boolean rescuedBy(Hub a, Hub b) {
        if (edits.cut("link", a, b) || Boolean.TRUE.equals(naturallyConnected.getIfPresent(a.key()))
                || merging && ends.getIfPresent(a.key()) != null)
            return false;
        var key = merging && a.key() > b.key() ? new Link(b.key(), a.key()) : new Link(a.key(), b.key());
        var tried = links.getIfPresent(key);
        if (tried != null && tried.legs().isEmpty()) return false;
        var alternatives = fallbacks(a);
        int position = alternatives.indexOf(b);
        if (position < 0 || hasNaturalRoad(a)) return false;
        return firstRescue(alternatives, position,
                candidate -> !(merging ? built(a, candidate) : link(a, candidate)).isEmpty());
    }

    // Stop at the queried place. Even if every earlier attempt failed,
    // planning a more distant road cannot change this answer.
    static <T> boolean firstRescue(List<T> alternatives, int position, Predicate<T> built) {
        for (int i = 0; i <= position; i++)
            if (built.test(alternatives.get(i))) return i == position;
        return false;
    }

    private boolean linked(Hub a, Hub b) {
        var cache = neighbours;
        if (cache == null) return settlements.natural(places, a, b);
        var key = a.key() < b.key() ? new Link(a.key(), b.key()) : new Link(b.key(), a.key());
        return Caches.once(cache.natural, key, () -> {
            long spanSquared = distanceSquared(a, b);
            if (spanSquared > settlements.reachSquared(a, b)) return false;
            var answer = cache.graph.linked(a, b, spanSquared);
            if (answer == null) return settlements.natural(places, a, b);
            return cache.graph.verify(answer, () -> settlements.natural(places, a, b));
        });
    }

    /**
     * Ordinary feeders inspect planned trunks. Extra roads can use the finished trunks with their forks.
     * Keeping this dependency one-way prevents a fork from depending on its own feeder.
     */
    List<Route> trunks(Hub crossroads, boolean asBuilt) {
        var trunks = new ArrayList<Route>();
        for (Hub other : places.hubs(crossroads.center(), CROSSROADS_REACH))
            if (other.kind() == Kind.WAYPOINT && other.key() != crossroads.key() && linked(crossroads, other))
                // Network 1 planned the link from this end, which is built only when this end has the lower key.
                trunks.addAll(!merging ? link(crossroads, other)
                        : asBuilt ? laid(crossroads, other) : built(crossroads, other));
        return trunks;
    }

    // A single successful natural link rules out a rescue. Never wait for an
    // unfinished search here, and never use a cut or the opposite network-1 plan.
    private boolean connected(Hub a, List<Hub> near, boolean ordered) {
        if (neighbours == null) return false;
        for (Hub b : near) {
            var key = ordered && a.key() > b.key() ? new Link(b.key(), a.key()) : new Link(a.key(), b.key());
            var known = links.getIfPresent(key);
            if (known != null && !known.legs().isEmpty() && !edits.cut("link", a, b) && linked(a, b)) return true;
        }
        return false;
    }

    // Try a rescue only after all natural links fail. Use the nearest destination the planner can reach.
    private boolean hasNaturalRoad(Hub a) {
        if (merging && ends.getIfPresent(a.key()) != null) return true;
        return Caches.once(naturallyConnected, a.key(), () -> {
            // Network 1 asks from this end. In network 2 the lower key goes first.
            var near = settlementsNear(a);
            if (connected(a, near, merging)) return true;
            for (Hub b : waypointsFirst(near))
                if (linked(a, b) && !(merging ? built(a, b) : link(a, b)).isEmpty()) return true;
            return false;
        });
    }

    // Count trunk connections first. This order is safe for an existence test or a unique remaining arm, but
    // must never decide which fallback destination wins.
    private List<Hub> waypointsFirst(List<Hub> near) {
        if (neighbours == null) return near;
        var ordered = new ArrayList<>(near);
        ordered.sort(Comparator.comparing(b -> b.kind() != Kind.WAYPOINT));
        return ordered;
    }

    private List<Hub> settlementsNear(Hub start) {
        var cache = neighbours;
        if (cache == null) return settlements.nearby(places, start);
        return Caches.once(cache.near, start, () -> List.copyOf(settlements.nearby(places, start)));
    }

    // The three nearest places that are not natural neighbours: the only ones a rescue link may reach.
    private List<Hub> fallbacks(Hub a) {
        var cache = neighbours;
        return cache == null ? findFallbacks(a)
                : Caches.once(cache.alternatives, a, () -> List.copyOf(findFallbacks(a)));
    }

    private List<Hub> findFallbacks(Hub a) {
        var out = new ArrayList<Hub>();
        for (Hub b : settlementsNear(a)) {
            if (!linked(a, b)) out.add(b);
            if (out.size() == 3) break;
        }
        return out;
    }

    private Hub nearestSettlement(Hub landmark) {
        var cache = neighbours;
        if (cache == null) return SettlementLinks.nearest(places, landmark, settlements.trackReach);
        return Caches
                .once(cache.homes, landmark,
                        () -> Optional.ofNullable(SettlementLinks.nearest(places, landmark, settlements.trackReach)))
                .orElse(null);
    }

    private List<Route> link(Hub a, Hub b) { return planned(a, b).legs(); }

    private Planned planned(Hub a, Hub b) {
        // Check cuts before looking up a link. A removed road must count as a failed connection.
        if (edits.cut("link", a, b)) return REMOVED;
        return Caches.once(links, new Link(a.key(), b.key()), () -> {
            long started = System.nanoTime();
            RoutePlanner.setRefusal("layout");
            List<Route> legs;
            boolean direct = false;
            // Cache failed searches too so later chunks skip the same link.
            try {
                legs = planner.plan(a, b);
                // If the bank blocks access to a trunk, try a direct route to the crossroads.
                if (legs.isEmpty() && merging && a.settlement() && b.settlement()
                        && (a.kind() == Kind.WAYPOINT) != (b.kind() == Kind.WAYPOINT) && !linked(a, b)) {
                    direct = true;
                    legs = planner.plan(a, b, false);
                }
            } catch (CancellationException e) {
                throw e;
            } catch (RuntimeException | LinkageError e) {
                RoadLog.failed("The road from " + a.center().x() + ", " + a.center().z() + " to " + b.center().x()
                        + ", " + b.center().z(), e);
                legs = List.of();
            }
            String refusal = legs.isEmpty() ? RoutePlanner.lastRefusal() : null;
            remember(legs, "link", a, b, null);
            if (TIMING) System.out.println(
                    "LINK " + a.center().x() + "," + a.center().z() + " " + b.center().x() + "," + b.center().z()
                            + " " + (System.nanoTime() - started) / 1000000 + " ms " + legs.size() + " legs"
                            + (legs.isEmpty() ? " " + refusal : "")
                            + (direct ? " (to the crossroads)" : ""));
            if (!legs.isEmpty()) {
                var geometry = neighbours;
                if (geometry != null && a.settlement() && b.settlement() && a.key() < b.key()
                        && Boolean.TRUE.equals(geometry.natural.getIfPresent(new Link(a.key(), b.key())))) {
                    if (endsAt(legs, a))
                        ends.asMap().merge(a.key(), new NaturalEnds(b.key(), false), NaturalEnds::another);
                    if (endsAt(legs, b))
                        ends.asMap().merge(b.key(), new NaturalEnds(a.key(), false), NaturalEnds::another);
                }
                var chain = legs.get(0).chain();
                if (a.settlement() ? b.settlement() && a.key() > b.key() : b.settlement())
                    phantoms.add(chain);
                else if (merging) plans.put(chain, new Link(a.key(), b.key()));
            }
            return new Planned(legs, refusal);
        });
    }

    // Work only on the half nearest the shared place.
    // A fork at one end must never change the geometry used to choose a fork at the other end.
    // Rank roads by their endpoints so planning order doesn't decide which one stays.

    private static final long FORK_SALT = 0x0f02c5a1d3e7b9L;

    private List<Route> laid(Hub a, Hub b) {
        boolean first = a.settlement() ? !b.settlement() || a.key() < b.key() : false;
        return first ? road(a, b) : road(b, a);
    }

    // The search area can touch this tile while the planned road misses it entirely.
    // A fork only trims existing legs and adds a short branch from a point on one of them.
    private List<Route> roadNear(Hub a, Hub b, int x, int z, int margin) {
        return roadNear(a, b, x, z, margin, link(a, b));
    }

    private List<Route> roadNear(Hub a, Hub b, int x, int z, int margin, List<Route> legs) {
        if (!merging) return legs;
        for (Route r : legs)
            if (r.near(x, z, margin + (oneBridge ? RoadForks.BANK_BOUNDS : RoadForks.BRANCH_BOUNDS))) return road(a, b);
        return List.of();
    }

    private List<Route> road(Hub a, Hub b) {
        if (!merging) return link(a, b);
        return Caches.once(roads, new Link(a.key(), b.key()), () -> {
            var legs = link(a, b);
            if (legs.isEmpty()) return legs;
            var chain = legs.get(0).chain();
            RoadForks.Fork head = null, tail = null;
            for (Hub p : new Hub[]{a, b}) {
                var fork = forkAt(p, a, b).orElse(null);
                if (fork == null) continue;
                if (fork.atHead())
                    head = fork;
                else
                    tail = fork;
            }
            if (tail == null && chain.tail().kind() == Route.End.TEE) tail = ontoTrunk(chain, a, b);
            // Both ends forking with little left between them: only the head forks.
            if (head != null && tail != null && tail.keep() - head.keep() < RoadForks.SHARED) tail = null;
            var built = head == null && tail == null ? legs
                    : RoadForks.assemble(new RoadForks.Line(chain), head, tail,
                            Places.mix(seed ^ FORK_SALT ^ Places.mix(a.key()) ^ b.key()));
            if (TIMING && built != legs) System.out.println(
                    "FORK " + a.center().x() + "," + a.center().z() + " " + b.center().x() + "," + b.center().z()
                            + (head == null ? "" : " head " + head.junction().x() + "," + head.junction().z())
                            + (tail == null ? "" : " tail " + tail.junction().x() + "," + tail.junction().z()));
            settled(chain, built != legs);
            return remember(built, "link", a, b, null);
        });
    }

    /**
     * Find the highest-ranked suitable through road for this end.
     * A landmark or an existing T-junction already fixes the endpoint.
     */
    private Optional<RoadForks.Fork> forkAt(Hub p, Hub a, Hub b) {
        if (!p.settlement()) return Optional.empty();
        return Caches.once(forks, new At(p.key(), new Link(a.key(), b.key())), () -> {
            var legs = link(a, b);
            if (legs.isEmpty()) return Optional.empty();
            var chain = legs.get(0).chain();
            boolean atHead = chain.head().kind() != Route.End.TEE && chain.head().target().equals(p.center());
            boolean atTail = !atHead && chain.tail().kind() != Route.End.TEE
                    && chain.tail().target().equals(p.center());
            if (!atHead && !atTail) return Optional.empty();
            Hub other = a.key() == p.key() ? b : a;
            if (!RoadForks.canFork(chain, atHead, p.center(), other.center(), !other.settlement(), lanes.tidy()))
                return Optional.empty();
            var fork = forkBeside(p, a, b, other, chain, atHead);
            if (!oneBridge) return Optional.ofNullable(fork);
            var shared = bridgeAt(p, a, b, other, chain, atHead);
            if (shared == null
                    || fork != null && (atHead ? fork.keep() >= shared.keep() : fork.keep() <= shared.keep()))
                return Optional.ofNullable(fork);
            return Optional.of(shared);
        });
    }

    private RoadForks.Fork forkBeside(Hub p, Hub a, Hub b, Hub other, RouteChain chain, boolean atHead) {
        RoadForks.Line line = null;
        for (Hub[] stem : greater(p, a, b)) {
            Hub q = stem[0].key() == p.key() ? stem[1] : stem[0];
            var stemLegs = stemAt(p, q, stem);
            if (stemLegs.isEmpty()) continue;
            if (line == null) line = new RoadForks.Line(chain);
            RoadForks.WHY.remove();
            var fork = RoadForks.branch(line, atHead, p.center(), other.center(),
                    new RoadForks.Line(stemLegs.get(0).chain()),
                    q.center(), lanes, site(p), !other.settlement());
            // Only a branch that actually fits depends on the greater road's
            // own fork. Do not recursively inspect the rest of the crossroads.
            if (fork != null && forkAt(p, stem[0], stem[1]).isPresent()) continue;
            boolean trunk = a.kind() == Kind.WAYPOINT && b.kind() == Kind.WAYPOINT;
            if (fork != null && (!trunk || !endsOnDropped(p, line, fork))) return fork;
            if (fork != null) RoadForks.WHY.set("a side road ends on the stretch it would leave");
            if (TIMING && RoadForks.WHY.get() != null) System.out.println(
                    "NOFORK " + a.center().x() + "," + a.center().z() + " " + b.center().x() + "," + b.center().z()
                            + " at " + p.center().x() + "," + p.center().z() + " onto " + stem[0].center().x() + ","
                            + stem[0].center().z() + " "
                            + stem[1].center().x() + "," + stem[1].center().z() + " " + RoadForks.WHY.get());
        }
        return null;
    }

    private List<Route> stemAt(Hub p, Hub q, Hub[] stem) {
        if (q.settlement()) {
            if (!wanted(p, q)) return List.of();
        } else {
            Hub home = distanceSquared(p, q) <= (long) settlements.trackReach * settlements.trackReach
                    ? nearestSettlement(q)
                    : null;
            if (home == null || home.key() != p.key()) return List.of();
        }
        return link(stem[0], stem[1]);
    }

    private RoadForks.Fork bridgeAt(Hub p, Hub a, Hub b, Hub other, RouteChain chain, boolean atHead) {
        var line = new RoadForks.Line(chain);
        if (!crossesWater(line)) return null;
        boolean trunk = a.kind() == Kind.WAYPOINT && b.kind() == Kind.WAYPOINT;
        var site = within(a.center(), b.center(), site(p));
        for (Hub[] stem : greater(p, a, b)) {
            Hub q = stem[0].key() == p.key() ? stem[1] : stem[0];
            var legs = stemAt(p, q, stem);
            if (legs.isEmpty()) continue;
            var host = RoadForks.Host.near(new RoadForks.Line(legs.get(0).chain()), p.center(), q.center());
            var fork = RoadForks.oneBridge(line, atHead, p.center(), other.center(), !other.settlement(),
                    List.of(host), lanes, site);
            if (fork == null) continue;
            // The greater road may itself leave its line near the place. Its bridge must be on the part that is built.
            var own = forkAt(p, stem[0], stem[1]).orElse(null);
            if (own != null) {
                fork = RoadForks.oneBridge(line, atHead, p.center(), other.center(), !other.settlement(),
                        List.of(host.without(own)), lanes, site);
                if (fork == null) continue;
            }
            if (trunk && endsOnDropped(p, line, fork)) continue;
            if (TIMING) System.out.println(
                    "ONE-BRIDGE " + a.center().x() + "," + a.center().z() + " " + b.center().x() + "," + b.center().z()
                            + " at " + p.center().x() + "," + p.center().z() + " junction " + fork.junction().x() + ","
                            + fork.junction().z());
            return fork;
        }
        return null;
    }

    // A detour to another bridge must stay inside the area searched for this link.
    private static RoadForks.Site within(Point a, Point b, RoadForks.Site site) {
        int margin = RouteSearch.wander(Math.sqrt(Places.distance2(a, b))) + RoadForks.REACH;
        RoadArea corridor = RoadArea.corridor(a, b, margin);
        return (point, height) -> corridor.contains(point) && site.fits(point, height);
    }

    private boolean crossesWater(RoadForks.Line line) {
        for (int i = 0; i < line.size(); i += 3)
            if (lanes.water(line.points[i])) return true;
        return false;
    }

    private static RoadForks.Fork sooner(RoadForks.Fork a, RoadForks.Fork b) {
        return a == null ? b : b == null || a.keep() <= b.keep() ? a : b;
    }

    // A feeder can join the trunk before its planned endpoint. Skip trunks that fork away from the crossroads
    // because the proposed junction may lie on a removed section.
    private RoadForks.Fork ontoTrunk(RouteChain chain, Hub a, Hub b) {
        Hub p = a.kind() == Kind.WAYPOINT ? a : b;
        if (p.kind() != Kind.WAYPOINT || (a.kind() == Kind.WAYPOINT && b.kind() == Kind.WAYPOINT)) return null;
        var lines = new ArrayList<RoadForks.Line>();
        for (Hub other : places.hubs(p.center(), CROSSROADS_REACH)) {
            if (other.kind() != Kind.WAYPOINT || other.key() == p.key() || !linked(p, other)) continue;
            Hub lo = p.key() < other.key() ? p : other, hi = lo == p ? other : p;
            if (forkAt(p, lo, hi).isPresent()) continue;
            var legs = road(lo, hi);
            if (!legs.isEmpty()) lines.add(new RoadForks.Line(legs.get(0).chain()));
        }
        if (lines.isEmpty()) return null;
        RoadForks.WHY.remove();
        var side = new RoadForks.Line(chain);
        var fork = RoadForks.alongside(side, lines, lanes, site(p));
        if (oneBridge && crossesWater(side)) {
            var hosts = new ArrayList<RoadForks.Host>();
            for (var trunk : lines)
                hosts.add(new RoadForks.Host(trunk));
            fork = sooner(fork, RoadForks.oneBridge(side, false, null, null, false, hosts, lanes,
                    within(a.center(), b.center(), site(p))));
        }
        if (TIMING && fork != null) System.out.println(
                "FORK-TRUNK " + a.center().x() + "," + a.center().z() + " " + b.center().x() + "," + b.center().z()
                        + " at " + fork.junction().x() + "," + fork.junction().z());
        return fork;
    }

    private List<Hub[]> greater(Hub p, Hub a, Hub b) {
        Hub other = a.key() == p.key() ? b : a;
        var out = new ArrayList<Hub[]>();
        for (Hub q : places.hubs(p.center(), settlements.villageReach)) {
            // Check every direction. Terrain can funnel roads to distant places into the same valley.
            if (q.key() == p.key() || q.key() == other.key()) continue;
            // Rank first. Asking whether a lesser road is wanted can plan a whole rescue route
            // at its far end, even though this road could never fork off it.
            boolean reverse = q.settlement() && q.key() < p.key();
            Hub first = reverse ? q : p, second = reverse ? p : q;
            if (!greaterLink(first, second, a, b)) continue;
            // Test membership lazily in rank order. Nothing below the
            // first viable stem can affect this fork.
            out.add(new Hub[]{first, second});
        }
        out.sort((x, y) -> greaterLink(x[0], x[1], y[0], y[1]) ? -1 : greaterLink(y[0], y[1], x[0], x[1]) ? 1 : 0);
        return out;
    }

    // Keep the trunk intact where a planned feeder already ends on it.
    // Trimming that stretch would strand the feeder.
    private boolean endsOnDropped(Hub crossroads, RoadForks.Line trunk, RoadForks.Fork fork) {
        int from = fork.atHead() ? 0 : fork.keep(), to = fork.atHead() ? fork.keep() : trunk.size() - 1;
        for (Hub q : places.hubs(crossroads.center(), CROSSROADS_REACH)) {
            if (q.kind() == Kind.WAYPOINT || q.key() == crossroads.key()) continue;
            if (q.settlement() ? !wanted(q, crossroads)
                    : distanceSquared(q, crossroads) > (long) settlements.trackReach * settlements.trackReach
                            || nearestSettlement(q) == null || nearestSettlement(q).key() != crossroads.key())
                continue;
            var legs = q.settlement() ? built(q, crossroads) : link(crossroads, q);
            if (legs.isEmpty() || legs.get(0).chain().tail().kind() != Route.End.TEE) continue;
            Point end = legs.get(0).chain().tail().point();
            for (int i = from; i <= to; i++)
                if (trunk.points[i].gridStepsTo(end) <= 3) return true;
        }
        return false;
    }

    // Rank crossroads links first, then trunks, lanes and tracks.
    // Break ties by length and finally by endpoint keys.
    private static boolean greaterLink(Hub a, Hub b, Hub c, Hub d) {
        int x = rank(a, b), y = rank(c, d);
        if (x != y) return x > y;
        long ab = distanceSquared(a, b), cd = distanceSquared(c, d);
        if (ab != cd) return ab > cd;
        return a.key() != c.key() ? a.key() < c.key() : b.key() < d.key();
    }

    private static int rank(Hub a, Hub b) {
        if (a.kind() == Kind.WAYPOINT && b.kind() == Kind.WAYPOINT) return 4;
        if (!a.settlement() || !b.settlement()) return 1;
        return distanceSquared(a, b) >= 640L * 640 ? 3 : 2;
    }

    private final RoadForks.Lanes lanes = new RoadForks.Lanes() {
        @Override
        public boolean tidy() { return RoadConfig.TIDY_JUNCTIONS.get(); }

        @Override
        public boolean raised(Route road, int t) { return survey(road).raised(t); }

        @Override
        public int grade(Route road, int t) { return survey(road).grade(t); }

        @Override
        public int quality(Route road, int t) { return survey(road).quality(t); }

        @Override
        public boolean water(Point p) { return ground.wet(p.x(), p.z()); }
    };

    private RoadForks.Site site(Hub p) {
        var parcels = places.layout(p).parcels();
        return (q, y) -> {
            if (!RoadForks.ground(ground.estimate(q.x(), q.z()), y)) return false;
            for (var parcel : parcels)
                if (!parcel.street() && parcel.intersects(q.x() - 3, q.z() - 3, q.x() + 3, q.z() + 3)
                        && y + 8 >= parcel.bottom() && y - 3 <= parcel.top())
                    return false;
            return true;
        };
    }

    private List<Route> alongside(List<Route> legs, List<Route> ordinary) {
        if (legs.isEmpty() || ordinary.isEmpty()) return legs;
        var lines = new ArrayList<RoadForks.Line>();
        var seen = Collections.newSetFromMap(new java.util.IdentityHashMap<RouteChain, Boolean>());
        for (Route r : ordinary)
            if (seen.add(r.chain())) lines.add(new RoadForks.Line(r.chain()));
        var chain = legs.get(0).chain();
        var line = new RoadForks.Line(chain);
        RoadForks.Site open = (q, y) -> RoadForks.ground(ground.estimate(q.x(), q.z()), y);
        var fork = RoadForks.alongside(line, lines, lanes, open);
        RoadForks.Fork head = null;
        if (oneBridge && crossesWater(line)) {
            // Let a continuation use the bridge at its origin. Stop at the next bridge.
            var here = chain.head().target();
            var own = new ArrayList<RoadForks.Host>();
            var others = new ArrayList<RoadForks.Host>();
            for (var road : lines) {
                boolean from = road.chain.head().target().equals(here) || road.chain.tail().target().equals(here);
                (from ? own : others).add(new RoadForks.Host(road));
            }
            var bank = within(here, chain.tail().target(), open);
            head = RoadForks.oneBridge(line, true, here, chain.tail().target(), false, own, lanes, bank);
            fork = sooner(fork, RoadForks.oneBridge(line, false, null, null, false, others, lanes, bank));
            if (head != null && fork != null && fork.keep() - head.keep() < RoadForks.SHARED) head = null;
        }
        if (fork == null && head == null) return legs;
        return RoadForks.assemble(line, head, fork, Places.mix(seed ^ FORK_SALT ^ legs.get(0).route()));
    }

    /** "yes" when this leg is built, "no" when it never is, null while that is not known yet. */
    String laidMark(Route route) {
        var chain = route.chain();
        if (phantoms.contains(chain)) return "no";
        if (!merging || !plans.containsKey(chain)) return "yes";
        var known = forked.get(chain);
        return known == null ? null : known ? "no" : "yes";
    }

    /** Delay each dump line until the fork decision tells us whether this span survives. */
    public void dumpWhenLaid(Route route, String key, String line) {
        synchronized (waiting) {
            var mark = laidMark(route);
            if (mark != null)
                BridgeDress.dump(key, line + " built=" + mark);
            else
                waiting.computeIfAbsent(route.chain(), c -> new ArrayList<>()).add(new String[]{key, line});
        }
    }

    private void settled(RouteChain plan, boolean isForked) {
        synchronized (waiting) {
            forked.put(plan, isForked);
            var lines = waiting.remove(plan);
            if (lines != null)
                for (String[] l : lines)
                    BridgeDress.dump(l[0], l[1] + " built=" + (isForked ? "no" : "yes"));
        }
    }

    public static void flushDumps() {
        synchronized (WORLDS) {
            for (var network : WORLDS.values())
                synchronized (network.waiting) {
                    network.waiting.forEach((c, lines) -> {
                        for (String[] l : lines)
                            BridgeDress.dump(l[0], l[1] + " built=unknown");
                    });
                    network.waiting.clear();
                }
        }
    }

    // Plan optional roads from the ordinary network. Adding one must never reroute an existing connection.

    private static final int FORGOTTEN_REACH = 384, FORGOTTEN_SHORTEST = 96, FORGOTTEN_ROWS = 48, CLIMB_TRIES = 2;
    private static final long FORGOTTEN_SALT = 0x0f0e6077e5a1eL;

    private void additions(List<Hub> candidates, Point middle, RoadArea area, StyleSink work) {
        if (RoadConfig.SWITCHBACKS.get()) {
            for (Hub v : candidates) {
                if (v.kind() != Kind.VILLAGE) continue;
                for (Hub b : candidates)
                    if (b.settlement() && b.key() != v.key() && settlements.withinMaxReach(v, b)
                            && area.mayContainLink(v.center(), b.center(), merging)) {
                        work.add(Part.CLIMB, v, null, () -> climb(v));
                        break;
                    }
            }
            for (Hub landmark : places.hubs(middle, trackSearchRadius + TILE)) {
                if (landmark.settlement()) continue;
                Hub home = nearestSettlement(landmark);
                if (home != null && area.mayContainLink(landmark.center(), home.center(), merging))
                    work.add(Part.TRACK_CLIMB, landmark, null, () -> climb(home, landmark));
            }
        }
        if (RoadConfig.ONWARD_ROADS.get()) {
            for (Hub w : candidates) {
                if (!w.settlement()) continue;
                for (Hub b : candidates)
                    if (b.settlement() && b.key() != w.key() && settlements.withinMaxReach(w, b)
                            && area.mayContainLink(w.center(), b.center(), merging)) {
                        work.add(Part.ONWARD, w, to -> area.mayContainLink(w.center(), to.center(), merging),
                                () -> onward(w));
                        break;
                    }
            }
            for (Hub landmark : places.hubs(middle, roadSearchRadius + TILE)) {
                if (landmark.settlement()) continue;
                for (Hub b : destinations(landmark))
                    if (area.mayContainLink(landmark.center(), b.center(), merging)) {
                        work.add(Part.DISTANT, landmark, null, () -> distant(landmark));
                        break;
                    }
            }
        }
        double share = RoadConfig.FORGOTTEN_ROADS.get();
        if (share <= 0) return;
        for (Hub ruin : places.ruins(middle, FORGOTTEN_REACH + RouteSearch.wander(FORGOTTEN_REACH) + TILE)) {
            if (roll(seed ^ FORGOTTEN_SALT, ruin.center().x(), ruin.center().z(), 1000) >= share * 1000) continue;
            Hub home = SettlementLinks.nearest(places, ruin, FORGOTTEN_REACH);
            if (home != null && area.mayContainLink(ruin.center(), home.center(), merging))
                work.add(Part.FORGOTTEN, ruin, null, () -> forgotten(ruin, home));
        }
    }

    private List<Route> built(Hub a, Hub b) { return a.key() < b.key() ? link(a, b) : link(b, a); }

    private Planned builtPlan(Hub a, Hub b) { return a.key() < b.key() ? planned(a, b) : planned(b, a); }

    // A search budget or grade failure can merit a switchback. A water crossing needs a different remedy.
    static boolean steep(String refusal) {
        return refusal != null
                && (refusal.equals("grade") || refusal.contains("search budget") || refusal.contains("search limit"));
    }

    private boolean stranded(Hub v) {
        if (ends.getIfPresent(v.key()) != null) return false;
        var near = settlementsNear(v);
        if (merging) {
            if (hasNaturalRoad(v)) return false;
            // The first viable fallback of v itself guarantees an ordinary link.
            // Only if none works do we need to check rescues from more distant sites.
            for (Hub b : fallbacks(v))
                if (!built(v, b).isEmpty()) return false;
        } else {
            if (connected(v, near, true)) return false;
            for (Hub b : near)
                if (linked(v, b) && !built(v, b).isEmpty()) return false;
        }
        for (Hub b : near)
            if (!linked(v, b) && wanted(v, b) && !built(v, b).isEmpty()) return false;
        return true;
    }

    private List<Route> climb(Hub v) {
        return Caches.once(climbs, v.key(), () -> {
            if (edits.cut("climb", v, null) || !stranded(v)) return List.of();
            int tries = 0;
            for (Hub b : settlementsNear(v)) {
                if (!linked(v, b) || !steep(builtPlan(v, b).refusal())) continue;
                var legs = timed("CLIMB", v, b, () -> clear(v,
                        roads -> v.key() < b.key() ? planner.climb(v, b, roads) : planner.climb(b, v, roads)));
                if (!legs.isEmpty() || ++tries >= CLIMB_TRIES) return remember(legs, "climb", v, null, null);
            }
            return List.of();
        });
    }

    private List<Route> climb(Hub home, Hub landmark) {
        return Caches.once(climbs, landmark.key(),
                () -> !edits.cut("climb", landmark, null) && steep(planned(home, landmark).refusal())
                        ? remember(
                                timed("CLIMB", home, landmark,
                                        () -> clear(landmark, roads -> planner.climb(home, landmark, roads))),
                                "climb", landmark, null, null)
                        : List.of());
    }

    /**
     * A ruin track stops at the first ordinary road on its way to the nearest settlement.
     * Discard very short stubs.
     */
    private List<Route> forgotten(Hub ruin, Hub home) {
        return Caches.once(forgotten, ruin.key(), () -> {
            if (edits.cut("forgotten", ruin, null)
                    || distanceSquared(ruin, home) < (long) FORGOTTEN_SHORTEST * FORGOTTEN_SHORTEST)
                return List.of();
            var roads = new ArrayList<Route>();
            for (Hub b : settlementsNear(home))
                if (linked(home, b) && corridorsMeet(ruin.center(), home.center(), home.center(), b.center()))
                    roads.addAll(laid(home, b));
            var legs = timed("FORGOTTEN", ruin, home, () -> clear(ruin, more -> {
                var all = new ArrayList<Route>(roads);
                for (Route r : more)
                    if (!all.contains(r)) all.add(r);
                return planner.forgotten(ruin, home, all);
            }));
            int rows = 0;
            for (Route r : legs)
                rows += r.length();
            return rows < FORGOTTEN_ROWS ? List.<Route>of() : remember(legs, "forgotten", ruin, null, null);
        });
    }

    // Give a stranded village or a crossroads with only one exit a second chance to reach the network.

    // Limit both the distance and the number of targets so a tile
    // can reject unrelated connections before starting a search.
    private static final int ONWARD_CLIMB = 560;
    private static final int ONWARD_TRIES = 2, ONWARD_SHORTEST = 64, ONWARD_LOOK = 48;
    // Reject turns of less than 70 degrees from the existing road. Compare the cosine directly.
    private static final double ONWARD_TURN = 0.342;

    /**
     * Compare both untrimmed plans before merging two continuations. Asking for the finished road at the other
     * end could recurse back here.
     */
    private List<Route> onward(Hub w) {
        if (!merging) return onwardPlan(w);
        return Caches.once(onwardsBuilt, w.key(), () -> {
            var legs = onwardPlan(w);
            if (legs.isEmpty()) return legs;
            var chain = legs.get(0).chain();
            Hub toward = null;
            for (Hub h : places.hubs(chain.tail().target(), 1))
                if (h.settlement() && h.center().equals(chain.tail().target())) toward = h;
            if (toward == null || toward.key() == w.key()) return legs;
            var theirs = onwardPlan(toward);
            if (theirs.isEmpty()) return legs;
            var stem = theirs.get(0).chain();
            RoadForks.WHY.remove();
            var fork = RoadForks.branch(new RoadForks.Line(chain), false, toward.center(), w.center(),
                    new RoadForks.Line(stem),
                    stem.tail().target(), lanes, site(toward), false);
            if (TIMING) System.out.println((fork == null ? "NOFORK-ONWARD " : "FORK-ONWARD ") + w.center().x() + ","
                    + w.center().z() + " "
                    + toward.center().x() + "," + toward.center().z() + (fork == null ? " " + RoadForks.WHY.get()
                            : " tail " + fork.junction().x() + "," + fork.junction().z()));
            if (fork == null) return legs;
            return remember(
                    RoadForks.assemble(new RoadForks.Line(chain), null, fork, Places.mix(seed ^ FORK_SALT ^ w.key())),
                    "onward", w, null, null);
        });
    }

    private List<Route> onwardPlan(Hub w) {
        return Caches.once(onwards, w.key(), () -> remember(onwardRoad(w), "onward", w, null, null));
    }

    private List<Route> onwardRoad(Hub w) {
        if (edits.cut("onward", w, null)) return List.of();
        var heading = heading(w);
        // Try ordinary connections first.
        // Reserve one switchback attempt for the nearest destination blocked by slope.
        Hub steepest = null;
        for (Hub b : heading.places()) {
            if (wanted(w, b)) {
                var plan = builtPlan(w, b);
                if (plan.legs().isEmpty() && steep(plan.refusal()) && steepest == null && !yields(w, b)) steepest = b;
                continue;
            }
            if (yields(w, b)) continue;
            var tried = attempt(w, b, heading.own(), false);
            if (!tried.legs().isEmpty()) return tried.legs();
            if (tried.steep() && steepest == null && climbable(w, b)) steepest = b;
        }
        return steepest == null ? List.of() : attempt(w, steepest, heading.own(), true).legs();
    }

    // Decide the candidate order before planning any routes so a tile can skip candidates that can't reach it.
    private record Heading(List<Route> own, List<Hub> places) {}

    // heading() can include a natural neighbour only on a short climb
    // from a crossroads. All other natural neighbours are already wanted.
    private boolean through(Hub site) {
        var arms = ends.getIfPresent(site.key());
        return arms != null && (site.kind() != Kind.WAYPOINT || arms.multiple);
    }

    private boolean mayHeadFor(Hub site, Predicate<Hub> within) {
        if (through(site)) return false;
        for (Hub b : settlementsNear(site))
            if (within.test(b) && (site.kind() == Kind.WAYPOINT && climbable(site, b) || !linked(site, b))) return true;
        return false;
    }

    private Heading heading(Hub w) {
        return Caches.once(headings, w.key(), () -> {
            if (through(w)) return new Heading(List.of(), List.of());
            var near = settlementsNear(w);
            var arms = arms(w, near, deadEndArms(w));
            if (!deadEnd(w, arms)) return new Heading(List.of(), List.of());
            // Only an actual dead end needs the forked road as well as its plan. Counting
            // approaches must not plan every possible fork at the far end of each road.
            if (merging && arms.ordinary() != null)
                for (Route r : laid(w, arms.ordinary()))
                    if (!arms.own().contains(r)) arms.own().add(r);
            Point away = w.kind() == Kind.WAYPOINT ? ahead(arms.own(), w) : null;
            var places = new ArrayList<Hub>();
            int fresh = 0;
            for (Hub b : near) {
                if (distanceSquared(w, b) > settlements.reachSquared(w, b) || fresh >= ONWARD_TRIES) break;
                if (arms.partners().contains(b) || away != null && turn(w.center(), away, b.center()) > ONWARD_TURN)
                    continue;
                if (wanted(w, b)) {
                    if (w.kind() == Kind.WAYPOINT && climbable(w, b)) places.add(b);
                    continue;
                }
                places.add(b);
                fresh++;
            }
            return new Heading(List.copyOf(arms.own()), List.copyOf(places));
        });
    }

    private static boolean climbable(Hub a, Hub b) {
        return distanceSquared(a, b) <= (long) ONWARD_CLIMB * ONWARD_CLIMB;
    }

    private record Arms(List<Route> own, List<Hub> partners, Hub ordinary) {}

    // Stop once {@code enough} connections disprove a dead end. Try natural neighbours first because testing a
    // rescue can plan the other settlement's roads.
    private Arms arms(Hub w, List<Hub> near, int enough) {
        var own = new ArrayList<Route>();
        var partners = new ArrayList<Hub>();
        for (int pass = 0; pass < 2; pass++)
            for (Hub b : pass == 0 ? waypointsFirst(near) : near) {
                if (partners.size() >= enough) return new Arms(own, partners, null);
                if (pass == 0 ? !linked(w, b) : linked(w, b) || !wanted(w, b)) continue;
                var legs = built(w, b);
                if (!legs.isEmpty() && endsAt(legs, w)) {
                    own.addAll(legs);
                    partners.add(b);
                }
            }
        if (!partners.isEmpty()) return new Arms(own, partners, partners.get(0));
        if (w.kind() == Kind.WAYPOINT && RoadConfig.SWITCHBACKS.get())
            for (Hub v : near) {
                if (v.kind() != Kind.VILLAGE) continue;
                var legs = climb(v);
                if (!legs.isEmpty() && endsAt(legs, w)) {
                    own.addAll(legs);
                    partners.add(v);
                }
            }
        return new Arms(own, partners, null);
    }

    private static int deadEndArms(Hub w) { return w.kind() == Kind.WAYPOINT ? 2 : 1; }

    // A crossroads needs exactly one exit to qualify. A village must have none, even after trying a climb.
    private boolean deadEnd(Hub w, Arms arms) {
        if (w.kind() == Kind.WAYPOINT) return arms.partners().size() == 1;
        return arms.partners().isEmpty() && stranded(w) && !(RoadConfig.SWITCHBACKS.get() && !climb(w).isEmpty());
    }

    // If two dead ends could connect to each other, let the lower key try. Inspect only existing connections so
    // this decision stays local.
    private boolean yields(Hub w, Hub b) {
        return b.key() < w.key() && !through(b) && deadEnd(b, arms(b, settlementsNear(b), deadEndArms(b)));
    }

    /** Try another settlement after both the normal track and its switchback fail. */
    private List<Route> distant(Hub landmark) {
        return Caches.once(distant, landmark.key(),
                () -> remember(distantTrack(landmark), "distant", landmark, null, null));
    }

    private List<Route> distantTrack(Hub landmark) {
        if (edits.cut("distant", landmark, null)) return List.of();
        Hub home = nearestSettlement(landmark);
        if (home != null && (!link(home, landmark).isEmpty()
                || RoadConfig.SWITCHBACKS.get() && !climb(home, landmark).isEmpty()))
            return List.of();
        Hub steepest = null;
        for (Hub b : destinations(landmark)) {
            if (b == home) continue;
            var tried = attempt(landmark, b, List.of(), false);
            if (!tried.legs().isEmpty()) return tried.legs();
            if (tried.steep() && steepest == null && climbable(landmark, b)) steepest = b;
        }
        return steepest == null ? List.of() : attempt(landmark, steepest, List.of(), true).legs();
    }

    private List<Hub> destinations(Hub landmark) {
        var near = new ArrayList<Hub>();
        for (Hub b : places.hubs(landmark.center(), settlements.villageReach))
            if (b.settlement()) near.add(b);
        near.sort(Comparator.comparingLong((Hub b) -> distanceSquared(landmark, b)).thenComparingLong(Hub::key));
        return near.size() > ONWARD_TRIES ? List.copyOf(near.subList(0, ONWARD_TRIES)) : near;
    }

    private record Attempt(List<Route> legs, boolean steep) {}

    /** Stop at the first ordinary road. Joining the road we started on would leave the same dead end. */
    private Attempt attempt(Hub from, Hub toward, List<Route> own, boolean climb) {
        if (climb && !RoadConfig.SWITCHBACKS.get()) return new Attempt(List.of(), false);
        var meet = new ArrayList<Route>();
        Point a = from.center(), b = toward.center();
        for (Route r : ordinaryNear(Math.min(a.x(), b.x()), Math.min(a.z(), b.z()), Math.max(a.x(), b.x()),
                Math.max(a.z(), b.z())))
            if (!own.contains(r)) meet.add(r);
        var legs = timed("ONWARD", from, toward, () -> clear(from, roads -> {
            var all = new ArrayList<Route>(meet);
            for (Route r : roads)
                if (!all.contains(r)) all.add(r);
            return planner.onward(from, toward, all, climb);
        }));
        if (legs.isEmpty()) return new Attempt(legs, steep(RoutePlanner.lastRefusal()));
        int rows = 0;
        for (Route r : legs)
            rows += r.length();
        if (rows < ONWARD_SHORTEST) return dropped(from, "stub of " + rows);
        var tail = legs.get(0).chain().tail();
        if (tail.kind() == Route.End.TEE)
            for (Route r : own)
                if (r.contains(r.along(tail.point())) && r.passes(tail.point(), r.width() + 4))
                    return dropped(from, "back onto its own road");
        return new Attempt(legs, false);
    }

    private static Attempt dropped(Hub from, String why) {
        if (TIMING) System.out.println("ONWARD-DROPPED " + from.center().x() + "," + from.center().z() + " " + why);
        return new Attempt(List.of(), false);
    }

    private static boolean endsAt(List<Route> legs, Hub place) {
        var chain = legs.get(0).chain();
        return chain.head().kind() != Route.End.TEE && chain.head().target().equals(place.center())
                || chain.tail().kind() != Route.End.TEE && chain.tail().target().equals(place.center());
    }

    private static Point ahead(List<Route> own, Hub place) {
        for (Route r : own) {
            if (r.first().kind() != Route.End.TEE && r.first().target().equals(place.center()))
                return r.point(Math.min(r.start() + ONWARD_LOOK, r.end()), 0);
            if (r.last().kind() != Route.End.TEE && r.last().target().equals(place.center()))
                return r.point(Math.max(r.end() - ONWARD_LOOK, r.start()), 0);
        }
        return null;
    }

    // The cosine of the angle at {@code at} between the ways to two points.
    private static double turn(Point at, Point a, Point b) {
        double ax = a.x() - at.x(), az = a.z() - at.z(), bx = b.x() - at.x(), bz = b.z() - at.z();
        double n = Math.sqrt((ax * ax + az * az) * (bx * bx + bz * bz));
        return n == 0 ? 1 : (ax * bx + az * bz) / n;
    }

    /** Replan a crossing as a junction. If we can't join the host road, reject the new route. */
    private List<Route> clear(Hub place, Function<List<Route>, List<Route>> plan) {
        var legs = plan.apply(List.of());
        if (legs.isEmpty()) return legs;
        var roads = ordinaryNear(legs);
        if (merging) legs = alongside(legs, roads);
        var crossed = crossed(legs, roads);
        if (crossed.isEmpty()) return legs;
        if (!legs.get(0).chain().head().target().equals(place.center())) return refuse("crosses a road");
        legs = plan.apply(crossed);
        if (merging) legs = alongside(legs, roads);
        return legs.isEmpty() || !crossed(legs, roads).isEmpty() ? refuse("crosses a road") : legs;
    }

    private static List<Route> refuse(String why) {
        RoutePlanner.setRefusal(why);
        return List.of();
    }

    /** Use the same endpoint order as {@link #routesFor} to reuse the planned links along this path. */
    private List<Route> ordinaryNear(List<Route> legs) {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (Route leg : legs) {
            minX = Math.min(minX, leg.minX());
            minZ = Math.min(minZ, leg.minZ());
            maxX = Math.max(maxX, leg.maxX());
            maxZ = Math.max(maxZ, leg.maxZ());
        }
        return ordinaryNear(minX, minZ, maxX, maxZ);
    }

    // Check the ordinary roads first, before choosing where an extra road should join them.
    private List<Route> ordinaryNear(int minX, int minZ, int maxX, int maxZ) {
        var area = new RoadArea(minX - 8, minZ - 8, maxX + 8, maxZ + 8);
        var middle = new Point(area.centerX(), area.centerZ());
        int radius = area.radius();
        var found = new LinkedHashSet<Route>();
        var candidates = places.hubs(middle, roadSearchRadius + radius);
        ordinaryPairs(area, candidates, middle, radius, (start, end) -> {
            if (end.settlement() && !wanted(start, end)) return;
            found.addAll(roadNear(start, end, middle.x(), middle.z(), radius));
        });

        for (PlanEdits.Edit edit : edits.of(PlanEdits.Type.ROAD)) {
            Hub a = places.at(edit.at());
            Hub b = places.at(edit.to());
            if (a != null && b != null && area.mayContainEdit(a.center(), b.center())) {
                found.addAll(forcedRoad(a, b));
            }
        }
        var near = new ArrayList<Route>();
        for (Route route : found) {
            if (route.near(middle.x(), middle.z(), radius)) near.add(route);
        }
        return near;
    }

    /** Ignore expected contacts at crossroads, street exits and existing T-junctions. */
    private static List<Route> crossed(List<Route> legs, List<Route> roads) {
        var chain = legs.get(0).chain();
        var hit = new ArrayList<Route>();
        for (Route leg : chain.legsInOrder()) {
            var hosts = leg.nearby(roads, Route.Tier.TRUNK.width + 1);
            if (hosts.isEmpty()) continue;
            for (int t = leg.start(); t <= leg.end(); t++) {
                Point p = leg.point(t, 0);
                if (meeting(chain.head(), p) || meeting(chain.tail(), p)) continue;
                for (Route r : hosts) {
                    int reach = (r.width() + leg.width()) / 2 + 1;
                    if (!hit.contains(r) && r.near(p.x(), p.z(), reach) && r.contains(r.along(p)) && r.passes(p, reach))
                        hit.add(r);
                }
            }
        }
        return hit;
    }

    private static boolean meeting(Route.Terminal end, Point p) {
        int reach = switch (end.kind()) {
            case WAYPOINT -> 48;
            case VILLAGE, PIXIES -> 24;
            case TEE -> 12;
            default -> -1;
        };
        return p.gridStepsTo(end.point()) <= reach;
    }

    private static boolean corridorsMeet(Point a, Point b, Point c, Point d) {
        int m = RouteSearch.wander(Math.sqrt(Places.distance2(a, b)))
                + RouteSearch.wander(Math.sqrt(Places.distance2(c, d)));
        return Math.max(a.x(), b.x()) + m >= Math.min(c.x(), d.x())
                && Math.min(a.x(), b.x()) - m <= Math.max(c.x(), d.x())
                && Math.max(a.z(), b.z()) + m >= Math.min(c.z(), d.z())
                && Math.min(a.z(), b.z()) - m <= Math.max(c.z(), d.z());
    }

    private void edited(RoadArea area, List<Supplier<List<Route>>> work) {
        if (edits.isEmpty()) return;
        for (PlanEdits.Edit edit : edits.of(PlanEdits.Type.ROAD)) {
            Hub a = places.at(edit.at());
            Hub b = places.at(edit.to());
            if (a != null && b != null && area.mayContainEdit(a.center(), b.center())) {
                work.add(() -> forcedRoad(a, b));
            }
        }
        for (PlanEdits.Edit edit : edits.of(PlanEdits.Type.BRANCH)) {
            Hub from = places.at(edit.at());
            Hub toward = places.at(edit.road().a());
            if (from == null || toward == null) continue;
            // The branch can join anywhere along the target road. Check both ends.
            Point far = edit.road().b() != null ? edit.road().b() : toward.center();
            if (area.mayContainLink(from.center(), toward.center(), merging)
                    || area.mayContainLink(from.center(), far, merging)) {
                work.add(() -> branch(edit));
            }
        }
        for (PlanEdits.Edit edit : edits.of(PlanEdits.Type.PATH)) {
            if (area.mayContainPath(edit)) work.add(() -> path(edit));
        }
    }

    /**
     * When only one end lies on an existing road, plan toward it. The first contact then gives us the junction.
     */
    public List<Route> path(PlanEdits.Edit e) {
        return Caches.once(paths, e.text(), () -> {
            boolean swap = e.atRoad() && !e.toRoad();
            Point p = swap ? e.to() : e.at(), q = swap ? e.at() : e.to();
            boolean teeP = swap ? e.toRoad() : e.atRoad(), teeQ = swap ? e.atRoad() : e.toRoad();
            Hub from = pathEnd(p), toward = pathEnd(q);
            var legs = timed("PATH", from, toward, () -> through(e, from, toward, teeP, teeQ, swap));
            if (legs.isEmpty()) {
                String why = RoutePlanner.lastRefusal();
                pathRefusals.put(e.text(), why == null ? "layout" : why);
            }
            return remember(legs, "path", from, toward, e);
        });
    }

    // A control point is a real ground position. Validate all legs before publishing any of them.
    private List<Route> through(PlanEdits.Edit e, Hub from, Hub to, boolean teeP, boolean teeQ, boolean swap) {
        int[] budget = {PATH_CROSSINGS};
        int n = e.via().size();
        if (n == 0) {
            var parts = pathPart(from, to, teeP, teeQ, e.tier(), budget, e.road(), RoutePlanner.UNKNOWN,
                    RoutePlanner.UNKNOWN);
            if (!merging || !lanes.tidy() || parts.isEmpty() || e.road() != null) return parts;
            // Only remove implicit connectors between two splits. Explicit control points win.
            var skipped = new java.util.HashSet<RouteChain>();
            RouteChain previous = null;
            for (Route part : parts) {
                var chain = part.chain();
                if (chain == previous) continue;
                previous = chain;
                if (chain.length() <= 112 && chain.head().kind() == Route.End.TEE
                        && chain.tail().kind() == Route.End.TEE
                        && RoadForks.redundant(chain, ordinaryNear(chain.legsInOrder())))
                    skipped.add(chain);
            }
            if (skipped.isEmpty()) return parts;
            var kept = parts.stream().filter(r -> !skipped.contains(r.chain())).toList();
            return kept.isEmpty() ? refuse("exists") : kept;
        }
        var result = new ArrayList<Route>();
        for (int i = 0; i <= n; i++) {
            Hub next = i == n ? to : Places.node(seed ^ 0x6374726cL, e.via().get(swap ? n - 1 - i : i));
            var legs = pathPart(from, next, i == 0 && teeP, i == n && teeQ, e.tier(), budget, e.road(),
                    RoutePlanner.UNKNOWN, RoutePlanner.UNKNOWN);
            if (legs.isEmpty()) return List.of();
            result.addAll(legs);
            from = next;
        }
        return result;
    }

    // Count junctions across both halves of a path. A depth cap rejects a string of crossings
    // too early on long roads, yet allows exponentially more searches when the splits are balanced.
    private static final int PATH_CROSSINGS = 16;

    // Split at the first crossing. If the paths overlap, reuse the existing stretch between the entry and exit
    // instead of laying a second surface.
    private List<Route> pathPart(Hub from, Hub toward, boolean teeFrom, boolean teeTo, Route.Tier tier, int[] remaining,
            PlanEdits.RoadRef replacing, int yFrom, int yTo) {
        var legs = planner.path(from, toward, teeFrom, teeTo, tier, yFrom, yTo);
        if (legs.isEmpty()) return legs;
        var roads = ordinaryNear(legs);
        // During a preview check the previous link is still present. It cannot be its own crossing.
        if (replacing != null && origins != null) {
            roads = new ArrayList<>(roads);
            roads.removeIf(r -> {
                var o = origin(r);
                return o != null && replacing.names(o.line(), o.a().center(), o.b() == null ? null : o.b().center());
            });
        }
        var cross = crossing(legs, roads, from.center(), toward.center());
        if (cross == null) return legs;
        if (cross.length == 0) return refuse("water at junction");
        if (remaining[0]-- <= 0) return refuse("crosses a road");
        if (TIMING) System.out.println("PATH-CROSS " + cross[0].point().x() + "," + cross[0].point().z() + " to "
                + cross[1].point().x() + "," + cross[1].point().z());
        long near2 = (long) PATH_END_REACH * PATH_END_REACH * 9;
        boolean nearStart = Places.distance2(cross[0].point(), from.center()) <= near2,
                nearEnd = Places.distance2(cross[1].point(), toward.center()) <= near2;
        var first = pathPart(from, Places.node(seed ^ 0x63726f73L, cross[0].point()), teeFrom, true, tier, remaining,
                replacing, yFrom, cross[0].grade());
        if (first.isEmpty() && nearStart && nearEnd) return refuse("exists");
        if (first.isEmpty()) return first;
        if (nearEnd) return first;
        var rest = pathPart(Places.node(seed ^ 0x6c656176L, cross[1].point()), toward, true, teeTo, tier, remaining,
                replacing, cross[1].grade(), yTo);
        if (rest.isEmpty()) return rest;
        var all = new ArrayList<Route>(first);
        all.addAll(rest);
        return all;
    }

    private static final int PATH_END_REACH = 32;

    /**
     * Return null for no crossing, an empty array for an unsafe junction, or the entry and exit. A direct
     * crossing uses the same point twice. On a bridge both junctions must be dry.
     */
    private BridgeSharing.Join[] crossing(List<Route> legs, List<Route> roads, Point start, Point end) {
        if (roads.isEmpty()) return null;
        long reach2 = (long) PATH_END_REACH * PATH_END_REACH;
        int width = legs.get(0).width();
        RouteChain met = null;
        Route entry = null, exit = null;
        Point last = start, in = null, out = null;
        int gap = 0;
        // Scan in travel order, including the repeated row at a bend. A leg with
        // no hosts still contributes to the gap if we have already met a road.
        travel: for (Route leg : legs.get(0).chain().legsInOrder()) {
            Point low = leg.point(leg.start(), 0), high = leg.point(leg.end(), 0);
            boolean forward = Places.distance2(low, last) <= Places.distance2(high, last);
            last = forward ? high : low;
            var hosts = leg.nearby(roads, Route.Tier.TRUNK.width + 1);
            if (hosts.isEmpty()) {
                if (met != null && (gap += leg.length()) > 8) break;
                continue;
            }
            for (int i = 0; i < leg.length(); i++) {
                Point p = leg.point(forward ? leg.start() + i : leg.end() - i, 0);
                if (met == null && (Places.distance2(p, start) <= reach2 || Places.distance2(p, end) <= reach2))
                    continue;
                Route on = null;
                for (Route r : hosts) {
                    if (met != null && r.chain() != met) continue;
                    int reach = (r.width() + width) / 2 + 1;
                    if (r.near(p.x(), p.z(), reach) && r.contains(r.along(p)) && r.passes(p, reach)) {
                        on = r;
                        break;
                    }
                }
                if (on == null) {
                    if (met != null && ++gap > 8) break travel;
                    continue;
                }
                gap = 0;
                exit = on;
                out = on.point(on.along(p), 0);
                if (met == null) {
                    met = on.chain();
                    entry = on;
                    in = out;
                }
            }
        }
        if (met == null) {
            var hit = BridgeSharing.conflict(this, legs, roads);
            if (hit == null) return null;
            entry = exit = hit.road();
            in = out = hit.at();
        }
        var first = BridgeSharing.landing(this, entry, in, start);
        var second = BridgeSharing.landing(this, exit, out, end);
        return first == null || second == null ? new BridgeSharing.Join[0] : new BridgeSharing.Join[]{first, second};
    }

    private Hub pathEnd(Point p) {
        Hub h = places.at(p);
        return h != null ? h : Places.node(seed ^ 0x70617468L, p);
    }

    // Reuse validated paths for additions. Removing a path can change the contents of a tile, so let affected
    // tiles go through normal planning.
    public record PathChange(Map<PlanEdits.Edit, List<Route>> added, Set<PlanEdits.Edit> removed) {}

    public PathChange pathChange(PlanEdits before) {
        if (!edits.suppressed().equals(before.suppressed())) return null;
        var previous = new HashSet<>(before.of(PlanEdits.Type.PATH));
        var added = new java.util.LinkedHashMap<PlanEdits.Edit, List<Route>>();
        for (var e : edits.of(PlanEdits.Type.PATH)) {
            if (previous.remove(e)) continue;
            if (e.road() != null) return null;
            var legs = paths.getIfPresent(e.text());
            if (legs == null) return null;
            added.put(e, legs);
        }
        for (var e : previous)
            if (e.road() != null) return null;
        return new PathChange(added, previous);
    }

    // Keep the same path gate, negative-coordinate rounding, margin, duplicate
    // handling and tie order as routesFor. Never run a search on the UI thread.
    public List<Route> updatePaths(PathChange change, int tileX, int tileZ, List<Route> before) {
        if (!change.removed().isEmpty())
            for (Route r : before) {
                var o = origin(r);
                if (o == null || o.edit() != null && change.removed().contains(o.edit())) return null;
            }
        RoadArea area = RoadArea.tile(tileX, tileZ);
        int x = area.centerX(), z = area.centerZ(), margin = RoadArea.TILE_RADIUS;
        Set<Route> next = null;
        for (var entry : change.added().entrySet()) {
            if (!area.mayContainPath(entry.getKey())) continue;
            for (Route leg : entry.getValue())
                if (leg.near(x, z, margin)) {
                    if (next == null) next = new HashSet<>(before);
                    if (!next.add(leg)) return null;
                }
        }
        return next == null ? before : sortedNear(next, x, z, margin);
    }

    /** Null means the path has no cached result. False means the planner tried and rejected it. */
    public Boolean pathLaid(PlanEdits.Edit e) {
        var legs = paths.getIfPresent(e.text());
        return legs == null ? null : !legs.isEmpty();
    }

    public String pathRefusal(PlanEdits.Edit e) { return pathRefusals.getIfPresent(e.text()); }

    // Only for two confirmed settlements on a still incomplete map. Check the
    // actual link (including rescues and refusals) without laying unrelated forks.
    public boolean existingLink(Hub a, Hub b) {
        if (!previewRoads()) return false;
        if (a.settlement() && b.settlement()) {
            if (!settlements.withinMaxReach(a, b) || edits.cut("link", a, b)) return false;
            if (linked(a, b) || edits.forced(a, b)) return !built(a, b).isEmpty();
            if (!fallbacks(a).contains(b) && !fallbacks(b).contains(a)) return false;
            return !built(a, b).isEmpty() && (rescuedBy(a, b) || rescuedBy(b, a));
        }
        Hub home = a.settlement() ? a : b, landmark = home == a ? b : a;
        return home.equals(nearestSettlement(landmark)) && !link(home, landmark).isEmpty();
    }

    public List<Route> firstConnection(PlanEdits.Edit edit) {
        Hub a = places.at(edit.at()), b = places.at(edit.to());
        if (a == null || b == null || !edits.forced(a, b)) return List.of();
        return forcedRoad(a, b);
    }

    // Idle workers may prepare independent village exits.
    // Leave fork selection and publication to the tile that owns the result.
    public Runnable forkProbes(PlanEdits.Edit edit, BooleanSupplier active) {
        var next = new java.util.concurrent.atomic.AtomicInteger();
        var links = com.google.common.base.Suppliers.memoize(() -> {
            var stems = new ArrayList<Hub[]>();
            Hub a = places.at(edit.at()), b = places.at(edit.to());
            if (a != null && b != null && a.settlement() && b.settlement() && edits.forced(a, b)) {
                if (a.key() > b.key()) {
                    Hub t = a;
                    a = b;
                    b = t;
                }
                var left = greater(a, a, b);
                var right = greater(b, a, b);
                for (int i = 0; i < Math.max(left.size(), right.size()); i++) {
                    if (i < left.size()) stems.add(left.get(i));
                    if (i < right.size()) stems.add(right.get(i));
                }
            }
            return stems;
        });
        return () -> {
            if (!active.getAsBoolean() || !merging || !previewRoads()) return;
            var stems = links.get();
            while (active.getAsBoolean()) {
                int i = next.getAndIncrement();
                if (i >= stems.size()) return;
                var stem = stems.get(i);
                Hub a = stem[0], b = stem[1];
                if (b.settlement() && wanted(a, b) && active.getAsBoolean()) link(a, b);
            }
        };
    }

    // road() checks the lower key first. The opposite fork depends only
    // on untrimmed plans, so an available worker can start there. The
    // decision for two overlapping forks still belongs to road().
    public void otherFork(PlanEdits.Edit edit) {
        if (!merging || !previewRoads()) return;
        Hub a = places.at(edit.at()), b = places.at(edit.to());
        if (a == null || b == null || !a.settlement() || !b.settlement() || !edits.forced(a, b)) return;
        if (a.key() < b.key())
            forkAt(b, a, b);
        else
            forkAt(a, b, a);
    }

    public static boolean visibleConnection(PlanEdits.Edit edit, Route route, int tileX, int tileZ) {
        RoadArea tile = RoadArea.tile(tileX, tileZ);
        return tile.mayContainEdit(edit.at(), edit.to())
                && route.near(tile.centerX(), tile.centerZ(), RoadArea.TILE_RADIUS);
    }

    // Start a landmark track at its settlement even if the landmark has the lower key.
    private List<Route> forcedRoad(Hub a, Hub b) {
        if (merging && (a.settlement() || b.settlement())) return laid(a, b);
        if (!a.settlement() && b.settlement()) return link(b, a);
        return a.settlement() && b.settlement() && b.key() < a.key() ? link(b, a) : link(a, b);
    }

    private List<Route> branch(PlanEdits.Edit e) {
        return Caches.once(branches, e.text(), () -> {
            Hub from = places.at(e.at());
            var ref = e.road();
            Hub a = places.at(ref.a()), b = ref.b() == null ? null : places.at(ref.b());
            if (from == null || a == null || ref.b() != null && b == null) return List.of();
            var road = roadOf(ref.line(), a, b);
            if (road.isEmpty()) {
                branchRefusals.put(e.text(), "road");
                return List.of();
            }
            Hub toward = b != null && distanceSquared(from, b) < distanceSquared(from, a) ? b : a;
            var legs = timed("BRANCH", from, toward, () -> clear(from, more -> {
                var all = new ArrayList<Route>(road);
                for (Route r : more)
                    if (!all.contains(r)) all.add(r);
                return planner.onward(from, toward, all, false);
            }));
            if (legs.isEmpty()) {
                String why = RoutePlanner.lastRefusal();
                branchRefusals.put(e.text(), why == null ? "layout" : why);
            }
            return remember(legs, "branch", from, null, e);
        });
    }

    List<Route> roadOf(String line, Hub a, Hub b) {
        return switch (line) {
            case "link" -> b == null ? List.of() : forcedRoad(a, b);
            case "climb" -> a.kind() == Kind.VILLAGE ? climb(a) : climbToLandmark(a);
            case "forgotten" -> {
                Hub home = SettlementLinks.nearest(places, a, FORGOTTEN_REACH);
                yield home == null ? List.of() : forgotten(a, home);
            }
            case "onward" -> onward(a);
            case "distant" -> distant(a);
            default -> List.of();
        };
    }

    private List<Route> climbToLandmark(Hub landmark) {
        Hub home = nearestSettlement(landmark);
        return home == null ? List.of() : climb(home, landmark);
    }

    private List<Route> remember(List<Route> legs, String line, Hub a, Hub b, PlanEdits.Edit edit) {
        var current = origins;
        if (current != null && !legs.isEmpty()) {
            var origin = new Origin(line, a, b, edit);
            for (Route r : legs)
                current.put(r, origin);
        }
        return legs;
    }

    public Origin origin(Route route) {
        var current = origins;
        return current == null ? null : current.get(route);
    }

    /** Null means either success or no cached decision. An explicit cut counts as a refusal. */
    public String refusal(Hub a, Hub b) {
        if (edits.cut("link", a, b) || edits.cut("link", b, a)) return REMOVED.refusal();
        // A road the player added may be planned from either end.
        var plan = links.getIfPresent(new Link(a.key(), b.key()));
        if (plan == null) plan = links.getIfPresent(new Link(b.key(), a.key()));
        return plan == null ? null : plan.refusal();
    }

    /** Null means no cached decision. False means the branch was rejected. */
    public Boolean branchLaid(PlanEdits.Edit e) {
        var legs = branches.getIfPresent(e.text());
        return legs == null ? null : !legs.isEmpty();
    }

    public String branchRefusal(PlanEdits.Edit e) { return branchRefusals.getIfPresent(e.text()); }

    public List<Hub> neighbours(Hub a) { return settlementsNear(a); }

    private static List<Route> timed(String what, Hub a, Hub b, Supplier<List<Route>> plan) {
        long started = System.nanoTime();
        RoutePlanner.setRefusal("layout");
        List<Route> legs;
        try {
            legs = plan.get();
        } catch (CancellationException e) {
            throw e;
        } catch (RuntimeException | LinkageError e) {
            RoadLog.failed("The road from " + a.center().x() + ", " + a.center().z() + " to " + b.center().x() + ", "
                    + b.center().z(), e);
            legs = List.of();
        }
        if (TIMING) System.out.println(
                what + " " + a.center().x() + "," + a.center().z() + " " + b.center().x() + "," + b.center().z()
                        + " " + (System.nanoTime() - started) / 1000000 + " ms " + legs.size() + " legs"
                        + (legs.isEmpty() ? " " + RoutePlanner.lastRefusal() : ""));
        return legs;
    }
}
