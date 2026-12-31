package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.*; // 1.16.5 defines TagKey here.
import dev.fourwinds.roads.travel.RoadPace;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Data packs classify ground under {@code fourwindsroadworks:rammer/}. Every grade can work soft ground. Only
 * paving rammers can dig rock. The never tag and block entities always take precedence.
 */
final class RoadGround {
    static final TagKey<Block> SOFT = tag("rammer/soft"), ROCK = tag("rammer/rock"), NEVER = tag("rammer/never");

    private RoadGround() {}

    private static TagKey<Block> tag(String path) { return TagKey.create(RoadApi.BLOCK, FourWinds.id(path)); }

    static boolean workable(BlockState state, RoadGrade grade) {
        if (RoadCompat.hasBlockEntity(state) || state.is(NEVER)) return false;
        return state.is(SOFT) || grade.rock && state.is(ROCK);
    }

    /** A bank can cover natural rock even when this rammer can't dig it. */
    static boolean natural(BlockState state) { return workable(state, RoadGrade.HIGHWAY); }

    /** Use the recorded floor to distinguish a generated road from ordinary gravel. */
    static boolean generatedRoad(ServerLevel level, BlockPos pos) {
        return RoadPace.tread(level, pos.getX(), pos.getY(), pos.getZ());
    }
}
