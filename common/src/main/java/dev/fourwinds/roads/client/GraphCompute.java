package dev.fourwinds.roads.client;

import dev.fourwinds.roads.preview.PreviewGraph;
import java.io.IOException;
import org.slf4j.*; // 1.16.5 resolves Logger in this package. Keep the wildcard.
import static org.lwjgl.opengl.GL43.*;

final class GraphCompute {
    private static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");
    private static final int LIMIT = PreviewGraph.LIMIT;
    private final PreviewKernel kernel = new PreviewKernel("links", LIMIT * 8, LIMIT * LIMIT * 4);
    private final PreviewGraph graph;
    private PreviewGraph.Batch batch;
    private boolean enabled, submitted, closed;
    private int batches, pairs;

    GraphCompute(PreviewGraph graph) { this.graph = graph; }

    void frame() {
        if (closed) return;
        try {
            if (!enabled) {
                if (!kernel.available()) {
                    close();
                    return;
                }
                graph.enable();
                enabled = true;
            }
            if (submitted) {
                if (!kernel.collect(this::receive)) return;
                submitted = false;
                batch = null;
            }
            // If the device was busy, retry the pending batch before asking the graph for more pairs.
            if (batch == null) batch = graph.next();
            if (batch != null) submitted = kernel.submit(this::dispatch);
        } catch (IOException | RuntimeException | LinkageError e) {
            LOG.warn("Preview: GPU road graph unavailable, continuing on CPU", e);
            close();
        }
    }

    private void dispatch() {
        kernel.bind(0);
        glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, batch.positions());
        glUniform2i(kernel.uniform("settings"), batch.count(), batch.extra());
        int side = (batch.count() + 7) / 8;
        glDispatchCompute(side, side, 1);
    }

    private void receive() {
        int n = batch.count();
        int[] result = new int[n * n];
        kernel.bind(1);
        glGetBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, result);
        batch.publish(result, batches == 0);
        batches++;
        pairs += n * (n - 1) / 2;
    }

    void close() {
        if (closed) return;
        closed = true;
        graph.close();
        batch = null;
        kernel.close();
        if (enabled) LOG.info("Preview: GPU graph {} batches, {} candidate pairs, {} decisions used, {} mismatches",
                batches, pairs, graph.hits(), graph.errors());
    }
}
