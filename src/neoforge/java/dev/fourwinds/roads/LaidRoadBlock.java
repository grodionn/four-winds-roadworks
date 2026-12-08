package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

/**
 * A block of road laid by a rammer. It looks like the vanilla blocks the generated roads are laid with, in the same
 * pattern, and wears like road; the ground it was made from is kept with the chunk ({@link RoadBases}).
 *
 * <ul>
 *   <li>Its drops are the drops of that ground, with the same tool, enchantments and explosion. Every way a block
 *       is broken, by hand, by an explosion, by another mod's drill or miner, asks the block for its drops, so none
 *       of them gets more than the ground gave. The paving the rammer used is not given back.</li>
 *   <li>It has no item. Pick block gives the paving its grade is laid with.</li>
 *   <li>{@link #EDGE} marks the outer blocks of the road, drawn as its kerb or verge, and {@link #LOOK} which of the
 *       grade's blocks it shows: 0 the usual one, 1 and 2 the worn, mossy or mended patches. Which one is chosen when
 *       the block is laid, from the same noise the generated roads use.</li>
 * </ul>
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

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        var origin = params.getOptionalParameter(LootContextParams.ORIGIN);
        if (origin == null) return List.of();
        Block ground = RoadBases.ground(params.getLevel(), BlockPos.containing(origin));
        if (ground == null || ground == Blocks.AIR) return List.of();
        return ground.defaultBlockState().getDrops(params);
    }

    @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState now, boolean moved) {
        if (!(now.getBlock() instanceof LaidRoadBlock)) RoadBases.removed(level, pos);
        super.onRemove(state, level, pos, now, moved);
    }

    @Override public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        return new ItemStack(RoadTools.material(grade));
    }
}
