package dev.fourwinds.roads.client;

import dev.fourwinds.roads.PreviewNoise;
import dev.fourwinds.roads.preview.WorldPreview;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import static org.lwjgl.opengl.GL43.*;

/**
 * Sample common heights on the visible grid first. Workers fall back to Minecraft immediately if a tile is
 * missing or incomplete.
 */
final class NoiseCompute implements TerrainCompute {
    private static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");
    private static final int BATCH = 16384;
    private final PreviewKernel kernel = new PreviewKernel("noise", PreviewNoise.PERMUTATIONS * 4,
            PreviewNoise.PARAMS * 8, (BATCH + BATCH / 16) * 24);
    private PreviewNoise cache;
    private Set<Long> view;
    private List<Long> order = List.of();
    private int index, spacing, scanSpacing, offset, count;
    private long key, computed;
    private final long[] coarse = new long[4];
    private int groups, levels;
    private boolean coast, fieldsOnly;
    private int fieldIndex;
    private double[] data, horizontal;
    private final double[] small = new double[(4096 + 256) * 3], large = new double[(BATCH + BATCH / 16) * 3];
    private boolean disabled, submitted, uploaded;
    private boolean lastCells, lastSurvey;
    private Long cells;
    private final double[] vertical = new double[(PreviewNoise.CELL_SAMPLES
            + PreviewNoise.CELL_SIDE * PreviewNoise.CELL_SIDE) * 3];
    private int columns;

    private final WorldPreview.Session session;

    NoiseCompute(WorldPreview.Session session, boolean gpu) {
        this.session = session;
        // Install the CPU sampler before the first world-height probes.
        // Shader compilation still waits until a map has been shown.
        if (gpu) try {
            if (kernel.available()) {
                cache = new PreviewNoise(session, true);
                return;
            }
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Preview: GPU terrain unavailable, continuing on CPU", e);
        }
        cpu();
    }

    private void cpu() {
        disabled = true;
        try {
            cache = new PreviewNoise(session, false);
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Preview: using the generator's terrain sampler", e);
        }
    }

    @Override
    public void frame() {
        if (disabled) return;
        try {
            if (!cache.ready()) return;
            if (submitted) {
                if (!kernel.collect(this::receive)) return;
                submitted = false;
            }
            // The CPU supplies the moving overview. Keep collecting completed GPU work during a pan, but only
            // start new detail work for confirmed clicks.
            if (session.deferNoise()) return;
            var next = cache.view();
            if (view != next) {
                view = next;
                order = cache.nearest(view);
                index = fieldIndex = 0;
                fieldsOnly = false;
                scanSpacing = 16;
                coast = false;
                data = null;
            }
            // Interleave complete vertical squares with map batches. Never interrupt
            // a partially dispatched square, whose axes still reside on the device.
            if (data == null && cells == null && !fieldsOnly) {
                if (!lastCells) cells = cache.nextCells();
                if (cells == null && !nextFields() && !nextMap()) {
                    cells = cache.nextCells();
                    if (cells == null) return;
                }
                if (cells != null) {
                    groups = 1;
                    coarse[0] = cells;
                    while (groups < coarse.length && (groups + 1) * PreviewNoise.CELL_SAMPLES <= BATCH) {
                        Long extra = cache.nextCells();
                        if (extra == null) break;
                        coarse[groups++] = extra;
                    }
                }
            }
            count = fieldsOnly ? 0
                    : cells != null ? PreviewNoise.CELL_SAMPLES
                            : Math.min(levels == PreviewNoise.SHORE ? BATCH : 1024 * levels, data.length - offset);
            submitted = kernel.submit(this::dispatch);
        } catch (IOException | RuntimeException | LinkageError e) {
            LOG.warn("Preview: GPU terrain noise unavailable, continuing on CPU", e);
            close();
            // A broken shader or a timed-out driver must not disable
            // the independent village and bridge caches for this session.
            cpu();
        }
    }

    // Each horizontal sample serves all heights at that X and Z. Cover four visible squares before filling in
    // the remaining heights one square per frame.
    private boolean nextFields() {
        // Give the nearest village searches a coarse grid
        // before filling the shared fields for the rest of the view.
        if (!cache.horizontal() || cache.fineSpacing() != 4 || scanSpacing == 16 && index < Math.min(12, order.size()))
            return false;
        groups = 0;
        while (groups < coarse.length && fieldIndex < order.size()) {
            long next = order.get(fieldIndex++);
            if (cache.needsMapFields(next)) coarse[groups++] = next;
        }
        if (groups == 0) return false;
        key = coarse[0];
        levels = 1;
        offset = 0;
        spacing = 4;
        fieldsOnly = true;
        return true;
    }

    private boolean nextMap() {
        while (true) {
            if (index >= order.size() || !lastSurvey && (scanSpacing < 16 || index >= 4)) {
                Long survey = cache.nextSurvey();
                if (survey != null) {
                    lastSurvey = true;
                    key = survey;
                    spacing = 16;
                    break;
                }
            }
            if (index >= order.size()) {
                if (order.isEmpty() || !coast && scanSpacing <= cache.fineSpacing()) return false;
                index = 0;
                if (coast)
                    coast = false;
                else {
                    scanSpacing = cache.fineSpacing();
                    coast = scanSpacing == 4;
                }
            }
            lastSurvey = false;
            key = order.get(index++);
            spacing = scanSpacing;
            if (coast ? cache.needsShore(key) : cache.needs(key, spacing)) break;
        }
        offset = 0;
        groups = 1;
        coarse[0] = key;
        // A road often crosses several off-screen squares between two
        // frames. Drain the ones already queued, up to one normal batch.
        if (lastSurvey) {
            while (groups < coarse.length) {
                Long next = cache.nextSurvey();
                if (next == null) break;
                coarse[groups++] = next;
            }
        } else if (scanSpacing == 16) {
            while (groups < coarse.length && index < order.size()) {
                long extra = order.get(index++);
                if (cache.needs(extra, 16)) coarse[groups++] = extra;
            }
        }
        int side = 256 / spacing;
        levels = spacing != 4 ? PreviewNoise.LEVELS
                : coast ? PreviewNoise.SHORE : PreviewNoise.LEVELS - PreviewNoise.SHORE;
        data = new double[side * side * levels];
        horizontal = cache.horizontal() && (spacing != 4 || coast && cache.needsFields(key, 4))
                ? new double[3 * side * side]
                : null;
        return true;
    }

    private void dispatch() {
        if (!uploaded) {
            kernel.bind(0);
            glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, cache.permutations);
            uploaded = true;
        }
        if (cells != null || offset == 0) {
            // Fill group zero last. Each extra group copies its axes
            // from the first slice, and all groups share the Y levels.
            for (int i = groups - 1; i >= 0; i--)
                cache.groupAxes(coarse[i], cells != null ? 4 : spacing, cells != null, i);
            kernel.bind(1);
            glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, cache.offsets);
        }
        if (cells != null)
            glUniform4i(kernel.uniform("tile"), PreviewNoise.CELL_SIDE, PreviewNoise.CELL_LEVELS, 410, 0);
        else {
            int start = spacing == 4 && !coast && !fieldsOnly ? PreviewNoise.SHORE : 0;
            glUniform4i(kernel.uniform("tile"), 256 / spacing, levels, 392 + start, offset / levels);
        }
        // Append one invocation per X/Z column. Both the extra block and
        // the original batch are exact multiples of the 64-lane workgroup.
        boolean grid = cells != null;
        long area = grid ? cells : key;
        int width = grid ? 64 : 256;
        columns = fieldsOnly ? 4096
                : cache.horizontal() && (grid || horizontal != null)
                        ? count / (grid ? PreviewNoise.CELL_LEVELS : levels)
                        : 0;
        glUniform4i(kernel.uniform("plane"), (int) (area >> 32) * width, (int) area * width, grid ? 4 : spacing,
                fieldsOnly ? -1 : columns > 0 ? count : 0);
        glDispatchCompute((count + columns) / 64, groups, 1);
    }

    private void receive() {
        kernel.bind(2);
        lastCells = cells != null;
        double[] sums = groups > 1 ? large : lastCells ? vertical : count == 4096 ? small : large;
        glGetBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, sums);
        if (fieldsOnly) {
            int size = columns * 3;
            for (int i = 0; i < groups; i++)
                cache.publishFields(coarse[i], 4, false, java.util.Arrays.copyOfRange(sums, i * size, (i + 1) * size));
            fieldsOnly = false;
            return;
        }
        for (int i = 0; i < groups; i++)
            receive(sums, i);
        if (lastCells)
            cells = null;
        else if ((offset += count) == data.length) data = null;
    }

    private void receive(double[] sums, int group) {
        int begin = group * (count + columns) * 3;
        long area = coarse[group];
        int step = lastCells ? 4 : spacing;
        double[] values = lastCells || group != 0 ? new double[count] : data;
        int start = lastCells ? 0 : offset;
        for (int i = 0; i < count; i++) {
            int at = begin + i * 3;
            double lo = sums[at], hi = sums[at + 1], t = (sums[at + 2] / 10 + 1) / 2;
            values[start + i] = (t < 0 ? lo : t > 1 ? hi : lo + t * (hi - lo)) / 65536;
        }
        int stride = lastCells ? PreviewNoise.CELL_LEVELS : levels;
        cache.verify(area, step, start, values, count, lastCells, stride);
        computed += count;
        if (columns > 0) {
            double[] planes = lastCells || group != 0 ? new double[3 * columns] : horizontal;
            System.arraycopy(sums, begin + count * 3, planes, (start / stride) * 3, columns * 3);
            if (start + count == values.length) cache.publishFields(area, step, lastCells, planes);
        }
        if (start + count == values.length) cache.publish(area, step, values, lastCells);
    }

    @Override
    public void close() {
        if (cache != null) cache.close();
        if (cache != null && !disabled) {
            LOG.info("Preview: GPU noise computed {} values, used {}, mismatches {}", computed, cache.hits(),
                    cache.errors());
            LOG.info("Preview: GPU horizontal terrain samples used {}", cache.fieldHits());
            LOG.info("Preview: GPU interpolation samples used for villages {}, road surveys {}, offscreen estimates {}",
                    cache.villageHits(), cache.roadHits(), cache.beyondHits());
        }
        disabled = true;
        cache = null;
        data = horizontal = null;
        kernel.close();
    }
}
