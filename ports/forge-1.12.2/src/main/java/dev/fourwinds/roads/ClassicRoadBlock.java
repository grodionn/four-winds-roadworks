package dev.fourwinds.roads;

import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.EnumPushReaction;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.properties.PropertyInteger;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

/**
 * A block of road a rammer laid, full or half: it looks like the blocks the generated roads are laid with
 * ({@code edge} and {@code look}), and drops what the ground under it would have dropped, kept with the chunk
 * ({@link ClassicChunks}). A paved road needs a pickaxe, as stone does.
 */
final class ClassicRoadBlock extends Block {
    static final PropertyBool EDGE = PropertyBool.create("edge");
    static final PropertyInteger LOOK = PropertyInteger.create("look", 0, 2);
    private static final AxisAlignedBB HALF = new AxisAlignedBB(0, 0, 0, 1, 0.5, 1);
    final RoadGrade grade;
    final boolean half;

    ClassicRoadBlock(RoadGrade grade, boolean half) {
        super(grade.rock ? Material.ROCK : Material.GROUND, grade == RoadGrade.TRACK ? MapColor.DIRT : MapColor.STONE);
        this.grade = grade;
        this.half = half;
        setHardness(grade.strength());
        setSoundType(grade.rock ? SoundType.STONE : SoundType.GROUND);
        setHarvestLevel(grade.rock ? "pickaxe" : "shovel", 0);
        if (half) {
            setLightOpacity(255);
            useNeighborBrightness = true;
        }
        setDefaultState(blockState.getBaseState().withProperty(EDGE, false).withProperty(LOOK, 0));
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, EDGE, LOOK); }

    @Override public int getMetaFromState(IBlockState state) { return state.getValue(LOOK) * 2 + (state.getValue(EDGE) ? 1 : 0); }

    @SuppressWarnings("deprecation")
    @Override public IBlockState getStateFromMeta(int meta) {
        return getDefaultState().withProperty(EDGE, (meta & 1) != 0).withProperty(LOOK, Math.min(2, meta >> 1));
    }

    // ---- the half block --------------------------------------------------------------------------------------

    @SuppressWarnings("deprecation")
    @Override public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) { return half ? HALF : FULL_BLOCK_AABB; }
    @SuppressWarnings("deprecation")
    @Override public boolean isFullCube(IBlockState state) { return !half; }
    @SuppressWarnings("deprecation")
    @Override public boolean isOpaqueCube(IBlockState state) { return !half; }

    @SuppressWarnings("deprecation")
    @Override public BlockFaceShape getBlockFaceShape(IBlockAccess world, IBlockState state, BlockPos pos, EnumFacing face) {
        return !half || face == EnumFacing.DOWN ? BlockFaceShape.SOLID : BlockFaceShape.UNDEFINED;
    }

    @SuppressWarnings("deprecation")
    @Override public boolean shouldSideBeRendered(IBlockState state, IBlockAccess world, BlockPos pos, EnumFacing side) {
        return half && side == EnumFacing.UP || super.shouldSideBeRendered(state, world, pos, side);
    }

    @Override public boolean doesSideBlockRendering(IBlockState state, IBlockAccess world, BlockPos pos, EnumFacing face) {
        return !half || face == EnumFacing.DOWN;
    }

    // ---- what it drops: its ground's drops ---------------------------------------------------------------------

    @Override public void getDrops(NonNullList<ItemStack> drops, IBlockAccess world, BlockPos pos, IBlockState state, int fortune) {
        IBlockState ground = ClassicChunks.ground(world, pos);
        if (!ClassicToolApi.MC.noGround(ground)) ground.getBlock().getDrops(drops, world, pos, ground, fortune);
    }

    /** A player's break: the ground's own harvest, with silk touch, fortune and its statistics. */
    @Override public void harvestBlock(World world, EntityPlayer player, BlockPos pos, IBlockState state, TileEntity tile, ItemStack tool) {
        IBlockState ground = ClassicChunks.ground(world, pos);
        if (!ClassicToolApi.MC.noGround(ground)) ground.getBlock().harvestBlock(world, player, pos, ground, null, tool);
    }

    @Override public boolean canSilkHarvest(World world, BlockPos pos, IBlockState state, EntityPlayer player) { return false; }

    /** Replaced by anything that is not road: its ground goes, kept to the end of the tick for the drops. */
    @Override public void breakBlock(World world, BlockPos pos, IBlockState state) {
        if (!(world.getBlockState(pos).getBlock() instanceof ClassicRoadBlock)) ClassicChunks.removed(world, pos);
        super.breakBlock(world, pos, state);
    }

    @Override public ItemStack getPickBlock(IBlockState state, RayTraceResult target, World world, BlockPos pos, EntityPlayer player) {
        return new ItemStack(ClassicTools.material(grade));
    }

    @SuppressWarnings("deprecation")
    @Override public EnumPushReaction getPushReaction(IBlockState state) { return EnumPushReaction.BLOCK; }
}
