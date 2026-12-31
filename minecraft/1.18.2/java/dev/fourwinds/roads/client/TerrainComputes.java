package dev.fourwinds.roads.client;

import dev.fourwinds.roads.PreviewCorners;
import dev.fourwinds.roads.PreviewSurface;
import dev.fourwinds.roads.preview.WorldPreview;
import org.slf4j.LoggerFactory;

final class TerrainComputes {
    private TerrainComputes() {}

    static TerrainCompute start(WorldPreview.Session session, boolean gpu) {
        PreviewSurface.attach(session);
        var terrain = new NoiseCompute(session, false);
        try {
            var lattice = gpu ? PreviewCorners.open(session) : null;
            if (lattice != null) {
                var corners = new LatticeCompute(lattice);
                return new TerrainCompute() {
                    @Override
                    public void frame() { corners.frame(); }

                    @Override
                    public void close() {
                        corners.close();
                        terrain.close();
                    }
                };
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LoggerFactory.getLogger("Four Winds Roadworks")
                    .warn("Preview: GPU terrain noise unavailable, continuing on CPU", e);
        }
        return terrain;
    }
}
