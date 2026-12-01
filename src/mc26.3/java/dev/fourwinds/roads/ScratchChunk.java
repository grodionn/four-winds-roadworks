package dev.fourwinds.roads;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;

/**
 * The undecorated ground of one chunk, worked out from the generator's noise the way it lays its terrain:
 * the final density over the chunk, then the aquifer's choice of stone, fluid or air for each block. Nothing
 * is placed; only the two heights the survey reads are kept.
 */
final class ScratchChunk {
    private ScratchChunk() {}

    /**
     * The highest block of every column, and the highest block that stops movement (the bed under water),
     * from height {@code from} up. Columns are indexed {@code x|z<<4}; a column with nothing in it reads
     * {@code from-1}. False when the generator is not noise based.
     */
    static boolean heights(ServerLevel level,int cx,int cz,int from,int[] top,int[] bed) {
        var source=level.getChunkSource();
        if (!(source.getGenerator() instanceof NoiseBasedChunkGenerator generator)) return false;
        var settings=generator.generatorSettings().value();
        int minX=cx<<4,minZ=cz<<4,height=RoadGame.maxY(level)-from;
        var volume=new DensityVolume(16,height,16,minX,from,minZ);
        int sea=settings.seaLevel();
        var lava=new Aquifer.FluidStatus(-54,Blocks.LAVA.defaultBlockState());
        var water=new Aquifer.FluidStatus(sea,settings.defaultFluid());
        Aquifer.FluidPicker fluids=(x,y,z)->y<Math.min(-54,sea)?lava:water;
        var opaque=Heightmap.Types.OCEAN_FLOOR_WG.isOpaque();
        try (var noise=new NoiseChunk(source.randomState(),null,settings,fluids,Blender.empty(),volume);
             var density=noise.cachingSamplers().get(settings.noiseRouter().finalDensity()).sampleVolume(volume)) {
            var aquifer=noise.aquifer();
            for (int z=0;z<16;z++) for (int x=0;x<16;x++) {
                int column=x|z<<4,highest=from-1,floor=from-1;
                for (int y=volume.sizeY()-1;y>=0 && floor<from;y--) {
                    int blockY=volume.blockY(y);
                    var state=aquifer.computeSubstance(minX+x,blockY,minZ+z,density.get(volume.indexUnchecked(x,y,z)));
                    if (state==null) state=settings.defaultBlock();
                    if (state.isAir()) continue;
                    if (highest<from) highest=blockY;
                    if (opaque.test(state)) floor=blockY;
                }
                top[column]=highest;
                bed[column]=floor;
            }
        }
        return true;
    }
}
