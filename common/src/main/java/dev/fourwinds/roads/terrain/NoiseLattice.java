package dev.fourwinds.roads.terrain;

import dev.fourwinds.roads.preview.WorldPreview;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Precompute noise at the corners of 4×8×4 cells for the editor. Workers fall back to the generator while
 * results are pending. Check samples from each square before publishing it.
 */
public final class NoiseLattice {
    public static final int SIDE = 16;
    private static final int SQUARES = 4, LIMIT = 480;
    /** Three parallel slices follow the seed tables, in the places the shader expects. */
    private static final int GROUP = 1296, STRIDE = 392, HEIGHTS = 410;
    public static final int GROUPS = 8, PERMUTATIONS = 40 * 256, PARAMS = GROUP + (GROUPS - 1) * STRIDE;
    private static final boolean CHECK = Boolean.getBoolean("fourwinds.preview.check");

    public interface Source {
        /** The permutations and the x, y, z offsets of 16 low, 16 high and 8 selecting octaves. */
        void tables(int[] permutations, double[] offsets) throws ReflectiveOperationException;

        double value(int x, int y, int z);

        Object owner();

        Shape shape();

        default String shader() { return "noise"; }

        double combine(double lo, double hi, double weight);
    }

    /**
     * Noise per cell step. Add {@code rounding} before rounding the height down to a multiple of {@code smear}.
     */
    public record Shape(double xz, double y, double mainXz, double mainY, double smear, double mainSmear,
            double rounding, int bottom, int levels) {}

    /** The generators in double precision, up to 26.2. */
    public static double blend(double lo, double hi, double weight, double divisor) {
        double t = (weight / 10 + 1) / 2;
        return (t < 0 ? lo : t > 1 ? hi : lo + t * (hi - lo)) / divisor;
    }

    public static volatile NoiseLattice current;

    private static final class Window {
        long key;
        int revision = -1;
        double[] values;
        boolean asking;
    }

    private final ThreadLocal<Window> local = ThreadLocal.withInitial(Window::new);
    private final ConcurrentHashMap<Long, double[]> ready = new ConcurrentHashMap<>();
    private final LongLinkedOpenHashSet requested = new LongLinkedOpenHashSet();
    private final LongAdder used = new LongAdder(), mismatch = new LongAdder();
    private final WorldPreview.Session session;
    private final Source source;
    private final Object owner;
    private final Shape shape;
    private volatile int revision;
    private volatile boolean closed;
    private boolean verified;
    private Set<Long> view;
    private List<Long> order = List.of();
    private int next;
    public final int[] permutations = new int[PERMUTATIONS];
    public final double[] offsets = new double[PARAMS];

    public NoiseLattice(WorldPreview.Session session, Source source) throws ReflectiveOperationException {
        this.session = session;
        this.source = source;
        owner = source.owner();
        shape = source.shape();
        if (shape.levels < 1 || shape.levels > 49) throw new IllegalArgumentException("Unrecognised cells");
        source.tables(permutations, offsets);
        offsets[408] = shape.mainSmear;
        offsets[409] = shape.smear;
        offsets[510] = shape.rounding;
        for (int i = 0; i < shape.levels; i++) {
            offsets[HEIGHTS + i] = (shape.bottom + i) * shape.y;
            offsets[HEIGHTS + shape.levels + i] = (shape.bottom + i) * shape.mainY;
        }
        current = this;
    }

    public int levels() { return shape.levels; }

    public int samples() { return SIDE * SIDE * shape.levels; }

    public int heights() { return HEIGHTS; }

    public Source source() { return source; }

    public boolean idle() { return session.deferNoise(); }

    public long hits() { return used.sum(); }

    public long errors() { return mismatch.sum(); }

    /** The corner from here, or NaN when the generator has to work it out. */
    public static double at(Object owner, int x, int y, int z) {
        var lattice = current;
        return lattice == null || lattice.owner != owner ? Double.NaN : lattice.read(x, y, z);
    }

    private double read(int x, int y, int z) {
        int level = y - shape.bottom;
        if (level < 0 || level >= shape.levels) return Double.NaN;
        var w = local.get();
        long key = Column.key(x >> 4, z >> 4);
        int now = revision;
        if (w.key != key || w.revision != now) {
            w.key = key;
            w.revision = now;
            w.values = ready.get(key);
        }
        if (w.values == null || w.asking || closed) return Double.NaN;
        double value = w.values[((z & 15) * SIDE + (x & 15)) * shape.levels + level];
        if (CHECK && value != expected(x, y, z)) {
            mismatch.increment();
            closed = true;
            return Double.NaN;
        }
        used.increment();
        return value;
    }

    // Prevent a recursive lookup when the generator calls back here during verification.
    private double expected(int x, int y, int z) {
        var w = local.get();
        w.asking = true;
        try {
            return source.value(x, y, z);
        } finally {
            w.asking = false;
        }
    }

    /** Queue off-screen samples that a neighbouring tile needed during its survey. */
    public static void survey(Object level, int x, int z) {
        var lattice = current;
        if (lattice == null || lattice.closed || lattice.session.level != level) return;
        long key = Column.key(x >> 6, z >> 6);
        if (lattice.ready.containsKey(key) || lattice.session.noiseView().contains(Column.key(x >> 8, z >> 8))) return;
        synchronized (lattice.requested) {
            if (lattice.requested.size() >= 64 && !lattice.requested.contains(key)) lattice.requested.removeFirstLong();
            lattice.requested.addAndMoveToLast(key);
        }
    }

    private static int west(long key) { return (int) (key >> 32); }

    private static int north(long key) { return (int) key; }

    private boolean awaited(long square) {
        long tile = Column.key(west(square) >> 2, north(square) >> 2);
        return session.awaitsNoise(tile, session.noiseSpacing()) && session.noiseView().contains(tile);
    }

    /** Fill {@code keys} nearest the current view first and return the number of squares queued. */
    public int next(long[] keys) {
        if (closed) throw new IllegalStateException("Noise comparison failed");
        int count = 0;
        synchronized (requested) {
            while (count < keys.length && !requested.isEmpty()) {
                long key = requested.removeLastLong();
                if (!ready.containsKey(key)) keys[count++] = key;
            }
        }
        if (ready.size() > LIMIT) {
            // Keep squares the survey still needs. Wait if none can be evicted yet.
            if (ready.keySet().removeIf(key -> !awaited(key))) revision++;
            if (ready.size() > LIMIT) return count;
        }
        var now = session.noiseView();
        if (view != now) {
            view = now;
            var distance = session.noiseDistance();
            order = now.stream().sorted(java.util.Comparator.comparingLong(distance::applyAsLong)).toList();
            next = 0;
        }
        while (count < keys.length && next < order.size() * SQUARES * SQUARES) {
            long tile = order.get(next / (SQUARES * SQUARES));
            if (!session.awaitsNoise(tile, session.noiseSpacing())) {
                next = (next / (SQUARES * SQUARES) + 1) * SQUARES * SQUARES;
                continue;
            }
            int i = next++ % (SQUARES * SQUARES);
            long key = Column.key(west(tile) * SQUARES + i % SQUARES, north(tile) * SQUARES + i / SQUARES);
            if (!ready.containsKey(key)) keys[count++] = key;
        }
        return count;
    }

    /** Match the generator's rounding order when converting cell coordinates. */
    public void axes(long key, int group) {
        int base = group == 0 ? 0 : GROUP + (group - 1) * STRIDE;
        for (int i = 0; i < SIDE; i++) {
            int x = west(key) * SIDE + i, z = north(key) * SIDE + i;
            offsets[base + 264 + i] = x * shape.xz;
            offsets[base + 328 + i] = z * shape.xz;
            offsets[base + 120 + i] = x * shape.mainXz;
            offsets[base + 184 + i] = z * shape.mainXz;
        }
    }

    public void publish(long key, double[] values) {
        if (closed) return;
        // Vary height and column in every square.
        for (int i = 0; i < values.length; i += verified ? 1021 : 53) {
            int column = i / shape.levels;
            int x = west(key) * SIDE + column % SIDE, z = north(key) * SIDE + column / SIDE,
                    y = shape.bottom + i % shape.levels;
            double expected = expected(x, y, z);
            if (values[i] != expected) {
                mismatch.increment();
                throw new IllegalStateException(
                        "Noise at cell " + x + "," + y + "," + z + " GPU " + values[i] + " CPU " + expected);
            }
        }
        verified = true;
        ready.put(key, values);
        revision++;
    }

    public void close() {
        closed = true;
        if (current == this) current = null;
        ready.clear();
        synchronized (requested) {
            requested.clear();
        }
    }
}
