package dev.fourwinds.roads;

import it.unimi.dsi.fastutil.objects.ObjectLists;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;

final class PreviewPort {
    private PreviewPort() {}

    /**
     * From 26.2 the visitor descends into child nodes. Earlier versions let the functions handle traversal.
     */
    static final boolean DESCENDS = false;

    static DensityFunction children(DensityFunction function, DensityFunction.Visitor visitor) { return function; }
    static DensityFunction surface(NoiseRouter router) { return router.initialDensityWithoutJaggedness(); }
    static Beardifier emptyBeardifier() { return new Beardifier(ObjectLists.<Beardifier.Rigid>emptyList().iterator(),
                ObjectLists.<JigsawJunction>emptyList().iterator()); }
    static boolean spline(DensityFunction function) { return function instanceof DensityFunctions.Spline; }
    static DensityFunction held(DensityFunction function) {
        return function instanceof DensityFunctions.HolderHolder holder ? holder.function().value() : null;
    }
}
