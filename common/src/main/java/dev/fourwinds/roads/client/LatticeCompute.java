package dev.fourwinds.roads.client;

import dev.fourwinds.roads.terrain.NoiseLattice;
import java.io.IOException;
import org.slf4j.*; // 1.16.5 resolves Logger in this package. Keep the wildcard.
import static org.lwjgl.opengl.GL43.*;

final class LatticeCompute implements TerrainCompute {
    private static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");
    private final NoiseLattice lattice;
    private final PreviewKernel kernel;
    private final long[] keys = new long[NoiseLattice.GROUPS];
    private final double[] sums;
    private int groups;
    private long computed;
    private boolean uploaded, submitted, closed;

    LatticeCompute(NoiseLattice lattice) {
        this.lattice = lattice;
        sums = new double[lattice.samples() * 3 * NoiseLattice.GROUPS];
        kernel = new PreviewKernel(lattice.source().shader(), NoiseLattice.PERMUTATIONS * 4, NoiseLattice.PARAMS * 8,
                sums.length * 8);
    }

    @Override
    public void frame() {
        if (closed) return;
        try {
            if (!kernel.available()) {
                close();
                return;
            }
            if (submitted) {
                if (!kernel.collect(this::receive)) return;
                submitted = false;
            }
            if (lattice.idle()) return;
            // Keep the same keys until the device accepts the batch.
            if (groups == 0) groups = lattice.next(keys);
            if (groups > 0) submitted = kernel.submit(this::dispatch);
        } catch (IOException | RuntimeException | LinkageError e) {
            LOG.warn("Preview: GPU terrain noise unavailable, continuing on CPU", e);
            close();
        }
    }

    private void dispatch() {
        if (!uploaded) {
            kernel.bind(0);
            glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, lattice.permutations);
            uploaded = true;
        }
        for (int i = 0; i < groups; i++)
            lattice.axes(keys[i], i);
        kernel.bind(1);
        glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, lattice.offsets);
        glUniform4i(kernel.uniform("tile"), NoiseLattice.SIDE, lattice.levels(), lattice.heights(), 0);
        // Only the double-precision shader has climate fields. Skip those for terrain samples.
        if (kernel.has("plane")) glUniform4i(kernel.uniform("plane"), 0, 0, 4, 0);
        glDispatchCompute(lattice.samples() / 64, groups, 1);
    }

    private void receive() {
        kernel.bind(2);
        glGetBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, sums);
        int count = lattice.samples();
        for (int g = 0; g < groups; g++) {
            double[] values = new double[count];
            for (int i = 0, at = g * count * 3; i < count; i++, at += 3) {
                values[i] = lattice.source().combine(sums[at], sums[at + 1], sums[at + 2]);
            }
            lattice.publish(keys[g], values);
            computed += count;
        }
        groups = 0;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        lattice.close();
        kernel.close();
        LOG.info("Preview: GPU noise computed {} values, used {}, mismatches {}", computed, lattice.hits(),
                lattice.errors());
    }
}
