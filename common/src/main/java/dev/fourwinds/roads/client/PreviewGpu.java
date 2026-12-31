package dev.fourwinds.roads.client;

import dev.fourwinds.roads.preview.PreviewPath;
import dev.fourwinds.roads.preview.WorldPreview;

/**
 * Run the preview kernels on the render thread.
 * A failed kernel can fall back to the CPU independently of the others.
 */
final class PreviewGpu {
    private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("fourwinds.preview.gpu", "true"));
    private final PreviewGl gl = new PreviewGl();
    private ReliefCompute relief;
    private GraphCompute graph;
    private PathCompute paths;
    private final TerrainCompute terrain;
    private boolean closed;

    PreviewGpu(WorldPreview.Session session) {
        boolean on = ENABLED && gl.enter();
        try {
            if (on) {
                relief = new ReliefCompute();
                paths = new PathCompute();
                graph = new GraphCompute(session.graph());
                session.useRelief(relief.relief());
            }
            terrain = TerrainComputes.start(session, on);
        } finally {
            if (on) gl.exit();
        }
    }

    boolean start(PreviewPath path) {
        if (paths == null || closed || !gl.enter()) return false;
        try {
            return paths.start(path);
        } finally {
            gl.exit();
        }
    }

    /**
     * Keep updating the draft while dragging.
     * Wait until the map is visible and the drag has ended to dispatch background work.
     */
    void frame(boolean mapShown) {
        if (relief == null || closed || !gl.enter()) return;
        try {
            paths.frame();
            if (!mapShown) return;
            relief.frame();
            terrain.frame();
            graph.frame();
        } finally {
            gl.exit();
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        boolean on = relief != null && gl.enter();
        try {
            if (relief != null) relief.close();
            terrain.close();
            if (graph != null) graph.close();
            if (paths != null) paths.close();
        } finally {
            if (on) gl.exit();
            gl.close();
        }
    }
}
