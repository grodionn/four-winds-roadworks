package dev.fourwinds.roads.rammer;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

/**
 * Rammer paving has no item of its own. Pick block returns the paving material, but breaking the road rolls
 * drops for the ground stored by {@link RoadBases}, with the original loot context. Pistons must leave that
 * record and its block at the same position.
 * {@link #EDGE} selects the kerb or verge. {@link #LOOK} selects the surface variant within the grade.
 */
class LaidRoadBlock extends Block {
    static final BooleanProperty EDGE = BooleanProperty.create("edge");
    static final IntegerProperty LOOK = IntegerProperty.create("look", 0, 2);
    final RoadGrade grade;

    LaidRoadBlock(RoadGrade grade, Properties properties) {
        super(properties);
        this.grade = grade;
        registerDefaultState(stateDefinition.any().setValue(EDGE, false).setValue(LOOK, 0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(EDGE, LOOK);
    }

    @Override public List<ItemStack> getDrops(BlockState state, LootContext.Builder params) {
        var origin = params.getOptionalParameter(LootContextParams.ORIGIN);
        if (origin == null) return List.of();
        Block ground = RoadBases.ground(params.getLevel(), new BlockPos(origin));
        if (RoadBases.none(ground)) return List.of();
        return ground.defaultBlockState().getDrops(params);
    }

    @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState now, boolean moved) {
        // Upgrading one road grade to another must keep the original ground for drops.
        if (!(now.getBlock() instanceof LaidRoadBlock)) RoadBases.removed(level, pos);
        super.onRemove(state, level, pos, now, moved);
    }

    @Override public PushReaction getPistonPushReaction(BlockState state) { return PushReaction.BLOCK; }

    @Override public ItemStack getCloneItemStack(BlockGetter level, BlockPos pos, BlockState state) {
        return new ItemStack(RoadTools.material(grade));
    }
}
