package dev.fourwinds.roads.rammer;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

/**
 * Rammer paving drops loot from its original ground, stored in {@link RoadBases}. Upgrades keep that record
 * until {@link RoadRemoval} sees a replacement outside the road family. Pick block returns the paving material.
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

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        var origin = params.getOptionalParameter(LootContextParams.ORIGIN);
        if (origin == null) return List.of();
        Block ground = RoadBases.ground(params.getLevel(), BlockPos.containing(origin));
        if (RoadBases.none(ground)) return List.of();
        return ground.defaultBlockState().getDrops(params);
    }

    @Override protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
        return new ItemStack(RoadTools.material(grade));
    }
}
