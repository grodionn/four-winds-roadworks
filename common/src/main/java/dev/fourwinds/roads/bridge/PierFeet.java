package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadTerrain;
import java.util.function.IntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

final class PierFeet {
    private static final int DEEPEST = 64;

    private PierFeet() {}

    /**
     * Stop at the depth limit even if the column is still water.
     * The returned Y need not be solid in a deep channel.
     */
    static int bed(RoadTerrain terrain, Point p, int from) {
        var pos = new BlockPos.MutableBlockPos();
        int h = from, least = Math.max(from - DEEPEST, RoadGame.minY(terrain.level) + 1);
        for (; h > least; h--) {
            var state = terrain.level.getBlockState(pos.set(p.x(), h, p.z()));
            if (!(state.isAir() || RoadBlocks.water(state) || RoadBlocks.canClear(state))) break;
        }
        return h;
    }

    static void column(RoadTerrain terrain, Point p, int bed, int top, Direction leg, IntFunction<BlockState> stone,
            IntFunction<BlockState> step) {
        if (!terrain.owns(p)) return;
        for (int h = bed + 1; h <= top; h++) {
            var state = h < top ? stone.apply(h) : leg == null ? step.apply(h) : BlockBits.facing(step.apply(h), leg);
            if (!set(terrain, p, h, state)) return;
        }
    }

    /** Preserve water when the new block supports waterlogging. */
    static boolean set(RoadTerrain terrain, Point p, int y, BlockState state) {
        if (state == null || !terrain.owns(p)) return false;
        boolean wet = RoadBlocks.water(terrain.level.getBlockState(new BlockPos(p.x(), y, p.z())));
        return BridgeDress.set(terrain, p, y, BlockBits.with(state, "waterlogged", String.valueOf(wet)),
                terrain.materials);
    }
}
