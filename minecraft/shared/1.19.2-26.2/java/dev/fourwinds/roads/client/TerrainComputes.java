package dev.fourwinds.roads.client;

import dev.fourwinds.roads.PreviewSurface;
import dev.fourwinds.roads.preview.WorldPreview;

final class TerrainComputes {
    private TerrainComputes() {}

    static TerrainCompute start(WorldPreview.Session session, boolean gpu) {
        PreviewSurface.attach(session);
        return new NoiseCompute(session, gpu);
    }
}
