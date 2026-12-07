package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * The places roads lead to. Villages and landmarks are predicted from the seed's structure placements, and open country
 * gets the odd crossroads. Nothing here reads a generated chunk.
 */
final class Places {
    /** RUIN, last, is never one of the network's places: only a forgotten road leads to one ({@link #ruins}). */
    enum Kind { VILLAGE, PIXIES, LANDMARK, WAYPOINT, RUIN }

    /** A place on the network. Its streets and buildings are laid out only when a road actually reaches it. */
    record Hub(long key,Kind kind,Point center,String label,ChunkPos start,Holder<?> structure) {
        boolean settlement() { return kind==Kind.VILLAGE || kind==Kind.WAYPOINT; }
    }

    record Layout(List<Point> doors,List<RoadSection.Parcel> parcels) {}

    static final Object PIXIES=RoadGame.id("iceandfire","pixie_village");
    static final int CELL=512;
    // A crossroads stands in every MACRO square of open country, so the trunk roads reach right across the land.
    private static final int MACRO=640, WAYPOINT_CLEARANCE=300, SPAWN_CLEARANCE=200;

    private final WorldRef world;
    private final long seed;
    private final int sea;
    private final GroundSurvey ground;
    /** Where the generator starts looking for the world spawn. A crossroads is put close to it. */
    final Point spawn;
    private final Cache<Long,List<Hub>> sites=CacheBuilder.newBuilder().maximumSize(4096).build();
    private final Cache<Long,Optional<Hub>> waypoints=CacheBuilder.newBuilder().maximumSize(4096).build();
    private final Cache<Hub,Layout> layouts=CacheBuilder.newBuilder().maximumSize(1024).build();
    private final Cache<Long,List<Hub>> ruinSites=CacheBuilder.newBuilder().maximumSize(4096).build();

    Places(ServerLevel level,GroundSurvey ground) {
        world=new WorldRef(level);
        seed=level.getSeed();
        sea=level.getSeaLevel();
        this.ground=ground;
        Point target;
        try { var at=RoadGame.spawnTarget(level); target=new Point(at.getX(),at.getZ()); }
        catch (RuntimeException e) { target=new Point(0,0); }
        spawn=target;
    }

    // A well-mixed 64-bit hash, so keys built from nearby cells never collide in practice.
    static long mix(long z) {
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }

    static long distance2(Point a,Point b) {
        long dx=a.x()-b.x(),dz=a.z()-b.z();
        return dx*dx+dz*dz;
    }

    /** Every place within a radius of a point. */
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
        return Caches.once(sites,RoadGame.chunkKey(cx,cz),()->predict(cx,cz));
    }

    // ---- other structure mods ------------------------------------------------------------------------------

    /** The landmark kinds a signpost names, each with its {@code fourwindsroadworks:sign/} structure tag. */
    private static final List<String> SIGNS=List.of("pillager_outpost","desert_pyramid","jungle_pyramid","temple",
            "swamp_hut","igloo","mansion","tavern");
    // Mods that switch a vanilla structure off in their code rather than in data. The game still reports its placement
    // as live, so it would get a road to an empty site. Each maps to the structure the mod builds in its place.
    private static final Map<String,String> REPLACED=Map.of(
            "minecraft:desert_pyramid","betterdeserttemples:desert_temple",
            "minecraft:jungle_pyramid","betterjungletemples:jungle_temple",
            "minecraft:swamp_hut","betterwitchhuts:witch_hut");

    // A structure of another mod that starts on the sea bed or deep underground has no door a road could reach. One
    // standing in shallow water, as swamp and lakeside villages do, is reached like any other.
    private boolean reachable(BlockPos at) {
        int surface=ground.estimate(at.getX(),at.getZ()),top=Column.top(surface);
        return !(Column.wet(surface) && at.getY()<top-1) && at.getY()>=top-BURIED;
    }

    // The structures that may start in one CELL square.
    private List<Hub> predict(int cx,int cz) {
        var level=world.get();
        if (!VillageAccess.enabled(level)) return List.of();
        var registry=RoadApi.registry(level.registryAccess(),RoadApi.STRUCTURE);
        var result=new ArrayList<Hub>();
        int size=CELL/16,minX=cx*size,minZ=cz*size;
        var claimed=new HashSet<Long>();
        boolean mods=RoadConfig.MOD_PLACES.get();
        // The places of 0.4.0 claim their start chunks first, so a structure of another mod never takes one of theirs.
        var sources=mods?List.of(VillageAccess.DESTINATIONS,VillageAccess.LANDMARKS,VillageAccess.MOD_DESTINATIONS,VillageAccess.MOD_LANDMARKS)
                :List.of(VillageAccess.DESTINATIONS,VillageAccess.LANDMARKS);
        var replaced=new HashSet<String>();
        if (mods) {
            var present=new HashSet<String>();
            RoadApi.tag(registry,VillageAccess.MOD_LANDMARKS).ifPresent(set->{
                for (var h:set) h.unwrapKey().map(RoadGame::keyId).ifPresent(k->present.add(k.toString()));
            });
            REPLACED.forEach((vanilla,replacement)->{ if (present.contains(replacement)) replaced.add(vanilla); });
        }
        for (var source:sources) {
            boolean landmark=source==VillageAccess.LANDMARKS || source==VillageAccess.MOD_LANDMARKS;
            var tag=RoadApi.tag(registry,source);
            if (tag.isEmpty()) continue;
            for (var target:tag.get()) {
                var id=target.unwrapKey().map(RoadGame::keyId).orElse(null);
                if (id!=null && replaced.contains(id.toString())) continue;
                boolean modded=mods && id!=null && !"minecraft".equals(id.getNamespace()) && !PIXIES.equals(id);
                for (var placement:VillageAccess.placementsOf(level,target)) {
                    if (!(placement instanceof RandomSpreadStructurePlacement spread)) continue;
                    int step=spread.spacing();
                    for (int x=Math.floorDiv(minX,step)*step;x<minX+size;x+=step)
                        for (int z=Math.floorDiv(minZ,step)*step;z<minZ+size;z+=step) {
                            ChunkPos pos=VillageAccess.potential(spread,seed,x,z);
                            int px=RoadGame.chunkX(pos),pz=RoadGame.chunkZ(pos);
                            if (px<minX || px>=minX+size || pz<minZ || pz>=minZ+size) continue;
                            long chunk=RoadGame.chunkKey(pos);
                            if (claimed.contains(chunk) || !VillageAccess.isStart(level,placement,pos)) continue;
                            int y=Column.top(ground.estimate(pos.getMiddleBlockX(),pos.getMiddleBlockZ()));
                            BlockPos at;
                            // Only a structure whose biome fits is located, and none of its pieces are assembled yet.
                            try { at=HeightMemo.during(()->VillageAccess.locate(level,target,pos,y)); }
                            catch (RuntimeException | LinkageError e) { RoadLog.failed("Finding the structure "+id,e); continue; }
                            if (at==null || modded && !reachable(at)) continue;
                            claimed.add(chunk);
                            long key=mix(mix(seed^chunk)^(id==null?0:id.hashCode()));
                            boolean pixies=PIXIES.equals(id);
                            // Ice and Fire grows this piece after placement. Its street always starts at (7,7) of the start chunk.
                            var center=pixies?new Point(pos.getBlockX(7),pos.getBlockZ(7)):new Point(at.getX(),at.getZ());
                            Kind kind=pixies?Kind.PIXIES:landmark?Kind.LANDMARK:Kind.VILLAGE;
                            String label=pixies?"pixies":landmark?(id==null?"landmark":id.getPath()):"village";
                            // A landmark of another mod takes the name of its kind from the sign/ tags: a tavern, an outpost.
                            if (landmark && mods) for (String sign:SIGNS) {
                                var named=RoadApi.tag(registry,VillageAccess.sign(sign));
                                if (named.isPresent() && named.get().contains(target)) { label=sign; break; }
                            }
                            result.add(new Hub(key,kind,center,label,pos,target));
                        }
                }
            }
        }
        result.sort(Comparator.comparingLong(Hub::key));
        return List.copyOf(result);
    }

    // ---- ruins -------------------------------------------------------------------------------------------

    /** How far below the ground a ruin may start and still show: trail ruins start 15 below and stand up through it. */
    private static final int BURIED=18;

    /**
     * Every ruin of the {@code fourwindsroadworks:ruins} tag within a radius of a point that shows above the ground:
     * trail ruins, and ruined portals on the surface or partly buried rather than deep underground. Predicted from the
     * structure placements like the villages, only when a forgotten road is looked for. Never part of {@link #hubs}.
     */
    List<Hub> ruins(Point around,int radius) {
        var result=new ArrayList<Hub>();
        long r2=(long)radius*radius;
        for (int cx=Math.floorDiv(around.x()-radius,CELL);cx<=Math.floorDiv(around.x()+radius,CELL);cx++)
            for (int cz=Math.floorDiv(around.z()-radius,CELL);cz<=Math.floorDiv(around.z()+radius,CELL);cz++) {
                int x=cx,z=cz;
                for (Hub h:Caches.once(ruinSites,RoadGame.chunkKey(cx,cz),()->predictRuins(x,z)))
                    if (distance2(h.center(),around)<=r2) result.add(h);
            }
        return result;
    }

    private List<Hub> predictRuins(int cx,int cz) {
        var level=world.get();
        if (!VillageAccess.enabled(level)) return List.of();
        var registry=RoadApi.registry(level.registryAccess(),RoadApi.STRUCTURE);
        var result=new ArrayList<Hub>();
        int size=CELL/16,minX=cx*size,minZ=cz*size;
        var claimed=new HashSet<Long>();
        var sources=RoadConfig.MOD_PLACES.get()?List.of(VillageAccess.RUINS,VillageAccess.MOD_RUINS):List.of(VillageAccess.RUINS);
        for (var source:sources) {
            var tag=RoadApi.tag(registry,source);
            if (tag.isEmpty()) continue;
            for (var target:tag.get()) {
                var id=target.unwrapKey().map(RoadGame::keyId).orElse(null);
                for (var placement:VillageAccess.placementsOf(level,target)) {
                    if (!(placement instanceof RandomSpreadStructurePlacement spread)) continue;
                    int step=spread.spacing();
                    for (int x=Math.floorDiv(minX,step)*step;x<minX+size;x+=step)
                        for (int z=Math.floorDiv(minZ,step)*step;z<minZ+size;z+=step) {
                            ChunkPos pos=VillageAccess.potential(spread,seed,x,z);
                            int px=RoadGame.chunkX(pos),pz=RoadGame.chunkZ(pos);
                            if (px<minX || px>=minX+size || pz<minZ || pz>=minZ+size) continue;
                            long chunk=RoadGame.chunkKey(pos);
                            if (claimed.contains(chunk) || !VillageAccess.isStart(level,placement,pos)) continue;
                            int surface=ground.estimate(pos.getMiddleBlockX(),pos.getMiddleBlockZ());
                            if (Column.wet(surface)) continue;
                            int y=Column.top(surface);
                            BlockPos at;
                            try { at=HeightMemo.during(()->VillageAccess.locate(level,target,pos,y)); }
                            catch (RuntimeException | LinkageError e) { RoadLog.failed("Finding the structure "+id,e); continue; }
                            if (at==null || at.getY()<Column.top(ground.estimate(at.getX(),at.getZ()))-BURIED) continue;
                            claimed.add(chunk);
                            long key=mix(mix(seed^chunk^0x52a1e5L)^(id==null?0:id.hashCode()));
                            result.add(new Hub(key,Kind.RUIN,new Point(at.getX(),at.getZ()),id==null?"ruins":id.getPath(),pos,target));
                        }
                }
            }
        }
        result.sort(Comparator.comparingLong(Hub::key));
        return List.copyOf(result);
    }

    /** The streets and buildings of a place, assembled the first time a road is planned to it. */
    Layout layout(Hub hub) {
        return Caches.once(layouts,hub,()->{
            var center=hub.center();
            if (hub.kind()==Kind.WAYPOINT) return new Layout(List.of(center),List.of());
            var chunk=hub.start();
            if (hub.kind()==Kind.PIXIES) return new Layout(List.of(center),List.of(new RoadSection.Parcel(chunk.getMinBlockX()-16,
                    chunk.getMinBlockZ()-16,chunk.getMaxBlockX()+16,chunk.getMaxBlockZ()+16,Integer.MIN_VALUE/2,Integer.MAX_VALUE/2,false)));
            StructureStart start;
            int y=Column.top(ground.estimate(chunk.getMiddleBlockX(),chunk.getMiddleBlockZ()));
            var level=world.get();
            try { start=HeightMemo.during(()->VillageAccess.predictAny(level,hub.structure(),chunk,y)); }
            catch (RuntimeException | LinkageError e) { RoadLog.failed("Laying out a "+hub.label(),e); start=null; }
            if (start==null || start.getPieces().isEmpty()) return new Layout(List.of(center),List.of());
            return hub.kind()==Kind.VILLAGE?village(start,center):hub.kind()==Kind.RUIN?ruin(start):landmark(start);
        });
    }

    private static Layout village(StructureStart start,Point center) {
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

    private static Layout landmark(StructureStart start) {
        var box=BoundingBox.encapsulatingBoxes(start.getPieces().stream().map(p->p.getBoundingBox()).toList()).orElseThrow();
        var center=new Point(box.getCenter().getX(),box.getCenter().getZ());
        // A track stops a couple of blocks short of the walls, at the middle of the nearest side.
        var doors=List.of(new Point(box.minX()-3,center.z()),new Point(box.maxX()+3,center.z()),
                new Point(center.x(),box.minZ()-3),new Point(center.x(),box.maxZ()+3));
        return new Layout(doors,List.of(new RoadSection.Parcel(box.minX(),box.minZ(),box.maxX(),box.maxZ(),box.minY(),box.maxY(),false)));
    }

    // An old road leads to the remains that show above the ground: the first piece, which is the tower of trail ruins
    // or the portal itself, not the buried rooms and paths that spread round it.
    private static Layout ruin(StructureStart start) {
        var box=start.getPieces().get(0).getBoundingBox();
        var center=new Point(box.getCenter().getX(),box.getCenter().getZ());
        var doors=List.of(new Point(box.minX()-3,center.z()),new Point(box.maxX()+3,center.z()),
                new Point(center.x(),box.minZ()-3),new Point(center.x(),box.maxZ()+3));
        return new Layout(doors,List.of(new RoadSection.Parcel(box.minX(),box.minZ(),box.maxX(),box.maxZ(),box.minY(),box.maxY(),false)));
    }

    // Open country gets one crossroads in every MACRO square, unless a village is already close by.
    private Optional<Hub> waypoint(int mx,int mz) {
        return Caches.once(waypoints,RoadGame.chunkKey(mx,mz),()->{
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
        int y=Column.top(ground.estimate(p.x(),p.z()));
        if (y<=sea+1 || y>sea+70) return false;
        int low=y,high=y;
        for (int dx=-8;dx<=8;dx+=8) for (int dz=-8;dz<=8;dz+=8) {
            int s=ground.estimate(p.x()+dx,p.z()+dz);
            if (Column.wet(s) || ocean(p.x()+dx,sea,p.z()+dz)) return false;
            int h=Column.top(s);
            low=Math.min(low,h); high=Math.max(high,h);
        }
        return high-low<=4;
    }

    /** The generator's biome at a block, from the biome source alone: no chunk needs to exist. */
    Holder<net.minecraft.world.level.biome.Biome> biome(int x,int y,int z) {
        return RoadGame.biome(world.get().getChunkSource(),x>>2,y>>2,z>>2);
    }

    boolean ocean(int x,int y,int z) {
        return RoadGame.biome(world.get().getChunkSource(),x>>2,y>>2,z>>2).is(RoadBlocks.SEA);
    }
}
