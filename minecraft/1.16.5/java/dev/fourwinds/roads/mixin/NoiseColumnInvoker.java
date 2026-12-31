package dev.fourwinds.roads.mixin;

import java.util.function.Predicate;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(NoiseBasedChunkGenerator.class)
public interface NoiseColumnInvoker {
    @Accessor("chunkWidth")
    int fourwinds$width();

    @Accessor("chunkHeight")
    int fourwinds$height();

    @Invoker("makeAndFillNoiseColumn")
    double[] fourwinds$density(int cellX, int cellZ);

    @Invoker("generateBaseState")
    BlockState fourwinds$state(double density, int y);

    @Invoker("iterateNoiseColumn")
    int fourwinds$column(int x, int z, BlockState[] states, Predicate<BlockState> stop);
}
