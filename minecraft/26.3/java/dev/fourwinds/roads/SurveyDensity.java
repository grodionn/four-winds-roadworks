package dev.fourwinds.roads;

import com.mojang.serialization.MapCodec;
import net.minecraft.util.Interval;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.op.InterpolatedFunction;

/** Only the planner's point queries use this graph. Chunk generation keeps the original router. */
record SurveyDensity(InterpolatedFunction grid) implements DensityFunction {
    static DensityFunction columns(DensityFunction source) {
        var node = DfRewriteRule.INLINE_REFERENCE.rewrite(source);
        if (node instanceof InterpolatedFunction grid) return new SurveyDensity(grid);
        return node.rewriteChildren(SurveyDensity::columns);
    }

    @Override
    public DensityFunction rewriteChildren(DfRewriteRule rule) {
        var next = (InterpolatedFunction) grid.rewriteChildren(rule);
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
                grid.cellSizeXz(), grid.cellSizeY());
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
                return Mth.lerp((float) dy / vertical, values.get(0), values.get(1));
            }
        }
    }
}
