package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.terrain.Column;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;

/** Seeded noise for one preview only. No GL dependency and no replacement of the world's density graph. */
public final class PreviewNoise implements ColumnDensity.Samples {
    static volatile PreviewNoise current;
    // At 4-block resolution publish just the common water tests and
    // horizontal fields first. The remaining levels follow in four bands.
    public static final int SHORE = 3, LEVELS = 16;
    private static final int[] HEIGHTS = {63, -1, 62, 127, 95, 79, 71, 67, 65, 64, 66, 69, 73, 75, 87, 111};
    private static final int[] SLOT = new int[321];
    static {
        Arrays.fill(SLOT, -1);
        for (int i = 0; i < HEIGHTS.length; i++)
            SLOT[HEIGHTS[i] + 1] = i;
    }
    private static final int LIMIT = 64;
    private static final boolean CHECK = Boolean.getBoolean("fourwinds.preview.check");

    private record Tile(int spacing, double[] values) {}

    private final PreviewClimate climate;
    private volatile boolean horizontal;
    private final Cache<Long, Tile> fields = CacheBuilder.newBuilder().maximumSize(160).build();
    private final Cache<Long, double[]> corners = CacheBuilder.newBuilder().maximumSize(160).build();
    private final LongAdder fieldHits = new LongAdder();

    // Each worker asks for many heights and three fields in the same square.
    // Resolve the backing maps once per square, including misses. The render
    // thread publishes a new revision after adding or retiring immutable data.
    private static final class Window {
        long tile = Long.MIN_VALUE, corner = Long.MIN_VALUE;
        int revision;
        Tile field, noise;
        double[] fine, water;
        boolean outside;
    }

    private final ThreadLocal<Window> local = ThreadLocal.withInitial(Window::new);
    private volatile int revision;

    private Window window(int x, int z) {
        var w = local.get();
        long key = Column.key(x >> 8, z >> 8);
        int version = revision;
        if (w.tile != key || w.revision != version) {
            w.tile = key;
            w.revision = version;
            w.corner = Long.MIN_VALUE;
            w.fine = null;
            w.field = fields.getIfPresent(key);
            w.water = shore.get(key);
            w.noise = tiles.get(key);
            w.outside = w.noise == null;
            if (w.outside) w.noise = outskirts.getIfPresent(key);
        }
        return w;
    }

    private boolean checkedFields;
    public static final int PERMUTATIONS = (40 + PreviewClimate.OCTAVES) * 256;
    // The first set of axes is interleaved with the base noise parameters.
    // Three more sets fit in the space of one full-size dispatch.
    private static final int EXTRA_AXES = PreviewClimate.PARAMS + 6 * PreviewClimate.OCTAVES;
    public static final int PARAMS = EXTRA_AXES + 3 * 392;

    public boolean horizontal() { return horizontal; }

    public long fieldHits() { return fieldHits.sum(); }

    private final ConcurrentHashMap<Long, Tile> tiles = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, double[]> shore = new ConcurrentHashMap<>();
    // Detours and rescue links often leave the visible map. Only a real search-grid
    // miss can request a coarse square out there. Never allocate full map detail for it.
    private final Cache<Long, Tile> outskirts = CacheBuilder.newBuilder().maximumSize(96).build();
    private final LongLinkedOpenHashSet requested = new LongLinkedOpenHashSet();
    private final LongAdder used = new LongAdder(), mismatch = new LongAdder(), beyond = new LongAdder();
    public final int[] permutations = new int[PERMUTATIONS];
    public final double[] offsets = new double[PARAMS];
    final PreviewSpace.Templates templates = new PreviewSpace.Templates();
    private final PreviewCells cells = new PreviewCells();
    public static final int CELL_SAMPLES = PreviewCells.SIZE;
    public static final int CELL_LEVELS = PreviewCells.LEVELS;
    public static final int CELL_SIDE = PreviewCells.SIDE;
    private final java.util.function.Consumer<RoadLayout.Point> sample = cells::village;

    public Long nextCells() { return cells.next(); }

    public long villageHits() { return cells.village.sum(); }

    public long roadHits() { return cells.road.sum(); }

    boolean active() { return !closed; }

    private volatile PreviewRouter router;
    private volatile boolean unsupported;

    public static NoiseRouter router(NoiseRouter original) {
        var cache = current;
        if (cache == null || cache.closed || cache.unsupported || !PreviewCells.sampling()) return original;
        var template = cache.router;
        if (template == null) template = cache.prepare(original);
        return template == null ? original : template.forSource(original);
    }

    // Aquifer checks read the same surface estimate from many neighbouring columns.
    private final Cache<Long, Integer> rough = CacheBuilder.newBuilder().maximumSize(1 << 17).build();

    /** Share preliminary heights only between noise chunks with this router. */
    public static Cache<Long, Integer> rough(NoiseRouter router) {
        var cache = current;
        var template = cache == null || cache.closed ? null : cache.router;
        return template != null && template.owns(router) ? cache.rough : null;
    }

    private synchronized PreviewRouter prepare(NoiseRouter original) {
        if (router != null || closed || unsupported || session == null) return router;
        var chunks = session.level.getChunkSource();
        if (PreviewWorld.router(session.level) != original) return null;
        try {
            if (chunks.getGenerator() instanceof NoiseBasedChunkGenerator generator &&
                    generator.getClass() == NoiseBasedChunkGenerator.class &&
                    PreviewWorld.overworld(generator) &&
                    PreviewWorld.settings(generator).noiseSettings().getCellWidth() == 4 &&
                    PreviewWorld.settings(generator).noiseSettings().getCellHeight() == 8 &&
                    PreviewSurface.solid(PreviewWorld.settings(generator)))
                return router = new PreviewRouter(original, this);
        } catch (RuntimeException | LinkageError ignored) {
            // A modded or compiled graph can reject the indexing visitor.
        }
        unsupported = true;
        return null;
    }

    public static DensityFunction cells(BlendedNoise noise) {
        var cache = current;
        if (cache == null || !cache.graphics || !cache.active() || cache.source != noise) return null;
        return cache.cells.wrap(noise, cache);
    }

    private volatile WorldPreview.Session session;
    private volatile BlendedNoise source;
    private volatile boolean closed;
    private boolean verified, verifiedCells;

    private final boolean graphics;

    public PreviewNoise(WorldPreview.Session session, boolean graphics) {
        this.graphics = graphics;
        this.session = session;
        PreviewClimate found = null;
        try {
            var chunks = session.level.getChunkSource();
            if (chunks.getGenerator() instanceof NoiseBasedChunkGenerator generator
                    && PreviewWorld.overworld(generator))
                found = new PreviewClimate(PreviewWorld.router(session.level));
        } catch (RuntimeException | LinkageError ignored) {
            // Unsupported horizontal fields do not disable the independent 3D noise.
            if (CHECK || Boolean.getBoolean("fourwinds.timeLinks")) RoadLog.failed("Indexing preview fields", ignored);
        }
        climate = found;
        if (graphics) session.villages.setSampler(sample);
        current = this;
    }

    boolean belongsTo(Object level) {
        var current = session;
        return current != null && !closed && level == current.level && !current.decision.isDone();
    }

    // The three loaders map private field names differently. Read only this exact vanilla class,
    // check the parameter layout, then require a bit-for-bit match with compute() before publishing.
    static Field[] fields(Class<?> owner, Class<?> type, int count) {
        var fields = Arrays.stream(owner.getDeclaredFields())
                .filter(f -> !Modifier.isStatic(f.getModifiers()) && f.getType() == type).toArray(Field[]::new);
        if (fields.length != count) throw new IllegalStateException("Unrecognised overworld noise layout");
        for (var f : fields)
            f.setAccessible(true);
        return fields;
    }

    private boolean prepared;

    public boolean ready() {
        if (closed) throw new IllegalStateException("Noise comparison failed");
        if (source == null) return false;
        if (prepared) return true;
        try {
            var octaves = PreviewBand.octaves(source);
            var table = fields(ImprovedNoise.class, byte[].class, 1)[0];
            for (int i = 0; i < octaves.length; i++) {
                ImprovedNoise n = octaves[i];
                offsets[3 * i] = n.xo;
                offsets[3 * i + 1] = n.yo;
                offsets[3 * i + 2] = n.zo;
                byte[] p = (byte[]) table.get(n);
                for (int j = 0; j < 256; j++)
                    permutations[i * 256 + j] = p[j] & 255;
            }
            if (climate != null) try {
                climate.upload(permutations, offsets);
                horizontal = true;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                horizontal = false;
                if (CHECK || Boolean.getBoolean("fourwinds.timeLinks"))
                    RoadLog.failed("Preparing preview fields", ignored);
            }
            prepared = true;
            return true;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // The generator can short-circuit at the top of the world before reaching the
    // noise leaf. Enqueue the column itself, independent of which Y value it asks for.
    void survey(int x, int z) {
        if (!graphics || ((x | z) & 15) != 0 || closed) return;
        long key = Column.key(x >> 8, z >> 8);
        var current = session;
        if (current == null || current.noiseView().contains(key) || tiles.containsKey(key)
                || outskirts.getIfPresent(key) != null)
            return;
        synchronized (requested) {
            if (closed) return;
            if (requested.size() >= 32 && !requested.contains(key)) requested.removeFirstLong();
            requested.addAndMoveToLast(key);
        }
    }

    public Long nextSurvey() {
        synchronized (requested) {
            while (!requested.isEmpty()) {
                long key = requested.removeLastLong();
                if (!tiles.containsKey(key) && outskirts.getIfPresent(key) == null) return key;
            }
        }
        return null;
    }

    public long beyondHits() { return beyond.sum(); }

    public Set<Long> view() { return session.noiseView(); }

    public int fineSpacing() { return session.noiseSpacing(); }

    public List<Long> nearest(Set<Long> view) {
        var distance = session.noiseDistance();
        var keys = view.stream().sorted(Comparator.comparingLong(distance::applyAsLong)).limit(LIMIT).toList();
        var retained = Set.copyOf(keys);
        tiles.keySet().retainAll(retained);
        shore.keySet().retainAll(retained);
        revision++;
        return keys;
    }

    public boolean needsFields(long key, int spacing) {
        var known = fields.getIfPresent(key);
        return known == null || known.spacing > spacing;
    }

    public boolean needsShore(long key) { return !shore.containsKey(key) && session.awaitsNoise(key, 4); }

    public boolean needsMapFields(long key) {
        return session.awaitsNoise(key, 4) && needsFields(key, 4);
    }

    public boolean needs(long key, int spacing) {
        var tile = tiles.get(key);
        return (tile == null || tile.spacing > spacing) && session.awaitsNoise(key, spacing);
    }

    // Only the axis coordinates need the JVM's exact /80 and /160 rounding.
    public void axes(long key, int spacing, boolean lattice) {
        int width = lattice ? 64 : 256;
        for (int i = 0; i < width / spacing; i++) {
            offsets[264 + i] = ((int) (key >> 32) * width + i * spacing) * (684.412 * 0.25);
            offsets[328 + i] = ((int) key * width + i * spacing) * (684.412 * 0.25);
            offsets[120 + i] = offsets[264 + i] / 80;
            offsets[184 + i] = offsets[328 + i] / 80;
        }
        for (int i = 0; i < 16; i++) {
            offsets[392 + i] = HEIGHTS[i] * (684.412 * 0.125);
            offsets[248 + i] = offsets[392 + i] / 160;
        }
        for (int i = 0; i < CELL_LEVELS; i++) {
            offsets[410 + i] = (8 * i) * (684.412 * 0.125);
            offsets[410 + CELL_LEVELS + i] = offsets[410 + i] / 160;
        }
        offsets[408] = 684.412 / 160;
        offsets[409] = 684.412;
        offsets[510] = 1.0E-7F;
    }

    public void groupAxes(long key, int spacing, boolean lattice, int group) {
        axes(key, spacing, lattice);
        if (group == 0) return;
        int width = lattice ? 64 : 256;
        int base = EXTRA_AXES + (group - 1) * 392;
        offsets[base] = (int) (key >> 32) * width;
        offsets[base + 1] = (int) key * width;
        System.arraycopy(offsets, 120, offsets, base + 120, 272);
    }

    public void verify(long key, int spacing, int offset, double[] values, int count, boolean lattice, int levels) {
        // Vary both Y and column in every group. Check every consumed value in QA mode.
        int step = (lattice ? verifiedCells : verified) ? 4093 : 53;
        int width = lattice ? 64 : 256, side = width / spacing;
        int base = levels == LEVELS - SHORE ? SHORE : 0;
        for (int i = 0; i < count; i += step) {
            int k = (offset + i) / levels;
            int x = (int) (key >> 32) * width + k % side * spacing, z = (int) key * width + k / side * spacing;
            int y = lattice ? 8 * (i % levels) : HEIGHTS[base + i % levels];
            double expected = source.compute(new DensityFunction.SinglePointContext(x, y, z));
            if (!Double.isFinite(values[offset + i]) || values[offset + i] != expected) {
                mismatch.increment();
                throw new IllegalStateException(
                        "Noise at " + x + "," + y + "," + z + " GPU " + values[offset + i] + " CPU " + expected);
            }
        }
        if (lattice)
            verifiedCells = true;
        else
            verified = true;
    }

    public void publish(long key, int spacing, double[] data, boolean lattice) {
        if (closed) return;
        if (lattice && verifiedCells) cells.publish(key, data);
        if (!lattice && verified) {
            if (spacing == 4 && data.length == 64 * 64 * SHORE) {
                shore.put(key, data);
                revision++;
                return;
            }
            var tile = new Tile(spacing, data);
            if (spacing == 16 && !view().contains(key))
                outskirts.put(key, tile);
            else
                tiles.put(key, tile);
            revision++;
        }
    }

    double consume(double value, DensityFunction.FunctionContext at, LongAdder counter) {
        if (CHECK || !Double.isFinite(value)) {
            double cpu = source.compute(at);
            if (value != cpu) {
                mismatch.increment();
                closed = true;
                return cpu;
            }
        }
        counter.increment();
        return value;
    }

    @Override
    public double read(BlendedNoise noise, DensityFunction.FunctionContext at) {
        double value = available(noise, at);
        return Double.isNaN(value) ? noise.compute(at) : value;
    }

    double available(BlendedNoise noise, DensityFunction.FunctionContext at) {
        if (!graphics) return Double.NaN;
        if (source == null) synchronized (this) {
            if (source == null) source = noise;
        }
        int x = at.blockX(), y = at.blockY(), z = at.blockZ();
        if (noise == source && !closed && y >= -1 && y <= 319 && SLOT[y + 1] >= 0 && ((x | z) & 3) == 0) {
            var w = window(x, z);
            int slot = SLOT[y + 1];
            if (slot < SHORE) {
                var water = w.water;
                if (water != null) {
                    int k = ((z & 255) >> 2) * 64 + ((x & 255) >> 2);
                    return consume(water[k * SHORE + slot], at, used);
                }
            }
            var tile = w.noise;
            if (tile != null && ((x | z) & (tile.spacing - 1)) == 0) {
                if (w.outside) beyond.increment();
                int k = (z & 255) / tile.spacing * (256 / tile.spacing) + (x & 255) / tile.spacing;
                int base = tile.spacing == 4 ? SHORE : 0;
                if (slot < base) return Double.NaN;
                double value = tile.values[k * (LEVELS - base) + slot - base];
                return consume(value, at, used);
            }
        }
        return Double.NaN;
    }

    @Override
    public List<DensityFunction> fields() { return climate == null ? List.of() : climate.fields; }

    // Village and road probes use the same seeded horizontal fields wherever their quart grids overlap.
    @Override
    public double field(int k, DensityFunction.FunctionContext at, DensityFunction fallback) {
        int x = at.blockX(), z = at.blockZ();
        if (closed || !horizontal || ((x | z) & 3) != 0) return fallback.compute(at);
        var w = window(x, z);
        var area = w.field;
        double value;
        if (area != null && ((x | z) & (area.spacing - 1)) == 0) {
            int i = (z & 255) / area.spacing * (256 / area.spacing) + (x & 255) / area.spacing;
            value = area.values[i * 3 + k];
        } else {
            long key = Column.key(x >> 6, z >> 6);
            if (w.corner != key) {
                w.corner = key;
                w.fine = corners.getIfPresent(key);
            }
            var fine = w.fine;
            if (fine == null) return fallback.compute(at);
            int i = ((z & 63) >> 2) * 16 + ((x & 63) >> 2);
            value = fine[i * 3 + k];
        }
        if (CHECK || !Double.isFinite(value)) {
            double expected = fallback.compute(at);
            if (expected != value) {
                horizontal = false;
                mismatch.increment();
                return expected;
            }
        }
        fieldHits.increment();
        return value;
    }

    public void publishFields(long key, int spacing, boolean lattice, double[] values) {
        if (closed || !horizontal) return;
        int width = lattice ? 64 : 256, side = width / spacing;
        int step = checkedFields ? 1021 : 17;
        for (int k = 0; k < side * side; k += step) {
            int x = (int) (key >> 32) * width + (k % side) * spacing, z = (int) key * width + (k / side) * spacing;
            if (!climate.matches(x, z, values, k * 3)) {
                mismatch.increment();
                horizontal = false;
                return;
            }
        }
        checkedFields = true;
        if (lattice)
            corners.put(key, values);
        else if (needsFields(key, spacing)) fields.put(key, new Tile(spacing, values));
        revision++;
    }

    public long hits() { return used.sum(); }

    public long errors() { return mismatch.sum(); }

    public synchronized void close() {
        closed = true;
        if (current == this) current = null;
        if (session != null) session.villages.clearSampler(sample);
        cells.clear();
        tiles.clear();
        shore.clear();
        outskirts.invalidateAll();
        fields.invalidateAll();
        corners.invalidateAll();
        rough.invalidateAll();
        synchronized (requested) {
            requested.clear();
        }
        router = null;
        session = null;
    }
}
