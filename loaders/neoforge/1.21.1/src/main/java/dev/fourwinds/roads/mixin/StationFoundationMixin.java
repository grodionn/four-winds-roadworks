package dev.fourwinds.roads.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.fourwinds.roads.travel.RoadPace;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.vodmordia.railwaysuntold.worldgen.placement.placer.SchematicPlacer", remap = false)
abstract class StationFoundationMixin {
    // Railways Untold fills downwards after paving. Stop before it writes and protects a wall across the road.
    @ModifyExpressionValue(method = "placeFoundationFill", require = 0,
            at = @At(value = "INVOKE", target = "Lcom/vodmordia/railwaysuntold/worldgen/placement/placer/"
                    + "SchematicPlacer;isFoundationGround(Lnet/minecraft/world/level/block/state/BlockState;)Z"))
    private static boolean fourwinds$keepUnderpass(boolean ground, @Local(argsOnly = true) ServerLevel level,
            @Local BlockPos.MutableBlockPos cursor) {
        if (ground) return true;
        int x = cursor.getX(), y = cursor.getY(), z = cursor.getZ();
        if (fourwinds$roadBelow(level, x, y, z)) return true;
        // A horse straddles the inside corner of a diagonal road. Keep just that corner open.
        return (fourwinds$roadBelow(level, x - 1, y, z) || fourwinds$roadBelow(level, x + 1, y, z))
                && (fourwinds$roadBelow(level, x, y, z - 1) || fourwinds$roadBelow(level, x, y, z + 1));
    }

    @Unique
    private static boolean fourwinds$roadBelow(ServerLevel level, int x, int y, int z) {
        // Leave three blocks above the rider's feet, even on the high side of a step.
        return RoadPace.treadBetween(level, x, y - 4, y - 1, z);
    }
}
