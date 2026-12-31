package dev.fourwinds.roads.client;

import dev.fourwinds.roads.preview.PreviewRelief;
import java.io.IOException;
import org.slf4j.*; // 1.16.5 resolves Logger in this package. Keep the wildcard.
import static org.lwjgl.opengl.GL43.*;

/** Every GL operation, including cleanup, runs on the render thread. */
final class ReliefCompute {
    private static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");
    private static final int INPUT = PreviewRelief.INPUT * PreviewRelief.MAX * 4;
    private final PreviewRelief relief = new PreviewRelief();
    private final PreviewKernel kernel = new PreviewKernel("relief", INPUT + 4 * PreviewRelief.MAX, INPUT, INPUT, INPUT,
            PreviewRelief.OUTPUT * PreviewRelief.MAX * 4);
    private PreviewRelief.Batch active;
    private int submitted;
    private boolean closed;

    PreviewRelief relief() { return relief; }

    void frame() {
        if (!relief.enabled()) {
            close();
            return;
        }
        var request = relief.current();
        if (active == null && (request == null || request.ready())) return;
        try {
            if (!kernel.available()) {
                close();
                return;
            }
            if (active != null) {
                if (kernel.collect(this::receive)) active = null;
                return;
            }
            if (kernel.submit(() -> dispatch(request))) {
                active = request;
                submitted += request.count;
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            LOG.warn("Preview: GPU relief unavailable, continuing on CPU", e);
            close();
        }
    }

    private void dispatch(PreviewRelief.Batch batch) {
        kernel.bind(0);
        glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, batch.input);
        glUniform1i(kernel.uniform("sea"), batch.sea);
        int stage = kernel.uniform("stage");
        for (int pass = 0; pass < 3; pass++) {
            int size = pass == 2 ? 8 : 10;
            glUniform1i(stage, pass);
            glDispatchCompute(size, size, batch.count);
            if (pass < 2) glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        }
    }

    private void receive() {
        if (active != relief.current()) return;
        int[] out = new int[active.count * PreviewRelief.OUTPUT];
        kernel.bind(4);
        glGetBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, out);
        active.complete(out);
    }

    void close() {
        if (closed) return;
        closed = true;
        relief.disable();
        active = null;
        kernel.close();
        if (submitted > 0) LOG.info("Preview: GPU relief used {} of {} submitted tiles", relief.used(), submitted);
    }
}
