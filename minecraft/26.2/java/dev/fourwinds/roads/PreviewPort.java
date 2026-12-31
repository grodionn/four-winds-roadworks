package dev.fourwinds.roads;

import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseRouter;

final class PreviewPort {
    private PreviewPort() {}

    /**
     * From 26.2 the visitor descends into child nodes. Earlier versions let the functions handle traversal.
     */
    static final boolean DESCENDS = true;

    static DensityFunction children(DensityFunction function, DensityFunction.Visitor visitor) { return function.mapChildren(visitor); }
    static DensityFunction surface(NoiseRouter router) { return router.preliminarySurfaceLevel(); }
    static Beardifier emptyBeardifier() { return Beardifier.EMPTY; }
    static boolean spline(DensityFunction function) { return function instanceof DensityFunctions.Spline; }
    static DensityFunction held(DensityFunction function) {
        return function instanceof DensityFunctions.HolderHolder holder ? holder.function().value() : null;
    }
}
