package dev.fourwinds.roads;

import net.minecraft.block.Block;
import net.minecraft.block.BlockRenderLayer;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.material.Material;
import net.minecraft.block.material.MaterialColor;
import net.minecraft.block.piston.PistonBehavior;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.BooleanProperty;
import net.minecraft.state.property.IntProperty;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

/**
 * A block of road a rammer laid, full or half: it looks like the blocks the generated roads are laid with
 * ({@code edge} and {@code look}), and drops what the ground under it would have dropped, kept with the chunk
 * ({@link FabricChunks}). A paved road needs a pickaxe, as stone does; a shovel digs the unpaved ones fast.
 */
public final class FabricRoadBlock extends Block {
    static final BooleanProperty EDGE = BooleanProperty.of("edge");
    static final IntProperty LOOK = IntProperty.of("look", 0, 2);
    private static final Box HALF = new Box(0, 0, 0, 1, 0.5, 1);
    final RoadGrade grade;
    final boolean half;

    FabricRoadBlock(RoadGrade grade, boolean half) {
        super(grade.rock ? Material.STONE : Material.DIRT, grade == RoadGrade.TRACK ? MaterialColor.DIRT : MaterialColor.STONE);
        this.grade = grade;
        this.half = half;
        setStrength(grade.strength());
        setBlockSoundGroup(grade.rock ? BlockSoundGroup.STONE : BlockSoundGroup.field_12760);
        if (half) {
            setOpacity(255);
            useNeighbourLight = true;
        }
        setDefaultState(stateManager.getDefaultState().with(EDGE, false).with(LOOK, 0));
    }

    @Override protected StateManager appendProperties() { return new StateManager(this, EDGE, LOOK); }

    @Override public int getData(BlockState state) { return state.get(LOOK) * 2 + (state.get(EDGE) ? 1 : 0); }

    @Override public BlockState stateFromData(int meta) {
        return getDefaultState().with(EDGE, (meta & 1) != 0).with(LOOK, Math.min(2, meta >> 1));
    }

    // ---- the half block --------------------------------------------------------------------------------------

    @Override public Box getCollisionBox(BlockState state, BlockView world, BlockPos pos) { return half ? HALF : collisionBox; }
    @Override public boolean method_11562(BlockState state) { return !half; }
    @Override public boolean isFullBoundsCubeForCulling(BlockState state) { return !half; }

    @Override public BlockRenderLayer getRenderLayer(BlockView world, BlockState state, BlockPos pos, Direction face) {
        return !half || face == Direction.DOWN ? BlockRenderLayer.SOLID : BlockRenderLayer.UNDEFINED;
    }

    @Override public boolean method_8654(BlockState state, BlockView world, BlockPos pos, Direction side) {
        return half && side == Direction.UP || super.method_8654(state, world, pos, side);
    }

    // ---- what it drops: its ground's drops ---------------------------------------------------------------------

    /** Broken without a player, as by an explosion: what its ground drops. */
    @Override public void randomDropAsItem(World world, BlockPos pos, BlockState state, float chance, int fortune) {
        BlockState ground = FabricChunks.ground(world, pos);
        if (!FabricToolApi.MC.noGround(ground)) ground.getBlock().randomDropAsItem(world, pos, ground, chance, fortune);
    }

    /** A player's break: the ground's own harvest, with silk touch, fortune and its statistics. */
    @Override public void method_8651(World world, PlayerEntity player, BlockPos pos, BlockState state, BlockEntity tile, ItemStack tool) {
        BlockState ground = FabricChunks.ground(world, pos);
        if (!FabricToolApi.MC.noGround(ground)) ground.getBlock().method_8651(world, player, pos, ground, null, tool);
    }

    /** Replaced by anything that is not road: its ground goes, kept to the end of the tick for the drops. */
    @Override public void onBreaking(World world, BlockPos pos, BlockState state) {
        if (!(world.getBlockState(pos).getBlock() instanceof FabricRoadBlock)) FabricChunks.removed(world, pos);
        super.onBreaking(world, pos, state);
    }

    /** The pick-block key gives the paving. */
    @Override public ItemStack getItemStack(World world, BlockPos pos, BlockState state) { return new ItemStack(FabricTools.material(grade)); }

    @Override public PistonBehavior getPistonBehavior(BlockState state) { return PistonBehavior.BLOCK; }
}
