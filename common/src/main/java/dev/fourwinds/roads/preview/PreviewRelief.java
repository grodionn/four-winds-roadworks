package dev.fourwinds.roads.preview;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pass one immutable shading request to the render thread without blocking the planner. Servers also load this
 * class, so keep graphics types out of it.
 */
public final class PreviewRelief {
    public static final int MAX = 32, INPUT = 80 * 80, OUTPUT = 64 * 64;
    private static final boolean CHECK = Boolean.getBoolean("fourwinds.preview.check");
    private final AtomicReference<Batch> current = new AtomicReference<>();
    private volatile boolean enabled = true;
    private volatile boolean verified;
    private volatile int used;

    void cancel() { current.set(null); }

    public Batch current() { return current.get(); }

    public boolean enabled() { return enabled; }

    public int used() { return used; }

    public void disable() {
        enabled = false;
        current.set(null);
    }

    boolean offer(Batch next) {
        if (!enabled || !current.compareAndSet(null, next)) return false;
        if (enabled) return true;
        current.compareAndSet(next, null);
        return false;
    }

    // Retire this exact request. A late completion has no route into a later plan.
    boolean retire(Batch batch) {
        return current.compareAndSet(batch, null) && enabled && batch.pixels != null;
    }

    interface Reference { int[] shade(int[] input, int offset, boolean rough, int sea); }

    boolean check(Batch batch, Reference reference) {
        if (verified && !CHECK) return enabled;
        for (int i = 0; i < batch.count; i++) {
            var cpu = reference.shade(batch.input, i * INPUT, batch.rough(i), batch.sea);
            for (int j = 0; j < OUTPUT; j++)
                if (cpu[j] != batch.pixels[i * OUTPUT + j]) {
                    disable();
                    return false;
                }
        }
        verified = true;
        return true;
    }

    int[] take(Batch batch, long key, boolean rough, PreviewTerrain.Tiles ground) {
        Integer at = batch.offsets.get(key);
        if (at == null || !enabled || batch.rough(at) != rough || !batch.matches(key, at, ground)) return null;
        used++;
        return Arrays.copyOfRange(batch.pixels, at * OUTPUT, (at + 1) * OUTPUT);
    }

    public static final class Batch {
        public final int sea, count;
        // One extra interpolation flag per layer follows the packed samples.
        public final int[] input;
        private volatile int[] pixels;
        private final Map<Long, Integer> offsets = new HashMap<>();
        private final int[][] sources;

        Batch(int sea, int count) {
            this.sea = sea;
            this.count = count;
            input = new int[count * (INPUT + 1)];
            sources = new int[count * 9][];
        }

        public boolean ready() { return pixels != null; }

        public void complete(int[] result) {
            if (result.length != count * OUTPUT) throw new IllegalArgumentException("relief size");
            pixels = result;
        }

        boolean rough(int i) { return input[count * INPUT + i] != 0; }

        void add(long key, boolean rough, PreviewTerrain.Tiles ground) {
            int i = offsets.size();
            offsets.put(key, i);
            int tx = (int) (key >> 32), tz = (int) key;
            input[count * INPUT + i] = rough ? 1 : 0;
            // Copy the centre and the eight-sample border in contiguous strips.
            for (int z = -1; z <= 1; z++)
                for (int x = -1; x <= 1; x++) {
                    int[] tile = ground.get(tx + x, tz + z);
                    sources[i * 9 + 4 + x + 3 * z] = tile;
                    int width = x == 0 ? 64 : 8, height = z == 0 ? 64 : 8;
                    int src = (x < 0 ? 56 : 0) + (z < 0 ? 56 * 64 : 0);
                    int dst = i * INPUT + (x < 0 ? 0 : x == 0 ? 8 : 72) + (z < 0 ? 0 : z == 0 ? 8 : 72) * 80;
                    for (int row = 0; row < height; row++, src += 64, dst += 80) {
                        if (tile == null)
                            Arrays.fill(input, dst, dst + width, Integer.MIN_VALUE);
                        else
                            System.arraycopy(tile, src, input, dst, width);
                    }
                }
        }

        // Ground arrays are immutable. Refining or evicting even a diagonal neighbour
        // invalidates this layer, since it may change the shore or the lighting.
        private boolean matches(long key, int i, PreviewTerrain.Tiles ground) {
            // The map key is also the signed pair of tile coordinates.
            int tx = (int) (key >> 32), tz = (int) key;
            for (int z = -1; z <= 1; z++)
                for (int x = -1; x <= 1; x++)
                    if (sources[i * 9 + 4 + x + 3 * z] != ground.get(tx + x, tz + z)) return false;
            return true;
        }
    }
}
