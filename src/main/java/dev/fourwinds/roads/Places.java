package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.mixin.StreetTemplateAccess;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.*; // on demand: 1.16.5 has its own Holder, see ports/README.md
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.*; // on demand: 1.16.5 has its own TagKey, see ports/README.md
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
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

    private static final Set<String> VANILLA_VILLAGES=Set.of("village","village_plains","village_desert",
            "village_savanna","village_snowy","village_taiga");
    static final Object PIXIES=RoadGame.id("iceandfire","pixie_village");
    static final int CELL=512;
    // A crossroads stands in every MACRO square of open country, so the trunk roads reach right across the land.
    private static final int MACRO=640, WAYPOINT_CLEARANCE=300, SPAWN_CLEARANCE=200;
    // How far a place's centre may lie from the cell or square it is made for: a crossroads moves up to 256 blocks
    // onto dry ground (the last ring of its search), a structure's centre lies within its 256-block reach of its start.
    private static final int AT_REACH=256;

    private final WorldRef world;
    private final long seed;
    private final int sea;
    private final GroundSurvey ground;
    /** Where the generator starts looking for the world spawn. A crossroads is put close to it. */
    final Point spawn;
    private final Cache<Long,List<Hub>> sites=CacheBuilder.newBuilder().maximumSize(4096).build();
    private final Cache<Long,Optional<Hub>> waypoints=CacheBuilder.newBuilder().maximumSize(4096).build();
    private final VillagePrediction<Hub> predictions=new VillagePrediction<>();
    private final Cache<Hub,Layout> layouts=CacheBuilder.newBuilder().maximumSize(1024).build();
    private final Cache<Long,List<Hub>> ruinSites=CacheBuilder.newBuilder().maximumSize(4096).build();
    // Percent of the open country's squares that get a crossroads ({@link RoadConfig#CROSSROADS_SHARE}).
    private final int crossroadsShare;
    // The world's choice of places: structures left out and added ({@link RoadConfig#PLACES_OFF}, PLACES_EXTRA).
    private volatile Choice choice;

    // The crossroads a player put down in the preview ({@link PlanEdits}), as places of the network.
    private final List<Hub> nodes;

    Places(ServerLevel level,GroundSurvey ground) { this(level,ground,List.of()); }

    Places(ServerLevel level,GroundSurvey ground,List<Point> nodes) {
        world=new WorldRef(level);
        seed=level.getSeed();
        sea=level.getSeaLevel();
        this.ground=ground;
        crossroadsShare=RoadConfig.CROSSROADS_SHARE.get();
        Point target;
        try { var at=RoadGame.spawnTarget(level); target=new Point(at.getX(),at.getZ()); }
        catch (RuntimeException e) { target=new Point(0,0); }
        spawn=target;
        var made=new ArrayList<Hub>();
        for (Point p:nodes) made.add(node(seed,p));
        this.nodes=List.copyOf(made);
    }

    /** A crossroads put down by a player: a place like the crossroads of open country, keyed by the seed and its spot. */
    static Hub node(long seed,Point p) {
        long key=mix(mix(seed^0x6e6f6465L^p.x())*31+p.z());
        return new Hub(key,Kind.WAYPOINT,p,"crossing",new ChunkPos(p.x()>>4,p.z()>>4),null);
    }

    /** The place whose centre is exactly here, a ruin included; null when none. */
    Hub at(Point p) {
        // A place is listed under the cell or square it is made for, and its centre can lie outside it: a structure's
        // centre away from its start chunk, a crossroads moved onto dry ground (the one by the spawn often is, the
        // spawn lies near the corner of four squares). So look around the point as far as either can move.
        for (Hub h:hubs(p,AT_REACH)) if (h.center().equals(p)) return h;
        for (Hub h:ruins(p,AT_REACH)) if (h.center().equals(p)) return h;
        return null;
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
        for (Hub n:nodes) if (distance2(n.center(),around)<=r2) result.add(n);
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

    // ---- the world's choice of places ----------------------------------------------------------------------

    /** A place added in the settings: a structure or a #tag, joined like a village or reached by a track. */
    record Extra(String entry,boolean landmark) {}

    /**
     * The places a world's settings leave out and add. Read from the settings when first needed: the keys shape the
     * network, so they never change while a world has explored land.
     */
    record Choice(boolean whitelist,Set<String> ids,Set<String> mods,List<Extra> extra) {
        boolean off(String id) {
            if (id==null) return whitelist;
            int colon=id.indexOf(':');
            boolean listed=ids.contains(id) || colon>0 && mods.contains(id.substring(0,colon));
            return whitelist!=listed;
        }
    }

    /** The entries of a list setting: separated by commas, blanks left out. */
    static List<String> entries(String text) {
        var out=new ArrayList<String>();
        for (String part:text.split(",")) { String p=part.trim(); if (!p.isEmpty()) out.add(p); }
        return out;
    }

    /** An entry of {@link RoadConfig#PLACES_EXTRA}: {@code village=<id>}, {@code landmark=<id>} or the id alone. */
    static Extra extra(String entry) {
        String e=entry.trim();
        if (e.startsWith("village=")) return new Extra(e.substring(8).trim(),false);
        if (e.startsWith("landmark=")) return new Extra(e.substring(9).trim(),true);
        return new Extra(e,true);
    }

    private Choice choice(Registry<?> registry) {
        var known=choice;
        if (known!=null) return known;
        synchronized (this) {
            if (choice!=null) return choice;
            choice=readChoice(registry);
            return choice;
        }
    }

    // The planner and the command must resolve the same tags, including the ones supplied by datapacks.
    static Choice readChoice(Registry<?> registry) {
        boolean whitelist=RoadConfig.PLACES_WHITELIST.get();
        var filter=whitelist?RoadConfig.PLACES_ALLOWED:RoadConfig.PLACES_OFF;
        var ids=new HashSet<String>();
        var mods=new HashSet<String>();
        for (String entry:entries(filter.get())) {
            if (entry.startsWith("#") || entry.contains(":")) {
                var found=named(registry,entry);
                if (found.isEmpty()) RoadConfig.warnOnce(filter.name+" "+entry,filter.name+" names "+entry+", which this world does not have; it is left out.");
                for (var h:found) h.unwrapKey().map(RoadGame::keyId).ifPresent(k->ids.add(k.toString()));
            } else mods.add(entry);
        }
        var extra=new ArrayList<Extra>();
        for (String entry:entries(RoadConfig.PLACES_EXTRA.get())) {
            var e=extra(entry);
            if (named(registry,e.entry()).isEmpty())
                RoadConfig.warnOnce("extra "+entry,"placesExtra names "+e.entry()+", which this world does not have; it is left out.");
            else extra.add(e);
        }
        return new Choice(whitelist,Set.copyOf(ids),Set.copyOf(mods),List.copyOf(extra));
    }

    /**
     * The structures of the world an entry names: one structure by its id ({@code minecraft:igloo}, a bare path meaning
     * {@code minecraft:}), or every structure in a tag written {@code #id}. Empty when the world has none.
     */
    @SuppressWarnings({"unchecked","rawtypes"})
    static <T> List<Holder<T>> named(Registry<T> registry,String entry) {
        var out=new ArrayList<Holder<T>>();
        String text=entry.trim();
        boolean tag=text.startsWith("#");
        if (tag) text=text.substring(1);
        int colon=text.indexOf(':');
        String namespace=colon<0?"minecraft":text.substring(0,colon),path=text.substring(colon+1);
        try {
            var id=RoadGame.id(namespace,path);
            if (id==null) return out;
            var type=(ResourceKey)RoadApi.STRUCTURE;
            if (tag) {
                var set=RoadApi.tag(registry,TagKey.create(type,id));
                // A HolderSet from 1.18.2 on, a list of holders on 1.16.5: both are lists to walk.
                if (set.isPresent()) for (Object h:(Iterable<?>)set.get()) out.add((Holder<T>)h);
            } else {
                var h=RoadApi.holder(registry,ResourceKey.create(type,id));
                if (h!=null && h.value()!=null) out.add(h);
            }
        } catch (RuntimeException e) {
            // No such structure, or not a valid id: nothing named.
        }
        return out;
    }

    /** Every structure in a tag of the registry; empty when the world has no such tag. */
    static <T> List<Holder<T>> members(Registry<T> registry,TagKey<T> tag) {
        var out=new ArrayList<Holder<T>>();
        var set=RoadApi.tag(registry,tag);
        if (set.isPresent()) for (var h:set.get()) out.add(h);
        return out;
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
        var chosen=choice(registry);
        // The places of 0.4.0 claim their start chunks first, so a structure of another mod never takes one of theirs.
        // The places a world's settings add come last.
        var groups=new ArrayList<>(List.of(members(registry,VillageAccess.DESTINATIONS),members(registry,VillageAccess.LANDMARKS)));
        var landmarks=new ArrayList<>(List.of(false,true));
        if (mods) {
            groups.add(members(registry,VillageAccess.MOD_DESTINATIONS));
            landmarks.add(false);
            groups.add(members(registry,VillageAccess.MOD_LANDMARKS));
            landmarks.add(true);
        }
        var biomes=new HeightMemo.Biomes<Holder<net.minecraft.world.level.biome.Biome>>();
        int added=groups.size();
        for (var e:chosen.extra()) {
            groups.add(named(registry,e.entry()));
            landmarks.add(e.landmark());
        }
        var replaced=new HashSet<String>();
        if (mods) {
            var present=new HashSet<String>();
            RoadApi.tag(registry,VillageAccess.MOD_LANDMARKS).ifPresent(set->{
                for (var h:set) h.unwrapKey().map(RoadGame::keyId).ifPresent(k->present.add(k.toString()));
            });
            REPLACED.forEach((vanilla,replacement)->{ if (present.contains(replacement)) replaced.add(vanilla); });
        }
        for (int g=0;g<groups.size();g++) {
            boolean landmark=landmarks.get(g),extra=g>=added;
            for (var target:groups.get(g)) {
                var id=target.unwrapKey().map(RoadGame::keyId).orElse(null);
                if (chosen.off(id==null?null:id.toString()) || id!=null && replaced.contains(id.toString())) continue;
                boolean modded=(mods || extra) && id!=null && !"minecraft".equals(id.getNamespace()) && !PIXIES.equals(id);
                for (var placement:VillageAccess.placementsOf(level,target)) {
                    int step=RoadCompat.spacing(placement);
                    if (step<=0) continue;
                    for (int x=Math.floorDiv(minX,step)*step;x<minX+size;x+=step)
                        for (int z=Math.floorDiv(minZ,step)*step;z<minZ+size;z+=step) {
                            ChunkPos pos=RoadCompat.potential(placement,seed,x,z);
                            int px=RoadGame.chunkX(pos),pz=RoadGame.chunkZ(pos);
                            if (px<minX || px>=minX+size || pz<minZ || pz>=minZ+size) continue;
                            long chunk=RoadGame.chunkKey(pos);
                            if (claimed.contains(chunk) || !VillageAccess.isStart(level,placement,pos)) continue;
                            int y=Column.top(ground.estimate(RoadCompat.midX(pos),RoadCompat.midZ(pos)));
                            BlockPos at;
                            // Only vanilla villages share probes. A modded structure may use its own sampler.
                            boolean village=!landmark && id!=null && "minecraft".equals(id.getNamespace())
                                    && VANILLA_VILLAGES.contains(id.getPath());
                            var memo=new HeightMemo();
                            try { at=memo.during(village?biomes:null,()->VillageAccess.locate(level,target,pos,y)); }
                            catch (RuntimeException | LinkageError e) { RoadLog.failed("Finding the structure "+id,e); continue; }
                            if (at==null || modded && !reachable(at)) continue;
                            claimed.add(chunk);
                            long key=mix(mix(seed^chunk)^(id==null?0:id.hashCode()));
                            boolean pixies=PIXIES.equals(id);
                            // Ice and Fire grows this piece after placement. Its street always starts at (7,7) of the start chunk.
                            var center=pixies?new Point(RoadCompat.blockX(pos,7),RoadCompat.blockZ(pos,7)):new Point(at.getX(),at.getZ());
                            Kind kind=pixies?Kind.PIXIES:landmark?Kind.LANDMARK:Kind.VILLAGE;
                            String label=pixies?"pixies":landmark?(id==null?"landmark":id.getPath()):"village";
                            // A landmark of another mod takes the name of its kind from the sign/ tags: a tavern, an outpost.
                            if (landmark && mods) for (String sign:SIGNS) {
                                var named=RoadApi.tag(registry,VillageAccess.sign(sign));
                                if (named.isPresent() && named.get().contains(target)) { label=sign; break; }
                            }
                            var hub=new Hub(key,kind,center,label,pos,target);
                            if (village) predictions.keep(hub,y,memo);
                            result.add(hub);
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
        var chosen=choice(registry);
        for (var source:sources) {
            var tag=RoadApi.tag(registry,source);
            if (tag.isEmpty()) continue;
            for (var target:tag.get()) {
                var id=target.unwrapKey().map(RoadGame::keyId).orElse(null);
                if (chosen.off(id==null?null:id.toString())) continue;
                for (var placement:VillageAccess.placementsOf(level,target)) {
                    int step=RoadCompat.spacing(placement);
                    if (step<=0) continue;
                    for (int x=Math.floorDiv(minX,step)*step;x<minX+size;x+=step)
                        for (int z=Math.floorDiv(minZ,step)*step;z<minZ+size;z+=step) {
                            ChunkPos pos=RoadCompat.potential(placement,seed,x,z);
                            int px=RoadGame.chunkX(pos),pz=RoadGame.chunkZ(pos);
                            if (px<minX || px>=minX+size || pz<minZ || pz>=minZ+size) continue;
                            long chunk=RoadGame.chunkKey(pos);
                            if (claimed.contains(chunk) || !VillageAccess.isStart(level,placement,pos)) continue;
                            int surface=ground.estimate(RoadCompat.midX(pos),RoadCompat.midZ(pos));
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

    // Only the preview asks for these. Workers read the village pieces already assembled for the road planner.
    private volatile Map<Hub,VillageStreets> streets;

    void previewStreets(boolean enable) {
        if (!enable) streets=null;
        else if (streets==null) streets=new ConcurrentHashMap<>();
    }

    VillageStreets streets(Hub village) {
        var current=streets;
        return current==null?null:current.get(village);
    }

    // A street's bounding box includes gardens and empty banks. Use rotated path blocks instead, including
    // the little stubs at house entrances. Sandstone is a road surface only in streets and the desert plaza.
    private static VillageStreets streets(ServerLevel level,StructureStart start) {
        var blocks=new ArrayList<Point>();
        boolean center=true;
        for (var piece:start.getPieces()) {
            boolean street=RoadCompat.street(piece);
            boolean plaza=center;
            center=false;
            if (!(piece instanceof PoolElementStructurePiece pool)
                    || !(pool.getElement() instanceof StreetTemplateAccess single)) continue;
            var template=VillageAccess.template(level,single);
            var settings=new StructurePlaceSettings().setRotation(pool.getRotation());
            var pos=pool.getPosition();
            var materials=street?List.of(RoadCompat.DIRT_PATH,Blocks.SMOOTH_SANDSTONE,Blocks.TERRACOTTA,Blocks.JIGSAW)
                    :plaza?List.of(RoadCompat.DIRT_PATH,Blocks.SMOOTH_SANDSTONE,Blocks.JIGSAW)
                    :List.of(RoadCompat.DIRT_PATH,Blocks.JIGSAW);
            for (var block:materials) for (var info:template.filterBlocks(pos,settings,block)) {
                // Jigsaws in a junction are replaced by paving when the structure is placed.
                if (block==Blocks.JIGSAW) {
                    String state=VillageAccess.finalState(info);
                    if (!state.equals("minecraft:dirt_path") && !state.equals("minecraft:grass_path")
                            && !((street || plaza) && state.equals("minecraft:smooth_sandstone"))) continue;
                }
                var p=VillageAccess.position(info);
                blocks.add(new Point(p.getX(),p.getZ()));
            }
        }
        return new VillageStreets(blocks);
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
            int y=Column.top(ground.estimate(RoadCompat.midX(chunk),RoadCompat.midZ(chunk)));
            var level=world.get();
            try { start=predictions.take(hub,y).layout(()->VillageAccess.predictAny(level,hub.structure(),chunk,y)); }
            catch (RuntimeException | LinkageError e) { RoadLog.failed("Laying out a "+hub.label(),e); start=null; }
            if (start==null || start.getPieces().isEmpty()) return new Layout(List.of(center),List.of());
            if (hub.kind()!=Kind.VILLAGE) return hub.kind()==Kind.RUIN?ruin(start):landmark(start);
            var paths=streets;
            if (paths!=null) {
                try {
                    var view=streets(level,start);
                    if (!view.rows.isEmpty()) paths.put(hub,view);
                } catch (RuntimeException e) {
                    RoadLog.failed("Mapping village paths",e);
                }
            }
            return village(start,center);
        });
    }

    private static Layout village(StructureStart start,Point center) {
        var doors=new ArrayList<Point>();
        var parcels=new ArrayList<RoadSection.Parcel>();
        for (var piece:start.getPieces()) {
            BoundingBox box=RoadCompat.box(piece);
            boolean street=RoadCompat.street(piece);
            if (street) {
                int x=box.getCenter().getX(),z=box.getCenter().getZ();
                if (box.getXSpan()>=box.getZSpan()) { doors.add(new Point(RoadCompat.minX(box),z)); doors.add(new Point(RoadCompat.maxX(box),z)); }
                else { doors.add(new Point(x,RoadCompat.minZ(box))); doors.add(new Point(x,RoadCompat.maxZ(box))); }
            }
            if (box.getXSpan()>1 || box.getZSpan()>1)
                parcels.add(new RoadSection.Parcel(RoadCompat.minX(box),RoadCompat.minZ(box),RoadCompat.maxX(box),RoadCompat.maxZ(box),RoadCompat.minY(box),RoadCompat.maxY(box),street));
        }
        if (doors.isEmpty()) doors.add(center);
        return new Layout(List.copyOf(doors),List.copyOf(parcels));
    }

    private static Layout landmark(StructureStart start) {
        var box=RoadCompat.bounds(start);
        var center=new Point(box.getCenter().getX(),box.getCenter().getZ());
        // A track stops a couple of blocks short of the walls, at the middle of the nearest side.
        var doors=List.of(new Point(RoadCompat.minX(box)-3,center.z()),new Point(RoadCompat.maxX(box)+3,center.z()),
                new Point(center.x(),RoadCompat.minZ(box)-3),new Point(center.x(),RoadCompat.maxZ(box)+3));
        return new Layout(doors,List.of(new RoadSection.Parcel(RoadCompat.minX(box),RoadCompat.minZ(box),RoadCompat.maxX(box),RoadCompat.maxZ(box),RoadCompat.minY(box),RoadCompat.maxY(box),false)));
    }

    // An old road leads to the remains that show above the ground: the first piece, which is the tower of trail ruins
    // or the portal itself, not the buried rooms and paths that spread round it.
    private static Layout ruin(StructureStart start) {
        var box=RoadCompat.box(start.getPieces().get(0));
        var center=new Point(box.getCenter().getX(),box.getCenter().getZ());
        var doors=List.of(new Point(RoadCompat.minX(box)-3,center.z()),new Point(RoadCompat.maxX(box)+3,center.z()),
                new Point(center.x(),RoadCompat.minZ(box)-3),new Point(center.x(),RoadCompat.maxZ(box)+3));
        return new Layout(doors,List.of(new RoadSection.Parcel(RoadCompat.minX(box),RoadCompat.minZ(box),RoadCompat.maxX(box),RoadCompat.maxZ(box),RoadCompat.minY(box),RoadCompat.maxY(box),false)));
    }

    // Open country gets one crossroads in every MACRO square, unless a village is already close by.
    private Optional<Hub> waypoint(int mx,int mz) {
        return Caches.once(waypoints,RoadGame.chunkKey(mx,mz),()->{
            long salt=seed^0x51f15e1a2b3c4d5eL;
            int x=mx*MACRO+MACRO/4+roll(salt,mx,mz,MACRO/2),z=mz*MACRO+MACRO/4+roll(salt+1,mx,mz,MACRO/2);
            // The square holding the world spawn has its crossroads close to the spawn, so a new player starts near a road.
            boolean home=Math.floorDiv(spawn.x(),MACRO)==mx && Math.floorDiv(spawn.z(),MACRO)==mz;
            if (home) { x=spawn.x(); z=spawn.z(); }
            // A sparser network leaves some squares without a crossroads, never the one by the spawn.
            else if (crossroadsShare<100 && roll(salt^0x5ba12eL,mx,mz,100)>=crossroadsShare) return Optional.empty();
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
