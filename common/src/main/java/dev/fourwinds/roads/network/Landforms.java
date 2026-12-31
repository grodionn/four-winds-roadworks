package dev.fourwinds.roads.network;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.*; // 1.16.5 defines Holder here.
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Reserve terrain that other mods reshape after the normal height survey. Predict large structures from the
 * {@code fourwindsroadworks:mods/landforms} tag and small Where Water Falls features from their grid. Never
 * load chunks to check for a waterfall.
 */
public final class Landforms {
    record Pick(Holder<?> structure, StructureStart start) {}

    record Site(ChunkPos chunk, Holder<?> structure, Point center, int minX, int minZ, int maxX, int maxZ, int minY,
            int maxY) {
        boolean covers(int x, int z, int margin) {
            return x >= minX - margin && x <= maxX + margin && z >= minZ - margin && z <= maxZ + margin;
        }
    }

    private record Box(int minX, int minZ, int maxX, int maxZ, boolean great) {}

    // Search REACH chunks beyond the tile for structure starts. Leave MARGIN blocks beside each landform.
    private static final int REACH = 9, MARGIN = 12;
    // SMALL and GIANT are buffer sizes in blocks. Relief is the minimum height difference for each size.
    private static final int SMALL = 12, GIANT = 26, SMALL_RELIEF = 8, GIANT_RELIEF = 16;
    private static final int TILE = 64;
    private static final Map<ServerLevel, Landforms> WORLDS = new WeakHashMap<>();

    private final WorldRef world;
    private final GroundSurvey ground;
    private final List<?> sets;
    private final boolean springs;
    private final Cache<Long, Optional<Site>> sites = CacheBuilder.newBuilder().maximumSize(4096).build();
    private final Cache<Long, List<Box>> tiles = CacheBuilder.newBuilder().maximumSize(16384).build();

    private Landforms(ServerLevel level) {
        world = new WorldRef(level);
        ground = GroundSurvey.of(level);
        boolean falls = false;
        List<?> found = List.of();
        if (VillageAccess.enabled(level)) {
            var members = Places.members(RoadApi.registry(level.registryAccess(), RoadApi.STRUCTURE),
                    VillageAccess.MOD_LANDFORMS);
            for (var h : members)
                falls |= h.unwrapKey().map(RoadGame::keyId).filter(id -> "where_water_falls".equals(id.getNamespace()))
                        .isPresent();
            if (!members.isEmpty()) found = VillageAccess.landformSets(level);
        }
        sets = found;
        springs = falls;
    }

    static Landforms of(ServerLevel level) {
        synchronized (WORLDS) {
            return WORLDS.computeIfAbsent(level, Landforms::new);
        }
    }

    /** Skip the detour logic in worlds without a supported landform mod. */
    boolean any() {
        return !sets.isEmpty() || springs;
    }

    List<Site> startingIn(int minX, int minZ, int size) {
        var result = new ArrayList<Site>();
        for (int s = 0; s < sets.size(); s++)
            starting(s, minX, minZ, minX + size - 1, minZ + size - 1, result);
        return result;
    }

    Site at(ChunkPos chunk) {
        for (var site : startingIn(RoadGame.chunkX(chunk), RoadGame.chunkZ(chunk), 1))
            return site;
        return null;
    }

    private void starting(int set, int minX, int minZ, int maxX, int maxZ, List<Site> result) {
        var level = world.get();
        var placement = VillageAccess.placementOf(sets.get(set));
        int step = RoadCompat.spacing(placement);
        if (step <= 0) return;
        for (int x = Math.floorDiv(minX, step) * step; x <= maxX; x += step)
            for (int z = Math.floorDiv(minZ, step) * step; z <= maxZ; z += step) {
                var pos = RoadCompat.potential(placement, level.getSeed(), x, z);
                int px = RoadGame.chunkX(pos), pz = RoadGame.chunkZ(pos);
                if (px < minX || px > maxX || pz < minZ || pz > maxZ || !VillageAccess.isStart(level, placement, pos))
                    continue;
                Caches.once(sites, RoadGame.chunkKey(pos) * 31 + set,
                        () -> Optional.ofNullable(predict(level, sets.get(set), pos))).ifPresent(result::add);
            }
    }

    private Site predict(ServerLevel level, Object set, ChunkPos pos) {
        Pick pick;
        long began = System.nanoTime();
        int top = Column.top(ground.estimate(RoadCompat.midX(pos), RoadCompat.midZ(pos)));
        try {
            pick = search(level, set, pos, top);
        } catch (RuntimeException | LinkageError e) {
            RoadLog.failed("Finding a waterfall", e);
            return null;
        }
        if (Boolean.getBoolean("fourwinds.timeLinks"))
            System.out.println("LANDFORM " + pos + " " + (System.nanoTime() - began) / 1000000 + " ms "
                    + (pick == null ? "none" : pick.structure().unwrapKey().map(RoadGame::keyId).orElse(null)));
        if (pick == null || pick.start().getPieces().isEmpty()) return null;
        var box = RoadCompat.bounds(pick.start());
        return new Site(pos, pick.structure(), new Point(box.getCenter().getX(), box.getCenter().getZ()),
                RoadCompat.minX(box), RoadCompat.minZ(box),
                RoadCompat.maxX(box), RoadCompat.maxZ(box), RoadCompat.minY(box), RoadCompat.maxY(box));
    }

    private static final int LAST = 140, ROUNDS = 8;

    /**
     * Run placement on estimated heights, then verify the last probes for a candidate against the actual ocean
     * floor. Retry with the corrected samples and fall back to an exact search if the result keeps changing. An
     * early rejection on estimated terrain can miss a site.
     */
    private Pick search(ServerLevel level, Object set, ChunkPos pos, int top) {
        if (!(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator))
            return exact(level, set, pos, top);
        var biomes = new HeightMemo.Biomes<Holder<net.minecraft.world.level.biome.Biome>>();
        var sounded = new HashMap<Long, Integer>();
        for (int round = 0; round < ROUNDS; round++) {
            var asked = new ArrayList<Point>();
            var pick = HeightMemo.guessing((x, z) -> {
                asked.add(new Point(x, z));
                var known = sounded.get(Column.key(x, z));
                return known == null ? guess(x, z) : known;
            }).during(biomes, () -> VillageAccess.pick(level, set, pos, top));
            if (pick == null) return null;
            boolean sure = true;
            for (Point p : asked.subList(Math.max(0, asked.size() - LAST), asked.size())) {
                long key = Column.key(p.x(), p.z());
                if (sounded.containsKey(key)) continue;
                int height = RoadGame.baseHeight(level, p.x(), p.z(), Heightmap.Types.OCEAN_FLOOR_WG);
                sounded.put(key, height);
                sure &= height == guess(p.x(), p.z());
            }
            if (sure) return pick;
        }
        return exact(level, set, pos, top);
    }

    private static Pick exact(ServerLevel level, Object set, ChunkPos pos, int top) {
        return new HeightMemo().during(new HeightMemo.Biomes<>(), () -> VillageAccess.pick(level, set, pos, top));
    }

    // The estimate gives water level. Use a provisional bed well below it until a probe is verified.
    private int guess(int x, int z) {
        int s = ground.estimate(x, z);
        return Column.wet(s) ? Column.top(s) - 11 : Column.top(s) + 1;
    }

    /** With {@code great} set, ignore small waterfalls. */
    public boolean blocks(int x, int z, boolean great) {
        for (var box : tile(x, z))
            if ((box.great || !great) && x >= box.minX && x <= box.maxX && z >= box.minZ && z <= box.maxZ) return true;
        return false;
    }

    int weight(int x, int z, int great, int small) {
        int weight = 0;
        for (var box : tile(x, z))
            if (x >= box.minX && x <= box.maxX && z >= box.minZ && z <= box.maxZ)
                weight = Math.max(weight, box.great ? great : small);
        return weight;
    }

    private List<Box> tile(int x, int z) {
        int tx = Math.floorDiv(x, TILE), tz = Math.floorDiv(z, TILE);
        return Caches.once(tiles, RoadGame.chunkKey(tx, tz), () -> {
            int minX = tx * TILE, minZ = tz * TILE, maxX = minX + TILE - 1, maxZ = minZ + TILE - 1;
            var result = new ArrayList<Box>();
            for (int s = 0; s < sets.size(); s++) {
                var near = new ArrayList<Site>();
                starting(s, (minX >> 4) - REACH, (minZ >> 4) - REACH, (maxX >> 4) + REACH, (maxZ >> 4) + REACH, near);
                for (var site : near)
                    add(result, new Box(site.minX - MARGIN, site.minZ - MARGIN, site.maxX + MARGIN, site.maxZ + MARGIN,
                            true), minX, minZ, maxX, maxZ);
            }
            if (springs)
                for (int cx = (minX >> 4) - 2; cx <= (maxX >> 4) + 2; cx++)
                    for (int cz = (minZ >> 4) - 2; cz <= (maxZ >> 4) + 2; cz++) {
                        var pos = new ChunkPos(cx, cz);
                        int half = VillageAccess.springs(world.get(), pos)
                                ? fall(RoadCompat.midX(pos), RoadCompat.midZ(pos))
                                : 0;
                        if (half > 0) add(result, new Box(cx * 16 + 8 - half, cz * 16 + 8 - half, cx * 16 + 7 + half,
                                cz * 16 + 7 + half, false), minX, minZ, maxX, maxZ);
                    }
            return result.isEmpty() ? List.of() : List.copyOf(result);
        });
    }

    private static void add(List<Box> result, Box box, int minX, int minZ, int maxX, int maxZ) {
        if (box.minX <= maxX && box.maxX >= minX && box.minZ <= maxZ && box.maxZ >= minZ) result.add(box);
    }

    private int fall(int x, int z) {
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (int dx = -12; dx <= 12; dx += 6)
            for (int dz = -12; dz <= 12; dz += 6) {
                int y = Column.top(ground.estimate(x + dx, z + dz));
                low = Math.min(low, y);
                high = Math.max(high, y);
            }
        int near = high - low;
        boolean water = false;
        for (int dx = -24; dx <= 24; dx += 12)
            for (int dz = -24; dz <= 24; dz += 12) {
                int s = ground.estimate(x + dx, z + dz), y = Column.top(s);
                water |= Column.wet(s);
                low = Math.min(low, y);
                high = Math.max(high, y);
            }
        // Only a giant fall needs a river, a lake or the sea to pour into.
        return water && high - low >= GIANT_RELIEF ? GIANT : near >= SMALL_RELIEF ? SMALL : 0;
    }

    /** Rows tagged w in {@link NetworkDump} describe the protected bounds. */
    void dump(java.io.PrintWriter out, int x1, int z1, int x2, int z2) {
        for (var site : startingIn(x1 >> 4, z1 >> 4, ((Math.max(x2 - x1, z2 - z1)) >> 4) + 1))
            out.println("w " + site.minX + " " + site.minZ + " " + site.maxX + " " + site.maxZ + " " + site.minY + " "
                    + site.maxY + " "
                    + site.structure.unwrapKey().map(RoadGame::keyId).orElse(null) + " views "
                    + views(site).stream().map(p -> p.x() + "," + p.z()).toList());
        var seen = new java.util.HashSet<Box>();
        for (int x = x1; x <= x2; x += TILE)
            for (int z = z1; z <= z2; z += TILE)
                for (var box : tile(x, z))
                    if (!box.great && seen.add(box))
                        out.println("w " + box.minX + " " + box.minZ + " " + box.maxX + " " + box.maxZ + " 0 0 small");
    }

    private static final int BELOW = 10, FAR = 64;

    /**
     * Look for a dry viewpoint below the falls on the pool side.
     * A nearer spot on the hill can face the lake upstream.
     */
    List<Point> views(Site site) {
        var center = site.center();
        int brink = Column.top(ground.estimate(center.x(), center.z()));
        int dx = 0, dz = 0, low = Integer.MAX_VALUE;
        for (int side = 0; side < 4; side++) {
            int sx = side == 0 ? 1 : side == 1 ? -1 : 0, sz = side == 2 ? 1 : side == 3 ? -1 : 0, sum = 0;
            for (int d = 32; d <= 72; d += 8)
                for (int across = -12; across <= 12; across += 12)
                    sum += Column
                            .top(ground.estimate(center.x() + sx * d + sz * across, center.z() + sz * d + sx * across));
            if (sum < low) {
                low = sum;
                dx = sx;
                dz = sz;
            }
        }
        Point front = new Point(dx, dz);
        var result = new ArrayList<Point>();
        for (int out = MARGIN + 1; out <= FAR && result.size() < 3; out += 12) {
            int x1 = site.minX - out, x2 = site.maxX + out, z1 = site.minZ - out, z2 = site.maxZ + out;
            for (int x = x1; x <= x2; x += 12) {
                view(x, z1, center, front, brink, result);
                view(x, z2, center, front, brink, result);
            }
            for (int z = z1 + 12; z < z2; z += 12) {
                view(x1, z, center, front, brink, result);
                view(x2, z, center, front, brink, result);
            }
        }
        return List.copyOf(result);
    }

    // The survey predates the cut.
    // Ignore the last quarter of the sightline where the waterfall will remove terrain.
    private void view(int x, int z, Point center, Point front, int brink, List<Point> result) {
        int vx = x - center.x(), vz = z - center.z();
        if (vx * front.x() + vz * front.z() < 0.85 * Math.hypot(vx, vz)) return;
        int s = ground.estimate(x, z), eye = Column.top(s) + 2;
        if (Column.wet(s) || eye > brink - BELOW || blocks(x, z, true)) return;
        for (int step = 1; step <= 9; step++) {
            double t = step / 12.0;
            if (Column.top(ground.estimate((int) (x + (center.x() - x) * t), (int) (z + (center.z() - z) * t))) > eye
                    + (brink - 4 - eye) * t)
                return;
        }
        result.add(new Point(x, z));
    }
}
