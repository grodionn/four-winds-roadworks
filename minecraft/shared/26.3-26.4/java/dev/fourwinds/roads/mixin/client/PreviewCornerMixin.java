package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.PreviewCorners;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.op.BinaryFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.ClampFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.LerpFunction;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Outside the preview, the wrapper delegates to the original sampler.
@Mixin(BlendedNoise.class)
abstract class PreviewCornerMixin {
    @Inject(method = "compileSampler(Lnet/minecraft/util/RandomSource;)Lnet/minecraft/world/level/levelgen/densityfunction/DensitySampler;", at = @At("RETURN"), cancellable = true, require = 0)
    private void fourwinds$corners(RandomSource random, CallbackInfoReturnable<DensitySampler> answer) {
        var sampler = answer.getReturnValue();
        if (sampler instanceof LerpFunction.Sampler lerp && lerp.alpha() instanceof ClampFunction.Sampler clamp
                && clamp.input() instanceof BinaryFunction.ConstAddSampler shifted)
            answer.setReturnValue(PreviewCorners.wrap(sampler, shifted.left()));
    }
}
