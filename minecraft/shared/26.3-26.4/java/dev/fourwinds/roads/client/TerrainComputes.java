package dev.fourwinds.roads.client;

import dev.fourwinds.roads.PreviewCorners;
import dev.fourwinds.roads.preview.WorldPreview;
import org.slf4j.LoggerFactory;

final class TerrainComputes {
    private TerrainComputes() {}

    static TerrainCompute start(WorldPreview.Session session, boolean gpu) {
        try {
            var lattice = gpu ? PreviewCorners.open(session) : null;
            if (lattice != null) return new LatticeCompute(lattice);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LoggerFactory.getLogger("Four Winds Roadworks")
                    .warn("Preview: GPU terrain noise unavailable, continuing on CPU", e);
        }
        return new TerrainCompute() {
            @Override
            public void frame() {}

            @Override
            public void close() {}
        };
    }
}
