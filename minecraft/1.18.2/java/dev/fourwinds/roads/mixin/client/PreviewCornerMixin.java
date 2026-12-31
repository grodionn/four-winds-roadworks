package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.terrain.NoiseLattice;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// The base noise is evaluated at cell corners. Intermediate positions are interpolated later.
@Mixin(BlendedNoise.class)
abstract class PreviewCornerMixin {
    @Shadow
    @Final
    private int cellWidth;
    @Shadow
    @Final
    private int cellHeight;

    @Inject(method = "compute", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$corner(DensityFunction.FunctionContext at, CallbackInfoReturnable<Double> answer) {
        if (NoiseLattice.current == null) return;
        double value = NoiseLattice.at(this, Math.floorDiv(at.blockX(), cellWidth),
                Math.floorDiv(at.blockY(), cellHeight), Math.floorDiv(at.blockZ(), cellWidth));
        if (!Double.isNaN(value)) answer.setReturnValue(value);
    }
}
