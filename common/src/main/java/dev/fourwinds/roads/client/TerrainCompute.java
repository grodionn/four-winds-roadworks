package dev.fourwinds.roads.client;

/** Each Minecraft version must match its generator's noise when sampling ahead of the survey. */
interface TerrainCompute {
    /** Called once per frame with the compute context current. */
    void frame();
    void close();
}
