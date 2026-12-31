package dev.fourwinds.roads.rammer;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Upgrading the road must preserve the ground recorded by {@link RoadBases}. Drop the record only when a
 * different kind of block takes its place.
 */
public final class RoadRemoval {
    private RoadRemoval() {}

    public static void replaced(Level level, BlockPos pos, BlockState old, BlockState now) {
        if (old.getBlock() instanceof LaidRoadBlock && !(now.getBlock() instanceof LaidRoadBlock)) RoadBases.removed(level, pos);
    }
}
