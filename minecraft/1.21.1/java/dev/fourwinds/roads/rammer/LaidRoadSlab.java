package dev.fourwinds.roads.rammer;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A half-height step still replaces one whole ground block. Use the same drop rules as {@link LaidRoadBlock}.
 */
final class LaidRoadSlab extends LaidRoadBlock {
    private static final VoxelShape SHAPE = Block.box(0, 0, 0, 16, 8, 16);

    LaidRoadSlab(RoadGrade grade, Properties properties) { super(grade, properties); }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override protected boolean useShapeForLightOcclusion(BlockState state) { return true; }
}
