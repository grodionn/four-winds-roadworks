package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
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
import java.util.WeakHashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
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
    // A planned link, with why the planner refused it when it did.
    private record Planned(List<Route> legs,String refusal) {}
    private final Cache<Link,Planned> links=CacheBuilder.newBuilder().maximumSize(4096).build();
    // Roads added by the road styles, each worked out once from the ordinary network alone: mountain roads to the
    // places it could not reach (by the place's key), and forgotten roads (by the ruin's key).
    private final Cache<Long,List<Route>> climbs=CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long,List<Route>> forgotten=CacheBuilder.newBuilder().maximumSize(2048).build();
    // Onward roads from dead-end crossroads and from villages no road reached (by the place's key), and tracks to
    // landmarks the ordinary track did not reach (by the landmark's key).
    private final Cache<Long,List<Route>> onwards=CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long,Heading> headings=CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Long,List<Route>> distant=CacheBuilder.newBuilder().maximumSize(2048).build();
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
        if (RoadConfig.styles()) additions(candidates,middle,minX,minZ,maxX,maxZ,work);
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

    private Hub nearestSettlement(Hub landmark) { return nearestSettlement(landmark,TRACK_LINK); }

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
            String refusal=legs.isEmpty()?RoutePlanner.REFUSAL.get():null;
            if (TIMING) System.out.println("LINK "+a.center().x()+","+a.center().z()+" "+b.center().x()+","+b.center().z()
                    +" "+(System.nanoTime()-started)/1000000+" ms "+legs.size()+" legs"+(legs.isEmpty()?" "+refusal:""));
            return new Planned(legs,refusal);
        });
    }

    // ---- roads added by the road styles -----------------------------------------------------------------
    //
    // Each is worked out from the ordinary network alone, which it never changes: an ordinary link is planned exactly as
    // before, and only the additions read it. So a world keeps every road it had, and gains these.

    private static final int FORGOTTEN_REACH=384, FORGOTTEN_SHORTEST=96, FORGOTTEN_ROWS=48, CLIMB_TRIES=2;
    private static final long FORGOTTEN_SALT=0x0f0e6077e5a1eL;

    private void additions(List<Hub> candidates,Point middle,int minX,int minZ,int maxX,int maxZ,List<Supplier<List<Route>>> work) {
        if (RoadConfig.SWITCHBACKS.get()) {
            for (Hub v:candidates) {
                if (v.kind()!=Kind.VILLAGE) continue;
                for (Hub b:candidates)
                    if (b.settlement() && b.key()!=v.key() && distance2(v,b)<=(long)MAX_LINK*MAX_LINK
                            && boxTouches(v.center(),b.center(),minX,minZ,maxX,maxZ)) { work.add(()->climb(v)); break; }
            }
            for (Hub landmark:places.hubs(middle,TRACK_LINK+RouteSearch.wander(TRACK_LINK)+TILE)) {
                if (landmark.settlement()) continue;
                Hub home=nearestSettlement(landmark);
                if (home!=null && boxTouches(landmark.center(),home.center(),minX,minZ,maxX,maxZ)) work.add(()->climb(home,landmark));
            }
        }
        if (RoadConfig.ONWARD_ROADS.get()) {
            for (Hub w:candidates) {
                if (!w.settlement()) continue;
                for (Hub b:candidates)
                    if (b.settlement() && b.key()!=w.key() && distance2(w,b)<=(long)ONWARD_REACH*ONWARD_REACH
                            && boxTouches(w.center(),b.center(),minX,minZ,maxX,maxZ)) {
                        // Only the places its road may head for count: a crossroads whose road would leave the other
                        // way is not planned for this tile.
                        work.add(()->{
                            for (Hub to:heading(w).places())
                                if (boxTouches(w.center(),to.center(),minX,minZ,maxX,maxZ)) return onward(w);
                            return List.of();
                        });
                        break;
                    }
            }
            for (Hub landmark:places.hubs(middle,MAX_LINK+RouteSearch.wander(MAX_LINK)+TILE)) {
                if (landmark.settlement()) continue;
                for (Hub b:destinations(landmark))
                    if (boxTouches(landmark.center(),b.center(),minX,minZ,maxX,maxZ)) { work.add(()->distant(landmark)); break; }
            }
        }
        double share=RoadConfig.FORGOTTEN_ROADS.get();
        if (share<=0) return;
        for (Hub ruin:places.ruins(middle,FORGOTTEN_REACH+RouteSearch.wander(FORGOTTEN_REACH)+TILE)) {
            if (roll(seed^FORGOTTEN_SALT,ruin.center().x(),ruin.center().z(),1000)>=share*1000) continue;
            Hub home=nearestSettlement(ruin,FORGOTTEN_REACH);
            if (home!=null && boxTouches(ruin.center(),home.center(),minX,minZ,maxX,maxZ)) work.add(()->forgotten(ruin,home));
        }
    }

    // The ordinary road between two settlements, as routesFor lays it: the one with the lower key first.
    private List<Route> built(Hub a,Hub b) { return a.key()<b.key()?link(a,b):link(b,a); }
    private Planned builtPlan(Hub a,Hub b) { return a.key()<b.key()?planned(a,b):planned(b,a); }

    // A link refused for its climb rather than for water: the search ran out of budget, or the grade it found would
    // need too deep a cutting or too high a bank.
    private static boolean steep(String refusal) {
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
            if (!stranded(v)) return List.of();
            int tries=0;
            for (Hub b:settlementsNear(v)) {
                if (!linked(v,b) || !steep(builtPlan(v,b).refusal())) continue;
                var legs=timed("CLIMB",v,b,()->clear(v,roads->v.key()<b.key()?planner.climb(v,b,roads):planner.climb(b,v,roads)));
                if (!legs.isEmpty() || ++tries>=CLIMB_TRIES) return legs;
            }
            return List.of();
        });
    }

    /** The mountain road to a landmark whose track was refused for its climb. */
    private List<Route> climb(Hub home,Hub landmark) {
        return Caches.once(climbs,landmark.key(),()->steep(planned(home,landmark).refusal())
                ?timed("CLIMB",home,landmark,()->clear(landmark,roads->planner.climb(home,landmark,roads))):List.of());
    }

    /**
     * The forgotten road from a ruin: to the nearest settlement, ending where it first meets one of that settlement's
     * ordinary roads. Dropped when it would be no more than a stub.
     */
    private List<Route> forgotten(Hub ruin,Hub home) {
        return Caches.once(forgotten,ruin.key(),()->{
            if (distance2(ruin,home)<(long)FORGOTTEN_SHORTEST*FORGOTTEN_SHORTEST) return List.of();
            var roads=new ArrayList<Route>();
            for (Hub b:settlementsNear(home))
                if (linked(home,b) && corridorsMeet(ruin.center(),home.center(),home.center(),b.center())) roads.addAll(built(home,b));
            var legs=timed("FORGOTTEN",ruin,home,()->clear(ruin,more->{
                var all=new ArrayList<Route>(roads);
                for (Route r:more) if (!all.contains(r)) all.add(r);
                return planner.forgotten(ruin,home,all);
            }));
            int rows=0;
            for (Route r:legs) rows+=r.length();
            return rows<FORGOTTEN_ROWS?List.of():legs;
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
    private static final int ONWARD_REACH=MAX_LINK, ONWARD_CLIMB=560;
    private static final int ONWARD_TRIES=2, ONWARD_SHORTEST=64, ONWARD_LOOK=48;
    // A road on from a crossroads leaves at least this far round from the road that is there: cos 70 degrees.
    private static final double ONWARD_TURN=0.342;

    /** The road on from a crossroads with a single road, or to a village no road reaches. */
    private List<Route> onward(Hub w) {
        return Caches.once(onwards,w.key(),()->{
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
        });
    }

    // The roads a dead end already has, and the places its road on may head for, in the order they are tried. Worked
    // out before any of them is tried, so a tile can tell whether that road may pass it without laying it.
    private record Heading(List<Route> own,List<Hub> places) {}

    private Heading heading(Hub w) {
        return Caches.once(headings,w.key(),()->{
            var near=settlementsNear(w);
            var arms=arms(w,near,deadEndArms(w));
            if (!deadEnd(w,arms)) return new Heading(List.of(),List.of());
            Point away=w.kind()==Kind.WAYPOINT?ahead(arms.own(),w):null;
            var places=new ArrayList<Hub>();
            int fresh=0;
            for (Hub b:near) {
                if (distance2(w,b)>(long)ONWARD_REACH*ONWARD_REACH || fresh>=ONWARD_TRIES) break;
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

    private record Arms(List<Route> own,List<Hub> partners) {}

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
                if (partners.size()>=enough) return new Arms(own,partners);
                if (pass==0?!linked(w,b):linked(w,b) || !wanted(w,b)) continue;
                var legs=built(w,b);
                if (!legs.isEmpty() && endsAt(legs,w)) { own.addAll(legs); partners.add(b); }
            }
        if (w.kind()==Kind.WAYPOINT && partners.isEmpty() && RoadConfig.SWITCHBACKS.get())
            for (Hub v:near) {
                if (v.kind()!=Kind.VILLAGE) continue;
                var legs=climb(v);
                if (!legs.isEmpty() && endsAt(legs,w)) { own.addAll(legs); partners.add(v); }
            }
        return new Arms(own,partners);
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
        return Caches.once(distant,landmark.key(),()->{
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
        });
    }

    // The settlements a landmark's distant track is tried toward: the nearest within a link's length.
    private List<Hub> destinations(Hub landmark) {
        var near=new ArrayList<Hub>();
        for (Hub b:places.hubs(landmark.center(),MAX_LINK)) if (b.settlement()) near.add(b);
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
        var crossed=crossed(legs,roads);
        if (crossed.isEmpty()) return legs;
        if (!legs.get(0).chain().head().target().equals(place.center())) return refuse("crosses a road");
        legs=plan.apply(crossed);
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
        var candidates=places.hubs(middle,REACH+half);
        for (Hub a:candidates) {
            if (!a.settlement()) continue;
            for (Hub b:candidates)
                if (b.settlement() && b.key()>a.key() && distance2(a,b)<=(long)MAX_LINK*MAX_LINK
                        && boxTouches(a.center(),b.center(),minX,minZ,maxX,maxZ) && wanted(a,b)) found.addAll(link(a,b));
        }
        for (Hub landmark:places.hubs(middle,TRACK_LINK+RouteSearch.wander(TRACK_LINK)+half)) {
            if (landmark.settlement()) continue;
            Hub home=nearestSettlement(landmark);
            if (home!=null && boxTouches(landmark.center(),home.center(),minX,minZ,maxX,maxZ)) found.addAll(link(home,landmark));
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
