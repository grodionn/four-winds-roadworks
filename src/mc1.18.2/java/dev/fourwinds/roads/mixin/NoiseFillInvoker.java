package dev.fourwinds.roads.mixin;

import net.minecraft.core.Holder;
import net.minecraft.world.level.StructureFeatureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

// The generator's own fill, run on the calling thread. fillFromNoise hands it to the game's worker threads instead,
// and those may all be waiting for a road whose planner waits for the fill.
@Mixin(NoiseBasedChunkGenerator.class)
public interface NoiseFillInvoker {
    @Accessor("settings")
    Holder<NoiseGeneratorSettings> fourwinds$settings();

    @Invoker("doFill")
    ChunkAccess fourwinds$fill(Blender blender, StructureFeatureManager structures, ChunkAccess chunk, int minCellY, int cellCountY);
}
