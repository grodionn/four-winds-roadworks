package dev.fourwinds.roads.config;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.gen.RoadCell;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.Route;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Fixed for a world. Width and paving are separate from the road class used by routing and bridges. */
public final class RoadProfile {
    private record Surface(int width, BlockState block) {
        Surface(RoadConfig.Whole width, RoadConfig.Text paving) {
            this(width.get(), resolve(paving.get()));
        }

        private static BlockState resolve(String id) {
            if ("auto".equals(id)) return null;
            var state = BlockIds.state(id);
            if (state != null && !state.isAir() && state.getFluidState().isEmpty()
                    && !(state.getBlock() instanceof FallingBlock) && !RoadCompat.hasBlockEntity(state))
                return state;
            warn(id);
            return null;
        }

        private static void warn(String id) {
            RoadConfig.warnOnce("surface " + id, "Cannot pave a road with " + id + ". Using the usual surface.");
        }
    }

    private final Surface track = new Surface(RoadConfig.TRACK_WIDTH, RoadConfig.TRACK_BLOCK);
    private final Surface lane = new Surface(RoadConfig.LANE_WIDTH, RoadConfig.LANE_BLOCK);
    private final Surface trunk = new Surface(RoadConfig.TRUNK_WIDTH, RoadConfig.TRUNK_BLOCK);
    public final boolean bridges = RoadConfig.WATER_CROSSINGS.get().equals("bridges");
    public final boolean buoys = RoadConfig.WATER_CROSSINGS.get().equals("buoys");

    private Surface surface(Route.Tier tier) {
        return switch (tier) {
            case TRACK -> track;
            case LANE -> lane;
            case TRUNK -> trunk;
        };
    }

    public int width(Route route) { return surface(route.tier()).width(); }

    public BlockState customBlock(Route.Tier tier) { return surface(tier).block(); }

    public BlockState paving(RoadTerrain terrain, RoadCell cell) {
        if (cell.raised() || cell.rise() != 0) return null;
        var state = customBlock(cell.route().tier());
        if (state == null) return null;
        var pos = new BlockPos(cell.point().x(), cell.y(), cell.point().z());
        if (state.isCollisionShapeFullBlock(terrain.level, pos)) return state;
        Surface.warn(String.valueOf(RoadApi.blockId(state.getBlock())));
        return null;
    }
}
