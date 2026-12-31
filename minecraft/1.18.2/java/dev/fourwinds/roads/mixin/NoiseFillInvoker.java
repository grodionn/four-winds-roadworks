package dev.fourwinds.roads.mixin;

import java.util.OptionalInt;
import java.util.function.Predicate;
import net.minecraft.core.Holder;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.StructureFeatureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

// Fill on the calling thread. The vanilla worker pool can be waiting on this road plan, so scheduling the fill
// back onto that pool can deadlock.
@Mixin(NoiseBasedChunkGenerator.class)
public interface NoiseFillInvoker {
    @Accessor("router")
    NoiseRouter fourwinds$router();

    @Accessor("globalFluidPicker")
    Aquifer.FluidPicker fourwinds$fluids();

    @Accessor("settings")
    Holder<NoiseGeneratorSettings> fourwinds$settings();

    @Invoker("iterateNoiseColumn")
    OptionalInt fourwinds$column(int x, int z, BlockState[] states, Predicate<BlockState> stop, int minCellY, int cellCountY);

    @Invoker("doFill")
    ChunkAccess fourwinds$fill(Blender blender, StructureFeatureManager structures, ChunkAccess chunk, int minCellY, int cellCountY);
}
