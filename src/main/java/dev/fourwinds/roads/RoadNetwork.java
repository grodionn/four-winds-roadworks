package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.Places.Hub;
import dev.fourwinds.roads.Places.Kind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadLocalRandom;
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
    private static final int REACH=MAX_LINK+RouteSearch.wander(MAX_LINK);
    private static final Map<ServerLevel,RoadNetwork> WORLDS=new WeakHashMap<>();
    private static final boolean TIMING=Boolean.getBoolean("fourwinds.timeLinks");

    final long seed;
    final GroundSurvey ground;
    final Places places;
    final boolean tfc;
    // False in a world without open country: a superflat or debug world, or a sky-block void.
    private final boolean open;
    private final LinkPlanner planner;
    private final NetworkDump dump;
    private record Link(long a,long b) {}
    private final Cache<Link,List<Route>> links=CacheBuilder.newBuilder().maximumSize(4096).build();
    private final Cache<Long,List<Route>> tiles=CacheBuilder.newBuilder().maximumSize(8192).build();
    private final Cache<Route,RouteSurvey> surveys=CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long,Optional<Hub>> rescues=CacheBuilder.newBuilder().maximumSize(4096).build();

    private RoadNetwork(ServerLevel level) {
        // A world just loaded reads the settings afresh, so a change applies to the next world opened.
        RoadConfig.load();
        seed=level.getSeed();
        ground=GroundSurvey.of(level);
        tfc=RoadMaterials.isTfc(level);
        open=countryside(level);
        places=new Places(level,ground);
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

    /** Every route that passes within a few blocks of this chunk. */
    List<Route> near(ChunkPos chunk) {
        if (!open) return List.of();
        dump.write();
        int cx=RoadGame.chunkX(chunk),cz=RoadGame.chunkZ(chunk);
        int tileX=Math.floorDiv(cx*16,TILE),tileZ=Math.floorDiv(cz*16,TILE);
        var tile=Caches.once(tiles,RoadGame.chunkKey(tileX,tileZ),()->routesFor(tileX,tileZ));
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
        if (level.dimension()!=Level.OVERWORLD) return false;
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

    List<Route> routesFor(int tileX,int tileZ) {
        int minX=tileX*TILE,minZ=tileZ*TILE,maxX=minX+TILE-1,maxZ=minZ+TILE-1;
        Point middle=new Point(minX+TILE/2,minZ+TILE/2);
        var work=new ArrayList<Supplier<List<Route>>>();
        // A road passing this tile has both ends within one link's length of it.
        var candidates=places.hubs(middle,REACH+TILE);
        for (Hub a:candidates) {
            if (!a.settlement()) continue;
            for (Hub b:candidates)
                if (b.settlement() && b.key()>a.key() && distance2(a,b)<=(long)MAX_LINK*MAX_LINK
                        && boxTouches(a.center(),b.center(),minX,minZ,maxX,maxZ)) work.add(()->wanted(a,b)?link(a,b):List.of());
        }
        for (Hub landmark:places.hubs(middle,TRACK_LINK+RouteSearch.wander(TRACK_LINK)+TILE)) {
            if (landmark.settlement()) continue;
            Hub home=nearestSettlement(landmark);
            if (home!=null && boxTouches(landmark.center(),home.center(),minX,minZ,maxX,maxZ)) work.add(()->link(home,landmark));
        }
        // Each worker takes the links in its own order. Chunks round a new spawn all need the same links, so they plan
        // different ones side by side instead of queueing behind the first. Each link comes out the same either way.
        Collections.shuffle(work,ThreadLocalRandom.current());
        var found=new HashSet<Route>();
        for (var routes:PlanningJobs.all(work)) found.addAll(routes);
        var result=new ArrayList<Route>();
        for (Route r:found) if (r.near((minX+maxX)/2,(minZ+maxZ)/2,TILE/2+32)) result.add(r);
        result.sort(Comparator.comparingInt(Route::route).thenComparingInt(Route::start).thenComparing(Route::eastWest));
        return List.copyOf(result);
    }

    // A route may wander off the straight line between its ends, as far as its search was allowed to go.
    private static boolean boxTouches(Point a,Point b,int minX,int minZ,int maxX,int maxZ) {
        int m=RouteSearch.wander(Math.sqrt(Places.distance2(a,b)))+32;
        return Math.max(a.x(),b.x())+m>=minX && Math.min(a.x(),b.x())-m<=maxX
                && Math.max(a.z(),b.z())+m>=minZ && Math.min(a.z(),b.z())-m<=maxZ;
    }

    // ---- which places are linked ------------------------------------------------------------------------

    private static long distance2(Hub a,Hub b) { return Places.distance2(a.center(),b.center()); }

    // Two natural neighbours are always linked. Any other link exists only to rescue a place cut off from all of its
    // neighbours. That is only ever one of the few nearest places, so the rest are skipped without planning anything.
    private boolean wanted(Hub a,Hub b) { return linked(a,b) || rescuedBy(a,b) || rescuedBy(b,a); }

    private boolean rescuedBy(Hub a,Hub b) {
        return fallbacks(a).contains(b) && rescue(a).filter(h->h.key()==b.key()).isPresent();
    }

    // Two places share a road when no third place is nearer to both. Ties fall to the lower key.
    private boolean linked(Hub a,Hub b) {
        long ab=distance2(a,b);
        if (ab>(long)MAX_LINK*MAX_LINK) return false;
        // Anything nearer to both ends lies inside the lens between them, within 0.87 of their distance of the middle.
        var mid=new Point((a.center().x()+b.center().x())/2,(a.center().z()+b.center().z())/2);
        for (Hub c:places.hubs(mid,(int)Math.ceil(Math.sqrt(ab)*0.87)+2)) {
            if (!c.settlement() || c.key()==a.key() || c.key()==b.key()) continue;
            long ac=distance2(a,c),bc=distance2(b,c);
            if (Math.max(ac,bc)<ab) return false;
        }
        return true;
    }

    /** The trunk roads that meet at a crossroads. */
    List<Route> trunks(Hub crossroads) {
        var trunks=new ArrayList<Route>();
        for (Hub other:places.hubs(crossroads.center(),MAX_LINK))
            if (other.kind()==Kind.WAYPOINT && other.key()!=crossroads.key() && linked(crossroads,other)) trunks.addAll(link(crossroads,other));
        return trunks;
    }

    // A settlement whose natural links all failed, across a lake or up a cliff, is joined instead to the nearest
    // place it can reach, so no village or crossroads is left without a road while a sensible one exists.
    private Optional<Hub> rescue(Hub a) {
        return Caches.once(rescues,a.key(),()->{
            for (Hub b:settlementsNear(a)) if (linked(a,b) && !link(a,b).isEmpty()) return Optional.empty();
            for (Hub b:fallbacks(a)) if (!link(a,b).isEmpty()) return Optional.of(b);
            return Optional.empty();
        });
    }

    // The settlements within reach of a place, nearest first.
    private List<Hub> settlementsNear(Hub a) {
        var near=new ArrayList<Hub>();
        for (Hub b:places.hubs(a.center(),MAX_LINK)) if (b.settlement() && b.key()!=a.key()) near.add(b);
        near.sort(Comparator.comparingLong((Hub b)->distance2(a,b)).thenComparingLong(Hub::key));
        return near;
    }

    // The three nearest places that are not natural neighbours: the only ones a rescue link may reach.
    private List<Hub> fallbacks(Hub a) {
        var out=new ArrayList<Hub>();
        for (Hub b:settlementsNear(a)) if (!linked(a,b) && out.size()<3) out.add(b);
        return out;
    }

    private Hub nearestSettlement(Hub landmark) {
        Hub best=null;
        long bestDistance=(long)TRACK_LINK*TRACK_LINK;
        for (Hub h:places.hubs(landmark.center(),TRACK_LINK)) {
            if (!h.settlement()) continue;
            long d=distance2(h,landmark);
            if (d<bestDistance || d==bestDistance && best!=null && h.key()<best.key()) { best=h; bestDistance=d; }
        }
        return best;
    }

    private List<Route> link(Hub a,Hub b) {
        return Caches.once(links,new Link(a.key(),b.key()),()->{
            long started=System.nanoTime();
            RoutePlanner.REFUSAL.set("layout");
            List<Route> legs;
            // A link that cannot be planned is remembered as no link, so every chunk along it leaves it out alike.
            try { legs=planner.plan(a,b); }
            catch (CancellationException e) { throw e; }
            catch (RuntimeException | LinkageError e) {
                RoadLog.failed("The road from "+a.center().x()+", "+a.center().z()+" to "+b.center().x()+", "+b.center().z(),e);
                legs=List.of();
            }
            if (TIMING) System.out.println("LINK "+a.center().x()+","+a.center().z()+" "+b.center().x()+","+b.center().z()
                    +" "+(System.nanoTime()-started)/1000000+" ms "+legs.size()+" legs"+(legs.isEmpty()?" "+RoutePlanner.REFUSAL.get():""));
            return legs;
        });
    }
}
