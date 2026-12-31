package dev.fourwinds.roads.roadside;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.terrain.ForestClearance;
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

public final class Trees {
    private static final int MAX_TREE = 400, TANGLE = 1200, CROWN = 4;

    private Trees() {}

    // Treat stripped logs as construction timber. A branch touching a bridge mustn't take the frame with it.
    private static final java.util.Set<Block> DRESSED = java.util.Set.of(Blocks.STRIPPED_OAK_LOG,
            Blocks.STRIPPED_SPRUCE_LOG,
            Blocks.STRIPPED_BIRCH_LOG, Blocks.STRIPPED_DARK_OAK_LOG, Blocks.STRIPPED_JUNGLE_LOG,
            Blocks.STRIPPED_ACACIA_LOG);
    private static final java.util.Set<Block> LATER = java.util.stream.Stream
            .of("cherry_log", "mangrove_log", "pale_oak_log", "bamboo_block")
            .map(name -> BlockIds.block("minecraft:stripped_" + name)).filter(java.util.Objects::nonNull)
            .collect(java.util.stream.Collectors.toSet());

    public static boolean dressed(net.minecraft.world.level.block.state.BlockState state) {
        return DRESSED.contains(state.getBlock()) || LATER.contains(state.getBlock());
    }

    public static boolean mushroom(BlockState state) {
        return state.is(Blocks.MUSHROOM_STEM) || state.is(Blocks.RED_MUSHROOM_BLOCK)
                || state.is(Blocks.BROWN_MUSHROOM_BLOCK);
    }

    public static boolean woody(BlockState state) { return state.is(BlockTags.LOGS) || mushroom(state); }

    // A trunk within a few blocks is not necessarily connected to a leaf. Revisit
    // the affected crown after all lanes are cut, while neighbours are writable.
    public static final class Canopy {
        private final HashSet<BlockPos> candidates = new HashSet<>();

        public void cut(BlockPos pos) {
            for (var d : Direction.values())
                candidates.add(pos.relative(d));
        }

        public void finish(RoadTerrain terrain) {
            if (candidates.isEmpty()) return;
            var checked = new HashSet<BlockPos>();
            for (var p : candidates) {
                if (checked.contains(p) || !terrain.reachable(p) || !looseLeaf(terrain.level.getBlockState(p)))
                    continue;
                trim(p, checked, terrain::reachable, terrain.level::getBlockState,
                        leaf -> terrain.protectedAt(new Point(leaf.getX(), leaf.getZ()), leaf.getY(), leaf.getY(),
                                false),
                        leaf -> terrain.level.setBlock(leaf, Blocks.AIR.defaultBlockState(), 2));
            }
        }
    }

    public static boolean looseLeaf(BlockState state) {
        // Some leaves (including TFC pine) have a different distance range.
        // Support is checked by walking the crown, so no vanilla distance property is needed.
        return state.is(BlockTags.LEAVES) && state.hasProperty(LeavesBlock.PERSISTENT)
                && !state.getValue(LeavesBlock.PERSISTENT)
                && state.getFluidState().isEmpty() && !RoadCompat.hasBlockEntity(state) && RoadBlocks.canClear(state);
    }

    // Reject the entire patch on uncertain support. A previously visited patch
    // that is still present was retained, so an adjoining search must retain it too.
    public static void trim(BlockPos start, java.util.Set<BlockPos> checked, java.util.function.Predicate<BlockPos> reachable,
            java.util.function.Function<BlockPos, BlockState> read, java.util.function.Predicate<BlockPos> protectedAt,
            java.util.function.Consumer<BlockPos> remove) {
        if (!checked.add(start)) return;
        var patch = new ArrayList<BlockPos>();
        patch.add(start);
        for (int i = 0; i < patch.size(); i++) {
            var pos = patch.get(i);
            for (var direction : Direction.values()) {
                var next = pos.relative(direction);
                if (!reachable.test(next)) return;
                var state = read.apply(next);
                // A low verge fence can touch an orphaned branch from below.
                // It cannot support foliage. Leave the fence itself untouched.
                if (state.isAir() || patch.contains(next) || state.getBlock() instanceof FenceBlock
                        && state.getFluidState().isEmpty() && !RoadCompat.hasBlockEntity(state))
                    continue;
                if (patch.size() >= 96 || !looseLeaf(state) || !checked.add(next)) return;
                patch.add(next);
            }
        }
        for (var leaf : patch)
            if (protectedAt.test(leaf)) return;
        patch.forEach(remove);
    }

    // Identify one stem, not an arbitrary connected patch. Validate the entire
    // operation before writing, including the part in the neighbouring chunk.
    private static void fellMushroom(RoadTerrain terrain, BlockPos start, BlockState hit) {
        var level = terrain.level;
        if (hit.is(Blocks.MUSHROOM_STEM)) {
            var roof = start.above();
            for (int i = 1; i <= 12 && terrain.reachable(roof); i++, roof = roof.above()) {
                var state = level.getBlockState(roof);
                if (state.is(Blocks.MUSHROOM_STEM)) continue;
                if (mushroom(state)) removeMushroom(terrain, roof, state.getBlock());
                return;
            }
            return;
        }
        boolean red = hit.is(Blocks.RED_MUSHROOM_BLOCK);
        int radius = red ? 2 : 3;
        for (int h = 0; h <= (red ? 3 : 0); h++)
            for (int dx = -radius; dx <= radius; dx++)
                for (int dz = -radius; dz <= radius; dz++) {
                    if (!ForestClearance.cap(red, dx, h, dz)) continue;
                    var roof = start.offset(dx, h, dz);
                    if (terrain.reachable(roof) && terrain.reachable(roof.below()) &&
                            level.getBlockState(roof).is(hit.getBlock())
                            && level.getBlockState(roof.below()).is(Blocks.MUSHROOM_STEM)
                            && removeMushroom(terrain, roof, hit.getBlock()))
                        return;
                }
    }

    private static boolean removeMushroom(RoadTerrain terrain, BlockPos roof, Block cap) {
        var level = terrain.level;
        var remove = new ArrayList<BlockPos>();
        for (var pos = roof.below();; pos = pos.below()) {
            if (!terrain.reachable(pos)) return false;
            if (!level.getBlockState(pos).is(Blocks.MUSHROOM_STEM)) break;
            if (remove.size() == 12) return false;
            remove.add(pos);
        }
        if (remove.size() < 2) return false;
        boolean red = cap == Blocks.RED_MUSHROOM_BLOCK;
        int radius = red ? 2 : 3;
        for (int h = 0; h <= (red ? 3 : 0); h++)
            for (int dx = -radius; dx <= radius; dx++)
                for (int dz = -radius; dz <= radius; dz++) {
                    if (!ForestClearance.cap(red, dx, h, dz)) continue;
                    var pos = roof.offset(dx, -h, dz);
                    if (!terrain.reachable(pos)) return false;
                    if (level.getBlockState(pos).is(cap)) remove.add(pos);
                }
        for (var pos : remove) {
            var state = level.getBlockState(pos);
            if (RoadCompat.hasBlockEntity(state) || !state.getFluidState().isEmpty() || !RoadBlocks.canClear(state)
                    || terrain.protectedAt(new Point(pos.getX(), pos.getZ()), pos.getY(), pos.getY(), false))
                return false;
        }
        for (var pos : remove)
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        return true;
    }

    private static String species(BlockState state) {
        String id = state.getBlock().getDescriptionId();
        int cut = id.lastIndexOf('_');
        return cut < 0 ? id : id.substring(0, cut);
    }

    /** Assign each connected log to the nearest trunk base by distance along the wood. */
    private static ArrayList<BlockPos> oneTree(RoadTerrain terrain, BlockPos start, ArrayList<BlockPos> logs) {
        var foot = new java.util.HashMap<Long, Integer>();
        var wood = new HashSet<Long>();
        for (var log : logs)
            wood.add(log.asLong());
        var queue = new ArrayDeque<BlockPos>();
        int feet = 0;
        for (var log : logs) {
            if (foot.containsKey(log.asLong()) || !rooted(terrain, log, wood)) continue;
            // A thick trunk has several logs on the ground side by side.
            var trunk = new ArrayDeque<BlockPos>();
            trunk.add(log);
            foot.put(log.asLong(), feet);
            while (!trunk.isEmpty()) {
                var at = trunk.poll();
                queue.add(at);
                for (int dx = -1; dx <= 1; dx++)
                    for (int dy = -1; dy <= 1; dy++)
                        for (int dz = -1; dz <= 1; dz++) {
                            var next = at.offset(dx, dy, dz);
                            if (!wood.contains(next.asLong()) || foot.containsKey(next.asLong())
                                    || !rooted(terrain, next, wood))
                                continue;
                            foot.put(next.asLong(), feet);
                            trunk.add(next);
                        }
            }
            feet++;
        }
        if (feet < 2) return logs;
        while (!queue.isEmpty()) {
            var at = queue.poll();
            int own = foot.get(at.asLong());
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        var next = at.offset(dx, dy, dz);
                        if (wood.contains(next.asLong()) && foot.putIfAbsent(next.asLong(), own) == null)
                            queue.add(next);
                    }
        }
        var tree = new ArrayList<BlockPos>();
        var mine = foot.get(start.asLong());
        for (var log : logs)
            if (java.util.Objects.equals(foot.get(log.asLong()), mine)) tree.add(log);
        return tree;
    }

    private static boolean rooted(RoadTerrain terrain, BlockPos log, java.util.Set<Long> wood) {
        var below = log.below();
        if (wood.contains(below.asLong()) || !terrain.reachable(below)) return false;
        var state = terrain.level.getBlockState(below);
        return !state.isAir() && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS)
                && !RoadBlocks.softCover(state);
    }

    /**
     * Remove the whole tree when the trunk can be identified. Leave oversized tangles to normal road clearance.
     */
    public static void fell(RoadTerrain terrain, BlockPos start) { fell(terrain, start, pos -> false); }

    /** The {@code keep} predicate protects structural logs that touch a tree. */
    public static void fell(RoadTerrain terrain, BlockPos start, java.util.function.Predicate<BlockPos> keep) {
        var level = terrain.level;
        if (!terrain.reachable(start)) return;
        var hit = level.getBlockState(start);
        if (mushroom(hit)) {
            fellMushroom(terrain, start, hit);
            return;
        }
        if (dressed(hit) || !hit.is(BlockTags.LOGS)) return;
        String kind = species(hit);
        var logs = new ArrayList<BlockPos>();
        var seen = new HashSet<Long>();
        var queue = new ArrayDeque<BlockPos>();
        queue.add(start);
        seen.add(start.asLong());
        while (!queue.isEmpty() && logs.size() < TANGLE) {
            var at = queue.poll();
            // At the edge of the decoration region a neighbour must not even be read.
            if (!terrain.reachable(at)) continue;
            if (keep.test(at)) continue;
            var state = level.getBlockState(at);
            if (!state.is(BlockTags.LOGS) || RoadCompat.hasBlockEntity(state) || dressed(state)
                    || !species(state).equals(kind))
                continue;
            logs.add(at);
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        var next = at.offset(dx, dy, dz);
                        if (seen.add(next.asLong())) queue.add(next);
                    }
        }
        logs = oneTree(terrain, start, logs);
        if (logs.size() > MAX_TREE) return;
        for (var log : logs)
            if (terrain.protectedAt(new Point(log.getX(), log.getZ()), log.getY(), log.getY(), false)) return;
        if (logs.isEmpty() || terrain.protectedAt(new Point(start.getX(), start.getZ()), start.getY() - 2,
                start.getY() + 2, false))
            return;
        var crown = new ArrayList<BlockPos>();
        var leafSeen = new HashSet<Long>();
        for (var log : logs)
            level.setBlock(log, Blocks.AIR.defaultBlockState(), 2);
        for (var log : logs)
            for (var near : BlockPos.betweenClosed(log.offset(-CROWN, -1, -CROWN), log.offset(CROWN, CROWN, CROWN))) {
                if (!leafSeen.add(near.asLong()) || !terrain.reachable(near)) continue;
                var state = level.getBlockState(near);
                if (!state.is(BlockTags.LEAVES) || RoadCompat.hasBlockEntity(state) || !state.getFluidState().isEmpty()
                        || state.hasProperty(LeavesBlock.PERSISTENT)
                                && state.getValue(LeavesBlock.PERSISTENT))
                    continue;
                crown.add(near.immutable());
            }
        // Keep leaves closer to a neighbouring trunk.
        // Removing the whole connected canopy would strip both trees.
        for (var leaf : crown) {
            int own = Integer.MAX_VALUE, other = Integer.MAX_VALUE;
            for (var log : logs)
                own = Math.min(own, leaf.distManhattan(log));
            for (var near : BlockPos.betweenClosed(leaf.offset(-3, -3, -3), leaf.offset(3, 3, 3)))
                if (leaf.distManhattan(near) < Math.min(own, other) && terrain.reachable(near)
                        && level.getBlockState(near).is(BlockTags.LOGS)
                        && !dressed(level.getBlockState(near)))
                    other = leaf.distManhattan(near);
            boolean held = other < own;
            if (!held && !terrain.protectedAt(new Point(leaf.getX(), leaf.getZ()), leaf.getY(), leaf.getY(), false)) {
                level.setBlock(leaf, Blocks.AIR.defaultBlockState(), 2);
                // A tall crown can extend beyond the four-block survey. Only inspect
                // its newly exposed perimeter instead of expanding every log's box.
                for (var direction : Direction.values()) {
                    var next = leaf.relative(direction);
                    if (!leafSeen.contains(next.asLong())) terrain.canopy.candidates.add(next);
                }
            } else
                terrain.canopy.candidates.add(leaf);
        }
    }
}
