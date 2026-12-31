package dev.fourwinds.roads.client;

import dev.fourwinds.roads.preview.PreviewPath;
import java.io.IOException;
import org.slf4j.*; // 1.16.5 resolves Logger in this package. Keep the wildcard.
import static org.lwjgl.opengl.GL43.*;

/** Try one draft per frame. Leave the next gesture responsive if the device is busy. */
final class PathCompute {
    private static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");
    private final PreviewKernel kernel = new PreviewKernel("path", PreviewPath.SIZE * 4, PreviewPath.SIZE * 4);
    private PreviewPath active;
    private boolean disabled;
    private int completed;

    boolean start(PreviewPath next) {
        if (disabled || active != null) return false;
        try {
            if (!kernel.available()) {
                close();
                return false;
            }
            if (!kernel.submit(() -> {
                kernel.bind(0);
                glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, next.terrain);
                glUniform1i(kernel.uniform("steps"), next.steps);
                glUniform1i(kernel.uniform("spacing"), next.spacing);
                glDispatchCompute(1, 1, 1);
            })) return false;
            active = next;
            return true;
        } catch (IOException | RuntimeException | LinkageError e) {
            fail(e);
            return false;
        }
    }

    void frame() {
        if (active == null) return;
        try {
            if (kernel.collect(() -> {
                if (active.ready()) return;
                int[] parents = new int[active.terrain.length];
                kernel.bind(1);
                glGetBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, parents);
                active.complete(parents, completed == 0 || Boolean.getBoolean("fourwinds.preview.check"));
                completed++;
            })) active = null;
        } catch (RuntimeException | LinkageError e) {
            fail(e);
        }
    }

    private void fail(Throwable e) {
        LOG.warn("Preview: GPU route search unavailable, continuing on CPU", e);
        close();
    }

    void close() {
        if (disabled) return;
        disabled = true;
        active = null;
        kernel.close();
        LOG.info("Preview: GPU road searches completed {}", completed);
    }
}
