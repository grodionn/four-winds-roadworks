package dev.fourwinds.roads;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a rammer works, kept in three block tags a data pack may change:
 *
 * <ul>
 *   <li>{@code fourwindsroadworks:rammer/soft}: earth, sand, gravel, clay and mud, worked by every rammer. It takes in
 *       the common tags ({@code minecraft:dirt}, {@code minecraft:sand}, {@code c:sands}, {@code c:gravels}...), which
 *       is where other mods put their own soil, so a modded dirt is rammed like the vanilla one.</li>
 *   <li>{@code fourwindsroadworks:rammer/rock}: natural rock, worked only by the rammers that pave
 *       ({@link RoadGrade#rock}).</li>
 *   <li>{@code fourwindsroadworks:rammer/never}: left alone even when one of the other tags holds it: paths, farmland,
 *       cobblestone and the like, which are somebody's work.</li>
 * </ul>
 *
 * A block with a block entity is never worked, and neither is the floor of a road this mod generated.
 */
final class RoadGround {
    static final TagKey<Block> SOFT = tag("rammer/soft"), ROCK = tag("rammer/rock"), NEVER = tag("rammer/never");

    private RoadGround() {}

    private static TagKey<Block> tag(String path) { return TagKey.create(Registries.BLOCK, FourWinds.id(path)); }

    /** Ground this grade may dig out, bank up with, or turn into road. */
    static boolean workable(BlockState state, RoadGrade grade) {
        if (state.hasBlockEntity() || state.is(NEVER)) return false;
        return state.is(SOFT) || grade.rock && state.is(ROCK);
    }

    /** The floor of a road tile this mod generated: an existing road, left as it is. */
    static boolean generatedRoad(ServerLevel level, BlockPos pos) {
        return RoadPace.tread(level, pos.getX(), pos.getY(), pos.getZ());
    }
}
