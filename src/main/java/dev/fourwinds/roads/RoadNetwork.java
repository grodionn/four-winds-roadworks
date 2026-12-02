package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * The roads of one world. Settlements and landmarks are predicted from the seed's structure placements, open
 * country gets the odd crossroads, and each place is joined only to its natural neighbours: two places are
 * linked when no third place lies closer to both of them. Nothing here reads a generated chunk, so every
 * chunk sees the same network whatever order the world is explored in.
 */
final class RoadNetwork {
    enum Kind { VILLAGE, PIXIES, LANDMARK, WAYPOINT }
    /** A place on the network. Its streets and buildings are laid out only when a road actually reaches it. */
    record Hub(long key,Kind kind,Point center,String label,ChunkPos start,net.minecraft.core.Holder<?> structure) {
        boolean settlement() { return kind==Kind.VILLAGE || kind==Kind.WAYPOINT; }
    }
    record Layout(List<Point> doors,List<RoadSection.Parcel> parcels) {}

    static final Object PIXIES=RoadGame.id("iceandfire","pixie_village");
    // A crossroads stands in every MACRO square of open country, so the trunk roads reach right across the land.
    static final int CELL=512, MACRO=640, MAX_LINK=900, TRACK_LINK=560, TILE=256;
    private static final int WAYPOINT_CLEARANCE=300, SPAWN_CLEARANCE=200;
    private static final int REACH=MAX_LINK+RoutePlanner.wander(MAX_LINK);
    // Every eight blocks passed beside a building cost as much as this many blocks of level road.
    private static final int NEAR_BUILDINGS=480;
    private static final Map<ServerLevel,RoadNetwork> WORLDS=new WeakHashMap<>();

    // Held weakly: this network is the value kept for its world in WORLDS, and a strong reference from here would
    // keep a closed world in memory for as long as the game runs.
    private final WeakReference<ServerLevel> world;
    final long seed;
    final GroundSurvey ground;
    final boolean tfc;
    /** False in a world without open country: a superflat or debug world, or a sky-block void. */
    final boolean open;
    private final int sea;
    /** Where the generator starts looking for the world spawn. A crossroads is put close to it. */
    private final Point spawn;
    private final Cache<Long,List<Hub>> sites=CacheBuilder.newBuilder().maximumSize(4096).build();
    private final Cache<Long,Optional<Hub>> waypoints=CacheBuilder.newBuilder().maximumSize(4096).build();
    private record Link(long a,long b) {}
    private final Cache<Link,List<Route>> links=CacheBuilder.newBuilder().maximumSize(4096).build();
    private final Cache<Long,List<Route>> tiles=CacheBuilder.newBuilder().maximumSize(8192).build();
    private final Cache<Route,RouteSurvey> surveys=CacheBuilder.newBuilder().maximumSize(2048).build();
    private final Cache<Hub,Layout> layouts=CacheBuilder.newBuilder().maximumSize(1024).build();

    private RoadNetwork(ServerLevel level) {
        world=new WeakReference<>(level);
        seed=level.getSeed();
        ground=GroundSurvey.of(level);
        tfc=RoadMaterials.isTfc(level);
        sea=level.getSeaLevel();
        open=countryside(level);
        Point target;
        try { var at=RoadGame.spawnTarget(level); target=new Point(at.getX(),at.getZ()); }
        catch (RuntimeException e) { target=new Point(0,0); }
        spawn=target;
        if (TIMING) System.out.println("SPAWN "+spawn.x()+" "+spawn.z()+(open?"":" closed"));
    }

    // Roads cross real land. A flat or debug world has none, and a sky-block pack often generates a void Overworld
    // from noise settings or a generator of its own, so any other generator is sounded at a few points first.
    private static boolean countryside(ServerLevel level) {
        var generator=level.getChunkSource().getGenerator();
        if (generator instanceof net.minecraft.world.level.levelgen.FlatLevelSource
                || generator instanceof net.minecraft.world.level.levelgen.DebugLevelSource) return false;
        int land=0;
        for (int i=-2;i<=2;i++) for (int j=-2;j<=2;j++)
            if (RoadGame.baseHeight(level,i*CELL,j*CELL,net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG)
                    >RoadGame.minY(level)+8) land++;
        return land>=8;
    }

    /** The world itself. Work still going on after it was closed is cancelled. */
    private ServerLevel world() {
        var level=world.get();
        if (level==null) throw new java.util.concurrent.CancellationException("The world was closed");
        return level;
    }

    static RoadNetwork of(ServerLevel level) {
        synchronized (WORLDS) { return WORLDS.computeIfAbsent(level,RoadNetwork::new); }
    }

    // Development aid: -Dfourwinds.dumpNetwork=x1,z1,x2,z2,file writes the planned network and a coarse map of the
    // undecorated ground for that square, without generating any chunk.
    private static final String DUMP=System.getProperty("fourwinds.dumpNetwork");
    private volatile boolean dumped;

    private void dump() {
        if (DUMP==null || dumped) return;
        synchronized (this) {
            if (dumped) return;
            dumped=true;
            String[] part=DUMP.split(",",5);
            int x1=Integer.parseInt(part[0]),z1=Integer.parseInt(part[1]),x2=Integer.parseInt(part[2]),z2=Integer.parseInt(part[3]);
            try (var out=new java.io.PrintWriter(java.nio.file.Files.newBufferedWriter(java.nio.file.Path.of(part[4])))) {
                for (int x=x1;x<=x2;x+=16) for (int z=z1;z<=z2;z+=16) {
                    int s=ground.estimate(x,z);
                    out.println("g "+x+" "+z+" "+(s>>1)+" "+(s&1)+" "+(ocean(x,sea,z)?1:0));
                }
                var seen=new java.util.HashSet<Long>();
                for (Hub h:hubs(new Point((x1+x2)/2,(z1+z2)/2),Math.max(x2-x1,z2-z1)))
                    if (seen.add(h.key())) out.println("h "+h.kind()+" "+h.center().x()+" "+h.center().z()+" "+h.label());
                out.flush();
                var written=new java.util.HashSet<Integer>();
                boolean spans=Boolean.getBoolean("fourwinds.dumpSpans");
                for (int tx=Math.floorDiv(x1,TILE);tx<=Math.floorDiv(x2,TILE);tx++)
                    for (int tz=Math.floorDiv(z1,TILE);tz<=Math.floorDiv(z2,TILE);tz++)
                        for (Route r:routesFor(tx,tz)) {
                            if (!written.add(r.id())) continue;
                            var line=new StringBuilder("r "+r.id()+" "+r.tier()+" "+r.first().kind()+" "+r.last().kind());
                            var survey=spans?survey(r):null;
                            for (int t=r.start();t<=r.end();t+=4) {
                                Point p=r.point(t,0);
                                int mark=survey==null?0:survey.span(t)!=null?1:survey.viaduct(t)!=null?2:survey.inside(t)?3:0;
                                line.append(' ').append(p.x()).append(',').append(p.z()).append(',').append(mark);
                            }
                            out.println(line);
                            // For each bridged row: is the ground dry a little way out on either side of the deck?
                            if (survey!=null && Boolean.getBoolean("fourwinds.dumpShore")) {
                                var shore=new StringBuilder("s "+r.id());
                                int reach=r.width()/2+3;
                                for (int t=r.start();t<=r.end();t++) {
                                    if (survey.span(t)==null) continue;
                                    Point left=survey.point(t,-reach),right=survey.point(t,reach);
                                    int l=ground.surface(left.x(),left.z()),rr=ground.surface(right.x(),right.z());
                                    shore.append(' ').append(t).append(',').append((l&1)==0?1:0).append(',').append((rr&1)==0?1:0);
                                }
                                out.println(shore);
                            }
                            String probe=System.getProperty("fourwinds.dumpProbe");
                            if (probe!=null) {
                                String[] q=probe.split(",");
                                var at=new Point(Integer.parseInt(q[0]),Integer.parseInt(q[1]));
                                int radius=Integer.parseInt(q[2]);
                                for (int t=r.start();t<=r.end();t+=2) {
                                    Point p=r.point(t,0);
                                    if (p.distanceTo(at)>radius) continue;
                                    int e=ground.estimate(p.x(),p.z()),x=ground.surface(p.x(),p.z());
                                    out.println("p "+r.id()+" "+t+" "+p.x()+" "+p.z()+" est "+(e>>1)+" "+(e&1)+" exact "+(x>>1)+" "+(x&1));
                                }
                            }
                            out.flush();
                        }
                out.println("done");
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
    }

    /** Every route that passes within a few blocks of this chunk. */
    List<Route> near(ChunkPos chunk) {
        if (!open) return List.of();
        dump();
        long key=RoadGame.chunkKey(Math.floorDiv(RoadGame.chunkX(chunk)*16,TILE),Math.floorDiv(RoadGame.chunkZ(chunk)*16,TILE));
        var tile=once(tiles,key,()->routesFor(Math.floorDiv(RoadGame.chunkX(chunk)*16,TILE),Math.floorDiv(RoadGame.chunkZ(chunk)*16,TILE)));
        var result=new ArrayList<Route>();
        for (Route route:tile) if (route.touchesChunk(RoadGame.chunkX(chunk),RoadGame.chunkZ(chunk),24)) result.add(route);
        return result;
    }

    // A lake from the next chunk can be placed before or after the road beside it is built, and a lake refuses
    // ground the road has already cut. The road would then come out differently with the order the chunks were
    // decorated in. A lake that would reach a planned road is left out, whichever comes first.
    private static final int LAKE_REACH=8, LAKE_CLEARANCE=12;

    /** True when a lake of the generator's lake feature placed at this origin would reach a planned road. */
    static boolean keepsLakeOff(net.minecraft.world.level.WorldGenLevel region,BlockPos origin) {
        var level=region.getLevel();
        if (level.dimension()!=net.minecraft.world.level.Level.OVERWORLD) return false;
        int minX=origin.getX()-LAKE_REACH,maxX=origin.getX()+LAKE_REACH-1,minZ=origin.getZ()-LAKE_REACH,maxZ=origin.getZ()+LAKE_REACH-1;
        for (Route route:of(level).near(RoadGame.chunkAt(origin))) {
            int from=route.eastWest()?minX:minZ,to=route.eastWest()?maxX:maxZ;
            int lo=(route.eastWest()?minZ:minX)-LAKE_CLEARANCE-route.width(),hi=(route.eastWest()?maxZ:maxX)+LAKE_CLEARANCE+route.width();
            for (int t=from-LAKE_CLEARANCE;t<=to+LAKE_CLEARANCE;t++)
                if (route.contains(t) && route.center(t)>=lo && route.center(t)<=hi) return true;
        }
        return false;
    }

    static <K,V> V once(Cache<K,V> cache,K key,java.util.concurrent.Callable<V> make) {
        try { return cache.get(key,make); }
        catch (java.util.concurrent.ExecutionException | com.google.common.util.concurrent.UncheckedExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) throw r;
            if (e.getCause() instanceof Error r) throw r;
            throw new IllegalStateException(e.getCause());
        } catch (com.google.common.util.concurrent.ExecutionError e) {
            throw (Error)e.getCause();
        }
    }

    RouteSurvey survey(Route route) {
        return once(surveys,route,()->new RouteSurvey(this,route));
    }

    private List<Route> routesFor(int tileX,int tileZ) {
        int minX=tileX*TILE,minZ=tileZ*TILE,maxX=minX+TILE-1,maxZ=minZ+TILE-1;
        Point middle=new Point(minX+TILE/2,minZ+TILE/2);
        // A road passing this tile has both ends within one link's length of it.
        var candidates=hubs(middle,REACH+TILE);
        var pairs=new ArrayList<Hub[]>();
        for (Hub a:candidates) {
            if (!a.settlement()) continue;
            for (Hub b:candidates)
                if (b.settlement() && b.key()>a.key() && distance2(a.center(),b.center())<=(long)MAX_LINK*MAX_LINK
                        && boxTouches(a.center(),b.center(),minX,minZ,maxX,maxZ)) pairs.add(new Hub[]{a,b});
        }
        for (Hub landmark:hubs(middle,TRACK_LINK+RoutePlanner.wander(TRACK_LINK)+TILE)) {
            if (landmark.settlement()) continue;
            Hub home=nearestSettlement(landmark);
            if (home!=null && boxTouches(landmark.center(),home.center(),minX,minZ,maxX,maxZ)) pairs.add(new Hub[]{home,landmark,null});
        }
        // Each worker takes the links in its own order. Chunks round a new spawn all need the same links, so they plan
        // different ones side by side instead of queueing behind the first. Each link comes out the same either way.
        java.util.Collections.shuffle(pairs,java.util.concurrent.ThreadLocalRandom.current());
        var jobs=new ArrayList<Job>();
        for (Hub[] pair:pairs) jobs.add(new Job(()->{
            Hub a=pair[0],b=pair[1];
            // A link outside the natural neighbours exists only to rescue a place cut off from all of them. That is only
            // ever one of the few nearest places, so the rest are skipped without planning anything.
            if (pair.length==2 && !linked(a,b) && !(fallbacks(a).contains(b) && rescue(a).filter(h->h.key()==b.key()).isPresent())
                    && !(fallbacks(b).contains(a) && rescue(b).filter(h->h.key()==a.key()).isPresent())) return List.<Route>of();
            return link(a,b);
        }));
        // The planner threads take links off this list while this thread works through it too, so a tile never waits
        // for a free planner.
        if (jobs.size()>1) for (Job job:jobs) PLANNERS.execute(job::run);
        for (Job job:jobs) job.run();
        var found=new java.util.HashSet<Route>();
        for (Job job:jobs) found.addAll(job.join());
        var result=new ArrayList<Route>();
        for (Route r:found) if (r.near((minX+maxX)/2,(minZ+maxZ)/2,TILE/2+32)) result.add(r);
        result.sort(Comparator.comparingInt(Route::id).thenComparingInt(Route::start).thenComparing(Route::eastWest));
        return List.copyOf(result);
    }

    // Planning a tile's links one after another holds up every chunk waiting for that tile, while the other
    // generation threads often stand idle. A few low-priority threads plan the links of a tile side by side. Each
    // link comes out the same whichever thread plans it.
    private static final java.util.concurrent.ExecutorService PLANNERS=java.util.concurrent.Executors.newFixedThreadPool(
            Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()/2)),new java.util.concurrent.ThreadFactory() {
                private final java.util.concurrent.atomic.AtomicInteger count=new java.util.concurrent.atomic.AtomicInteger();
                @Override public Thread newThread(Runnable task) {
                    var thread=new Thread(task,"Four Winds road planner "+count.incrementAndGet());
                    thread.setDaemon(true);
                    thread.setPriority(Thread.MIN_PRIORITY);
                    return thread;
                }
            });

    /** One link of a tile, planned by whichever thread claims it first. */
    private static final class Job {
        private final java.util.function.Supplier<List<Route>> work;
        private final java.util.concurrent.atomic.AtomicBoolean claimed=new java.util.concurrent.atomic.AtomicBoolean();
        private final java.util.concurrent.CompletableFuture<List<Route>> result=new java.util.concurrent.CompletableFuture<>();

        Job(java.util.function.Supplier<List<Route>> work) { this.work=work; }

        void run() {
            if (!claimed.compareAndSet(false,true)) return;
            try { result.complete(work.get()); }
            catch (Throwable e) { result.completeExceptionally(e); }
        }

        List<Route> join() {
            try { return result.join(); }
            catch (java.util.concurrent.CompletionException e) {
                if (e.getCause() instanceof RuntimeException r) throw r;
                if (e.getCause() instanceof Error r) throw r;
                throw e;
            }
        }
    }

    // A route may wander off the straight line between its ends, as far as its search was allowed to go.
    private static boolean boxTouches(Point a,Point b,int minX,int minZ,int maxX,int maxZ) {
        int m=RoutePlanner.wander(Math.sqrt(distance2(a,b)))+32;
        return Math.max(a.x(),b.x())+m>=minX && Math.min(a.x(),b.x())-m<=maxX
                && Math.max(a.z(),b.z())+m>=minZ && Math.min(a.z(),b.z())-m<=maxZ;
    }

    // A well-mixed 64-bit hash, so keys built from nearby cells never collide in practice.
    static long mix(long z) {
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }

    private static long distance2(Point a,Point b) {
        long dx=a.x()-b.x(),dz=a.z()-b.z();
        return dx*dx+dz*dz;
    }

    // Two places share a road when no third place is nearer to both. Ties fall to the lower key.
    private boolean linked(Hub a,Hub b) {
        long ab=distance2(a.center(),b.center());
        if (ab>(long)MAX_LINK*MAX_LINK) return false;
        // Anything nearer to both ends lies inside the lens between them, within 0.87 of their distance of the middle.
        var mid=new Point((a.center().x()+b.center().x())/2,(a.center().z()+b.center().z())/2);
        for (Hub c:hubs(mid,(int)Math.ceil(Math.sqrt(ab)*0.87)+2)) {
            if (!c.settlement() || c.key()==a.key() || c.key()==b.key()) continue;
            long ac=distance2(a.center(),c.center()),bc=distance2(b.center(),c.center());
            if (Math.max(ac,bc)<ab) return false;
        }
        return true;
    }

    // A settlement whose natural links all failed, across a lake or up a cliff, is joined instead to the nearest
    // place it can reach, so no village or crossroads is left without a road while a sensible one exists.
    private final Cache<Long,Optional<Hub>> rescues=CacheBuilder.newBuilder().maximumSize(4096).build();

    private Optional<Hub> rescue(Hub a) {
        return once(rescues,a.key(),()->{
            for (Hub b:near(a)) if (linked(a,b) && !link(a,b).isEmpty()) return Optional.empty();
            for (Hub b:fallbacks(a)) if (!link(a,b).isEmpty()) return Optional.of(b);
            return Optional.empty();
        });
    }

    // The settlements within reach of a place, nearest first.
    private List<Hub> near(Hub a) {
        var near=new ArrayList<Hub>();
        for (Hub b:hubs(a.center(),MAX_LINK)) if (b.settlement() && b.key()!=a.key()) near.add(b);
        near.sort(Comparator.comparingLong((Hub b)->distance2(a.center(),b.center())).thenComparingLong(Hub::key));
        return near;
    }

    // The three nearest places that are not natural neighbours: the only ones a rescue link may reach.
    private List<Hub> fallbacks(Hub a) {
        var out=new ArrayList<Hub>();
        for (Hub b:near(a)) if (!linked(a,b) && out.size()<3) out.add(b);
        return out;
    }

    private Hub nearestSettlement(Hub landmark) {
        Hub best=null;
        long bestDistance=(long)TRACK_LINK*TRACK_LINK;
        for (Hub h:hubs(landmark.center(),TRACK_LINK)) {
            if (!h.settlement()) continue;
            long d=distance2(h.center(),landmark.center());
            if (d<bestDistance || d==bestDistance && best!=null && h.key()<best.key()) { best=h; bestDistance=d; }
        }
        return best;
    }

    // ---- places -----------------------------------------------------------------------------------------

    List<Hub> hubs(Point around,int radius) {
        var result=new ArrayList<Hub>();
        long r2=(long)radius*radius;
        for (int cx=Math.floorDiv(around.x()-radius,CELL);cx<=Math.floorDiv(around.x()+radius,CELL);cx++)
            for (int cz=Math.floorDiv(around.z()-radius,CELL);cz<=Math.floorDiv(around.z()+radius,CELL);cz++)
                for (Hub h:sites(cx,cz)) if (distance2(h.center(),around)<=r2) result.add(h);
        for (int mx=Math.floorDiv(around.x()-radius,MACRO);mx<=Math.floorDiv(around.x()+radius,MACRO);mx++)
            for (int mz=Math.floorDiv(around.z()-radius,MACRO);mz<=Math.floorDiv(around.z()+radius,MACRO);mz++) {
                var w=waypoint(mx,mz);
                if (w.isPresent() && distance2(w.get().center(),around)<=r2) result.add(w.get());
            }
        return result;
    }

    private List<Hub> sites(int cx,int cz) {
        return once(sites,RoadGame.chunkKey(cx,cz),()->predict(cx,cz));
    }

    private List<Hub> predict(int cx,int cz) {
        var level=world();
        if (!VillageAccess.enabled(level)) return List.of();
        var registry=RoadApi.registry(level.registryAccess(),RoadApi.STRUCTURE);
        var result=new ArrayList<Hub>();
        int minChunk=cx*CELL/16,minChunkZ=cz*CELL/16,size=CELL/16;
        var claimed=new java.util.HashSet<Long>();
        for (boolean landmark:new boolean[]{false,true}) {
            var tag=RoadApi.tag(registry,landmark?VillageAccess.LANDMARKS:VillageAccess.DESTINATIONS);
            if (tag.isEmpty()) continue;
            for (var target:tag.get()) {
                var id=target.unwrapKey().map(RoadGame::keyId).orElse(null);
                for (var placement:VillageAccess.placementsOf(level,target)) {
                    if (!(placement instanceof RandomSpreadStructurePlacement spread)) continue;
                    int step=spread.spacing();
                    for (int x=Math.floorDiv(minChunk,step)*step;x<minChunk+size;x+=step)
                        for (int z=Math.floorDiv(minChunkZ,step)*step;z<minChunkZ+size;z+=step) {
                            ChunkPos pos=VillageAccess.potential(spread,seed,x,z);
                            if (RoadGame.chunkX(pos)<minChunk || RoadGame.chunkX(pos)>=minChunk+size || RoadGame.chunkZ(pos)<minChunkZ || RoadGame.chunkZ(pos)>=minChunkZ+size) continue;
                            if (claimed.contains(RoadGame.chunkKey(pos)) || !VillageAccess.isStart(level,placement,pos)) continue;
                            int y=ground.estimate(pos.getMiddleBlockX(),pos.getMiddleBlockZ())>>1;
                            BlockPos at;
                            // Only a structure whose biome fits is located, and none of its pieces are assembled yet.
                            try { at=HeightMemo.during(()->VillageAccess.locate(level,target,pos,y)); }
                            catch (RuntimeException | LinkageError e) { RoadLog.failed("Finding the structure "+id,e); continue; }
                            if (at==null) continue;
                            claimed.add(RoadGame.chunkKey(pos));
                            long key=mix(mix(seed^RoadGame.chunkKey(pos))^(id==null?0:id.hashCode()));
                            boolean pixies=PIXIES.equals(id);
                            // Ice and Fire grows this piece after placement. Its street always starts at (7,7) of the start chunk.
                            var center=pixies?new Point(pos.getBlockX(7),pos.getBlockZ(7)):new Point(at.getX(),at.getZ());
                            Kind kind=pixies?Kind.PIXIES:landmark?Kind.LANDMARK:Kind.VILLAGE;
                            String label=pixies?"pixies":landmark?(id==null?"landmark":id.getPath()):"village";
                            result.add(new Hub(key,kind,center,label,pos,target));
                        }
                }
            }
        }
        result.sort(Comparator.comparingLong(Hub::key));
        return List.copyOf(result);
    }

    /** The streets and buildings of a place, assembled the first time a road is planned to it. */
    Layout layout(Hub hub) {
        return once(layouts,hub,()->{
            var center=hub.center();
            if (hub.kind()==Kind.WAYPOINT) return new Layout(List.of(center),List.of());
            var chunk=hub.start();
            if (hub.kind()==Kind.PIXIES) return new Layout(List.of(center),List.of(new RoadSection.Parcel(chunk.getMinBlockX()-16,
                    chunk.getMinBlockZ()-16,chunk.getMaxBlockX()+16,chunk.getMaxBlockZ()+16,Integer.MIN_VALUE/2,Integer.MAX_VALUE/2,false)));
            net.minecraft.world.level.levelgen.structure.StructureStart start=null;
            int y=ground.estimate(chunk.getMiddleBlockX(),chunk.getMiddleBlockZ())>>1;
            var level=world();
            try { start=HeightMemo.during(()->VillageAccess.predictAny(level,hub.structure(),chunk,y)); }
            catch (RuntimeException | LinkageError e) { RoadLog.failed("Laying out a "+hub.label(),e); start=null; }
            if (start==null || start.getPieces().isEmpty()) return new Layout(List.of(center),List.of());
            return hub.kind()==Kind.VILLAGE?village(start,center):landmark(start);
        });
    }

    private static Layout village(net.minecraft.world.level.levelgen.structure.StructureStart start,Point center) {
        var doors=new ArrayList<Point>();
        var parcels=new ArrayList<RoadSection.Parcel>();
        for (var piece:start.getPieces()) {
            BoundingBox box=piece.getBoundingBox();
            boolean street=piece instanceof PoolElementStructurePiece pool
                    && pool.getElement().getProjection()==StructureTemplatePool.Projection.TERRAIN_MATCHING;
            if (street) {
                int x=box.getCenter().getX(),z=box.getCenter().getZ();
                if (box.getXSpan()>=box.getZSpan()) { doors.add(new Point(box.minX(),z)); doors.add(new Point(box.maxX(),z)); }
                else { doors.add(new Point(x,box.minZ())); doors.add(new Point(x,box.maxZ())); }
            }
            if (box.getXSpan()>1 || box.getZSpan()>1)
                parcels.add(new RoadSection.Parcel(box.minX(),box.minZ(),box.maxX(),box.maxZ(),box.minY(),box.maxY(),street));
        }
        if (doors.isEmpty()) doors.add(center);
        return new Layout(List.copyOf(doors),List.copyOf(parcels));
    }

    private static Layout landmark(net.minecraft.world.level.levelgen.structure.StructureStart start) {
        var box=BoundingBox.encapsulatingBoxes(start.getPieces().stream().map(p->p.getBoundingBox()).toList()).orElseThrow();
        var center=new Point(box.getCenter().getX(),box.getCenter().getZ());
        // A track stops a couple of blocks short of the walls, at the middle of the nearest side.
        var doors=List.of(new Point(box.minX()-3,center.z()),new Point(box.maxX()+3,center.z()),
                new Point(center.x(),box.minZ()-3),new Point(center.x(),box.maxZ()+3));
        return new Layout(doors,List.of(new RoadSection.Parcel(box.minX(),box.minZ(),box.maxX(),box.maxZ(),box.minY(),box.maxY(),false)));
    }

    // Open country gets a crossroads roughly every nine hundred blocks, unless a village is already close by.
    private Optional<Hub> waypoint(int mx,int mz) {
        return once(waypoints,RoadGame.chunkKey(mx,mz),()->{
            long salt=seed^0x51f15e1a2b3c4d5eL;
            int x=mx*MACRO+MACRO/4+roll(salt,mx,mz,MACRO/2),z=mz*MACRO+MACRO/4+roll(salt+1,mx,mz,MACRO/2);
            // The square holding the world spawn has its crossroads close to the spawn, so a new player starts near a road.
            boolean home=Math.floorDiv(spawn.x(),MACRO)==mx && Math.floorDiv(spawn.z(),MACRO)==mz;
            if (home) { x=spawn.x(); z=spawn.z(); }
            var site=new Point(x,z);
            int clearance=home?SPAWN_CLEARANCE:WAYPOINT_CLEARANCE;
            long clear=(long)clearance*clearance;
            for (int cx=Math.floorDiv(x-clearance,CELL);cx<=Math.floorDiv(x+clearance,CELL);cx++)
                for (int cz=Math.floorDiv(z-clearance,CELL);cz<=Math.floorDiv(z+clearance,CELL);cz++)
                    for (Hub h:sites(cx,cz)) if (h.kind()==Kind.VILLAGE && distance2(h.center(),site)<=clear) return Optional.empty();
            // Look for dry, fairly level ground near the chosen point, further out if the point is in water.
            int spacing=home?32:64;
            for (int ring=0;ring<=256;ring+=spacing)
                for (int dx=-ring;dx<=ring;dx+=spacing) for (int dz=-ring;dz<=ring;dz+=spacing) {
                    if (Math.max(Math.abs(dx),Math.abs(dz))!=ring) continue;
                    var p=new Point(x+dx,z+dz);
                    if (level(p)) {
                        long key=mix(mix(seed^0x77L^mx)*31+mz);
                        return Optional.of(new Hub(key,Kind.WAYPOINT,p,"crossing",new ChunkPos(p.x()>>4,p.z()>>4),null));
                    }
                }
            return Optional.empty();
        });
    }

    // A crossroads needs a dry, fairly level patch above the floodplain.
    private boolean level(Point p) {
        int y=ground.estimate(p.x(),p.z())>>1;
        if (y<=sea+1 || y>sea+70) return false;
        int low=y,high=y;
        for (int dx=-8;dx<=8;dx+=8) for (int dz=-8;dz<=8;dz+=8) {
            int s=ground.estimate(p.x()+dx,p.z()+dz);
            if ((s&1)!=0 || ocean(p.x()+dx,sea,p.z()+dz)) return false;
            int h=s>>1;
            low=Math.min(low,h); high=Math.max(high,h);
        }
        return high-low<=4;
    }

    boolean ocean(int x,int y,int z) {
        return RoadGame.biome(world().getChunkSource(),x>>2,y>>2,z>>2).is(RoadTerrain.SEA);
    }

    String quarry(int x,int z) { return ground.quarry(x,z); }

    // ---- links ------------------------------------------------------------------------------------------

    private List<Route> link(Hub a,Hub b) {
        return once(links,new Link(a.key(),b.key()),()->{
            long started=System.nanoTime();
            RoutePlanner.REFUSAL.set("layout");
            List<Route> legs;
            // A link that cannot be planned is remembered as no link, so every chunk along it leaves it out alike.
            try { legs=plan(a,b); }
            catch (RuntimeException | LinkageError e) {
                if (e instanceof java.util.concurrent.CancellationException) throw e;
                RoadLog.failed("The road from "+a.center().x()+", "+a.center().z()+" to "+b.center().x()+", "+b.center().z(),e);
                legs=List.of();
            }
            if (TIMING) System.out.println("LINK "+a.center().x()+","+a.center().z()+" "+b.center().x()+","+b.center().z()
                    +" "+(System.nanoTime()-started)/1000000+" ms "+legs.size()+" legs"+(legs.isEmpty()?" "+RoutePlanner.REFUSAL.get():""));
            return legs;
        });
    }
    private static final boolean TIMING=Boolean.getBoolean("fourwinds.timeLinks");

    // A link is laid as a chain of legs. Where two legs meet, the road simply bends: no sign, gate or stop is put there.
    private List<Route> plan(Hub a,Hub b) {
        // A side road is laid from its own end toward the crossroads, so it can stop where it meets a trunk road.
        if (a.kind()==Kind.WAYPOINT && b.kind()!=Kind.WAYPOINT) { var swap=a; a=b; b=swap; }
        var trunks=new ArrayList<Route>();
        if (b.kind()==Kind.WAYPOINT && a.kind()!=Kind.WAYPOINT)
            for (Hub x:hubs(b.center(),MAX_LINK))
                if (x.kind()==Kind.WAYPOINT && x.key()!=b.key() && linked(b,x)) trunks.addAll(link(b,x));
        var layoutA=layout(a);
        var layoutB=layout(b);
        Point from=door(layoutA,b.center()),to=door(layoutB,a.center());
        Route.Tier tier=a.kind()==Kind.LANDMARK || b.kind()==Kind.LANDMARK || a.kind()==Kind.PIXIES || b.kind()==Kind.PIXIES
                ?Route.Tier.TRACK
                :a.kind()==Kind.WAYPOINT && b.kind()==Kind.WAYPOINT || Math.sqrt(distance2(from,to))>=640?Route.Tier.TRUNK:Route.Tier.LANE;
        int yFrom=deck(from),yTo=deck(to);
        long salt=mix(seed^mix(a.key())^b.key());
        // The two ends know their buildings. Any other village is kept at a respectful distance from its centre.
        var others=new ArrayList<Point>();
        for (Hub h:hubs(new Point((from.x()+to.x())/2,(from.z()+to.z())/2),(int)(Math.sqrt(distance2(from,to))*0.85)+64))
            if (h.kind()==Kind.VILLAGE && h.key()!=a.key() && h.key()!=b.key()) others.add(h.center());
        int floor=RoadGame.minY(world())+1;
        var legs=RoutePlanner.plan(from,to,tier.width,salt,yFrom,yTo,new RoutePlanner.Ground() {
            // The line is chosen from the generator's quick estimate of the surface; the survey of each crossing
            // and cutting later reads the exact terrain.
            @Override public int height(int x,int z) { return Math.max(ground.estimate(x,z)>>1,floor); }
            @Override public boolean wet(int x,int z) { return (ground.estimate(x,z)&1)!=0; }
            @Override public boolean sea(int x,int z) { return wet(x,z) && ocean(x,sea,z); }
            @Override public int occupied(int x,int z,int y) {
                int cost=0;
                // A road may follow a village's own streets, as a highway runs through a village. Only its buildings are in
                // the way.
                if (Math.max(Math.abs(x-from.x()),Math.abs(z-from.z()))>24 && Math.max(Math.abs(x-to.x()),Math.abs(z-to.z()))>24)
                    for (var layout:new Layout[]{layoutA,layoutB})
                        for (var p:layout.parcels())
                            if (!p.street() && p.intersects(x-3,z-3,x+3,z+3) && y+8>=p.bottom() && y-3<=p.top()) cost=NEAR_BUILDINGS;
                for (Point c:others) if (Math.max(Math.abs(x-c.x()),Math.abs(z-c.z()))<=56) cost=Math.max(cost,NEAR_BUILDINGS);
                return cost;
            }
            @Override public int meet(int x,int z) {
                var p=new Point(x,z);
                for (Route r:trunks) {
                    int t=p.along(r.eastWest());
                    if (!r.contains(t) || r.fromEnd(t)<16 || Math.abs(p.across(r.eastWest())-r.center(t))>2) continue;
                    var lane=survey(r);
                    // Never on a bridge or its approach.
                    boolean clear=true;
                    for (int d=-12;d<=12 && clear;d+=4) clear=lane.built(t+d)==null && lane.viaduct(t+d)==null;
                    if (clear) return lane.grade(t);
                }
                return RoutePlanner.UNKNOWN;
            }
        });
        if (legs==null) return List.of();
        var head=terminal(a,from,yFrom);
        var tail=terminal(b,to,yTo);
        var lastLeg=legs.get(legs.size()-1);
        int lastT=lastLeg.reversed()?lastLeg.start():lastLeg.end();
        Point end=point(lastLeg,lastT);
        if (!end.equals(to)) tail=new Route.Terminal(Route.End.TEE,end,height(lastLeg,lastT),b.center(),b.label());
        var routes=new ArrayList<Route>();
        for (int i=0;i<legs.size();i++) {
            var leg=legs.get(i);
            int first=leg.reversed()?leg.end():leg.start(),last=leg.reversed()?leg.start():leg.end();
            Point near=point(leg,first),far=point(leg,last);
            // In the order of travel from a to b: where this leg starts and where it ends.
            var enter=i==0?head:new Route.Terminal(Route.End.JUNCTION,near,height(leg,first),head.target(),head.label());
            var leave=i==legs.size()-1?tail:new Route.Terminal(Route.End.JUNCTION,far,height(leg,last),tail.target(),tail.label());
            int id=(int)(i==0?salt^(salt>>>32):mix(salt+i));
            routes.add(new Route(id,tier,leg.eastWest(),leg.start(),leg.centers(),leg.stations(),leg.elevations(),
                    leg.reversed()?leave:enter,leg.reversed()?enter:leave));
        }
        return List.copyOf(routes);
    }

    private static Point point(RoutePlanner.Plan leg,int t) {
        int c=leg.centers()[t-leg.start()];
        return leg.eastWest()?new Point(t,c):new Point(c,t);
    }

    private static int height(RoutePlanner.Plan leg,int t) {
        int i=java.util.Arrays.binarySearch(leg.stations(),t);
        return i>=0?leg.elevations()[i]:leg.elevations()[Math.max(0,Math.min(leg.stations().length-1,-i-1))];
    }

    private Route.Terminal terminal(Hub hub,Point at,int height) {
        Route.End kind=switch (hub.kind()) {
            case VILLAGE -> Route.End.VILLAGE;
            case PIXIES -> Route.End.PIXIES;
            case LANDMARK -> Route.End.LANDMARK;
            case WAYPOINT -> Route.End.WAYPOINT;
        };
        return new Route.Terminal(kind,at,height,hub.center(),hub.label());
    }

    // The street end of a settlement that faces the other place. A village street can end on planks over a lake or
    // a bay. A road that started there would have no bank of its own to land its bridge on, so it leaves from the
    // nearest street end on dry ground whenever the settlement has one.
    private Point door(Layout layout,Point toward) {
        var doors=new ArrayList<>(layout.doors());
        doors.sort(java.util.Comparator.comparingLong(door->distance2(door,toward)));
        for (Point door:doors) if ((ground.surface(door.x(),door.z())&1)==0) return door;
        return doors.get(0);
    }

    private int deck(Point p) {
        int s=ground.surface(p.x(),p.z());
        return (s>>1)+((s&1)!=0?2:0);
    }
}
