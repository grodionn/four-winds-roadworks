package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.PreviewSurface;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// Restrict the extra test to the column loop. Normal chunk generation is untouched.
@Mixin(value = NoiseBasedChunkGenerator.class, priority = 900)
abstract class PreviewHeightMixin {
    @Redirect(method = "iterateNoiseColumn", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/NoiseChunk;getInterpolatedState()Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState fourwinds$column(NoiseChunk noise) {
        return PreviewSurface.column(noise);
    }
}
