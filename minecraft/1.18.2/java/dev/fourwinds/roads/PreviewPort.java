package dev.fourwinds.roads;

import dev.fourwinds.roads.mixin.HeldFunctionAccess;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseRouter;

final class PreviewPort {
    private PreviewPort() {}

    /** Each function already visits its children on 1.18.2. Descending here would traverse the graph twice. */
    static final boolean DESCENDS = false;

    static DensityFunction children(DensityFunction function, DensityFunction.Visitor visitor) { return function; }
    static DensityFunction surface(NoiseRouter router) { return router.initialDensityWithoutJaggedness(); }
    /** Include the dedicated terrain shaper splines used on 1.18.2. */
    static boolean spline(DensityFunction function) {
        return function instanceof DensityFunctions.Spline || function instanceof DensityFunctions.TerrainShaperSpline;
    }
    static DensityFunction held(DensityFunction function) {
        return (Object)function instanceof HeldFunctionAccess holder ? holder.fourwinds$function().value() : null;
    }
}
