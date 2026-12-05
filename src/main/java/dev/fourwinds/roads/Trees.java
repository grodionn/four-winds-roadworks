package dev.fourwinds.roads;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import static dev.fourwinds.roads.RoadLayout.*;

/** Fells the trees that stand in the way of a road. */
final class Trees {
    private static final int MAX_TREE=200, CROWN=4;

    private Trees() {}

    /**
     * A tree standing in the way of the road is felled whole, trunk and crown, rather than lopped where the road
     * passes, which would leave its canopy hanging in the air. A trunk too big to belong to one tree, or one that
     * reaches beyond the chunks this feature may change, is left for the road to cut as before.
     */
    static void fell(RoadTerrain terrain,BlockPos start) {
        var level=terrain.level;
        var logs=new ArrayList<BlockPos>();
        var seen=new HashSet<Long>();
        var queue=new ArrayDeque<BlockPos>();
        queue.add(start);
        seen.add(start.asLong());
        while (!queue.isEmpty()) {
            var at=queue.poll();
            var state=level.getBlockState(at);
            if (!state.is(BlockTags.LOGS) || state.hasBlockEntity()) continue;
            if (!terrain.reachable(at) || logs.size()>=MAX_TREE) return;
            logs.add(at);
            for (int dx=-1;dx<=1;dx++) for (int dy=-1;dy<=1;dy++) for (int dz=-1;dz<=1;dz++) {
                var next=at.offset(dx,dy,dz);
                if (seen.add(next.asLong())) queue.add(next);
            }
        }
        if (logs.isEmpty() || terrain.protectedAt(new Point(start.getX(),start.getZ()),start.getY()-2,start.getY()+2,false)) return;
        var crown=new ArrayList<BlockPos>();
        var leafSeen=new HashSet<Long>();
        for (var log:logs) level.setBlock(log,Blocks.AIR.defaultBlockState(),2);
        for (var log:logs) for (var near:BlockPos.betweenClosed(log.offset(-CROWN,-1,-CROWN),log.offset(CROWN,CROWN,CROWN))) {
            if (!leafSeen.add(near.asLong()) || !terrain.reachable(near)) continue;
            var state=level.getBlockState(near);
            if (!state.is(BlockTags.LEAVES) || state.hasProperty(LeavesBlock.PERSISTENT)
                    && state.getValue(LeavesBlock.PERSISTENT)) continue;
            crown.add(near.immutable());
        }
        // Leaves still held by the trunk of a neighbouring tree stay with it.
        for (var leaf:crown) {
            boolean held=false;
            for (var near:BlockPos.betweenClosed(leaf.offset(-3,-3,-3),leaf.offset(3,3,3)))
                if (terrain.reachable(near) && level.getBlockState(near).is(BlockTags.LOGS)) { held=true; break; }
            if (!held) level.setBlock(leaf,Blocks.AIR.defaultBlockState(),2);
        }
    }
}
