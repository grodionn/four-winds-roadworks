package dev.fourwinds.roads;

import com.mojang.serialization.MapCodec;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.op.upscale.UpscaleFunction;

/** Only the planner's point queries use this graph. Chunk generation keeps the original router. */
record SurveyDensity(UpscaleFunction grid) implements DensityFunction {
    static DensityFunction columns(DensityFunction source) {
        var node = DfRewriteRule.INLINE_REFERENCE.rewrite(source);
        if (node instanceof UpscaleFunction grid) {
            // Only trilinear interpolation can use the two samples on the vertical cell edge.
            var linear = UpscaleFunction.Mode.INTERPOLATE_LINEAR;
            if (grid.x().mode() == linear && grid.y().mode() == linear && grid.z().mode() == linear
                    && grid.x().cellSize() == grid.z().cellSize()) return new SurveyDensity(grid);
        }
        return node.rewriteChildren(SurveyDensity::columns);
    }

    @Override
    public DensityFunction rewriteChildren(DfRewriteRule rule) {
        var next = (UpscaleFunction) grid.rewriteChildren(rule);
        return next == grid ? this : new SurveyDensity(next);
    }

    @Override
    public Interval range() { return grid.range(); }

    @Override
    public int domainAxes() { return grid.domainAxes(); }

    @Override
    public MapCodec<SurveyDensity> codec() {
        throw new UnsupportedOperationException("Road surveys are never saved in world generation settings");
    }

    @Override
    public DensitySampler compileSampler(CompileContext context) {
        return new Columns(grid.compileSampler(context), grid.input().compileSampler(context),
                grid.x().cellSize(), grid.y().cellSize());
    }

    private record Columns(DensitySampler original, DensitySampler input, int horizontal, int vertical)
            implements DensitySampler {
        @Override
        public void sampleVolume(SamplerContext context, DensityBuffer out, DensityVolume volume) {
            original.sampleVolume(context, out, volume);
        }

        @Override
        public float sampleValue(SamplerContext context, int x, int y, int z) {
            // At a vertical cell edge the other six corners all have zero weight.
            if (x % horizontal != 0 || z % horizontal != 0) return original.sampleValue(context, x, y, z);
            int dy = Math.floorMod(y, vertical);
            if (dy == 0) return input.sampleValue(context, x, y, z);
            var edge = new DensityVolume(1, 2, 1, x, y - dy, z, horizontal, vertical, horizontal);
            try (var values = context.acquireBuffer(edge)) {
                input.sampleVolume(context, values, edge);
                // 26.4 multiplies both samples by their weights. Lerp rounds differently near zero.
                float weight = (float) dy / vertical;
                return (1.0f - weight) * values.get(0) + weight * values.get(1);
            }
        }
    }
}
