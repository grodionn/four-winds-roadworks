package dev.fourwinds.roads;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A block was replaced in a chunk of the world ({@code RoadGroundMixin}): when a road block gives way to anything that
 * is not road, its ground goes ({@link RoadBases#removed}). On 1.21.1 the road block's own {@code onRemove} does this;
 * since 1.21.5 the block is told only when the change also updates its neighbours.
 */
public final class RoadRemoval {
    private RoadRemoval() {}

    public static void replaced(Level level, BlockPos pos, BlockState old, BlockState now) {
        if (old.getBlock() instanceof LaidRoadBlock && !(now.getBlock() instanceof LaidRoadBlock)) RoadBases.removed(level, pos);
    }
}
