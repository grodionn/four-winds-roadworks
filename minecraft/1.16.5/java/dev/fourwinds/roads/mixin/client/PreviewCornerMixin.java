package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.terrain.NoiseLattice;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// A missing preview sample returns NaN. Let the generator compute the corner normally in that case.
@Mixin(NoiseBasedChunkGenerator.class)
abstract class PreviewCornerMixin {
    @Inject(method = "sampleAndClampNoise", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$corner(int x, int y, int z, double xz, double height, double mainXz, double mainHeight,
            CallbackInfoReturnable<Double> answer) {
        if (NoiseLattice.current == null) return;
        double value = NoiseLattice.at(this, x, y, z);
        if (!Double.isNaN(value)) answer.setReturnValue(value);
    }
}
