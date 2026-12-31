package dev.fourwinds.roads.mixin;

import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

// Fill on the calling thread. The vanilla worker pool can be waiting on this road plan, so scheduling the fill
// back onto that pool can deadlock.
@Mixin(NoiseBasedChunkGenerator.class)
public interface NoiseFillInvoker {
    @Invoker("doFill")
    ChunkAccess fourwinds$fill(Blender blender, StructureManager structures, RandomState random, ChunkAccess chunk, int minCellY, int cellCountY);
}
