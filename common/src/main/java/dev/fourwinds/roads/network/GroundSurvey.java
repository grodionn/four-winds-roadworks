package dev.fourwinds.roads.network;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.Caches;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLog;
import dev.fourwinds.roads.RoadVersion;
import dev.fourwinds.roads.ScratchChunk;
import dev.fourwinds.roads.WorldRef;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.terrain.Column;
import it.unimi.dsi.fastutil.longs.Long2ShortOpenHashMap;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Sample the generator before decoration so neighbouring chunks agree even if one already contains a road.
 * Planning uses estimates. Placement uses the full survey. Both return packed {@link Column} values.
 */
public final class GroundSurvey {
    private static final Map<ServerLevel, GroundSurvey> WORLDS = new WeakHashMap<>();
    private final WorldRef world;
    private final int sea;
    private final boolean tfc;
    private final Cache<Long, short[]> tiles = CacheBuilder.newBuilder().maximumSize(12288).build();
    // Split the height cache into bounded maps so unrelated samples don't share one lock.
    private static final int STRIPES = 128;
    private static final short MISSING = Short.MIN_VALUE;
    private final Long2ShortOpenHashMap[] coarse = new Long2ShortOpenHashMap[STRIPES];
    private final Map<Long, String> quarries = new ConcurrentHashMap<>();
    private volatile Boolean noise;
    private volatile Method chunkData, surfaceRock, rawBlock;
    private volatile boolean noRockLayers;

    private GroundSurvey(ServerLevel level) {
        world = new WorldRef(level);
        for (int i = 0; i < coarse.length; i++) {
            coarse[i] = new Long2ShortOpenHashMap();
            coarse[i].defaultReturnValue(MISSING);
        }
        sea = level.getSeaLevel();
        tfc = RoadMaterials.isTfc(level);
    }

    public static GroundSurvey of(ServerLevel level) {
        synchronized (WORLDS) {
            return WORLDS.computeIfAbsent(level, GroundSurvey::new);
        }
    }

    // A door or a waypoint normally needs just one column in its chunk. Reuse
    // a full survey when it exists, otherwise allow a version-specific sampler.
    int endpoint(int x, int z) { return readSurface(x, z, true); }

    public int surface(int x, int z) { return readSurface(x, z, false); }

    private int readSurface(int x, int z, boolean endpoint) {
        var preview = WorldPreview.shown;
        if (preview != null && preview.level == world.get() && !preview.decision.isDone()) {
            var sample = preview.surfaceSampler(endpoint);
            if (sample != null) {
                var tile = tiles.getIfPresent(RoadGame.chunkKey(x >> 4, z >> 4));
                if (tile != null) return tile[(x & 15) | ((z & 15) << 4)];
                int value = sample.applyAsInt(x, z);
                if (value != Integer.MIN_VALUE) return value;
            }
        }
        return tiled(x, z);
    }

    public int tiled(int x, int z) {
        short[] tile = Caches.once(tiles, RoadGame.chunkKey(x >> 4, z >> 4), () -> tile(x >> 4, z >> 4));
        return tile[(x & 15) | ((z & 15) << 4)];
    }

    /**
     * Query the bed only for potential fords. TerraFirmaCraft returns the water surface for both heightmaps, so
     * depth can't be inferred there.
     */
    public int bed(int x, int z) { return RoadGame.baseHeight(world.get(), x, z, Heightmap.Types.OCEAN_FLOOR_WG) - 1; }

    /** Estimate the surface from density and sea level. This misses lakes held above sea level by aquifers. */
    public int estimate(int x, int z) {
        return estimate(x, z, false);
    }

    // Between search nodes the planner often needs just the waterline. The 16-block grid itself
    // needs a height immediately afterwards, so always record a complete column there.
    public boolean wet(int x, int z) { return Column.wet(estimate(x, z, ((x | z) & 15) != 0)); }

    private int estimate(int x, int z, boolean waterOnly) {
        long key = Column.key(x, z);
        var stripe = coarse[(int) (it.unimi.dsi.fastutil.HashCommon.mix(key) >>> 32) & (STRIPES - 1)];
        synchronized (stripe) {
            short known = stripe.get(key);
            if (known != MISSING && (waterOnly || known != Column.DRY_ONLY)) return known;
        }
        int value = readEstimate(x, z, waterOnly);
        synchronized (stripe) {
            // A simultaneous request for height may have finished while the water test was running.
            if (value == Column.DRY_ONLY && stripe.get(key) != MISSING) return value;
            if (stripe.size() >= 8192) stripe.clear();
            stripe.put(key, (short) value);
        }
        return value;
    }

    // Share the search lattice with the preview. Fine cartographic detail is used only by the map.
    public int estimateOnce(int x, int z) {
        return ((x | z) & 7) == 0 ? estimate(x, z) : readEstimate(x, z, false);
    }

    private int readEstimate(int x, int z, boolean waterOnly) {
        int c = Boolean.FALSE.equals(noise) ? Integer.MIN_VALUE
                : RoadVersion.surfaceEstimate(world.get(), x, z, sea, waterOnly);
        if (c == Column.DRY_ONLY) return c;
        if (c == Integer.MIN_VALUE) return sample(x, z);
        return Column.wet(c) ? c : flooded(Column.top(c));
    }

    private short[] tile(int cx, int cz) {
        var made = new short[256];
        var level = world.get();
        if (!Boolean.FALSE.equals(noise)) {
            // Start just below sea level, aligned to a noise cell boundary. An arbitrary starting Y would
            // change the interpolation. Retry deeper if any column reaches the bottom of the sample.
            int bottom = RoadGame.minY(level), window = bottom, cell = RoadVersion.noiseCellHeight(level);
            if (cell > 0) window = Math.max(bottom, Math.floorDiv(sea - WINDOW_BELOW_SEA, cell) * cell);
            if (window > bottom && fill(cx, cz, window, made)) return made;
            if (fill(cx, cz, bottom, made)) return made;
        }
        if (heights(cx, cz, made)) return made;
        for (int i = 0; i < 256; i++)
            made[i] = (short) sample((cx << 4) + (i & 15), (cz << 4) + (i >> 4));
        return made;
    }

    public static final int WINDOW_BELOW_SEA = 32;

    // Fills a scratch chunk from the given height up. False when the generator is not noise based, or when some
    // column's ground lies below the bottom of the fill, so that a deeper fill is needed.
    private boolean fill(int cx, int cz, int from, short[] made) {
        var level = world.get();
        int bottom = RoadGame.minY(level);
        var top = new int[256];
        var bed = new int[256];
        if (!ScratchChunk.heights(level, cx, cz, from, top, bed)) {
            noise = false;
            return false;
        }
        noise = true;
        for (int i = 0; i < 256; i++) {
            if (from > bottom && bed[i] <= from) return false;
            made[i] = (short) Column.pack(top[i], bed[i] < top[i]);
        }
        return true;
    }

    private volatile Method filler, sampleHeight;
    private volatile boolean noFiller;

    // TerraFirmaCraft creates a height filler per chunk. Reuse it for all 256 columns.
    private boolean heights(int cx, int cz, short[] made) {
        if (noFiller) return false;
        try {
            var generator = world.get().getChunkSource().getGenerator();
            if (filler == null) {
                Method make = generator.getClass().getMethod("createHeightFillerForChunk", ChunkPos.class);
                sampleHeight = make.getReturnType().getMethod("sampleHeight", int.class, int.class);
                filler = make;
            }
            Object heights = filler.invoke(generator, new ChunkPos(cx, cz));
            for (int i = 0; i < 256; i++) {
                int top = (int) (double) (Double) sampleHeight.invoke(heights, (cx << 4) + (i & 15),
                        (cz << 4) + (i >> 4)) - 1;
                made[i] = (short) flooded(top);
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            noFiller = true;
            return false;
        }
    }

    // TerraFirmaCraft returns the same value for every heightmap. Infer water from sea level.
    private int sample(int x, int z) {
        var level = world.get();
        int top = RoadGame.baseHeight(level, x, z, Heightmap.Types.WORLD_SURFACE_WG) - 1;
        int bed = tfc ? top : RoadGame.baseHeight(level, x, z, Heightmap.Types.OCEAN_FLOOR_WG) - 1;
        return bed < top ? Column.pack(top, true) : flooded(top);
    }

    private int flooded(int top) { return top < sea - 1 ? Column.pack(sea - 1, true) : Column.pack(top, false); }

    public String quarry(int x, int z) {
        long key = RoadGame.chunkKey(x >> 4, z >> 4);
        String known = quarries.get(key);
        if (known != null) return known;
        if (quarries.size() >= 65536) quarries.clear();
        String rock = rock((x & ~15) + 8, (z & ~15) + 8);
        quarries.put(key, rock);
        return rock;
    }

    private String rock(int x, int z) {
        if (!tfc || noRockLayers) return "andesite";
        try {
            var generator = world.get().getChunkSource().getGenerator();
            if (surfaceRock == null) {
                Method source = generator.getClass().getMethod("chunkDataGenerator");
                Method rock = source.invoke(generator).getClass().getMethod("generateSurfaceRock", int.class,
                        int.class);
                chunkData = source;
                rawBlock = rock.getReturnType().getMethod("raw");
                surfaceRock = rock;
            }
            Object settings = surfaceRock.invoke(chunkData.invoke(generator), x, z);
            String name = RoadMaterials.quarry(((Block) rawBlock.invoke(settings)).defaultBlockState());
            return name != null ? name : "andesite";
        } catch (NoSuchMethodException e) {
            // TerraFirmaCraft for 1.18.2 and 1.20.1 cannot say what rock lies at a spot without its chunk.
            noRockLayers = true;
            return "andesite";
        } catch (ReflectiveOperationException | RuntimeException e) {
            RoadLog.failed("Reading TerraFirmaCraft's rock layers", e);
            return "andesite";
        }
    }
}
