package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadData;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLog;
import dev.fourwinds.roads.RoadVersion;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.roadside.Trees;
import dev.fourwinds.roads.structure.RoadSites;
import dev.fourwinds.roads.structure.RoadsideStop;
import dev.fourwinds.roads.terrain.ForestClearance;
import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;

/** Reconcile neighbouring decorators while the chunk is still exclusively owned by world generation. */
public final class RoadClearance {
    private final ArrayList<BlockState> states = new ArrayList<>();
    private final IntArrayList lanes = new IntArrayList();
    // Only road floors grant the speed bonus.
    // Space cleared for a sign is part of the lane but isn't walkable road.
    private final IntArrayList treads = new IntArrayList();
    private final IntArrayList trails = new IntArrayList();
    private final IntArrayList soilFinishes = new IntArrayList();
    private final IntArrayList signArms = new IntArrayList();
    private final IntArrayList paths = new IntArrayList();
    private final ByteArrayList headrooms = new ByteArrayList();
    private final ListTag sites = new ListTag();

    public void record(WorldGenRegion level, BlockPos floor, int headroom, boolean rim) {
        var deck = level.getBlockState(floor);
        var above = level.getBlockState(floor.above());
        // A styled road keeps the snow, moss or plants it laid on its own tiles (RoadSurface).
        boolean cover = !above.isAir() && RoadSurface.isCover(above) && RoadConfig.styles();
        int upper = rim || above.getBlock() instanceof StairBlock || cover ? index(above) + 1 : 0;
        // Riders pass beside the parapet. Clearing above its first block can knock out
        // the second course of a bridge post when Forge counts polished andesite as terrain.
        int clearance = rim ? 1 : headroom;
        int pos = key(level, floor);
        lanes.add(clearance > 0 ? ~pos : pos);
        lanes.add(index(deck));
        lanes.add(upper);
        headrooms.add((byte) (clearance > 0 ? clearance : 6));
    }

    void tread(WorldGenRegion level, BlockPos floor) { treads.add(key(level, floor)); }

    int[] treads() { return treads.toIntArray(); }

    private int index(BlockState state) {
        int i = states.indexOf(state);
        if (i >= 0) return i;
        states.add(state);
        return states.size() - 1;
    }

    void trail(WorldGenRegion level, BlockPos floor, BlockState cover) {
        trails.add(key(level, floor));
        trails.add(index(cover));
    }

    void soilFinish(WorldGenRegion level, BlockPos floor, int naturalY, BlockState light, BlockState dark) {
        soilFinishes.add(key(level, floor));
        soilFinishes.add(Math.min(floor.getY(), naturalY) - 1);
        soilFinishes.add(index(light));
        soilFinishes.add(index(dark));
    }

    /** Leave enough headroom for a rider even if another feature grows over the footpath. */
    public void path(WorldGenRegion level, BlockPos floor) {
        paths.add(key(level, floor));
    }

    public void signSpace(WorldGenRegion level, BlockPos board) { signArms.add(key(level, board)); }

    public void site(CompoundTag site) { sites.add(site); }

    /** Pack Y relative to the world bottom above four bits each of local Z and X. */
    private static int key(WorldGenRegion level, BlockPos p) {
        return ((p.getY() - RoadGame.minY(level)) << 8) | ((p.getZ() & 15) << 4) | (p.getX() & 15);
    }

    private static BlockPos position(ChunkAccess chunk, int key) {
        var pos = chunk.getPos();
        return new BlockPos(RoadCompat.blockX(pos, key & 15), RoadGame.minY(chunk) + (key >>> 8),
                RoadCompat.blockZ(pos, (key >>> 4) & 15));
    }

    void save(WorldGenRegion level, RoadsideStop stop) {
        if (lanes.isEmpty() && trails.isEmpty() && signArms.isEmpty() && paths.isEmpty() && stop == null
                && sites.isEmpty())
            return;
        var tag = new CompoundTag();
        var palette = new ListTag();
        for (var state : states)
            palette.add(NbtUtils.writeBlockState(state));
        tag.put("palette", palette);
        tag.putIntArray("lanes", lanes.toIntArray());
        if (!soilFinishes.isEmpty()) tag.putIntArray("soilFinishes", soilFinishes.toIntArray());
        if (!trails.isEmpty()) tag.putIntArray("trails", trails.toIntArray());
        if (!signArms.isEmpty()) tag.putIntArray("signArms", signArms.toIntArray());
        if (!paths.isEmpty()) tag.putIntArray("paths", paths.toIntArray());
        tag.putByteArray("headrooms", headrooms.toByteArray());
        if (stop != null) tag.put("stop", stop.save());
        if (!sites.isEmpty()) tag.put("sites", sites);
        var c = RoadCompat.center(level);
        RoadData.PENDING.set(level.getChunk(RoadGame.chunkX(c), RoadGame.chunkZ(c)), tag);
    }

    public static void discardLegacy(ChunkAccess chunk) {
        // A finished chunk may already hold a player's work, so what was left to tidy in it stays as it is.
        if (RoadData.PENDING.has(chunk)) {
            RoadData.PENDING.remove(chunk);
            RoadGame.markUnsaved(chunk);
        }
    }

    public static boolean keepsLakeOff(WorldGenLevel region, BlockPos origin) {
        try {
            return RoadNetwork.keepsLakeOff(region, origin);
        } catch (RuntimeException | LinkageError e) {
            RoadLog.failed("Keeping a lake off the roads", e);
            return false;
        }
    }

    public static boolean keepsTreeOff(WorldGenLevel region, BlockPos origin) {
        try {
            return RoadNetwork.keepsTreeOff(region, origin);
        } catch (RuntimeException | LinkageError e) {
            RoadLog.failed("Keeping a tree off the roads", e);
            return false;
        }
    }

    public static boolean keepsBoulderOff(WorldGenLevel region, BlockPos origin) {
        try {
            return RoadNetwork.keepsBoulderOff(region, origin);
        } catch (RuntimeException | LinkageError e) {
            RoadLog.failed("Keeping a boulder off the roads", e);
            return false;
        }
    }

    public static void beforeLighting(ServerLevel level, ChunkAccess chunk) {
        if (!(chunk instanceof ProtoChunk) || chunk instanceof ImposterProtoChunk || RoadVersion.lit(chunk)) return;
        try {
            finish(level, chunk);
        } catch (RuntimeException | LinkageError e) {
            RoadLog.failed("Tidying the road in chunk " + RoadGame.chunkX(chunk.getPos()) + ", "
                    + RoadGame.chunkZ(chunk.getPos()), e);
            RoadData.PENDING.remove(chunk);
            RoadGame.markUnsaved(chunk);
        }
    }

    private static void finish(ServerLevel level, ChunkAccess chunk) {
        if (!RoadData.PENDING.has(chunk)) return;
        var data = RoadData.PENDING.get(chunk);
        var palette = RoadGame.compoundsOf(data, "palette").stream()
                .map(tag -> RoadApi.readBlock(level, (CompoundTag) tag)).toList();
        int[] rows = RoadGame.intsOf(data, "lanes");
        byte[] headrooms = RoadGame.bytesOf(data, "headrooms");
        ArrayList<BlockPos> canopy = null;
        for (int i = 0; i + 2 < rows.length; i += 3) {
            var floor = position(chunk, rows[i] < 0 ? ~rows[i] : rows[i]);
            restore(chunk, floor, palette.get(rows[i + 1]));
            int headroom = i / 3 < headrooms.length ? headrooms[i / 3] : rows[i] < 0 ? 4 : 6;
            // A neighbouring chunk can grow a tree after the road is built. Follow only a trunk cut by this
            // road so clearing never reaches through a tunnel roof.
            if (rows[i] >= 0) {
                var top = floor.above(headroom);
                trimGrowth(chunk, top);
            }
            for (int h = 1; h <= headroom; h++) {
                var goal = h == 1 && rows[i + 2] > 0 ? palette.get(rows[i + 2] - 1) : Blocks.AIR.defaultBlockState();
                var pos = floor.above(h);
                // Six blocks are inspected for late growth. A rider only needs three
                // clear blocks above the walking surface. Keep live branches higher up.
                if (rows[i] >= 0 && ForestClearance.aboveRider(h, rows[i + 2] > 0)) {
                    var state = chunk.getBlockState(pos);
                    if (state.is(BlockTags.LEAVES) || Trees.mushroom(state) && !state.is(Blocks.MUSHROOM_STEM))
                        continue;
                }
                restore(chunk, pos, goal);
            }
            if (rows[i] >= 0) {
                var leaf = floor.above(rows[i + 2] > 0 ? 5 : 4);
                if (leaf.getY() < RoadGame.maxY(chunk) && Trees.looseLeaf(chunk.getBlockState(leaf))) {
                    if (canopy == null) canopy = new ArrayList<>();
                    canopy.add(leaf);
                }
            }
        }
        // A neighbour in the next lane can still be holding a leaf up until its clearance is restored.
        if (canopy != null) {
            var visited = new java.util.HashSet<BlockPos>();
            int min = RoadGame.minY(chunk), max = RoadGame.maxY(chunk);
            for (var pos : canopy)
                Trees.trim(pos, visited,
                        p -> p.getY() >= min && p.getY() < max && (p.getX() >> 4) == (pos.getX() >> 4)
                                && (p.getZ() >> 4) == (pos.getZ() >> 4),
                        chunk::getBlockState, p -> false,
                        p -> RoadGame.setBlock(chunk, p, Blocks.AIR.defaultBlockState()));
        }
        // TFC's forest soil patches cross chunk borders. Match the undisturbed layer below the
        // original surface only after all neighbouring decorators have had their turn.
        int[] finishes = RoadGame.intsOf(data, "soilFinishes");
        for (int i = 0; i + 3 < finishes.length; i += 4) {
            var floor = position(chunk, finishes[i]);
            var placed = palette.get(finishes[i + 2]);
            var now = chunk.getBlockState(floor);
            String currentSoil = RoadMaterials.soil(now);
            if (now != placed && (currentSoil == null
                    || RoadMaterials.withSoil(placed, currentSoil).getBlock() != now.getBlock()))
                continue;
            int sampleY = finishes[i + 1];
            String soil = sampleY < RoadGame.minY(chunk) ? null
                    : RoadMaterials.soil(chunk.getBlockState(RoadCompat.atY(floor, sampleY)));
            boolean dark = "mollisol".equals(soil) || "andisol".equals(soil);
            var finish = RoadMaterials.withSoil(dark ? palette.get(finishes[i + 3]) : placed,
                    soil == null ? RoadVersion.DEFAULT_SOIL : soil);
            if (now != finish) RoadGame.setBlock(chunk, floor, finish);
        }
        int[] trails = RoadGame.intsOf(data, "trails");
        for (int i = 0; i + 1 < trails.length; i += 2) {
            var floor = position(chunk, trails[i]);
            // Ice and Fire can place a cottage or its own street from the next chunk. Only dress bare soil.
            if (!RoadBlocks.softVerge(chunk.getBlockState(floor))) continue;
            var bed = floor.below();
            if (!chunk.getBlockState(bed).isFaceSturdy(level, bed, Direction.UP)) continue;
            var cover = chunk.getBlockState(floor.above());
            var high = chunk.getBlockState(floor.above(2));
            if (RoadCompat.hasBlockEntity(cover) || RoadCompat.hasBlockEntity(high) || !cover.getFluidState().isEmpty()
                    || !high.isAir()
                    || !cover.isAir() && (!RoadBlocks.canClear(cover)
                            || !cover.getCollisionShape(level, floor.above()).isEmpty()))
                continue;
            if (!cover.isAir()) RoadGame.setBlock(chunk, floor.above(), Blocks.AIR.defaultBlockState());
            var tread = RoadMaterials.withSoil(palette.get(trails[i + 1]),
                    RoadMaterials.soil(chunk.getBlockState(floor)));
            RoadGame.setBlock(chunk, floor, tread);
        }
        if (data.contains("stop")) RoadsideStop.load(RoadGame.compoundOf(data, "stop")).finish(level, chunk);
        if (data.contains("sites")) RoadSites.finish(level, chunk, RoadGame.compoundsOf(data, "sites"));
        for (int key : RoadGame.intsOf(data, "paths")) {
            var floor = position(chunk, key);
            for (int h = 1; h <= 3; h++) {
                var pos = floor.above(h);
                var state = chunk.getBlockState(pos);
                if (Trees.looseLeaf(state)
                        || state.is(BlockTags.LOGS) && !Trees.dressed(state) && !RoadCompat.hasBlockEntity(state))
                    RoadGame.setBlock(chunk, pos, Blocks.AIR.defaultBlockState());
            }
        }
        for (int key : RoadGame.intsOf(data, "signArms")) {
            var board = position(chunk, key);
            for (int h = 0; h <= 1; h++) {
                var pos = board.above(h);
                if (chunk.getBlockState(pos).is(BlockTags.LEAVES))
                    RoadGame.setBlock(chunk, pos, Blocks.AIR.defaultBlockState());
            }
        }
        RoadData.PENDING.remove(chunk);
        RoadGame.markUnsaved(chunk);
    }

    private static void trimGrowth(ChunkAccess chunk, BlockPos top) {
        var base = chunk.getBlockState(top);
        if (base.isAir() || Trees.dressed(base) || RoadCompat.hasBlockEntity(base) || !RoadBlocks.canClear(base)
                || !base.getFluidState().isEmpty())
            return;
        boolean log = base.is(BlockTags.LOGS);
        if (!log && !RoadApi.plant(base)) return;
        if (log && (!chunk.getBlockState(top.below()).is(base.getBlock()) || !upright(base))) return;
        int length = 0;
        // Stop at a branch, a roof or the build limit. Leave a tall or ambiguous column intact.
        for (int h = 1; h <= 48; h++) {
            var pos = top.above(h);
            var state = chunk.getBlockState(pos);
            if (state.getBlock() != base.getBlock()) {
                if (!state.isAir() && !state.is(BlockTags.LEAVES)) return;
                break;
            }
            if (h == 48 || RoadCompat.hasBlockEntity(state) || log && !upright(state)
                    || !state.getFluidState().isEmpty() || !RoadBlocks.canClear(state))
                return;
            length = h;
        }
        for (int h = 1; h <= length; h++)
            RoadGame.setBlock(chunk, top.above(h), Blocks.AIR.defaultBlockState());
    }

    private static boolean upright(BlockState state) {
        var axis = net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS;
        return state.hasProperty(axis) && state.getValue(axis) == Direction.Axis.Y;
    }

    private static void restore(ChunkAccess chunk, BlockPos pos, BlockState goal) {
        var now = chunk.getBlockState(pos);
        if (now != goal && !RoadCompat.hasBlockEntity(now) && !Trees.dressed(now)
                && (RoadBlocks.canClear(now) || RoadBlocks.naturalGround(now)
                        || now.getBlock() instanceof LiquidBlock && RoadBlocks.water(now))) {
            RoadGame.setBlock(chunk, pos, goal);
        }
    }
}
