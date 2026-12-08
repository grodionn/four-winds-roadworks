package dev.fourwinds.roads;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The lower half block of road a rammer lays where the road climbs half a block, so it can be walked without jumping.
 * Like a full block of road it keeps its ground in {@link #BASE} and drops that ground, one block, whole.
 */
final class LaidRoadSlab extends LaidRoadBlock {
    private static final VoxelShape SHAPE = Block.box(0, 0, 0, 16, 8, 16);

    LaidRoadSlab(RoadGrade grade, Properties properties) { super(grade, properties); }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override protected boolean useShapeForLightOcclusion(BlockState state) { return true; }
}
