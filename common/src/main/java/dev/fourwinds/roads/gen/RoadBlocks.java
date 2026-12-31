package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.*; // 1.16.5 defines TagKey here.
import net.minecraft.core.Direction;
import net.minecraft.tags.*;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;

public final class RoadBlocks {
    public static final TagKey<Block> GROUND = TagKey.create(RoadApi.BLOCK, FourWinds.id("terrain"));
    private static final TagKey<Block> GROWTH = TagKey.create(RoadApi.BLOCK, FourWinds.id("roadside_growth"));
    // Up to 1.21.1 the dirt tag also held grass, podzol, mycelium, moss and mud. Minecraft 26.x keeps those in
    // tags of their own, which this one adds back.
    public static final TagKey<Block> SOIL = TagKey.create(RoadApi.BLOCK, FourWinds.id("soil"));
    static final TagKey<Fluid> WATER = TagKey.create(RoadApi.FLUID, FourWinds.id("bridge_water"));
    public static final TagKey<Block> ICE = TagKey.create(RoadApi.BLOCK, FourWinds.id("frozen_crossings"));
    public static final TagKey<Biome> SEA = TagKey.create(RoadApi.BIOME, FourWinds.id("open_sea"));

    private RoadBlocks() {}

    public static boolean water(BlockState state) { return state.getFluidState().is(WATER); }

    static boolean tfc(BlockState state, String path) {
        var id = RoadApi.blockId(state.getBlock());
        return id.getNamespace().equals("tfc") && id.getPath().startsWith(path);
    }

    static boolean tfc(BlockState state, String... paths) {
        var id = RoadApi.blockId(state.getBlock());
        if (!id.getNamespace().equals("tfc")) return false;
        for (String path : paths)
            if (id.getPath().startsWith(path)) return true;
        return false;
    }

    public static boolean naturalGround(BlockState state) {
        // TFC's pannable river gravel lives outside the common ore tags.
        return state.is(GROUND) || tfc(state, "deposit/") && !RoadCompat.hasBlockEntity(state) || rawSandstone(state);
    }

    /** Use the registry name because sandstone tags can also include cut or polished blocks. */
    private static boolean rawSandstone(BlockState state) {
        var id = RoadApi.blockId(state.getBlock());
        String path = id.getPath();
        return path.endsWith("sandstone") && !id.getNamespace().equals("minecraft") && !id.getNamespace().equals("tfc")
                && !worked(path)
                && !RoadCompat.hasBlockEntity(state);
    }

    static boolean worked(String path) {
        for (String word : new String[]{"cut", "smooth", "chiseled", "carved", "polished", "brick", "bricks", "tile",
                "tiles", "pillar"})
            if (path.startsWith(word + "_") || path.contains("_" + word + "_")) return true;
        return false;
    }

    public static boolean canClear(BlockState state) {
        if (state.isAir() || state.is(GROWTH) || (!RoadCompat.hasBlockEntity(state) && state.getFluidState().isEmpty()
                && (RoadApi.replaceable(state) || RoadApi.plant(state))))
            return true;
        var id = RoadApi.blockId(state.getBlock());
        String path = id.getPath();
        if (id.getNamespace().equals("firmalife")) return path.startsWith("plant/");
        if (!id.getNamespace().equals("tfc") && !id.getNamespace().equals("afc")) return false;
        return path.startsWith("wood/twig/") || path.startsWith("wood/log/") || path.startsWith("wood/wood/")
                || path.startsWith("wood/leaves/") || path.startsWith("wood/fallen_leaves/")
                || path.startsWith("plant/")
                || path.startsWith("groundcover/") || path.startsWith("wild_crop/") || path.startsWith("ore/small_")
                || path.startsWith("rock/loose/") || path.startsWith("rock/mossy_loose/") || path.equals("tree_roots");
    }

    public static boolean rockSurface(BlockState state) {
        return state.is(BlockTags.BASE_STONE_OVERWORLD) || tfc(state, "rock/raw/", "rock/hardened/");
    }

    static boolean turf(BlockState state) { return state.is(Blocks.GRASS_BLOCK) || tfc(state, "grass/"); }

    public static boolean softVerge(BlockState state) {
        return state.is(SOIL) || tfc(state, "grass/", "duff/", "dirt/", "coarse_dirt/");
    }

    static boolean caveSpike(BlockState state) { return tfc(state, "rock/spike/"); }

    static boolean looseBank(BlockState state) {
        return state.is(SOIL) || state.is(BlockTags.SAND) || state.is(Blocks.GRAVEL)
                || tfc(state, "dirt/", "rock/gravel/", "mud/");
    }

    public static boolean softCover(BlockState state) {
        if (RoadCompat.hasBlockEntity(state) || !state.getFluidState().isEmpty() || state.is(BlockTags.LOGS)
                || state.is(BlockTags.LEAVES))
            return false;
        return state.isAir() || RoadApi.replaceable(state) || RoadApi.plant(state)
                || tfc(state, "groundcover/", "plant/", "rock/loose/", "rock/mossy_loose/", "wood/twig/");
    }

    public static BlockState timber(Direction.Axis axis) {
        return Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
    }

    /** Positive points forward. Pass {@code !eastWest} for a direction across the road. */
    public static Direction direction(boolean eastWest, int sign) {
        return eastWest ? (sign > 0 ? Direction.EAST : Direction.WEST) : (sign > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    public static Direction.Axis axis(boolean eastWest) { return eastWest ? Direction.Axis.X : Direction.Axis.Z; }
}
