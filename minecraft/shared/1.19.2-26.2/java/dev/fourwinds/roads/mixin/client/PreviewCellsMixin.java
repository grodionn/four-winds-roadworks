package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.PreviewNoise;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Only replace the matching vanilla function during a preview query.
@Mixin(NoiseChunk.class)
abstract class PreviewCellsMixin implements dev.fourwinds.roads.PreviewSurface {
    @org.spongepowered.asm.mixin.Shadow
    protected abstract net.minecraft.world.level.block.state.BlockState getInterpolatedState();

    @Override
    public net.minecraft.world.level.block.state.BlockState fourwinds$sample() {
        return getInterpolatedState();
    }

    @org.spongepowered.asm.mixin.Unique
    private double[] fourwinds$density;

    @Override
    public void fourwinds$density(double[] values) { fourwinds$density = values; }

    @Override
    public double[] fourwinds$density() { return fourwinds$density; }

    @org.spongepowered.asm.mixin.Unique
    private int fourwinds$dry = Integer.MIN_VALUE;

    @Override
    public void fourwinds$surveyLimit(int limit) { fourwinds$dry = limit; }

    @Override
    public int fourwinds$surveyLimit() {
        return fourwinds$dry == Integer.MIN_VALUE ? Integer.MAX_VALUE : fourwinds$dry;
    }

    @Override
    public int fourwinds$dryAbove(int sea) {
        if (fourwinds$dry == Integer.MIN_VALUE) {
            var noise = (NoiseChunk) (Object) this;
            fourwinds$dry = dev.fourwinds.roads.PreviewSurface.dryAbove(noise,
                    (noise.blockX() - 5) & ~15, (noise.blockZ() - 5) & ~15, 24, sea);
        }
        return fourwinds$dry;
    }

    @ModifyVariable(method = "<init>", at = @At("STORE"), ordinal = 0, require = 0)
    private NoiseRouter fourwinds$previewRouter(NoiseRouter router) {
        return PreviewNoise.router(router);
    }

    @Inject(method = "wrapNew", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$previewCells(DensityFunction function, CallbackInfoReturnable<DensityFunction> callback) {
        if (function.getClass() != BlendedNoise.class) return;
        DensityFunction cached = PreviewNoise.cells((BlendedNoise) function);
        if (cached != null) callback.setReturnValue(cached);
    }
}
