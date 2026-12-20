package dev.fourwinds.roads;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/** Fells the trees that stand in the way of a road. */
final class Trees {
    private static final int MAX_TREE=200, CROWN=4;

    private Trees() {}

    // Stripped logs grow on no tree: they are someone's building (the framed covered bridge's timber, a village's, a
    // mod's). Felling stops at them.
    private static final java.util.Set<Block> DRESSED=java.util.Set.of(Blocks.STRIPPED_OAK_LOG,Blocks.STRIPPED_SPRUCE_LOG,
            Blocks.STRIPPED_BIRCH_LOG,Blocks.STRIPPED_DARK_OAK_LOG,Blocks.STRIPPED_JUNGLE_LOG,Blocks.STRIPPED_ACACIA_LOG);
    static boolean dressed(net.minecraft.world.level.block.state.BlockState state) {
        return DRESSED.contains(state.getBlock());
    }

    static boolean mushroom(BlockState state) {
        return state.is(Blocks.MUSHROOM_STEM) || state.is(Blocks.RED_MUSHROOM_BLOCK) || state.is(Blocks.BROWN_MUSHROOM_BLOCK);
    }

    static boolean woody(BlockState state) { return state.is(BlockTags.LOGS) || mushroom(state); }

    // A trunk within a few blocks is not necessarily connected to a leaf. Revisit
    // the affected crown after all lanes are cut, while neighbours are writable.
    static final class Canopy {
        private final HashSet<BlockPos> candidates=new HashSet<>();

        void cut(BlockPos pos) {
            for (var d:Direction.values()) candidates.add(pos.relative(d));
        }

        void finish(RoadTerrain terrain) {
            if (candidates.isEmpty()) return;
            var checked=new HashSet<BlockPos>();
            for (var p:candidates) {
                if (checked.contains(p) || !terrain.reachable(p) || !looseLeaf(terrain.level.getBlockState(p))) continue;
                trim(p,checked,terrain::reachable,terrain.level::getBlockState,
                        leaf->terrain.protectedAt(new Point(leaf.getX(),leaf.getZ()),leaf.getY(),leaf.getY(),false),
                        leaf->terrain.level.setBlock(leaf,Blocks.AIR.defaultBlockState(),2));
            }
        }
    }

    static boolean looseLeaf(BlockState state) {
        // Some leaves (including TFC pine) have a different distance range.
        // Support is checked by walking the crown, so no vanilla distance property is needed.
        return state.is(BlockTags.LEAVES) && state.hasProperty(LeavesBlock.PERSISTENT) && !state.getValue(LeavesBlock.PERSISTENT)
                && state.getFluidState().isEmpty() && !RoadCompat.hasBlockEntity(state) && RoadBlocks.canClear(state);
    }

    // Reject the entire patch on uncertain support. A previously visited patch
    // that is still present was retained, so an adjoining search must retain it too.
    static void trim(BlockPos start,java.util.Set<BlockPos> checked,java.util.function.Predicate<BlockPos> reachable,
                     java.util.function.Function<BlockPos,BlockState> read,java.util.function.Predicate<BlockPos> protectedAt,
                     java.util.function.Consumer<BlockPos> remove) {
        if (!checked.add(start)) return;
        var patch=new ArrayList<BlockPos>();
        patch.add(start);
        for (int i=0;i<patch.size();i++) {
            var pos=patch.get(i);
            for (var direction:Direction.values()) {
                var next=pos.relative(direction);
                if (!reachable.test(next)) return;
                var state=read.apply(next);
                // A low verge fence can touch an orphaned branch from below.
                // It cannot support foliage. Leave the fence itself untouched.
                if (state.isAir() || patch.contains(next) || state.getBlock() instanceof FenceBlock
                        && state.getFluidState().isEmpty() && !RoadCompat.hasBlockEntity(state)) continue;
                if (patch.size()>=96 || !looseLeaf(state) || !checked.add(next)) return;
                patch.add(next);
            }
        }
        for (var leaf:patch) if (protectedAt.test(leaf)) return;
        patch.forEach(remove);
    }

    // Identify one stem, not an arbitrary connected patch. Validate the entire
    // operation before writing, including the part in the neighbouring chunk.
    private static void fellMushroom(RoadTerrain terrain,BlockPos start,BlockState hit) {
        var level=terrain.level;
        if (hit.is(Blocks.MUSHROOM_STEM)) {
            var roof=start.above();
            for (int i=1;i<=12 && terrain.reachable(roof);i++,roof=roof.above()) {
                var state=level.getBlockState(roof);
                if (state.is(Blocks.MUSHROOM_STEM)) continue;
                if (mushroom(state)) removeMushroom(terrain,roof,state.getBlock());
                return;
            }
            return;
        }
        boolean red=hit.is(Blocks.RED_MUSHROOM_BLOCK);
        int radius=red?2:3;
        for (int h=0;h<=(red?3:0);h++) for (int dx=-radius;dx<=radius;dx++) for (int dz=-radius;dz<=radius;dz++) {
            if (!ForestClearance.cap(red,dx,h,dz)) continue;
            var roof=start.offset(dx,h,dz);
            if (terrain.reachable(roof) && terrain.reachable(roof.below()) &&
                    level.getBlockState(roof).is(hit.getBlock()) && level.getBlockState(roof.below()).is(Blocks.MUSHROOM_STEM)
                    && removeMushroom(terrain,roof,hit.getBlock())) return;
        }
    }

    private static boolean removeMushroom(RoadTerrain terrain,BlockPos roof,Block cap) {
        var level=terrain.level;
        var remove=new ArrayList<BlockPos>();
        for (var pos=roof.below();;pos=pos.below()) {
            if (!terrain.reachable(pos)) return false;
            if (!level.getBlockState(pos).is(Blocks.MUSHROOM_STEM)) break;
            if (remove.size()==12) return false;
            remove.add(pos);
        }
        if (remove.size()<2) return false;
        boolean red=cap==Blocks.RED_MUSHROOM_BLOCK;
        int radius=red?2:3;
        for (int h=0;h<=(red?3:0);h++) for (int dx=-radius;dx<=radius;dx++) for (int dz=-radius;dz<=radius;dz++) {
            if (!ForestClearance.cap(red,dx,h,dz)) continue;
            var pos=roof.offset(dx,-h,dz);
            if (!terrain.reachable(pos)) return false;
            if (level.getBlockState(pos).is(cap)) remove.add(pos);
        }
        for (var pos:remove) {
            var state=level.getBlockState(pos);
            if (RoadCompat.hasBlockEntity(state) || !state.getFluidState().isEmpty() || !RoadBlocks.canClear(state)
                    || terrain.protectedAt(new Point(pos.getX(),pos.getZ()),pos.getY(),pos.getY(),false)) return false;
        }
        for (var pos:remove) level.setBlock(pos,Blocks.AIR.defaultBlockState(),2);
        return true;
    }

    /**
     * A tree standing in the way of the road is felled whole, trunk and crown, rather than lopped where the road
     * passes, which would leave its canopy hanging in the air. A trunk too big to belong to one tree, or one that
     * reaches beyond the chunks this feature may change, is left for the road to cut as before.
     */
    static void fell(RoadTerrain terrain,BlockPos start) {
        var level=terrain.level;
        if (!terrain.reachable(start)) return;
        var hit=level.getBlockState(start);
        if (mushroom(hit)) { fellMushroom(terrain,start,hit); return; }
        var logs=new ArrayList<BlockPos>();
        var seen=new HashSet<Long>();
        var queue=new ArrayDeque<BlockPos>();
        queue.add(start);
        seen.add(start.asLong());
        while (!queue.isEmpty()) {
            var at=queue.poll();
            // At the edge of the decoration region a neighbour must not even be read.
            if (!terrain.reachable(at)) return;
            var state=level.getBlockState(at);
            if (!state.is(BlockTags.LOGS) || RoadCompat.hasBlockEntity(state) || dressed(state)) continue;
            if (logs.size()>=MAX_TREE || terrain.protectedAt(new Point(at.getX(),at.getZ()),at.getY(),at.getY(),false)) return;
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
            if (!state.is(BlockTags.LEAVES) || RoadCompat.hasBlockEntity(state) || !state.getFluidState().isEmpty()
                    || state.hasProperty(LeavesBlock.PERSISTENT)
                    && state.getValue(LeavesBlock.PERSISTENT)) continue;
            crown.add(near.immutable());
        }
        // Leaves still held by the trunk of a neighbouring tree stay with it.
        for (var leaf:crown) {
            boolean held=false;
            for (var near:BlockPos.betweenClosed(leaf.offset(-3,-3,-3),leaf.offset(3,3,3)))
                if (terrain.reachable(near) && level.getBlockState(near).is(BlockTags.LOGS)) { held=true; break; }
            if (!held && !terrain.protectedAt(new Point(leaf.getX(),leaf.getZ()),leaf.getY(),leaf.getY(),false)) {
                level.setBlock(leaf,Blocks.AIR.defaultBlockState(),2);
                // A tall crown can extend beyond the four-block survey. Only inspect
                // its newly exposed perimeter instead of expanding every log's box.
                for (var direction:Direction.values()) {
                    var next=leaf.relative(direction);
                    if (!leafSeen.contains(next.asLong())) terrain.canopy.candidates.add(next);
                }
            } else terrain.canopy.candidates.add(leaf);
        }
    }
}
