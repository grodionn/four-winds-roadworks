package dev.fourwinds.roads;

import java.util.Collections;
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
import net.minecraft.world.phys.Vec3;

/**
 * A block of road laid by a rammer, as on the newer versions: it looks like the vanilla blocks the generated roads are
 * laid with, drops what its ground ({@link RoadChunks}) drops with the same tool, enchantments and explosion, has no
 * item (pick block gives the paving), and stays where it was laid: a piston would part it from its ground.
 * {@link #EDGE} marks the outer blocks of the road, {@link #LOOK} which of the grade's blocks it shows.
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

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(EDGE, LOOK);
    }

    @Override public List<ItemStack> getDrops(BlockState state, LootContext.Builder params) {
        Vec3 origin = params.getOptionalParameter(LootContextParams.ORIGIN);
        if (origin == null) return Collections.emptyList();
        BlockPos pos = new BlockPos(origin);
        Block ground = RoadChunks.ground(params.getLevel(), pos.getX(), pos.getY(), pos.getZ());
        if (ToolApi.MC.noGround(ground)) return Collections.emptyList();
        return ground.defaultBlockState().getDrops(params);
    }

    @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState now, boolean moved) {
        if (!(now.getBlock() instanceof LaidRoadBlock)) RoadChunks.removed(level, pos);
        super.onRemove(state, level, pos, now, moved);
    }

    @Override public ItemStack getCloneItemStack(BlockGetter level, BlockPos pos, BlockState state) {
        return new ItemStack(RoadTools.material(grade));
    }

    @Override public PushReaction getPistonPushReaction(BlockState state) { return PushReaction.BLOCK; }
}
