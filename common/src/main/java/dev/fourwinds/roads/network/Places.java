package dev.fourwinds.roads.network;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.*; // 1.16.5 defines Holder and TagKey here.
import dev.fourwinds.roads.bridge.BridgeApproach;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.mixin.StreetTemplateAccess;
import dev.fourwinds.roads.preview.PreviewGraph;
import dev.fourwinds.roads.route.RoutePlanner;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.core.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Predict villages and landmarks from structure placements before chunks exist. Fill gaps in the network with
 * crossroads on dry ground.
 */
public final class Places {
    // Ruins are endpoints for forgotten roads only. Keep them out of the regular hub search.
    public enum Kind { VILLAGE, PIXIES, LANDMARK, WAYPOINT, RUIN }

    /** A place on the network. Its streets and buildings are laid out only when a road actually reaches it. */
    public record Hub(long key, Kind kind, Point center, String label, ChunkPos start, Holder<?> structure) {
        public boolean settlement() { return kind == Kind.VILLAGE || kind == Kind.WAYPOINT; }

        // Keep the registry name separate from the sign tag, which also controls road decoration.
        public String structureKey() {
            if (structure == null) return null;
            var id = structure.unwrapKey().map(RoadGame::keyId).orElse(null);
            if (id == null || "minecraft".equals(id.getNamespace())) return null;
            return "structure." + id.getNamespace() + "." + id.getPath().replace('/', '.');
        }
    }

    /** Street exits at the edge of the village. Empty when the village paving is unknown. */
    record Layout(List<Point> doors, List<RoadSection.Parcel> parcels, int threshold, List<VillageStreets.Exit> exits) {
        Layout(List<Point> doors, List<RoadSection.Parcel> parcels, int threshold) {
            this(doors, parcels, threshold, List.of());
        }

        Layout(List<Point> doors, List<RoadSection.Parcel> parcels) { this(doors, parcels, RoutePlanner.UNKNOWN); }
    }

    private static final Set<String> VANILLA_VILLAGES = Set.of("village", "village_plains", "village_desert",
            "village_savanna", "village_snowy", "village_taiga");
    public static final Object PIXIES = RoadGame.id("iceandfire", "pixie_village");
    private static final Object ABRIDGED = RoadGame.id("abridged", "bridge");
    static final int CELL = 512;
    // The macro grid supplies candidate crossroads. Density and village clearance can still rule one out.
    private static final int MACRO = 640, WAYPOINT_CLEARANCE = 300, SPAWN_CLEARANCE = 200;
    // A hub can lie up to 256 blocks from its origin. Include displaced centres when picking cells to search.
    private static final int AT_REACH = 256;

    private final WorldRef world;
    private final long seed;
    private final int sea;
    private final GroundSurvey ground;
    public final Point spawn;
    private final Cache<Long, List<Hub>> sites = CacheBuilder.newBuilder().maximumSize(4096).build();
    private final Cache<Long, Optional<Hub>> waypoints = CacheBuilder.newBuilder().maximumSize(4096).build();
    private final VillagePrediction<Hub> predictions = new VillagePrediction<>();
    private final Cache<Hub, Layout> layouts = CacheBuilder.newBuilder().maximumSize(1024).build();
    private final Cache<Long, List<Hub>> ruinSites = CacheBuilder.newBuilder().maximumSize(4096).build();
    private final int crossroadsShare;
    public final Landforms landforms;
    private volatile Choice choice;

    private final List<Hub> nodes;

    Places(ServerLevel level, GroundSurvey ground) { this(level, ground, List.of()); }

    Places(ServerLevel level, GroundSurvey ground, List<Point> nodes) {
        world = new WorldRef(level);
        seed = level.getSeed();
        sea = level.getSeaLevel();
        this.ground = ground;
        crossroadsShare = RoadConfig.CROSSROADS_SHARE.get();
        var forms = RoadConfig.LANDFORM_DETOURS.get() ? Landforms.of(level) : null;
        landforms = forms != null && forms.any() ? forms : null;
        Point target;
        try {
            var at = RoadGame.spawnTarget(level);
            target = new Point(at.getX(), at.getZ());
        } catch (RuntimeException e) {
            target = new Point(0, 0);
        }
        spawn = target;
        var made = new ArrayList<Hub>();
        for (Point p : nodes)
            made.add(node(seed, p));
        this.nodes = List.copyOf(made);
    }

    static Hub node(long seed, Point p) {
        long key = mix(mix(seed ^ 0x6e6f6465L ^ p.x()) * 31 + p.z());
        return new Hub(key, Kind.WAYPOINT, p, "crossing", new ChunkPos(p.x() >> 4, p.z() >> 4), null);
    }

    public Hub at(Point p) {
        // Search the surrounding cells too. A structure centre can be outside its start chunk, and a crossroads
        // can move across a cell boundary to reach dry ground.
        for (Hub h : hubs(p, AT_REACH))
            if (h.center().equals(p)) return h;
        for (Hub h : ruins(p, AT_REACH))
            if (h.center().equals(p)) return h;
        return null;
    }

    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    public static long distance2(Point a, Point b) {
        return a.distanceSquared(b);
    }

    public List<Hub> hubs(Point around, int radius) {
        var result = new ArrayList<Hub>();
        long r2 = (long) radius * radius;
        for (int cx = Math.floorDiv(around.x() - radius, CELL); cx <= Math.floorDiv(around.x() + radius, CELL); cx++)
            for (int cz = Math.floorDiv(around.z() - radius, CELL); cz <= Math.floorDiv(around.z() + radius,
                    CELL); cz++)
                for (Hub h : sites(cx, cz))
                    if (distance2(h.center(), around) <= r2) result.add(h);
        for (int mx = Math.floorDiv(around.x() - radius, MACRO); mx <= Math.floorDiv(around.x() + radius, MACRO); mx++)
            for (int mz = Math.floorDiv(around.z() - radius, MACRO); mz <= Math.floorDiv(around.z() + radius,
                    MACRO); mz++) {
                var w = waypoint(mx, mz, around, r2);
                if (w.isPresent() && distance2(w.get().center(), around) <= r2) result.add(w.get());
            }
        for (Hub n : nodes)
            if (distance2(n.center(), around) <= r2) result.add(n);
        return result;
    }

    // Idle preview workers can project independent structure cells before
    // hubs() reads them in its normal order. The same cache owns the work.
    List<Hub> knownSites(int cx, int cz) { return sites.getIfPresent(RoadGame.chunkKey(cx, cz)); }

    List<Hub> sites(int cx, int cz) {
        return Caches.once(sites, RoadGame.chunkKey(cx, cz), () -> predict(cx, cz));
    }

    private static final List<String> SIGNS = List.of("pillager_outpost", "desert_pyramid", "jungle_pyramid", "temple",
            "swamp_hut", "igloo", "mansion", "tavern");
    // Mods that switch a vanilla structure off in their code rather than in data. The game still reports its placement
    // as live, so it would get a road to an empty site. Each maps to the structure the mod builds in its place.
    private static final Map<String, String> REPLACED = Map.of(
            "minecraft:desert_pyramid", "betterdeserttemples:desert_temple",
            "minecraft:jungle_pyramid", "betterjungletemples:jungle_temple",
            "minecraft:swamp_hut", "betterwitchhuts:witch_hut");

    // Accept villages in shallow water.
    // Skip structures on the seabed or too far underground for a road to reach.
    private boolean reachable(BlockPos at) {
        int surface = ground.estimate(at.getX(), at.getZ()), top = Column.top(surface);
        return !(Column.wet(surface) && at.getY() < top - 1) && at.getY() >= top - BURIED;
    }

    public record Extra(String entry, boolean landmark) {}

    /**
     * Resolve the world's inclusions and exclusions on first use. Changing these in explored terrain would
     * change existing routes.
     */
    public record Choice(boolean whitelist, Set<String> ids, Set<String> mods, List<Extra> extra) {
        public boolean off(String id) {
            if (id == null) return whitelist;
            int colon = id.indexOf(':');
            boolean listed = ids.contains(id) || colon > 0 && mods.contains(id.substring(0, colon));
            return whitelist != listed;
        }
    }

    public static List<String> entries(String text) {
        var out = new ArrayList<String>();
        for (String part : text.split(",")) {
            String p = part.trim();
            if (!p.isEmpty()) out.add(p);
        }
        return out;
    }

    /** Accept a bare structure ID or prefix it with {@code village=} or {@code landmark=}. */
    public static Extra extra(String entry) {
        String e = entry.trim();
        if (e.startsWith("village=")) return new Extra(e.substring(8).trim(), false);
        if (e.startsWith("landmark=")) return new Extra(e.substring(9).trim(), true);
        return new Extra(e, true);
    }

    private Choice choice(Registry<?> registry) {
        var known = choice;
        if (known != null) return known;
        synchronized (this) {
            if (choice != null) return choice;
            choice = readChoice(registry);
            return choice;
        }
    }

    // The planner and the command must resolve the same tags, including the ones supplied by datapacks.
    public static Choice readChoice(Registry<?> registry) {
        boolean whitelist = RoadConfig.PLACES_WHITELIST.get();
        var filter = whitelist ? RoadConfig.PLACES_ALLOWED : RoadConfig.PLACES_OFF;
        var ids = new HashSet<String>();
        var mods = new HashSet<String>();
        for (String entry : entries(filter.get())) {
            if (entry.startsWith("#") || entry.contains(":")) {
                var found = named(registry, entry);
                if (found.isEmpty()) RoadConfig.warnOnce(filter.name + " " + entry,
                        filter.name + " names " + entry + ", which this world does not have; it is left out.");
                for (var h : found)
                    h.unwrapKey().map(RoadGame::keyId).ifPresent(k -> ids.add(k.toString()));
            } else
                mods.add(entry);
        }
        var extra = new ArrayList<Extra>();
        for (String entry : entries(RoadConfig.PLACES_EXTRA.get())) {
            var e = extra(entry);
            if (named(registry, e.entry()).isEmpty())
                RoadConfig.warnOnce("extra " + entry,
                        "placesExtra names " + e.entry() + ", which this world does not have; it is left out.");
            else
                extra.add(e);
        }
        return new Choice(whitelist, Set.copyOf(ids), Set.copyOf(mods), List.copyOf(extra));
    }

    /**
     * A leading # selects a tag. Bare IDs use the Minecraft namespace.
     * Missing structures and tags yield an empty list.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static <T> List<Holder<T>> named(Registry<T> registry, String entry) {
        var out = new ArrayList<Holder<T>>();
        String text = entry.trim();
        boolean tag = text.startsWith("#");
        if (tag) text = text.substring(1);
        int colon = text.indexOf(':');
        String namespace = colon < 0 ? "minecraft" : text.substring(0, colon), path = text.substring(colon + 1);
        try {
            var id = RoadGame.id(namespace, path);
            if (id == null) return out;
            var type = (ResourceKey) RoadApi.STRUCTURE;
            if (tag) {
                var set = RoadApi.tag(registry, TagKey.create(type, id));
                // A tag yields a list on 1.16.5 and a HolderSet on newer versions. Both are iterable.
                if (set.isPresent())
                    for (Object h : (Iterable<?>) set.get())
                        out.add((Holder<T>) h);
            } else {
                var h = RoadApi.holder(registry, ResourceKey.create(type, id));
                if (h != null && h.value() != null) out.add(h);
            }
        } catch (RuntimeException e) {
            // Invalid IDs in the settings should behave like missing structures.
        }
        return out;
    }

    public static <T> List<Holder<T>> members(Registry<T> registry, TagKey<T> tag) {
        var out = new ArrayList<Holder<T>>();
        var set = RoadApi.tag(registry, tag);
        if (set.isPresent())
            for (var h : set.get())
                out.add(h);
        return out;
    }

    private List<Hub> predict(int cx, int cz) {
        var level = world.get();
        if (!VillageAccess.enabled(level)) return List.of();
        var registry = RoadApi.registry(level.registryAccess(), RoadApi.STRUCTURE);
        var result = new ArrayList<Hub>();
        int size = CELL / 16, minX = cx * size, minZ = cz * size;
        var claimed = new HashSet<Long>();
        boolean mods = RoadConfig.MOD_PLACES.get();
        var chosen = choice(registry);
        // The places of 0.4.0 claim their start chunks first, so a structure of another mod never takes one of theirs.
        // The places a world's settings add come last.
        var groups = new ArrayList<>(
                List.of(members(registry, VillageAccess.DESTINATIONS), members(registry, VillageAccess.LANDMARKS)));
        var landmarks = new ArrayList<>(List.of(false, true));
        if (mods) {
            groups.add(members(registry, VillageAccess.MOD_DESTINATIONS));
            landmarks.add(false);
            groups.add(members(registry, VillageAccess.MOD_LANDMARKS));
            landmarks.add(true);
        }
        var biomes = new HeightMemo.Biomes<Holder<net.minecraft.world.level.biome.Biome>>();
        int added = groups.size();
        for (var e : chosen.extra()) {
            groups.add(named(registry, e.entry()));
            landmarks.add(e.landmark());
        }
        var replaced = new HashSet<String>();
        if (mods) {
            var present = new HashSet<String>();
            RoadApi.tag(registry, VillageAccess.MOD_LANDMARKS).ifPresent(set -> {
                for (var h : set)
                    h.unwrapKey().map(RoadGame::keyId).ifPresent(k -> present.add(k.toString()));
            });
            REPLACED.forEach((vanilla, replacement) -> { if (present.contains(replacement)) replaced.add(vanilla); });
        }
        for (int g = 0; g < groups.size(); g++) {
            boolean landmark = landmarks.get(g), extra = g >= added;
            for (var target : groups.get(g)) {
                var id = target.unwrapKey().map(RoadGame::keyId).orElse(null);
                if (chosen.off(id == null ? null : id.toString()) || id != null && replaced.contains(id.toString()))
                    continue;
                boolean modded = (mods || extra) && id != null && !"minecraft".equals(id.getNamespace())
                        && !PIXIES.equals(id);
                // Abridged reports the river bed as its locate point. Its real doors are at the deck ends.
                boolean bridge = landmark && ABRIDGED.equals(id) && RoadConfig.BRIDGE_LANDMARKS.get();
                for (var placement : VillageAccess.placementsOf(level, target)) {
                    int step = RoadCompat.spacing(placement);
                    if (step <= 0) continue;
                    for (int x = Math.floorDiv(minX, step) * step; x < minX + size; x += step)
                        for (int z = Math.floorDiv(minZ, step) * step; z < minZ + size; z += step) {
                            ChunkPos pos = RoadCompat.potential(placement, seed, x, z);
                            int px = RoadGame.chunkX(pos), pz = RoadGame.chunkZ(pos);
                            if (px < minX || px >= minX + size || pz < minZ || pz >= minZ + size) continue;
                            long chunk = RoadGame.chunkKey(pos);
                            if (claimed.contains(chunk) || !VillageAccess.isStart(level, placement, pos)) continue;
                            int y = Column.top(ground.estimate(RoadCompat.midX(pos), RoadCompat.midZ(pos)));
                            BlockPos at;
                            // Only vanilla villages share probes. A modded structure may use its own sampler.
                            boolean village = !landmark && id != null && "minecraft".equals(id.getNamespace())
                                    && VANILLA_VILLAGES.contains(id.getPath());
                            boolean vanilla = landmark && id != null && "minecraft".equals(id.getNamespace())
                                    && SIGNS.contains(id.getPath());
                            var memo = new HeightMemo().preview((village || vanilla) && villages != null);
                            try {
                                at = memo.during(village ? biomes : null,
                                        () -> VillageAccess.locate(level, target, pos, y));
                            } catch (RuntimeException | LinkageError e) {
                                RoadLog.failed("Finding the structure " + id, e);
                                continue;
                            }
                            if (at == null || modded && !bridge && !reachable(at)) continue;
                            claimed.add(chunk);
                            long key = mix(mix(seed ^ chunk) ^ (id == null ? 0 : id.hashCode()));
                            boolean pixies = PIXIES.equals(id);
                            // Ice and Fire grows this piece after placement. Its street always starts at (7,7) of the start chunk.
                            var center = pixies ? new Point(RoadCompat.blockX(pos, 7), RoadCompat.blockZ(pos, 7))
                                    : new Point(at.getX(), at.getZ());
                            Kind kind = pixies ? Kind.PIXIES : landmark ? Kind.LANDMARK : Kind.VILLAGE;
                            String label = pixies ? "pixies"
                                    : landmark ? (id == null ? "landmark" : id.getPath()) : "village";
                            // Use the sign tags to name modded landmarks.
                            if (landmark && mods)
                                for (String sign : SIGNS) {
                                    var named = RoadApi.tag(registry, VillageAccess.sign(sign));
                                    if (named.isPresent() && named.get().contains(target)) {
                                        label = sign;
                                        break;
                                    }
                                }
                            var hub = new Hub(key, kind, center, label, pos, target);
                            if (village) {
                                predictions.keep(hub, y, memo);
                                var maps = villages;
                                var request = maps == null ? null : maps.sample;
                                if (request != null) request.accept(center);
                            }
                            result.add(hub);
                        }
                }
            }
        }
        if (landforms != null && mods)
            for (var site : landforms.startingIn(minX, minZ, size)) {
                var id = site.structure().unwrapKey().map(RoadGame::keyId).orElse(null);
                long chunk = RoadGame.chunkKey(site.chunk());
                if (id == null || chosen.off(id.toString()) || landforms.views(site).isEmpty() || !claimed.add(chunk))
                    continue;
                var named = RoadApi.tag(registry, VillageAccess.sign(WATERFALL));
                if (named.isEmpty() || !holds(named.get(), site.structure())) continue;
                result.add(new Hub(mix(mix(seed ^ chunk) ^ id.hashCode()), Kind.LANDMARK, site.center(), WATERFALL,
                        site.chunk(), site.structure()));
            }
        result.sort(Comparator.comparingLong(Hub::key));
        return List.copyOf(result);
    }

    static final String WATERFALL = "waterfall";

    private static boolean holds(Iterable<? extends Holder<?>> set, Holder<?> one) {
        for (var h : set)
            if (h.equals(one)) return true;
        return false;
    }

    /** Trail ruins start 15 blocks below ground, but their towers reach the surface. */
    private static final int BURIED = 18;

    /**
     * Look for exposed ruins only when planning a forgotten road. Adding them to {@link #hubs} would change
     * ordinary road connections.
     */
    List<Hub> ruins(Point around, int radius) {
        var result = new ArrayList<Hub>();
        long r2 = (long) radius * radius;
        for (int cx = Math.floorDiv(around.x() - radius, CELL); cx <= Math.floorDiv(around.x() + radius, CELL); cx++)
            for (int cz = Math.floorDiv(around.z() - radius, CELL); cz <= Math.floorDiv(around.z() + radius,
                    CELL); cz++) {
                for (Hub h : ruinSites(cx, cz))
                    if (distance2(h.center(), around) <= r2) result.add(h);
            }
        return result;
    }

    boolean needsRuins(int cx, int cz) { return ruinSites.getIfPresent(RoadGame.chunkKey(cx, cz)) == null; }

    List<Hub> ruinSites(int cx, int cz) {
        return Caches.once(ruinSites, RoadGame.chunkKey(cx, cz), () -> predictRuins(cx, cz));
    }

    private List<Hub> predictRuins(int cx, int cz) {
        var level = world.get();
        if (!VillageAccess.enabled(level)) return List.of();
        var registry = RoadApi.registry(level.registryAccess(), RoadApi.STRUCTURE);
        var result = new ArrayList<Hub>();
        int size = CELL / 16, minX = cx * size, minZ = cz * size;
        var claimed = new HashSet<Long>();
        // Portal variants can probe the same chunk before one of them
        // claims it. The generator heights and aquifer columns are the
        // same. Never share a structure start, a random source or a claim.
        var heights = villages == null ? null : new HeightMemo().preview(true);
        var sources = RoadConfig.MOD_PLACES.get() ? List.of(VillageAccess.RUINS, VillageAccess.MOD_RUINS)
                : List.of(VillageAccess.RUINS);
        var chosen = choice(registry);
        for (var source : sources) {
            var tag = RoadApi.tag(registry, source);
            if (tag.isEmpty()) continue;
            for (var target : tag.get()) {
                var id = target.unwrapKey().map(RoadGame::keyId).orElse(null);
                if (chosen.off(id == null ? null : id.toString())) continue;
                for (var placement : VillageAccess.placementsOf(level, target)) {
                    int step = RoadCompat.spacing(placement);
                    if (step <= 0) continue;
                    for (int x = Math.floorDiv(minX, step) * step; x < minX + size; x += step)
                        for (int z = Math.floorDiv(minZ, step) * step; z < minZ + size; z += step) {
                            ChunkPos pos = RoadCompat.potential(placement, seed, x, z);
                            int px = RoadGame.chunkX(pos), pz = RoadGame.chunkZ(pos);
                            if (px < minX || px >= minX + size || pz < minZ || pz >= minZ + size) continue;
                            long chunk = RoadGame.chunkKey(pos);
                            if (claimed.contains(chunk) || !VillageAccess.isStart(level, placement, pos)) continue;
                            int surface = ground.estimate(RoadCompat.midX(pos), RoadCompat.midZ(pos));
                            if (Column.wet(surface)) continue;
                            int y = Column.top(surface);
                            BlockPos at;
                            boolean standard = heights != null && id != null && "minecraft".equals(id.getNamespace())
                                    && (id.getPath().equals("trail_ruins") || id.getPath().startsWith("ruined_portal"));
                            var memo = standard ? heights : new HeightMemo();
                            try {
                                at = memo.during(null, () -> VillageAccess.locate(level, target, pos, y));
                            } catch (RuntimeException | LinkageError e) {
                                RoadLog.failed("Finding the structure " + id, e);
                                continue;
                            }
                            if (at == null || at.getY() < Column.top(ground.estimate(at.getX(), at.getZ())) - BURIED)
                                continue;
                            claimed.add(chunk);
                            long key = mix(mix(seed ^ chunk ^ 0x52a1e5L) ^ (id == null ? 0 : id.hashCode()));
                            result.add(new Hub(key, Kind.RUIN, new Point(at.getX(), at.getZ()),
                                    id == null ? "ruins" : id.getPath(), pos, target));
                        }
                }
            }
        }
        result.sort(Comparator.comparingLong(Hub::key));
        return List.copyOf(result);
    }

    private volatile Map<Hub, VillageStreets> streets;

    // Rebuilding the roads of the same preview does not change the generator.
    // Keep only successful vanilla surveys, never a start, a chunk or a failed prediction.
    // A new network must still locate and accept the exact same structure at this site.
    private record Survey(Layout layout, VillageStreets paths) {}

    public static final class Villages {
        private volatile Consumer<Point> sample;
        public final PreviewGraph graph = new PreviewGraph();
        private final Cache<Hub, Survey> surveyed = CacheBuilder.newBuilder().maximumSize(256).build();

        public void setSampler(Consumer<Point> sampler) { sample = sampler; }

        public void clearSampler(Consumer<Point> sampler) {
            if (sample == sampler) sample = null;
        }
    }

    private volatile Villages villages;

    void previewStreets(Villages maps) {
        villages = maps;
        if (maps == null)
            streets = null;
        else if (streets == null) streets = new ConcurrentHashMap<>();
    }

    public VillageStreets streets(Hub village) {
        var current = streets;
        return current == null ? null : current.get(village);
    }

    // A street's bounding box includes gardens and empty banks. Use rotated path blocks instead, including
    // the little stubs at house entrances. Sandstone is a road surface only in streets and the desert plaza.
    private static VillageStreets streets(ServerLevel level, StructureStart start) {
        var blocks = new ArrayList<Point>();
        boolean center = true;
        for (var piece : start.getPieces()) {
            boolean street = RoadCompat.street(piece);
            boolean plaza = center;
            center = false;
            if (!(piece instanceof PoolElementStructurePiece pool)
                    || !(pool.getElement() instanceof StreetTemplateAccess single))
                continue;
            var template = VillageAccess.template(level, single);
            var settings = new StructurePlaceSettings().setRotation(pool.getRotation());
            var pos = pool.getPosition();
            var materials = street
                    ? List.of(RoadCompat.DIRT_PATH, Blocks.SMOOTH_SANDSTONE, Blocks.TERRACOTTA, Blocks.JIGSAW)
                    : plaza ? List.of(RoadCompat.DIRT_PATH, Blocks.SMOOTH_SANDSTONE, Blocks.JIGSAW)
                            : List.of(RoadCompat.DIRT_PATH, Blocks.JIGSAW);
            for (var block : materials)
                for (var info : template.filterBlocks(pos, settings, block)) {
                    // Jigsaws in a junction are replaced by paving when the structure is placed.
                    if (block == Blocks.JIGSAW) {
                        String state = VillageAccess.finalState(info);
                        if (!state.equals("minecraft:dirt_path") && !state.equals("minecraft:grass_path")
                                && !((street || plaza) && state.equals("minecraft:smooth_sandstone")))
                            continue;
                    }
                    var p = VillageAccess.position(info);
                    blocks.add(new Point(p.getX(), p.getZ()));
                }
        }
        return new VillageStreets(blocks);
    }

    public Layout layout(Hub hub) {
        return Caches.once(layouts, hub, () -> {
            var center = hub.center();
            if (hub.kind() == Kind.WAYPOINT) return new Layout(List.of(center), List.of());
            var chunk = hub.start();
            if (hub.kind() == Kind.PIXIES) return new Layout(List.of(center),
                    List.of(new RoadSection.Parcel(chunk.getMinBlockX() - 16,
                            chunk.getMinBlockZ() - 16, chunk.getMaxBlockX() + 16, chunk.getMaxBlockZ() + 16,
                            Integer.MIN_VALUE / 2, Integer.MAX_VALUE / 2, false)));
            if (landforms != null && hub.kind() == Kind.LANDMARK && WATERFALL.equals(hub.label())) {
                var site = landforms.at(chunk);
                var views = site == null ? List.<Point>of() : landforms.views(site);
                if (!views.isEmpty()) return new Layout(views, List.of());
            }
            var maps = villages;
            var paths = streets;
            boolean reuse = maps != null && paths != null && hub.kind() == Kind.VILLAGE && hub.structure() != null
                    && hub.structure().unwrapKey().map(RoadGame::keyId)
                            .map(id -> "minecraft".equals(id.getNamespace()) && VANILLA_VILLAGES.contains(id.getPath()))
                            .orElse(false);
            if (reuse) {
                var known = maps.surveyed.getIfPresent(hub);
                if (known != null) {
                    if (!known.paths().rows.isEmpty()) paths.put(hub, known.paths());
                    return known.layout();
                }
            }
            StructureStart start;
            int y = Column.top(ground.estimate(RoadCompat.midX(chunk), RoadCompat.midZ(chunk)));
            var level = world.get();
            try {
                start = predictions.take(hub, y).preview(reuse)
                        .layout(() -> VillageAccess.predictAny(level, hub.structure(), chunk, y));
            } catch (RuntimeException | LinkageError e) {
                RoadLog.failed("Laying out a " + hub.label(), e);
                start = null;
            }
            if (start == null || start.getPieces().isEmpty()) return new Layout(List.of(center), List.of());
            if (hub.kind() == Kind.LANDMARK
                    && hub.structure().unwrapKey().map(RoadGame::keyId).filter(ABRIDGED::equals).isPresent()
                    && RoadConfig.BRIDGE_LANDMARKS.get())
                return bridge(start);
            if (hub.kind() != Kind.VILLAGE) return hub.kind() == Kind.RUIN ? ruin(start) : landmark(start);
            var layout = village(start, center);
            if (paths != null || RoadConfig.NATURAL_ROUTES.get()) {
                try {
                    var view = streets(level, start);
                    if (!view.rows.isEmpty()) {
                        if (paths != null) paths.put(hub, view);
                        layout = new Layout(layout.doors(), layout.parcels(), layout.threshold(),
                                view.exits(layout.parcels()));
                    }
                    if (reuse) maps.surveyed.put(hub, new Survey(layout, view));
                } catch (RuntimeException e) {
                    RoadLog.failed("Mapping village paths", e);
                }
            }
            return layout;
        });
    }

    private static Layout village(StructureStart start, Point center) {
        var doors = new ArrayList<Point>();
        var parcels = new ArrayList<RoadSection.Parcel>();
        for (var piece : start.getPieces()) {
            BoundingBox box = RoadCompat.box(piece);
            boolean street = RoadCompat.street(piece);
            if (street) {
                int x = box.getCenter().getX(), z = box.getCenter().getZ();
                if (box.getXSpan() >= box.getZSpan()) {
                    doors.add(new Point(RoadCompat.minX(box), z));
                    doors.add(new Point(RoadCompat.maxX(box), z));
                } else {
                    doors.add(new Point(x, RoadCompat.minZ(box)));
                    doors.add(new Point(x, RoadCompat.maxZ(box)));
                }
            }
            if (box.getXSpan() > 1 || box.getZSpan() > 1)
                parcels.add(new RoadSection.Parcel(RoadCompat.minX(box), RoadCompat.minZ(box), RoadCompat.maxX(box),
                        RoadCompat.maxZ(box), RoadCompat.minY(box), RoadCompat.maxY(box), street));
        }
        if (doors.isEmpty()) doors.add(center);
        return new Layout(List.copyOf(doors), List.copyOf(parcels));
    }

    private static Layout bridge(StructureStart start) {
        var box = RoadCompat.bounds(start);
        var deck = new BridgeApproach();
        for (var piece : start.getPieces()) {
            var part = RoadCompat.box(piece);
            deck.include(RoadCompat.minX(part), RoadCompat.minZ(part), RoadCompat.maxX(part), RoadCompat.maxZ(part),
                    RoadCompat.minY(part));
        }
        if (deck.empty()) return landmark(start);
        return new Layout(deck.ends(), List.of(new RoadSection.Parcel(RoadCompat.minX(box), RoadCompat.minZ(box),
                RoadCompat.maxX(box), RoadCompat.maxZ(box), RoadCompat.minY(box), RoadCompat.maxY(box), false)),
                deck.threshold());
    }

    private static Layout landmark(StructureStart start) {
        var box = RoadCompat.bounds(start);
        var center = new Point(box.getCenter().getX(), box.getCenter().getZ());
        var doors = List.of(new Point(RoadCompat.minX(box) - 3, center.z()),
                new Point(RoadCompat.maxX(box) + 3, center.z()),
                new Point(center.x(), RoadCompat.minZ(box) - 3), new Point(center.x(), RoadCompat.maxZ(box) + 3));
        return new Layout(doors, List.of(new RoadSection.Parcel(RoadCompat.minX(box), RoadCompat.minZ(box),
                RoadCompat.maxX(box), RoadCompat.maxZ(box), RoadCompat.minY(box), RoadCompat.maxY(box), false)));
    }

    // Aim for the first piece, which contains the exposed tower or portal.
    // The full bounding box includes buried rooms.
    private static Layout ruin(StructureStart start) {
        var box = RoadCompat.box(start.getPieces().get(0));
        var center = new Point(box.getCenter().getX(), box.getCenter().getZ());
        var doors = List.of(new Point(RoadCompat.minX(box) - 3, center.z()),
                new Point(RoadCompat.maxX(box) + 3, center.z()),
                new Point(center.x(), RoadCompat.minZ(box) - 3), new Point(center.x(), RoadCompat.maxZ(box) + 3));
        return new Layout(doors, List.of(new RoadSection.Parcel(RoadCompat.minX(box), RoadCompat.minZ(box),
                RoadCompat.maxX(box), RoadCompat.maxZ(box), RoadCompat.minY(box), RoadCompat.maxY(box), false)));
    }

    private static final int WAYPOINT_SEARCH = 256;

    private Optional<Hub> waypoint(int mx, int mz, Point around, long radius2) {
        long id = RoadGame.chunkKey(mx, mz);
        var known = waypoints.getIfPresent(id);
        if (known != null) return known;
        long salt = seed ^ 0x51f15e1a2b3c4d5eL;
        boolean home = Math.floorDiv(spawn.x(), MACRO) == mx && Math.floorDiv(spawn.z(), MACRO) == mz;
        int x = home ? spawn.x() : mx * MACRO + MACRO / 4 + roll(salt, mx, mz, MACRO / 2);
        int z = home ? spawn.z() : mz * MACRO + MACRO / 4 + roll(salt + 1, mx, mz, MACRO / 2);
        // The radius belongs to this query only. A miss here must never be
        // remembered as an empty macro square for a different centre.
        if (around.distanceSquaredToSquare(x, z, WAYPOINT_SEARCH) > radius2) return Optional.empty();
        return Caches.once(waypoints, id, () -> {
            if (!home && crossroadsShare < 100 && roll(salt ^ 0x5ba12eL, mx, mz, 100) >= crossroadsShare)
                return Optional.empty();
            var site = new Point(x, z);
            int clearance = home ? SPAWN_CLEARANCE : WAYPOINT_CLEARANCE;
            long clear = (long) clearance * clearance;
            for (int cx = Math.floorDiv(x - clearance, CELL); cx <= Math.floorDiv(x + clearance, CELL); cx++)
                for (int cz = Math.floorDiv(z - clearance, CELL); cz <= Math.floorDiv(z + clearance, CELL); cz++)
                    for (Hub h : sites(cx, cz))
                        if (h.kind() == Kind.VILLAGE && distance2(h.center(), site) <= clear) return Optional.empty();
            // Search outwards from the preferred site in rings
            // so a wet centre can still have a nearby crossroads.
            int spacing = home ? 32 : 64;
            for (int ring = 0; ring <= WAYPOINT_SEARCH; ring += spacing)
                for (int dx = -ring; dx <= ring; dx += spacing)
                    for (int dz = -ring; dz <= ring; dz += spacing) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                        var p = new Point(x + dx, z + dz);
                        if (level(p)) {
                            long key = mix(mix(seed ^ 0x77L ^ mx) * 31 + mz);
                            return Optional.of(new Hub(key, Kind.WAYPOINT, p, "crossing",
                                    new ChunkPos(p.x() >> 4, p.z() >> 4), null));
                        }
                    }
            return Optional.empty();
        });
    }

    private boolean level(Point p) {
        int y = Column.top(ground.estimate(p.x(), p.z()));
        if (y <= sea + 1 || y > sea + 70 || landforms != null && landforms.blocks(p.x(), p.z(), true)) return false;
        int low = y, high = y;
        for (int dx = -8; dx <= 8; dx += 8)
            for (int dz = -8; dz <= 8; dz += 8) {
                int s = ground.estimate(p.x() + dx, p.z() + dz);
                if (Column.wet(s)) return false;
                int h = Column.top(s);
                low = Math.min(low, h);
                high = Math.max(high, h);
                if (high - low > 4 || ocean(p.x() + dx, sea, p.z() + dz)) return false;
            }
        return true;
    }

    public Holder<net.minecraft.world.level.biome.Biome> biome(int x, int y, int z) {
        return RoadGame.biome(world.get().getChunkSource(), x >> 2, y >> 2, z >> 2);
    }

    public boolean ocean(int x, int y, int z) {
        return RoadGame.biome(world.get().getChunkSource(), x >> 2, y >> 2, z >> 2).is(RoadBlocks.SEA);
    }
}
