package dev.fourwinds.roads.mixin.client;

import com.google.common.cache.Cache;
import dev.fourwinds.roads.PreviewNoise;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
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

    @Unique
    private double[] fourwinds$density;

    @Override
    public void fourwinds$density(double[] values) { fourwinds$density = values; }

    @Override
    public double[] fourwinds$density() { return fourwinds$density; }

    @Unique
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

    // Apply the preview router to both column and chunk sampling.
    // Leave normal generation on its original router.
    @ModifyVariable(method = {"forColumn", "forChunk"}, at = @At("HEAD"), argsOnly = true, require = 0)
    private static NoiseRouter fourwinds$previewRouter(NoiseRouter router) {
        return PreviewNoise.router(router);
    }

    @Unique
    private Cache<Long, Integer> fourwinds$rough;

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void fourwinds$share(int width, int height, int bottom, NoiseRouter router, int x, int z,
            DensityFunctions.BeardifierOrMarker structures,
            NoiseGeneratorSettings settings, Aquifer.FluidPicker fluids, Blender blender, CallbackInfo callback) {
        fourwinds$rough = PreviewNoise.rough(router);
    }

    @Inject(method = "computePreliminarySurfaceLevel", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$known(long column, CallbackInfoReturnable<Integer> callback) {
        Integer known = fourwinds$rough == null ? null : fourwinds$rough.getIfPresent(column);
        if (known != null) callback.setReturnValue(known);
    }

    @Inject(method = "computePreliminarySurfaceLevel", at = @At("RETURN"), require = 0)
    private void fourwinds$remember(long column, CallbackInfoReturnable<Integer> callback) {
        if (fourwinds$rough != null) fourwinds$rough.put(column, callback.getReturnValue());
    }
}
