package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.MapMaker;
import dev.fourwinds.roads.Places.Hub;
import dev.fourwinds.roads.Places.Kind;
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

/**
 * The roads of one world. Each of its {@link Places} is joined only to its natural neighbours: two places are linked
 * when no third place lies closer to both of them. Nothing here reads a generated chunk, so every chunk sees the same
 * network whatever order the world is explored in.
 */
final class RoadNetwork {
    static final int TILE=256;
    private static final int MAX_LINK=900, TRACK_LINK=560;
    // How far a link reaches. A sparser network has fewer crossroads to carry its roads, so two villages reach further
    // to meet each other: 900 blocks with every crossroads ({@link RoadConfig#CROSSROADS_SHARE} 100), up to 1500 with
    // none; tracks to landmarks 560 up to 860. A link with a crossroads at either end keeps 900: the long links cost
    // the most to plan, and the crossroads that are left are close enough to their neighbours.
    private final int maxLink, trackLink, reach;
    private static final Map<ServerLevel,RoadNetwork> WORLDS=new WeakHashMap<>();
    private static final boolean TIMING=Boolean.getBoolean("fourwinds.timeLinks");

    final long seed;
    // How many more links than the natural neighbours' the world wants, 0 to 100 ({@link RoadConfig#EXTRA_LINKS}).
    private final int extraLinks;
    // Percent of the crossroads grid's rows and columns whose trunk roads are imperial ({@link RoadConfig#IMPERIAL_SHARE}).
    final int imperialShare;
    final GroundSurvey ground;
    final Places places;
    final boolean tfc;
    // Frozen in this world’s settings at creation. Upgraded worlds keep the original network.
    private final boolean merging;
    // False in a world without open country: a superflat or debug world, or a sky-block void.
    private final boolean open;
    private final LinkPlanner planner;
    private final NetworkDump dump;
    private record Link(long a,long b) {}
    // A planned link, with why the planner refused it when it did.
    private record Planned(List<Route> legs,String refusal) {}
    private static final Planned REMOVED=new Planned(List.of(),"removed");
    private final Cache<Link,Planned> links=CacheBuilder.newBuilder().maximumSize(4096).build();
    // Roads added by the road styles, each worked out once from the ordinary network alone: mountain roads to the
    // places it could not reach (by the place's key), and forgotten roads (by the ruin's key).
    private final Cache<Long,List<Route>> climbs=CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long,List<Route>> forgotten=CacheBuilder.newBuilder().maximumSize(2048).build();
    // Onward roads from dead-end crossroads and from villages no road reached (by the place's key), and tracks to
    // landmarks the ordinary track did not reach (by the landmark's key).
    private final Cache<Long,List<Route>> onwards=CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long,List<Route>> onwardsBuilt=CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long,Heading> headings=CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long,List<Route>> distant=CacheBuilder.newBuilder().maximumSize(2048).build();
    // Replaced whole, after edits, when the preview takes in a drawn road (takeDrawnRoads).
    private volatile Cache<Long,List<Route>> tiles=CacheBuilder.newBuilder().maximumSize(8192).build();
    private final Cache<Route,RouteSurvey> surveys=CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long,Optional<Hub>> rescues=CacheBuilder.newBuilder().maximumSize(4096).build();
    // Network 2: each ordinary road as it is built, with its forks (by its link, the lower key first), and the fork of
    // a road at one of its places.
    private final Cache<Link,List<Route>> roads=CacheBuilder.newBuilder().maximumSize(4096).build();
    private record At(long place,Link link) {}
    private final Cache<At,Optional<RoadForks.Fork>> forks=CacheBuilder.newBuilder().maximumSize(8192).build();
    // For the bridge dump: plans that are never built as they stand. A link planned from its higher key (network 1:
    // a trunk road a side road was laid against, or a rescue check), and in network 2 an ordinary road's plan, which is
    // built as it is only when it does not fork. Keyed by identity, and forgotten with the plans.
    private final Set<RouteChain> phantoms=Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());
    private final Map<RouteChain,Link> plans=new MapMaker().weakKeys().makeMap();
    private final Map<RouteChain,Boolean> forked=new MapMaker().weakKeys().makeMap();
    private final Map<RouteChain,List<String[]>> waiting=new MapMaker().weakKeys().makeMap();

    private final Cache<String,List<Route>> branches=CacheBuilder.newBuilder().maximumSize(1024).build();
    // Why a branch laid nothing, for the preview: the planner's refusal, or "road" when the road it names is not planned.
    private final Cache<String,String> branchRefusals=CacheBuilder.newBuilder().maximumSize(1024).build();
    // Roads the player drew between two points, by the line of the change, and why one laid nothing.
    private final Cache<String,List<Route>> paths=CacheBuilder.newBuilder().maximumSize(1024).build();
    private final Cache<String,String> pathRefusals=CacheBuilder.newBuilder().maximumSize(1024).build();
    /** The changes a player made to the plan in the preview: crossroads, roads added, side roads, roads taken out. */
    volatile PlanEdits edits;
    /** Where each road came from, kept only while the preview shows the plan. */
    record Origin(String line,Hub a,Hub b,PlanEdits.Edit edit) {}
    private volatile Map<Route,Origin> origins;

    void previewDetails(boolean enable) {
        if (!enable) origins=null;
        else if (origins==null) origins=new MapMaker().weakKeys().makeMap();
        places.previewStreets(enable);
        planner.previewTerrain(enable);
    }

    boolean previewRoads() { return open && RoadConfig.ROADS.get(); }

    private RoadNetwork(ServerLevel level) {
        // The world's own settings, opened when the server made its levels; opened here if that hook never ran.
        var settings=WorldSettings.open(level.getServer());
        edits=settings==null?PlanEdits.NONE:PlanEdits.read(settings.folder);
        extraLinks=RoadConfig.EXTRA_LINKS.get();
        imperialShare=RoadConfig.IMPERIAL_SHARE.get();
        int thin=100-RoadConfig.CROSSROADS_SHARE.get();
        maxLink=MAX_LINK+thin*6;
        trackLink=TRACK_LINK+thin*3;
        merging=RoadConfig.MERGE_ROADS.get();
        reach=maxLink+RouteSearch.wander(maxLink)+(merging?RoadForks.REACH:0);
        seed=level.getSeed();
        ground=GroundSurvey.of(level);
        tfc=RoadMaterials.isTfc(level);
        open=countryside(level);
        places=new Places(level,ground,edits.nodes());
        planner=new LinkPlanner(this,RoadGame.minY(level)+1,level.getSeaLevel());
        dump=new NetworkDump(this,level.getSeaLevel());
        if (TIMING) System.out.println("SPAWN "+places.spawn.x()+" "+places.spawn.z()+(open?"":" closed"));
    }

    // Roads cross real land. A flat or debug world has none, and a sky-block pack often generates a void Overworld
    // from noise settings or a generator of its own, so any other generator is sounded at a few points first.
    private static boolean countryside(ServerLevel level) {
        var generator=level.getChunkSource().getGenerator();
        if (generator instanceof FlatLevelSource || generator instanceof DebugLevelSource) return false;
        int land=0;
        for (int i=-2;i<=2;i++) for (int j=-2;j<=2;j++)
            if (RoadGame.baseHeight(level,i*Places.CELL,j*Places.CELL,Heightmap.Types.WORLD_SURFACE_WG)
                    >RoadGame.minY(level)+8) land++;
        return land>=8;
    }

    static RoadNetwork of(ServerLevel level) {
        synchronized (WORLDS) { return WORLDS.computeIfAbsent(level,RoadNetwork::new); }
    }

    /** SPIKE (preview): drops the plan of this world, so the next call plans it again with the settings as they are. */
    static void forget(ServerLevel level) {
        synchronized (WORLDS) { WORLDS.remove(level); }
    }

    /**
     * SPIKE (preview): takes in changes that differ from the plan's only in roads drawn between two points. Those
     * change no place and no other road, so everything planned stays and only the tiles are put together again; a
     * drawn road already looked for comes from its cache. False when the plan must be made again ({@link #forget}).
     */
    static boolean takeDrawnRoads(ServerLevel level,PlanEdits next) {
        RoadNetwork network;
        synchronized (WORLDS) { network=WORLDS.get(level); }
        if (network==null || !network.edits.besidesPathsAndCuts().equals(next.besidesPathsAndCuts())) return false;
        boolean cuts=!network.edits.suppressed().equals(next.suppressed());
        // The changes first: a tile put together in the new cache is put together with them.
        network.edits=next;
        if (cuts) {
            // A road taken out or put back: rebuild even the underlying plans, since a feeder can lose its trunk and
            // whatever is worked out from the links that are built is worked out again.
            for (var cache:List.of(network.rescues,network.climbs,network.forgotten,network.onwards,network.headings,network.distant,
                    network.links,network.roads,network.forks,network.onwardsBuilt,
                    network.branches,network.branchRefusals,network.paths,network.pathRefusals)) cache.invalidateAll();
        }
        network.tiles=CacheBuilder.newBuilder().maximumSize(8192).build();
        return true;
    }

    /**
     * Drops the plans of every world after a setting that shapes them changed. Chunks being decorated finish with the
     * plan they started with; the next ones plan again. The roads come out the same wherever the settings did not
     * change, so nothing already built is missed.
     */
    static void forgetAll() {
        synchronized (WORLDS) { WORLDS.clear(); }
    }

    /** Every route that passes within a few blocks of this chunk. */
    List<Route> near(ChunkPos chunk) {
        if (!open) return List.of();
        dump.write();
        int cx=RoadGame.chunkX(chunk),cz=RoadGame.chunkZ(chunk);
        int tileX=Math.floorDiv(cx*16,TILE),tileZ=Math.floorDiv(cz*16,TILE);
        var tile=Caches.once(tiles,RoadGame.chunkKey(tileX,tileZ),()->routesFor(tileX,tileZ));
        if (tile.isEmpty()) return List.of();
        var result=new ArrayList<Route>();
        for (Route route:tile) if (route.touchesChunk(cx,cz,24)) result.add(route);
        return result;
    }

    // A lake from the next chunk can be placed before or after the road beside it is built, and a lake refuses
    // ground the road has already cut. The road would then come out differently with the order the chunks were
    // decorated in. A lake that would reach a planned road is left out, whichever comes first.
    private static final int LAKE_REACH=8, LAKE_CLEARANCE=12;

    /** True when a lake of the generator's lake feature placed at this origin would reach a planned road. */
    static boolean keepsLakeOff(WorldGenLevel region,BlockPos origin) {
        var level=region.getLevel();
        if (level.dimension()!=Level.OVERWORLD || !RoadConfig.ROADS.get() || !RoadFeature.allowed.test(level)) return false;
        int minX=origin.getX()-LAKE_REACH,maxX=origin.getX()+LAKE_REACH-1,minZ=origin.getZ()-LAKE_REACH,maxZ=origin.getZ()+LAKE_REACH-1;
        for (Route route:of(level).near(RoadGame.chunkAt(origin))) {
            int from=route.eastWest()?minX:minZ,to=route.eastWest()?maxX:maxZ;
            int lo=(route.eastWest()?minZ:minX)-LAKE_CLEARANCE-route.width(),hi=(route.eastWest()?maxZ:maxX)+LAKE_CLEARANCE+route.width();
            for (int t=from-LAKE_CLEARANCE;t<=to+LAKE_CLEARANCE;t++)
                if (route.contains(t) && route.center(t)>=lo && route.center(t)<=hi) return true;
        }
        return false;
    }

    RouteSurvey survey(Route route) {
        return Caches.once(surveys,route,()->new RouteSurvey(this,route));
    }

    // Start with the nearest natural link. It uses the very same choice, endpoint order and cache
    // as routesFor; a rescue or an extra connection must await its normal dependencies.
    List<Route> firstLink(Point centre) {
        var near=new ArrayList<>(places.hubs(centre,2*TILE));
        near.removeIf(h->!h.settlement());
        if (near.size()<2) return List.of();
        near.sort(Comparator.comparingLong(h->Places.distance2(centre,h.center())));
        Hub a=near.get(0),b=near.get(1);
        if (a.key()>b.key()) { a=near.get(1); b=near.get(0); }
        return distance2(a,b)<=(long)maxLink*maxLink && linked(a,b)?road(a,b):List.of();
    }

    private enum Part { LINK, CLIMB, TRACK_CLIMB, HEADING, ONWARD, DISTANT, FORGOTTEN }
    private record WorkKey(Part part,long site,long other) {}
    private record Answer(List<Route> roads,List<Hub> destinations) {}
    private interface StyleSink {
        void add(Part part,Hub site,Predicate<Hub> within,Supplier<List<Route>> make);
    }

    // Use exactly the same candidate bounds, endpoint order and edit jobs for chunks and the map.
    private void candidatesFor(int tileX,int tileZ,List<Supplier<List<Route>>> work,BiConsumer<Hub,Hub> pair,
                               Function<Hub,Hub> nearest,StyleSink shared) {
        int minX=tileX*TILE,minZ=tileZ*TILE,maxX=minX+TILE-1,maxZ=minZ+TILE-1;
        Point middle=new Point(minX+TILE/2,minZ+TILE/2);
        // A road passing this tile has both ends within one link's length of it.
        var candidates=places.hubs(middle,reach+TILE);
        for (Hub a:candidates) {
            if (!a.settlement()) continue;
            for (Hub b:candidates)
                if (b.settlement() && b.key()>a.key() && distance2(a,b)<=(long)maxLink*maxLink
                        && touches(a.center(),b.center(),minX,minZ,maxX,maxZ)) pair.accept(a,b);
        }
        for (Hub landmark:places.hubs(middle,trackLink+RouteSearch.wander(trackLink)+(merging?RoadForks.REACH:0)+TILE)) {
            if (landmark.settlement()) continue;
            Hub home=nearest.apply(landmark);
            if (home!=null && touches(landmark.center(),home.center(),minX,minZ,maxX,maxZ)) pair.accept(home,landmark);
        }
        if (RoadConfig.styles()) {
            StyleSink local=(part,site,within,make)->work.add(within==null?make:()->{
                for (Hub to:heading(site).places()) if (within.test(to)) return make.get();
                return List.of();
            });
            additions(candidates,middle,minX,minZ,maxX,maxZ,nearest,shared==null?local:shared);
        }
        edited(minX,minZ,maxX,maxZ,work);
    }

    // Keep the original integer rounding at negative tile coordinates.
    private static int tileMiddle(int tile) {
        int min=tile*TILE,max=min+TILE-1;
        return (min+max)/2;
    }

    List<Route> routesFor(int tileX,int tileZ) {
        int x=tileMiddle(tileX),z=tileMiddle(tileZ),margin=TILE/2+32;
        var work=new ArrayList<Supplier<List<Route>>>();
        candidatesFor(tileX,tileZ,work,(a,b)->work.add(()->!b.settlement() || wanted(a,b)?roadNear(a,b,x,z,margin):List.of()),
                this::nearestSettlement,null);
        // Each worker takes the links in its own order. Chunks round a new spawn all need the same links, so they plan
        // different ones side by side instead of queueing behind the first. Each link comes out the same either way.
        Collections.shuffle(work,ThreadLocalRandom.current());
        var found=new HashSet<Route>();
        for (var routes:PlanningJobs.all(work)) found.addAll(routes);
        return sortedNear(found,x,z,margin);
    }

    private static List<Route> sortedNear(Set<Route> found,int x,int z,int margin) {
        var result=new ArrayList<Route>();
        for (Route r:found) if (r.near(x,z,margin)) result.add(r);
        result.sort(Comparator.comparingInt(Route::route).thenComparingInt(Route::start).thenComparing(Route::eastWest));
        return List.copyOf(result);
    }

    // Discarded as a unit on replan. Natural links run lower key first, tracks settlement
    // first. Each tile still applies its own heading, junction and exact distance tests.
    final class PreviewBatch {
        private final PreviewLinkQueue<WorkKey,Answer> links=new PreviewLinkQueue<>(4096);
        private final Set<Long> waiting=java.util.concurrent.ConcurrentHashMap.newKeySet();
        private final Cache<Hub,List<Hub>> alternatives=CacheBuilder.newBuilder().maximumSize(1024).build();
        private final Cache<Hub,Optional<Hub>> homes=CacheBuilder.newBuilder().maximumSize(1024).build();
        private volatile Runnable notifyHelpers;
        private volatile Point focus;

        void scheduling(Runnable notify,Set<Long> clicks,int cx,int cz) {
            var at=focus;
            if (notify==null) focus=null;
            else if (at==null || at.x()!=cx || at.z()!=cz) focus=new Point(cx,cz);
            notifyHelpers=notify;
            links.prefer(notify==null?Set.of():clicks);
        }
        private Hub home(Hub landmark) {
            if (notifyHelpers==null) return nearestSettlement(landmark);
            return Caches.once(homes,landmark,()->Optional.ofNullable(nearestSettlement(landmark))).orElse(null);
        }
        int queued() { return links.queued(); }
        int help(int count,BooleanSupplier available) { return links.help(count,available); }

        boolean waiting(long key) { return waiting.contains(key); }

        void tile(long key,int tileX,int tileZ,BooleanSupplier requested,Consumer<Route> ready,Consumer<List<Route>> complete) {
            if (!waiting.add(key)) return;
            int x=tileMiddle(tileX),z=tileMiddle(tileZ),margin=TILE/2+32;
            Point camera=focus;
            Point middle=camera==null?new Point(x,z):camera;
            class Tile {
                final Set<Route> found=new HashSet<>();
                // One extra share until all subscriptions, styles and edits have been submitted.
                int remaining=1;
                boolean cancelled;

                void pair(Hub a,Hub b) {
                    synchronized (this) { remaining++; }
                    // Prefer short, nearby links over distant candidates whose search box just
                    // grazes this tile. This rank never participates in routing or fork choice.
                    long rank=Places.distance2(middle,a.center())+Places.distance2(middle,b.center());
                    links.submit(key,new WorkKey(Part.LINK,a.key(),b.key()),rank,
                            ()->new Answer(!b.settlement() || wanted(a,b,notifyHelpers==null?null:alternatives)?link(a,b):List.of(),null),
                            requested,answer->receive(answer==null?null:roadNear(a,b,x,z,margin,answer.roads())));
                }

                // Share the expensive work for one site, never a tile-specific rejection.
                // A continuation needs a direction first. Its single share transfers from
                // the heading to the road only if at least one target can reach this tile.
                void style(Part part,Hub site,Predicate<Hub> within,Supplier<List<Route>> make) {
                    synchronized (this) { remaining++; }
                    long rank=2*Places.distance2(middle,site.center())+(long)TILE*TILE;
                    Runnable submit=()->links.submit(key,new WorkKey(part,site.key(),0),rank,
                            ()->new Answer(make.get(),null),requested,answer->receive(answer==null?null:answer.roads()));
                    if (within==null) { submit.run(); return; }
                    links.submit(key,new WorkKey(Part.HEADING,site.key(),0),rank,
                            ()->new Answer(null,heading(site).places()),requested,answer->{
                                if (answer==null) { receive(null); return; }
                                for (Hub to:answer.destinations()) if (within.test(to)) { submit.run(); return; }
                                receive(List.of());
                            });
                }

                void receive(List<Route> routes) {
                    synchronized (this) {
                        if (routes==null || !requested.getAsBoolean()) cancelled=true;
                        if (!cancelled) for (Route r:routes)
                            if (found.add(r) && ready!=null && r.near(x,z,margin)) ready.accept(r);
                        if (--remaining!=0) return;
                    }
                    try {
                        if (!cancelled && requested.getAsBoolean()) complete.accept(sortedNear(found,x,z,margin));
                    } finally {
                        waiting.remove(key);
                    }
                }
            }
            var tile=new Tile();
            var extra=new ArrayList<Supplier<List<Route>>>();
            var notify=notifyHelpers;
            candidatesFor(tileX,tileZ,extra,tile::pair,this::home,notify==null?null:tile::style);
            if (notify!=null && links.queued()>1) notify.run();
            if (notify!=null && extra.isEmpty()) {
                // Close registration now. When the last relevant link arrives, the tile can
                // be clicked even if unrelated links are still queued. The session schedules
                // the rest, including after a pan or a change down to a slower mode.
                tile.receive(List.of());
                links.help(2,requested);
                return;
            }
            links.drain();
            for (var task:extra) {
                if (!requested.getAsBoolean()) { tile.receive(null); return; }
                synchronized (tile) { tile.remaining++; }
                tile.receive(task.get());
            }
            tile.receive(List.of());
        }
    }

    // A fork can reach beyond the original link's search area.
    private boolean touches(Point a,Point b,int minX,int minZ,int maxX,int maxZ) {
        int margin=RouteSearch.wander(Math.sqrt(Places.distance2(a,b)))+32+(merging?RoadForks.REACH:0);
        return boxTouches(a,b,minX,minZ,maxX,maxZ,margin);
    }

    // Include the wider search of a player road, plus room for the street ends and junctions.
    private static boolean editedBoxTouches(Point a,Point b,int minX,int minZ,int maxX,int maxZ) {
        return boxTouches(a,b,minX,minZ,maxX,maxZ,RouteSearch.DETOUR+TILE);
    }

    private static boolean boxTouches(Point a,Point b,int minX,int minZ,int maxX,int maxZ,int m) {
        return Math.max(a.x(),b.x())+m>=minX && Math.min(a.x(),b.x())-m<=maxX
                && Math.max(a.z(),b.z())+m>=minZ && Math.min(a.z(),b.z())-m<=maxZ;
    }

    // ---- which places are linked ------------------------------------------------------------------------

    private static long distance2(Hub a,Hub b) { return Places.distance2(a.center(),b.center()); }

    // Two natural neighbours are always linked. Any other link exists only to rescue a place cut off from all of its
    // neighbours. That is only ever one of the few nearest places, so the rest are skipped without planning anything.
    private boolean wanted(Hub a,Hub b) { return wanted(a,b,null); }

    private boolean wanted(Hub a,Hub b,Cache<Hub,List<Hub>> alternatives) {
        return linked(a,b) || rescuedBy(a,b,alternatives) || rescuedBy(b,a,alternatives) || edits.forced(a,b);
    }

    private boolean rescuedBy(Hub a,Hub b,Cache<Hub,List<Hub>> alternatives) {
        // The same three neighbours are queried by many pairs in one preview.
        // Only the candidate list is shared. The actual rescue decision stays unchanged.
        var candidates=alternatives==null?fallbacks(a):Caches.once(alternatives,a,()->List.copyOf(fallbacks(a)));
        return candidates.contains(b) && rescue(a).filter(h->h.key()==b.key()).isPresent();
    }

    // Two places share a road when no third place is nearer to both. Ties fall to the lower key.
    private boolean linked(Hub a,Hub b) {
        long ab=distance2(a,b);
        if (ab>reach2(a,b)) return false;
        // Anything nearer to both ends lies inside the lens between them, within 0.87 of their distance of the middle.
        var mid=new Point((a.center().x()+b.center().x())/2,(a.center().z()+b.center().z())/2);
        for (Hub c:places.hubs(mid,(int)Math.ceil(Math.sqrt(ab)*0.87)+2)) {
            if (!c.settlement() || c.key()==a.key() || c.key()==b.key()) continue;
            if (extraLinks>0) { if (blocks(a,b,c)) return false; continue; }
            long ac=distance2(a,c),bc=distance2(b,c);
            if (Math.max(ac,bc)<ab) return false;
        }
        return true;
    }

    private long reach2(Hub a,Hub b) {
        long r=a.kind()==Kind.VILLAGE && b.kind()==Kind.VILLAGE?maxLink:MAX_LINK;
        return r*r;
    }

    // With extra links, a third place stands in the way only inside a narrower lens: the lune of the beta-skeleton,
    // beta running from 2 (the natural neighbours, extraLinks 0) down to 1 (the circle on the two places, 100). The
    // narrower lens keeps every road of the natural neighbours and adds some.
    private boolean blocks(Hub a,Hub b,Hub c) {
        double beta=2-extraLinks/100.0;
        double ax=a.center().x(),az=a.center().z(),bx=b.center().x(),bz=b.center().z(),cx=c.center().x(),cz=c.center().z();
        double d2=(bx-ax)*(bx-ax)+(bz-az)*(bz-az),r2=beta*beta*d2/4;
        double h=beta/2;
        double ox=(1-h)*ax+h*bx,oz=(1-h)*az+h*bz,px=h*ax+(1-h)*bx,pz=h*az+(1-h)*bz;
        return (cx-ox)*(cx-ox)+(cz-oz)*(cz-oz)<r2 && (cx-px)*(cx-px)+(cz-pz)*(cz-pz)<r2;
    }

    /**
     * The trunk roads that meet at a crossroads. In network 2, as they are built for a road added by the road styles,
     * and as planned for an ordinary side road: a fork depends on the plans alone, and so on no side road.
     */
    List<Route> trunks(Hub crossroads,boolean asBuilt) {
        var trunks=new ArrayList<Route>();
        for (Hub other:places.hubs(crossroads.center(),MAX_LINK))
            if (other.kind()==Kind.WAYPOINT && other.key()!=crossroads.key() && linked(crossroads,other))
                // Network 1 planned the link from this end, which is built only when this end has the lower key.
                trunks.addAll(!merging?link(crossroads,other):asBuilt?laid(crossroads,other):built(crossroads,other));
        return trunks;
    }

    // A settlement whose natural links all failed, across a lake or up a cliff, is joined instead to the nearest
    // place it can reach, so no village or crossroads is left without a road while a sensible one exists.
    private Optional<Hub> rescue(Hub a) {
        return Caches.once(rescues,a.key(),()->{
            // Network 1 asked the plan from this end, which is built only when this end has the lower key.
            for (Hub b:settlementsNear(a)) if (linked(a,b) && !(merging?built(a,b):link(a,b)).isEmpty()) return Optional.empty();
            for (Hub b:fallbacks(a)) if (!(merging?built(a,b):link(a,b)).isEmpty()) return Optional.of(b);
            return Optional.empty();
        });
    }

    // The settlements within reach of a place, nearest first.
    private List<Hub> settlementsNear(Hub a) {
        var near=new ArrayList<Hub>();
        for (Hub b:places.hubs(a.center(),maxLink))
            if (b.settlement() && b.key()!=a.key() && (maxLink==MAX_LINK || distance2(a,b)<=reach2(a,b))) near.add(b);
        near.sort(Comparator.comparingLong((Hub b)->distance2(a,b)).thenComparingLong(Hub::key));
        return near;
    }

    // The three nearest places that are not natural neighbours: the only ones a rescue link may reach.
    private List<Hub> fallbacks(Hub a) {
        var out=new ArrayList<Hub>();
        for (Hub b:settlementsNear(a)) {
            if (!linked(a,b)) out.add(b);
            if (out.size()==3) break;
        }
        return out;
    }

    private Hub nearestSettlement(Hub landmark) { return nearestSettlement(landmark,trackLink); }

    private Hub nearestSettlement(Hub landmark,int reach) {
        Hub best=null;
        long bestDistance=(long)reach*reach;
        for (Hub h:places.hubs(landmark.center(),reach)) {
            if (!h.settlement()) continue;
            long d=distance2(h,landmark);
            if (d<bestDistance || d==bestDistance && best!=null && h.key()<best.key()) { best=h; bestDistance=d; }
        }
        return best;
    }

    private List<Route> link(Hub a,Hub b) { return planned(a,b).legs(); }

    private Planned planned(Hub a,Hub b) {
        // A road the player took out in the preview counts as refused, so the rest of the network goes round it. Looked
        // at before the cache, so the cache holds the plan of the link alone and outlives a road taken out or put back.
        if (edits.cut("link",a,b)) return REMOVED;
        return Caches.once(links,new Link(a.key(),b.key()),()->{
            long started=System.nanoTime();
            RoutePlanner.REFUSAL.set("layout");
            List<Route> legs;
            boolean direct=false;
            // A link that cannot be planned is remembered as no link, so every chunk along it leaves it out alike.
            try {
                legs=planner.plan(a,b);
                // Network 2: a rescue road from a village that finds no way onto a trunk road of its crossroads (a lake
                // in between) is laid to the crossroads itself, so the village it rescues still gets its road.
                if (legs.isEmpty() && merging && a.settlement() && b.settlement()
                        && (a.kind()==Kind.WAYPOINT)!=(b.kind()==Kind.WAYPOINT) && !linked(a,b)) {
                    direct=true;
                    legs=planner.plan(a,b,false);
                }
            }
            catch (CancellationException e) { throw e; }
            catch (RuntimeException | LinkageError e) {
                RoadLog.failed("The road from "+a.center().x()+", "+a.center().z()+" to "+b.center().x()+", "+b.center().z(),e);
                legs=List.of();
            }
            String refusal=legs.isEmpty()?RoutePlanner.REFUSAL.get():null;
            remember(legs,"link",a,b,null);
            if (TIMING) System.out.println("LINK "+a.center().x()+","+a.center().z()+" "+b.center().x()+","+b.center().z()
                    +" "+(System.nanoTime()-started)/1000000+" ms "+legs.size()+" legs"+(legs.isEmpty()?" "+refusal:"")
                    +(direct?" (to the crossroads)":""));
            if (!legs.isEmpty()) {
                var chain=legs.get(0).chain();
                if (a.settlement()?b.settlement() && a.key()>b.key():b.settlement()) phantoms.add(chain);
                else if (merging) plans.put(chain,new Link(a.key(),b.key()));
            }
            return new Planned(legs,refusal);
        });
    }

    // ---- network 2: roads that share their way -----------------------------------------------------------
    //
    // Where two ordinary roads of a place would run side by side toward it, the lesser one forks off the greater
    // before they meet, and the two share the rest of the way. Which road is the greater depends on the places alone, so
    // every chunk gets the same answer whichever is planned first. A road forks only on its half nearest the place, and
    // reads only the other road's half nearest the place: a fork at one end never moves what a fork at the other end
    // reads, so each road's fork depends on plans alone and nothing runs on across the map.

    private static final long FORK_SALT=0x0f02c5a1d3e7b9L;

    /** The ordinary road between two places as it is built: the link from the lower key, or from the settlement. */
    private List<Route> laid(Hub a,Hub b) {
        boolean first=a.settlement()?!b.settlement() || a.key()<b.key():false;
        return first?road(a,b):road(b,a);
    }

    // The search area can touch this tile while the planned road misses it entirely.
    // A fork only trims existing legs and adds a short branch from a point on one of them.
    private List<Route> roadNear(Hub a,Hub b,int x,int z,int margin) {
        return roadNear(a,b,x,z,margin,link(a,b));
    }

    private List<Route> roadNear(Hub a,Hub b,int x,int z,int margin,List<Route> legs) {
        if (!merging) return legs;
        for (Route r:legs) if (r.near(x,z,margin+RoadForks.BRANCH_BOUNDS)) return road(a,b);
        return List.of();
    }

    // The road a link is built as, given its ends in the order routesFor plans them.
    private List<Route> road(Hub a,Hub b) {
        if (!merging) return link(a,b);
        return Caches.once(roads,new Link(a.key(),b.key()),()->{
            var legs=link(a,b);
            if (legs.isEmpty()) return legs;
            var chain=legs.get(0).chain();
            RoadForks.Fork head=null,tail=null;
            for (Hub p:new Hub[]{a,b}) {
                var fork=forkAt(p,a,b).orElse(null);
                if (fork==null) continue;
                if (fork.atHead()) head=fork;
                else tail=fork;
            }
            if (tail==null && chain.tail().kind()==Route.End.TEE) tail=ontoTrunk(chain,a,b);
            // Both ends forking with little left between them: only the head forks.
            if (head!=null && tail!=null && tail.keep()-head.keep()<RoadForks.SHARED) tail=null;
            var built=head==null && tail==null?legs
                    :RoadForks.assemble(new RoadForks.Line(chain),head,tail,Places.mix(seed^FORK_SALT^Places.mix(a.key())^b.key()));
            if (TIMING && built!=legs) System.out.println("FORK "+a.center().x()+","+a.center().z()+" "+b.center().x()+","+b.center().z()
                    +(head==null?"":" head "+head.junction().x()+","+head.junction().z())+(tail==null?"":" tail "+tail.junction().x()+","+tail.junction().z()));
            settled(chain,built!=legs);
            return remember(built,"link",a,b,null);
        });
    }

    /**
     * The fork of link (a,b) at its place p: off the first greater road of p, not itself forked there, that it runs
     * beside on its half nearest p. None at a landmark, or at an end where its plan already ends on a trunk road.
     */
    private Optional<RoadForks.Fork> forkAt(Hub p,Hub a,Hub b) {
        if (!p.settlement()) return Optional.empty();
        return Caches.once(forks,new At(p.key(),new Link(a.key(),b.key())),()->{
            var legs=link(a,b);
            if (legs.isEmpty()) return Optional.empty();
            var chain=legs.get(0).chain();
            boolean atHead=chain.head().kind()!=Route.End.TEE && chain.head().target().equals(p.center());
            boolean atTail=!atHead && chain.tail().kind()!=Route.End.TEE && chain.tail().target().equals(p.center());
            if (!atHead && !atTail) return Optional.empty();
            Hub other=a.key()==p.key()?b:a;
            RoadForks.Line line=null;
            for (Hub[] stem:greater(p,a,b)) {
                if (forkAt(p,stem[0],stem[1]).isPresent()) continue;
                var stemLegs=link(stem[0],stem[1]);
                if (stemLegs.isEmpty()) continue;
                if (line==null) line=new RoadForks.Line(chain);
                Hub stemOther=stem[0].key()==p.key()?stem[1]:stem[0];
                RoadForks.WHY.remove();
                var fork=RoadForks.branch(line,atHead,p.center(),other.center(),new RoadForks.Line(stemLegs.get(0).chain()),
                        stemOther.center(),lanes,site(p),!other.settlement());
                boolean trunk=a.kind()==Kind.WAYPOINT && b.kind()==Kind.WAYPOINT;
                if (fork!=null && (!trunk || !endsOnDropped(p,line,fork))) return Optional.of(fork);
                if (fork!=null) RoadForks.WHY.set("a side road ends on the stretch it would leave");
                if (TIMING && RoadForks.WHY.get()!=null) System.out.println("NOFORK "+a.center().x()+","+a.center().z()+" "+b.center().x()+","+b.center().z()
                        +" at "+p.center().x()+","+p.center().z()+" onto "+stem[0].center().x()+","+stem[0].center().z()+" "
                        +stem[1].center().x()+","+stem[1].center().z()+" "+RoadForks.WHY.get());
            }
            return Optional.empty();
        });
    }

    // A side road ends where its plan first meets a trunk road of its crossroads. Where it ran beside one of those trunk
    // roads before that, it forks off where it came alongside instead. Only onto a trunk road that keeps its whole way
    // to the crossroads (one that forks there may leave the stretch it would end on), and as that road is built.
    private RoadForks.Fork ontoTrunk(RouteChain chain,Hub a,Hub b) {
        Hub p=a.kind()==Kind.WAYPOINT?a:b;
        if (p.kind()!=Kind.WAYPOINT || (a.kind()==Kind.WAYPOINT && b.kind()==Kind.WAYPOINT)) return null;
        var lines=new ArrayList<RoadForks.Line>();
        for (Hub other:places.hubs(p.center(),MAX_LINK)) {
            if (other.kind()!=Kind.WAYPOINT || other.key()==p.key() || !linked(p,other)) continue;
            Hub lo=p.key()<other.key()?p:other,hi=lo==p?other:p;
            if (forkAt(p,lo,hi).isPresent()) continue;
            var legs=road(lo,hi);
            if (!legs.isEmpty()) lines.add(new RoadForks.Line(legs.get(0).chain()));
        }
        if (lines.isEmpty()) return null;
        RoadForks.WHY.remove();
        var fork=RoadForks.alongside(new RoadForks.Line(chain),lines,lanes,site(p));
        if (TIMING && fork!=null) System.out.println("FORK-TRUNK "+a.center().x()+","+a.center().z()+" "+b.center().x()+","+b.center().z()
                +" at "+fork.junction().x()+","+fork.junction().z());
        return fork;
    }

    // The ordinary roads of place p that are greater than link (a,b), greatest first:
    // its links to other settlements and the tracks to the landmarks it is home to.
    private List<Hub[]> greater(Hub p,Hub a,Hub b) {
        Hub other=a.key()==p.key()?b:a;
        var out=new ArrayList<Hub[]>();
        for (Hub q:places.hubs(p.center(),maxLink)) {
            // Every direction: roads to places far apart can still be led together by the ground.
            if (q.key()==p.key() || q.key()==other.key()) continue;
            // Rank first. Asking whether a lesser road is wanted can plan a whole rescue route
            // at its far end, even though this road could never fork off it.
            boolean reverse=q.settlement() && q.key()<p.key();
            Hub first=reverse?q:p,second=reverse?p:q;
            if (!greaterLink(first,second,a,b)) continue;
            if (q.settlement()) {
                if (!wanted(p,q)) continue;
            } else {
                Hub home=distance2(p,q)<=(long)trackLink*trackLink?nearestSettlement(q):null;
                if (home==null || home.key()!=p.key()) continue;
            }
            out.add(new Hub[]{first,second});
        }
        out.sort((x,y)->greaterLink(x[0],x[1],y[0],y[1])?-1:greaterLink(y[0],y[1],x[0],x[1])?1:0);
        return out;
    }

    // A side road to a crossroads ends where it first meets one of the trunk roads there, as planned. A trunk road
    // that forks at the crossroads leaves the stretch beyond its fork, so it does not fork where a side road ends on
    // that stretch.
    private boolean endsOnDropped(Hub crossroads,RoadForks.Line trunk,RoadForks.Fork fork) {
        int from=fork.atHead()?0:fork.keep(),to=fork.atHead()?fork.keep():trunk.size()-1;
        for (Hub q:places.hubs(crossroads.center(),MAX_LINK)) {
            if (q.kind()==Kind.WAYPOINT || q.key()==crossroads.key()) continue;
            if (q.settlement()?!wanted(q,crossroads):distance2(q,crossroads)>(long)trackLink*trackLink
                    || nearestSettlement(q)==null || nearestSettlement(q).key()!=crossroads.key()) continue;
            var legs=q.settlement()?built(q,crossroads):link(crossroads,q);
            if (legs.isEmpty() || legs.get(0).chain().tail().kind()!=Route.End.TEE) continue;
            Point end=legs.get(0).chain().tail().point();
            for (int i=from;i<=to;i++) if (trunk.points[i].distanceTo(end)<=3) return true;
        }
        return false;
    }

    // Which of two links is the greater road: between two crossroads, then a long road between settlements (a trunk
    // road), a short one (a lane), a track; then the longer; then the lower keys.
    private static boolean greaterLink(Hub a,Hub b,Hub c,Hub d) {
        int x=rank(a,b),y=rank(c,d);
        if (x!=y) return x>y;
        long ab=distance2(a,b),cd=distance2(c,d);
        if (ab!=cd) return ab>cd;
        return a.key()!=c.key()?a.key()<c.key():b.key()<d.key();
    }

    private static int rank(Hub a,Hub b) {
        if (a.kind()==Kind.WAYPOINT && b.kind()==Kind.WAYPOINT) return 4;
        if (!a.settlement() || !b.settlement()) return 1;
        return distance2(a,b)>=640L*640?3:2;
    }

    // The survey of a road, as a fork reads it.
    private final RoadForks.Lanes lanes=new RoadForks.Lanes() {
        @Override public boolean raised(Route road,int t) { return survey(road).raised(t); }
        @Override public int grade(Route road,int t) { return survey(road).grade(t); }
        @Override public int quality(Route road,int t) { return survey(road).quality(t); }
    };

    // The ground a branch may cross near place p: dry, close to the grade, and clear of the place's buildings.
    private RoadForks.Site site(Hub p) {
        var parcels=places.layout(p).parcels();
        return (q,y)->{
            if (!RoadForks.ground(ground.estimate(q.x(),q.z()),y)) return false;
            for (var parcel:parcels)
                if (!parcel.street() && parcel.intersects(q.x()-3,q.z()-3,q.x()+3,q.z()+3) && y+8>=parcel.bottom() && y-3<=parcel.top()) return false;
            return true;
        };
    }

    // An added road that would run beside an ordinary road ends on it instead, at a slanting fork.
    private List<Route> alongside(List<Route> legs,List<Route> ordinary) {
        if (legs.isEmpty() || ordinary.isEmpty()) return legs;
        var lines=new ArrayList<RoadForks.Line>();
        var seen=Collections.newSetFromMap(new java.util.IdentityHashMap<RouteChain,Boolean>());
        for (Route r:ordinary) if (seen.add(r.chain())) lines.add(new RoadForks.Line(r.chain()));
        var chain=legs.get(0).chain();
        var fork=RoadForks.alongside(new RoadForks.Line(chain),lines,lanes,(q,y)->RoadForks.ground(ground.estimate(q.x(),q.z()),y));
        if (fork==null) return legs;
        return RoadForks.assemble(new RoadForks.Line(chain),null,fork,Places.mix(seed^FORK_SALT^legs.get(0).route()));
    }

    // ---- the bridge dump: which plans are built ------------------------------------------------------------

    /** "yes" when this leg is built, "no" when it never is, null while that is not known yet. */
    String laidMark(Route route) {
        var chain=route.chain();
        if (phantoms.contains(chain)) return "no";
        if (!merging || !plans.containsKey(chain)) return "yes";
        var known=forked.get(chain);
        return known==null?null:known?"no":"yes";
    }

    /** Writes a bridge dump line once it is known whether its road is built ({@link BridgeSurvey}). */
    void dumpWhenLaid(Route route,String key,String line) {
        synchronized (waiting) {
            var mark=laidMark(route);
            if (mark!=null) BridgeDress.dump(key,line+" built="+mark);
            else waiting.computeIfAbsent(route.chain(),c->new ArrayList<>()).add(new String[]{key,line});
        }
    }

    private void settled(RouteChain plan,boolean isForked) {
        synchronized (waiting) {
            forked.put(plan,isForked);
            var lines=waiting.remove(plan);
            if (lines!=null) for (String[] l:lines) BridgeDress.dump(l[0],l[1]+" built="+(isForked?"no":"yes"));
        }
    }

    /** At the end of a dumping run, the bridges of plans no chunk asked to be built. */
    static void flushDumps() {
        synchronized (WORLDS) {
            for (var network:WORLDS.values())
                synchronized (network.waiting) {
                    network.waiting.forEach((c,lines)->{ for (String[] l:lines) BridgeDress.dump(l[0],l[1]+" built=unknown"); });
                    network.waiting.clear();
                }
        }
    }

    // ---- roads added by the road styles -----------------------------------------------------------------
    //
    // Each is worked out from the ordinary network alone, which it never changes: an ordinary link is planned exactly as
    // before, and only the additions read it. So a world keeps every road it had, and gains these.

    private static final int FORGOTTEN_REACH=384, FORGOTTEN_SHORTEST=96, FORGOTTEN_ROWS=48, CLIMB_TRIES=2;
    private static final long FORGOTTEN_SALT=0x0f0e6077e5a1eL;

    private void additions(List<Hub> candidates,Point middle,int minX,int minZ,int maxX,int maxZ,
                           Function<Hub,Hub> nearest,StyleSink work) {
        if (RoadConfig.SWITCHBACKS.get()) {
            for (Hub v:candidates) {
                if (v.kind()!=Kind.VILLAGE) continue;
                for (Hub b:candidates)
                    if (b.settlement() && b.key()!=v.key() && distance2(v,b)<=(long)maxLink*maxLink
                            && touches(v.center(),b.center(),minX,minZ,maxX,maxZ)) {
                        work.add(Part.CLIMB,v,null,()->climb(v));
                        break;
                    }
            }
            for (Hub landmark:places.hubs(middle,trackLink+RouteSearch.wander(trackLink)+(merging?RoadForks.REACH:0)+TILE)) {
                if (landmark.settlement()) continue;
                Hub home=nearest.apply(landmark);
                if (home!=null && touches(landmark.center(),home.center(),minX,minZ,maxX,maxZ))
                    work.add(Part.TRACK_CLIMB,landmark,null,()->climb(home,landmark));
            }
        }
        if (RoadConfig.ONWARD_ROADS.get()) {
            for (Hub w:candidates) {
                if (!w.settlement()) continue;
                for (Hub b:candidates)
                    if (b.settlement() && b.key()!=w.key() && distance2(w,b)<=(long)maxLink*maxLink
                            && touches(w.center(),b.center(),minX,minZ,maxX,maxZ)) {
                        // Only the places its road may head for count: a crossroads whose road would leave the other
                        // way is not planned for this tile.
                        work.add(Part.ONWARD,w,to->touches(w.center(),to.center(),minX,minZ,maxX,maxZ),()->onward(w));
                        break;
                    }
            }
            for (Hub landmark:places.hubs(middle,reach+TILE)) {
                if (landmark.settlement()) continue;
                for (Hub b:destinations(landmark))
                    if (touches(landmark.center(),b.center(),minX,minZ,maxX,maxZ)) {
                        work.add(Part.DISTANT,landmark,null,()->distant(landmark));
                        break;
                    }
            }
        }
        double share=RoadConfig.FORGOTTEN_ROADS.get();
        if (share<=0) return;
        for (Hub ruin:places.ruins(middle,FORGOTTEN_REACH+RouteSearch.wander(FORGOTTEN_REACH)+TILE)) {
            if (roll(seed^FORGOTTEN_SALT,ruin.center().x(),ruin.center().z(),1000)>=share*1000) continue;
            Hub home=nearestSettlement(ruin,FORGOTTEN_REACH);
            if (home!=null && touches(ruin.center(),home.center(),minX,minZ,maxX,maxZ))
                work.add(Part.FORGOTTEN,ruin,null,()->forgotten(ruin,home));
        }
    }

    // The ordinary road between two settlements, as routesFor lays it: the one with the lower key first.
    private List<Route> built(Hub a,Hub b) { return a.key()<b.key()?link(a,b):link(b,a); }
    private Planned builtPlan(Hub a,Hub b) { return a.key()<b.key()?planned(a,b):planned(b,a); }

    // A link refused for its climb rather than for water: the search ran out of budget, or the grade it found would
    // need too deep a cutting or too high a bank.
    static boolean steep(String refusal) {
        return refusal!=null && (refusal.equals("grade") || refusal.contains("search budget") || refusal.contains("search limit"));
    }

    // True when no ordinary road reaches a settlement: every link it would have was refused.
    private boolean stranded(Hub v) {
        var near=settlementsNear(v);
        for (Hub b:near) if (linked(v,b) && !built(v,b).isEmpty()) return false;
        for (Hub b:near) if (!linked(v,b) && wanted(v,b) && !built(v,b).isEmpty()) return false;
        return true;
    }

    /** The mountain road to a village no ordinary road reaches, toward its nearest neighbour that a climb can join. */
    private List<Route> climb(Hub v) {
        return Caches.once(climbs,v.key(),()->{
            if (edits.cut("climb",v,null) || !stranded(v)) return List.of();
            int tries=0;
            for (Hub b:settlementsNear(v)) {
                if (!linked(v,b) || !steep(builtPlan(v,b).refusal())) continue;
                var legs=timed("CLIMB",v,b,()->clear(v,roads->v.key()<b.key()?planner.climb(v,b,roads):planner.climb(b,v,roads)));
                if (!legs.isEmpty() || ++tries>=CLIMB_TRIES) return remember(legs,"climb",v,null,null);
            }
            return List.of();
        });
    }

    /** The mountain road to a landmark whose track was refused for its climb. */
    private List<Route> climb(Hub home,Hub landmark) {
        return Caches.once(climbs,landmark.key(),()->!edits.cut("climb",landmark,null) && steep(planned(home,landmark).refusal())
                ?remember(timed("CLIMB",home,landmark,()->clear(landmark,roads->planner.climb(home,landmark,roads))),"climb",landmark,null,null)
                :List.of());
    }

    /**
     * The forgotten road from a ruin: to the nearest settlement, ending where it first meets one of that settlement's
     * ordinary roads. Dropped when it would be no more than a stub.
     */
    private List<Route> forgotten(Hub ruin,Hub home) {
        return Caches.once(forgotten,ruin.key(),()->{
            if (edits.cut("forgotten",ruin,null) || distance2(ruin,home)<(long)FORGOTTEN_SHORTEST*FORGOTTEN_SHORTEST) return List.of();
            var roads=new ArrayList<Route>();
            for (Hub b:settlementsNear(home))
                if (linked(home,b) && corridorsMeet(ruin.center(),home.center(),home.center(),b.center())) roads.addAll(laid(home,b));
            var legs=timed("FORGOTTEN",ruin,home,()->clear(ruin,more->{
                var all=new ArrayList<Route>(roads);
                for (Route r:more) if (!all.contains(r)) all.add(r);
                return planner.forgotten(ruin,home,all);
            }));
            int rows=0;
            for (Route r:legs) rows+=r.length();
            return rows<FORGOTTEN_ROWS?List.<Route>of():remember(legs,"forgotten",ruin,null,null);
        });
    }

    // ---- onward roads ------------------------------------------------------------------------------------
    //
    // Half the links the network wants are refused: a lake, a cliff, a bridge that would run along a shore. A crossroads
    // can then keep a single road, which stops there in open country, and a village or landmark can keep none. Each such
    // place gets one road on, toward the nearest place in another direction, ending where it first meets an ordinary
    // road. Like the other additions, it is worked out from the ordinary network alone.

    // An onward road heads for a place no further than a link's length, and a mountain road for one nearer still: a
    // long switchback search costs the most and seldom finds a way. A place tries ONWARD_TRIES places at most, so a
    // tile knows from the places alone whether the road may pass it.
    private static final int ONWARD_CLIMB=560;
    private static final int ONWARD_TRIES=2, ONWARD_SHORTEST=64, ONWARD_LOOK=48;
    // A road on from a crossroads leaves at least this far round from the road that is there: cos 70 degrees.
    private static final double ONWARD_TURN=0.342;

    /**
     * The road on from a dead end as it is built. In network 2 a road on toward another dead end forks off that place's
     * own road on where the two would run side by side: it reads only that road's half nearest that place, and forks
     * only on its own half nearest it, so neither question waits on the other.
     */
    private List<Route> onward(Hub w) {
        if (!merging) return onwardPlan(w);
        return Caches.once(onwardsBuilt,w.key(),()->{
            var legs=onwardPlan(w);
            if (legs.isEmpty()) return legs;
            var chain=legs.get(0).chain();
            Hub toward=null;
            for (Hub h:places.hubs(chain.tail().target(),1)) if (h.settlement() && h.center().equals(chain.tail().target())) toward=h;
            if (toward==null || toward.key()==w.key()) return legs;
            var theirs=onwardPlan(toward);
            if (theirs.isEmpty()) return legs;
            var stem=theirs.get(0).chain();
            RoadForks.WHY.remove();
            var fork=RoadForks.branch(new RoadForks.Line(chain),false,toward.center(),w.center(),new RoadForks.Line(stem),
                    stem.tail().target(),lanes,site(toward),false);
            if (TIMING) System.out.println((fork==null?"NOFORK-ONWARD ":"FORK-ONWARD ")+w.center().x()+","+w.center().z()+" "
                    +toward.center().x()+","+toward.center().z()+(fork==null?" "+RoadForks.WHY.get():" tail "+fork.junction().x()+","+fork.junction().z()));
            if (fork==null) return legs;
            return remember(RoadForks.assemble(new RoadForks.Line(chain),null,fork,Places.mix(seed^FORK_SALT^w.key())),
                    "onward",w,null,null);
        });
    }

    /** The road on from a crossroads with a single road, or to a village no road reaches. */
    private List<Route> onwardPlan(Hub w) {
        return Caches.once(onwards,w.key(),()->remember(onwardRoad(w),"onward",w,null,null));
    }

    private List<Route> onwardRoad(Hub w) {
        if (edits.cut("onward",w,null)) return List.of();
        var heading=heading(w);
        // A few ordinary roads are tried, nearest first, and then one mountain road toward the first place the slope
        // kept them from: a switchback search costs the most and fails the most often.
        Hub steepest=null;
        for (Hub b:heading.places()) {
            if (wanted(w,b)) {
                // Either a road joins them already, or the ordinary road was refused: the same water or shore would
                // turn this one back too. A slope may still give way to a mountain road, which a village has had.
                var plan=builtPlan(w,b);
                if (plan.legs().isEmpty() && steep(plan.refusal()) && steepest==null && !yields(w,b)) steepest=b;
                continue;
            }
            if (yields(w,b)) continue;
            var tried=attempt(w,b,heading.own(),false);
            if (!tried.legs().isEmpty()) return tried.legs();
            if (tried.steep() && steepest==null && climbable(w,b)) steepest=b;
        }
        return steepest==null?List.of():attempt(w,steepest,heading.own(),true).legs();
    }

    // The roads a dead end already has, and the places its road on may head for, in the order they are tried. Worked
    // out before any of them is tried, so a tile can tell whether that road may pass it without laying it.
    private record Heading(List<Route> own,List<Hub> places) {}

    private Heading heading(Hub w) {
        return Caches.once(headings,w.key(),()->{
            var near=settlementsNear(w);
            var arms=arms(w,near,deadEndArms(w));
            if (!deadEnd(w,arms)) return new Heading(List.of(),List.of());
            // Only an actual dead end needs the forked road as well as its plan. Counting
            // approaches must not plan every possible fork at the far end of each road.
            if (merging && arms.ordinary()!=null)
                for (Route r:laid(w,arms.ordinary())) if (!arms.own().contains(r)) arms.own().add(r);
            Point away=w.kind()==Kind.WAYPOINT?ahead(arms.own(),w):null;
            var places=new ArrayList<Hub>();
            int fresh=0;
            for (Hub b:near) {
                if (distance2(w,b)>reach2(w,b) || fresh>=ONWARD_TRIES) break;
                if (arms.partners().contains(b) || away!=null && turn(w.center(),away,b.center())>ONWARD_TURN) continue;
                // Toward a place it already has an ordinary road planned to, only a crossroads tries, and only a mountain
                // road to a place near enough.
                if (wanted(w,b)) { if (w.kind()==Kind.WAYPOINT && climbable(w,b)) places.add(b); continue; }
                places.add(b);
                fresh++;
            }
            return new Heading(List.copyOf(arms.own()),List.copyOf(places));
        });
    }

    private static boolean climbable(Hub a,Hub b) { return distance2(a,b)<=(long)ONWARD_CLIMB*ONWARD_CLIMB; }

    private record Arms(List<Route> own,List<Hub> partners,Hub ordinary) {}

    // The roads that end at a place, and the places they come from: its ordinary roads and, at a crossroads no ordinary
    // road reached, a village's mountain road. The search stops at {@code enough} places, which is as many as can tell
    // a dead end: a crossroads with two roads is none, whatever else reaches it, and a place is only planned as far as
    // the question needs. Its natural neighbours come first, nearest first, and the rescue links after them, as asking
    // whether another place was rescued plans that place's roads.
    private Arms arms(Hub w,List<Hub> near,int enough) {
        var own=new ArrayList<Route>();
        var partners=new ArrayList<Hub>();
        for (int pass=0;pass<2;pass++)
            for (Hub b:near) {
                if (partners.size()>=enough) return new Arms(own,partners,null);
                if (pass==0?!linked(w,b):linked(w,b) || !wanted(w,b)) continue;
                var legs=built(w,b);
                if (!legs.isEmpty() && endsAt(legs,w)) {
                    own.addAll(legs);
                    partners.add(b);
                }
            }
        if (!partners.isEmpty()) return new Arms(own,partners,partners.get(0));
        if (w.kind()==Kind.WAYPOINT && RoadConfig.SWITCHBACKS.get())
            for (Hub v:near) {
                if (v.kind()!=Kind.VILLAGE) continue;
                var legs=climb(v);
                if (!legs.isEmpty() && endsAt(legs,w)) { own.addAll(legs); partners.add(v); }
            }
        return new Arms(own,partners,null);
    }

    // How many of a place's roads tell whether it is a dead end.
    private static int deadEndArms(Hub w) { return w.kind()==Kind.WAYPOINT?2:1; }

    // A crossroads that a single road reaches, or a village that none does: the places that get an onward road.
    private boolean deadEnd(Hub w,Arms arms) {
        if (w.kind()==Kind.WAYPOINT) return arms.partners().size()==1;
        return arms.partners().isEmpty() && stranded(w) && !(RoadConfig.SWITCHBACKS.get() && !climb(w).isEmpty());
    }

    // Two dead ends could each lay a road toward the other. Toward a dead end with a lower key none is laid, as that one
    // may lay it. Only that place's own roads are looked at, never the places it would try in turn, so the question
    // costs one place's roads and does not run on across the map.
    private boolean yields(Hub w,Hub b) {
        return b.key()<w.key() && deadEnd(b,arms(b,settlementsNear(b),deadEndArms(b)));
    }

    /** A track to a landmark that neither its ordinary track nor a mountain road reached, from a settlement further off. */
    private List<Route> distant(Hub landmark) {
        return Caches.once(distant,landmark.key(),()->remember(distantTrack(landmark),"distant",landmark,null,null));
    }

    private List<Route> distantTrack(Hub landmark) {
        if (edits.cut("distant",landmark,null)) return List.of();
        Hub home=nearestSettlement(landmark);
        if (home!=null && (!link(home,landmark).isEmpty() || RoadConfig.SWITCHBACKS.get() && !climb(home,landmark).isEmpty()))
            return List.of();
        Hub steepest=null;
        for (Hub b:destinations(landmark)) {
            // The ordinary track from home was refused, and a mountain road tried already where it was too steep.
            if (b==home) continue;
            var tried=attempt(landmark,b,List.of(),false);
            if (!tried.legs().isEmpty()) return tried.legs();
            if (tried.steep() && steepest==null && climbable(landmark,b)) steepest=b;
        }
        return steepest==null?List.of():attempt(landmark,steepest,List.of(),true).legs();
    }

    // The settlements a landmark's distant track is tried toward: the nearest within a link's length.
    private List<Hub> destinations(Hub landmark) {
        var near=new ArrayList<Hub>();
        for (Hub b:places.hubs(landmark.center(),maxLink)) if (b.settlement()) near.add(b);
        near.sort(Comparator.comparingLong((Hub b)->distance2(landmark,b)).thenComparingLong(Hub::key));
        return near.size()>ONWARD_TRIES?List.copyOf(near.subList(0,ONWARD_TRIES)):near;
    }

    private record Attempt(List<Route> legs,boolean steep) {}

    /**
     * The road on from one place toward another, ending where it first meets an ordinary road on the way; with
     * {@code climb}, a mountain road. No legs when it would only be a stub or would end on {@code own}, the road the
     * place already has; steep when the slope turned it back.
     */
    private Attempt attempt(Hub from,Hub toward,List<Route> own,boolean climb) {
        if (climb && !RoadConfig.SWITCHBACKS.get()) return new Attempt(List.of(),false);
        // The ordinary roads it may meet on the way, apart from the one the place has: it ends at the first, so the
        // ground beyond it, often the water that turned the ordinary road back, is never in question.
        var meet=new ArrayList<Route>();
        Point a=from.center(),b=toward.center();
        for (Route r:ordinaryNear(Math.min(a.x(),b.x()),Math.min(a.z(),b.z()),Math.max(a.x(),b.x()),Math.max(a.z(),b.z())))
            if (!own.contains(r)) meet.add(r);
        var legs=timed("ONWARD",from,toward,()->clear(from,roads->{
            var all=new ArrayList<Route>(meet);
            for (Route r:roads) if (!all.contains(r)) all.add(r);
            return planner.onward(from,toward,all,climb);
        }));
        if (legs.isEmpty()) return new Attempt(legs,steep(RoutePlanner.REFUSAL.get()));
        int rows=0;
        for (Route r:legs) rows+=r.length();
        if (rows<ONWARD_SHORTEST) return dropped(from,"stub of "+rows);
        var tail=legs.get(0).chain().tail();
        if (tail.kind()==Route.End.TEE)
            for (Route r:own)
                if (r.contains(r.along(tail.point())) && r.passes(tail.point(),r.width()+4)) return dropped(from,"back onto its own road");
        return new Attempt(legs,false);
    }

    private static Attempt dropped(Hub from,String why) {
        if (TIMING) System.out.println("ONWARD-DROPPED "+from.center().x()+","+from.center().z()+" "+why);
        return new Attempt(List.of(),false);
    }

    // True when a road's own end, not a junction on the way, is at this place.
    private static boolean endsAt(List<Route> legs,Hub place) {
        var chain=legs.get(0).chain();
        return chain.head().kind()!=Route.End.TEE && chain.head().target().equals(place.center())
                || chain.tail().kind()!=Route.End.TEE && chain.tail().target().equals(place.center());
    }

    // A point a little way out along the road that leaves a place.
    private static Point ahead(List<Route> own,Hub place) {
        for (Route r:own) {
            if (r.first().kind()!=Route.End.TEE && r.first().target().equals(place.center()))
                return r.point(Math.min(r.start()+ONWARD_LOOK,r.end()),0);
            if (r.last().kind()!=Route.End.TEE && r.last().target().equals(place.center()))
                return r.point(Math.max(r.end()-ONWARD_LOOK,r.start()),0);
        }
        return null;
    }

    // The cosine of the angle at {@code at} between the ways to two points.
    private static double turn(Point at,Point a,Point b) {
        double ax=a.x()-at.x(),az=a.z()-at.z(),bx=b.x()-at.x(),bz=b.z()-at.z();
        double n=Math.sqrt((ax*ax+az*az)*(bx*bx+bz*bz));
        return n==0?1:(ax*bx+az*bz)/n;
    }

    /**
     * An added road never crosses another road without meeting it. Where its line, on the way from the place it serves,
     * runs into an ordinary road, it is laid again to end there at a junction, as a side road ends on a trunk road.
     * Any other crossing, and it is not built. {@code plan} lays it, given the further roads it may end on.
     */
    private List<Route> clear(Hub place,Function<List<Route>,List<Route>> plan) {
        var legs=plan.apply(List.of());
        if (legs.isEmpty()) return legs;
        var roads=ordinaryNear(legs);
        // Network 2: where it would run beside an ordinary road, it forks onto it instead.
        if (merging) legs=alongside(legs,roads);
        var crossed=crossed(legs,roads);
        if (crossed.isEmpty()) return legs;
        if (!legs.get(0).chain().head().target().equals(place.center())) return refuse("crosses a road");
        legs=plan.apply(crossed);
        if (merging) legs=alongside(legs,roads);
        return legs.isEmpty() || !crossed(legs,roads).isEmpty()?refuse("crosses a road"):legs;
    }

    private static List<Route> refuse(String why) {
        RoutePlanner.REFUSAL.set(why);
        return List.of();
    }

    /**
     * The ordinary roads that pass the ground an added road's legs cover: the links {@link #routesFor} would lay for the
     * tiles there, planned with the same ends, so they come from the same cache.
     */
    private List<Route> ordinaryNear(List<Route> legs) {
        int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
        for (Route leg:legs) for (int t=leg.start();t<=leg.end();t++) {
            Point p=leg.point(t,0);
            minX=Math.min(minX,p.x()); minZ=Math.min(minZ,p.z()); maxX=Math.max(maxX,p.x()); maxZ=Math.max(maxZ,p.z());
        }
        return ordinaryNear(minX,minZ,maxX,maxZ);
    }

    // The same for a box of ground.
    private List<Route> ordinaryNear(int minX,int minZ,int maxX,int maxZ) {
        minX-=8; minZ-=8; maxX+=8; maxZ+=8;
        var middle=new Point((minX+maxX)/2,(minZ+maxZ)/2);
        int half=Math.max(maxX-minX,maxZ-minZ)/2+1;
        var found=new LinkedHashSet<Route>();
        var candidates=places.hubs(middle,reach+half);
        for (Hub a:candidates) {
            if (!a.settlement()) continue;
            for (Hub b:candidates)
                if (b.settlement() && b.key()>a.key() && distance2(a,b)<=(long)maxLink*maxLink
                        && touches(a.center(),b.center(),minX,minZ,maxX,maxZ) && wanted(a,b)) found.addAll(roadNear(a,b,middle.x(),middle.z(),half));
        }
        for (Hub landmark:places.hubs(middle,trackLink+RouteSearch.wander(trackLink)+(merging?RoadForks.REACH:0)+half)) {
            if (landmark.settlement()) continue;
            Hub home=nearestSettlement(landmark);
            if (home!=null && touches(landmark.center(),home.center(),minX,minZ,maxX,maxZ)) found.addAll(roadNear(home,landmark,middle.x(),middle.z(),half));
        }
        for (PlanEdits.Edit e:edits.of(PlanEdits.Type.ROAD)) {
            Hub a=places.at(e.at()),b=places.at(e.to());
            if (a!=null && b!=null && editedBoxTouches(a.center(),b.center(),minX,minZ,maxX,maxZ)) found.addAll(forcedRoad(a,b));
        }
        var near=new ArrayList<Route>();
        for (Route r:found) if (r.near((minX+maxX)/2,(minZ+maxZ)/2,half)) near.add(r);
        return near;
    }

    /**
     * The ordinary roads an added road runs into, away from its own ends: a crossroads, a village's street end and the
     * last rows before its junction with a trunk road are where roads meet anyway.
     */
    private static List<Route> crossed(List<Route> legs,List<Route> roads) {
        var chain=legs.get(0).chain();
        var hit=new ArrayList<Route>();
        for (Route leg:chain.legsInOrder())
            for (int t=leg.start();t<=leg.end();t++) {
                Point p=leg.point(t,0);
                if (meeting(chain.head(),p) || meeting(chain.tail(),p)) continue;
                for (Route r:roads) {
                    int reach=(r.width()+leg.width())/2+1;
                    if (!hit.contains(r) && r.near(p.x(),p.z(),reach) && r.contains(r.along(p)) && r.passes(p,reach)) hit.add(r);
                }
            }
        return hit;
    }

    // Within 48 blocks of a crossroads the roads meet anyway, as a side road heading for it does (RoutePlanner.lay).
    private static boolean meeting(Route.Terminal end,Point p) {
        int reach=switch (end.kind()) {
            case WAYPOINT -> 48;
            case VILLAGE, PIXIES -> 24;
            case TEE -> 12;
            default -> -1;
        };
        return p.distanceTo(end.point())<=reach;
    }

    // Whether the areas two links may wander over overlap at all.
    private static boolean corridorsMeet(Point a,Point b,Point c,Point d) {
        int m=RouteSearch.wander(Math.sqrt(Places.distance2(a,b)))+RouteSearch.wander(Math.sqrt(Places.distance2(c,d)));
        return Math.max(a.x(),b.x())+m>=Math.min(c.x(),d.x()) && Math.min(a.x(),b.x())-m<=Math.max(c.x(),d.x())
                && Math.max(a.z(),b.z())+m>=Math.min(c.z(),d.z()) && Math.min(a.z(),b.z())-m<=Math.max(c.z(),d.z());
    }

    // ---- the player's changes -----------------------------------------------------------------------------

    // The roads the player added in the preview whose line may pass this tile: roads between two places, and side
    // roads from a place to a road.
    private void edited(int minX,int minZ,int maxX,int maxZ,List<Supplier<List<Route>>> work) {
        if (edits.isEmpty()) return;
        for (PlanEdits.Edit e:edits.of(PlanEdits.Type.ROAD)) {
            Hub a=places.at(e.at()),b=places.at(e.to());
            if (a!=null && b!=null && editedBoxTouches(a.center(),b.center(),minX,minZ,maxX,maxZ)) work.add(()->forcedRoad(a,b));
        }
        for (PlanEdits.Edit e:edits.of(PlanEdits.Type.BRANCH)) {
            Hub from=places.at(e.at()),toward=places.at(e.road().a());
            if (from==null || toward==null) continue;
            // The side road ends on its road, which lies between the place and the road's far end at most.
            Point far=e.road().b()!=null?e.road().b():toward.center();
            if (touches(from.center(),toward.center(),minX,minZ,maxX,maxZ) || touches(from.center(),far,minX,minZ,maxX,maxZ))
                work.add(()->branch(e));
        }
        for (PlanEdits.Edit e:edits.of(PlanEdits.Type.PATH))
            if (touchesPath(e,minX,minZ,maxX,maxZ)) work.add(()->path(e));
    }

    private static boolean touchesPath(PlanEdits.Edit e,int x0,int z0,int x1,int z1) {
        Point at=e.at();
        for (Point p:e.via()) {
            if (editedBoxTouches(at,p,x0,z0,x1,z1)) return true;
            at=p;
        }
        return editedBoxTouches(at,e.to(),x0,z0,x1,z1);
    }

    /**
     * The road of a path the player drew between two points. Each end is a place when one is there, a spot on a road
     * it joins, or open land where the road simply ends. It is laid from an end that is not on a road, so where it runs
     * into another road on the way it ends there at a junction ({@link #clear}).
     */
    List<Route> path(PlanEdits.Edit e) {
        return Caches.once(paths,e.text(),()->{
            boolean swap=e.atRoad() && !e.toRoad();
            Point p=swap?e.to():e.at(),q=swap?e.at():e.to();
            boolean teeP=swap?e.toRoad():e.atRoad(),teeQ=swap?e.atRoad():e.toRoad();
            Hub from=pathEnd(p),toward=pathEnd(q);
            var legs=timed("PATH",from,toward,()->through(e,from,toward,teeP,teeQ,swap));
            if (legs.isEmpty()) {
                String why=RoutePlanner.REFUSAL.get();
                pathRefusals.put(e.text(),why==null?"layout":why);
            }
            return remember(legs,"path",from,toward,e);
        });
    }

    // A control point is a real ground position. Validate all legs before publishing any of them.
    private List<Route> through(PlanEdits.Edit e,Hub from,Hub to,boolean teeP,boolean teeQ,boolean swap) {
        int[] budget={PATH_CROSSINGS};
        int n=e.via().size();
        if (n==0) return pathPart(from,to,teeP,teeQ,e.tier(),budget,e.road(),RoutePlanner.UNKNOWN,RoutePlanner.UNKNOWN);
        var result=new ArrayList<Route>();
        for (int i=0;i<=n;i++) {
            Hub next=i==n?to:Places.node(seed^0x6374726cL,e.via().get(swap?n-1-i:i));
            var legs=pathPart(from,next,i==0 && teeP,i==n && teeQ,e.tier(),budget,e.road(),RoutePlanner.UNKNOWN,RoutePlanner.UNKNOWN);
            if (legs.isEmpty()) return List.of();
            result.addAll(legs);
            from=next;
        }
        return result;
    }

    // Count junctions across both halves of a path. A depth cap rejects a string of crossings
    // too early on long roads, yet allows exponentially more searches when the splits are balanced.
    private static final int PATH_CROSSINGS=16;

    // A drawn road from one end to the other. Where it runs into a road of the plan it ends on it, and goes on from
    // where its way leaves that road again: across a road, the two parts meet it at one spot, a crossroads; along a
    // road, the traveller follows that road for a while. Roads never pass through each other.
    private List<Route> pathPart(Hub from,Hub toward,boolean teeFrom,boolean teeTo,Route.Tier tier,int[] remaining,PlanEdits.RoadRef replacing,int yFrom,int yTo) {
        var legs=planner.path(from,toward,teeFrom,teeTo,tier,yFrom,yTo);
        if (legs.isEmpty()) return legs;
        var roads=ordinaryNear(legs);
        // During a preview check the previous link is still present. It cannot be its own crossing.
        if (replacing!=null && origins!=null) {
            roads=new ArrayList<>(roads);
            roads.removeIf(r->{
                var o=origin(r);
                return o!=null && replacing.names(o.line(),o.a().center(),o.b()==null?null:o.b().center());
            });
        }
        var cross=crossing(legs,roads,from.center(),toward.center());
        if (cross==null) return legs;
        if (cross.length==0) return refuse("water at junction");
        if (remaining[0]--<=0) return refuse("crosses a road");
        if (TIMING) System.out.println("PATH-CROSS "+cross[0].point().x()+","+cross[0].point().z()+" to "+cross[1].point().x()+","+cross[1].point().z());
        long near2=(long)PATH_END_REACH*PATH_END_REACH*9;
        boolean nearStart=Places.distance2(cross[0].point(),from.center())<=near2,nearEnd=Places.distance2(cross[1].point(),toward.center())<=near2;
        var first=pathPart(from,Places.node(seed^0x63726f73L,cross[0].point()),teeFrom,true,tier,remaining,replacing,yFrom,cross[0].grade());
        // A road of the plan already runs from by the start to by the end: nothing to draw.
        if (first.isEmpty() && nearStart && nearEnd) return refuse("exists");
        if (first.isEmpty()) return first;
        // Where the way leaves the road near its end, that road takes the traveller there.
        if (nearEnd) return first;
        var rest=pathPart(Places.node(seed^0x6c656176L,cross[1].point()),toward,true,teeTo,tier,remaining,replacing,cross[1].grade(),yTo);
        if (rest.isEmpty()) return rest;
        var all=new ArrayList<Route>(first);
        all.addAll(rest);
        return all;
    }

    // Within PATH_END_REACH of an end a drawn road meets a road there anyway, as a road that ends on another does.
    private static final int PATH_END_REACH=32;

    /**
     * Where a drawn road first runs into a road of the plan, away from its own ends, and where its way leaves that
     * road again: the middles of that road at both spots, the same spot for a plain crossing. Null when it meets none.
     * At a bridge the two points are the dry junctions. An empty pair means no safe junction.
     */
    private BridgeSharing.Join[] crossing(List<Route> legs,List<Route> roads,Point start,Point end) {
        // The points of the drawn road in the order of travel from its start.
        var chain=legs.get(0).chain();
        var points=new ArrayList<Point>();
        Point last=start;
        for (Route leg:chain.legsInOrder()) {
            boolean forward=Places.distance2(leg.point(leg.start(),0),last)<=Places.distance2(leg.point(leg.end(),0),last);
            for (int i=0;i<=leg.end()-leg.start();i++) points.add(leg.point(forward?leg.start()+i:leg.end()-i,0));
            last=points.get(points.size()-1);
        }
        long reach2=(long)PATH_END_REACH*PATH_END_REACH;
        int width=legs.get(0).width();
        RouteChain met=null;
        Route entry=null,exit=null;
        Point in=null,out=null;
        int gap=0;
        for (Point p:points) {
            boolean clear=Places.distance2(p,start)>reach2 && Places.distance2(p,end)>reach2;
            Route on=null;
            for (Route r:roads) {
                if (met!=null && r.chain()!=met) continue;
                int reach=(r.width()+width)/2+1;
                if (r.near(p.x(),p.z(),reach) && r.contains(r.along(p)) && r.passes(p,reach)) { on=r; break; }
            }
            if (met==null) {
                if (on==null || !clear) continue;
                met=on.chain();
                entry=exit=on;
                in=on.point(on.along(p),0);
                out=in;
                continue;
            }
            // Following the road met: a few blocks off it still count, then the way has left it.
            if (on!=null) { exit=on; out=on.point(on.along(p),0); gap=0; }
            else if (++gap>8) break;
        }
        if (met==null) {
            var hit=BridgeSharing.conflict(this,legs,roads);
            if (hit==null) return null;
            entry=exit=hit.road();
            in=out=hit.at();
        }
        var first=BridgeSharing.landing(this,entry,in,start);
        var second=BridgeSharing.landing(this,exit,out,end);
        return first==null || second==null?new BridgeSharing.Join[0]:new BridgeSharing.Join[]{first,second};
    }

    // The place at an end of a path, or a point of its own there: a crossroads no other road is planned to.
    private Hub pathEnd(Point p) {
        Hub h=places.at(p);
        return h!=null?h:Places.node(seed^0x70617468L,p);
    }

    /** Whether the road of a path was laid; null when it was never planned. */
    Boolean pathLaid(PlanEdits.Edit e) {
        var legs=paths.getIfPresent(e.text());
        return legs==null?null:!legs.isEmpty();
    }

    /** Why the road of a path laid nothing (a planner refusal); null when unknown. */
    String pathRefusal(PlanEdits.Edit e) { return pathRefusals.getIfPresent(e.text()); }

    // A road added between two places, as an ordinary link: the settlement first, as a landmark's track is laid.
    private List<Route> forcedRoad(Hub a,Hub b) {
        if (merging && (a.settlement() || b.settlement())) return laid(a,b);
        if (!a.settlement() && b.settlement()) return link(b,a);
        return a.settlement() && b.settlement() && b.key()<a.key()?link(b,a):link(a,b);
    }

    /** The side road of a branch: from its place toward the road it names, ending where it first meets that road. */
    private List<Route> branch(PlanEdits.Edit e) {
        return Caches.once(branches,e.text(),()->{
            Hub from=places.at(e.at());
            var ref=e.road();
            Hub a=places.at(ref.a()),b=ref.b()==null?null:places.at(ref.b());
            if (from==null || a==null || ref.b()!=null && b==null) return List.of();
            var road=roadOf(ref.line(),a,b);
            if (road.isEmpty()) {
                branchRefusals.put(e.text(),"road");
                return List.of();
            }
            // It heads for the end of that road nearer to it, and stops where it first meets the road on the way.
            Hub toward=b!=null && distance2(from,b)<distance2(from,a)?b:a;
            var legs=timed("BRANCH",from,toward,()->clear(from,more->{
                var all=new ArrayList<Route>(road);
                for (Route r:more) if (!all.contains(r)) all.add(r);
                return planner.onward(from,toward,all,false);
            }));
            if (legs.isEmpty()) {
                String why=RoutePlanner.REFUSAL.get();
                branchRefusals.put(e.text(),why==null?"layout":why);
            }
            return remember(legs,"branch",from,null,e);
        });
    }

    /** The legs of one road of the plan, as a branch or a cut names it. */
    List<Route> roadOf(String line,Hub a,Hub b) {
        return switch (line) {
            case "link" -> b==null?List.of():forcedRoad(a,b);
            case "climb" -> a.kind()==Kind.VILLAGE?climb(a):climbToLandmark(a);
            case "forgotten" -> { Hub home=nearestSettlement(a,FORGOTTEN_REACH); yield home==null?List.of():forgotten(a,home); }
            case "onward" -> onward(a);
            case "distant" -> distant(a);
            default -> List.of();
        };
    }

    private List<Route> climbToLandmark(Hub landmark) {
        Hub home=nearestSettlement(landmark);
        return home==null?List.of():climb(home,landmark);
    }

    private List<Route> remember(List<Route> legs,String line,Hub a,Hub b,PlanEdits.Edit edit) {
        var current=origins;
        if (current!=null && !legs.isEmpty()) {
            var origin=new Origin(line,a,b,edit);
            for (Route r:legs) current.put(r,origin);
        }
        return legs;
    }

    /** Where a road of the plan came from, while the preview is open. */
    Origin origin(Route route) {
        var current=origins;
        return current==null?null:current.get(route);
    }

    /** Why the ordinary road between two places was not built; null when it was, or when it was never planned. */
    String refusal(Hub a,Hub b) {
        if (edits.cut("link",a,b) || edits.cut("link",b,a)) return REMOVED.refusal();
        // A road the player added may be planned from either end.
        var plan=links.getIfPresent(new Link(a.key(),b.key()));
        if (plan==null) plan=links.getIfPresent(new Link(b.key(),a.key()));
        return plan==null?null:plan.refusal();
    }

    /** Whether the side road of a branch was laid; null when it was never planned. */
    Boolean branchLaid(PlanEdits.Edit e) {
        var legs=branches.getIfPresent(e.text());
        return legs==null?null:!legs.isEmpty();
    }

    /** Why the side road of a branch laid nothing (a planner refusal, or "road"); null when unknown. */
    String branchRefusal(PlanEdits.Edit e) { return branchRefusals.getIfPresent(e.text()); }

    /** The settlements within a link's reach of a place, nearest first. */
    List<Hub> neighbours(Hub a) { return settlementsNear(a); }

    private static List<Route> timed(String what,Hub a,Hub b,Supplier<List<Route>> plan) {
        long started=System.nanoTime();
        RoutePlanner.REFUSAL.set("layout");
        List<Route> legs;
        try { legs=plan.get(); }
        catch (CancellationException e) { throw e; }
        catch (RuntimeException | LinkageError e) {
            RoadLog.failed("The road from "+a.center().x()+", "+a.center().z()+" to "+b.center().x()+", "+b.center().z(),e);
            legs=List.of();
        }
        if (TIMING) System.out.println(what+" "+a.center().x()+","+a.center().z()+" "+b.center().x()+","+b.center().z()
                +" "+(System.nanoTime()-started)/1000000+" ms "+legs.size()+" legs"+(legs.isEmpty()?" "+RoutePlanner.REFUSAL.get():""));
        return legs;
    }
}
