package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.*; // 1.16.5 defines Holder and TagKey here.
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.bridge.MiniBridge;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.network.GroundSurvey;
import dev.fourwinds.roads.network.Places;
import dev.fourwinds.roads.network.RegionBiomes;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.network.VillageAccess;
import dev.fourwinds.roads.roadside.Trees;
import dev.fourwinds.roads.roadside.WildFruit;
import dev.fourwinds.roads.route.Ravines;
import dev.fourwinds.roads.route.RouteSurvey;
import dev.fourwinds.roads.terrain.Column;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.*;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluid;
import static dev.fourwinds.roads.RoadLayout.*;

public final class RoadTerrain {
    private static final TagKey<Biome> SHORE = TagKey.create(RoadApi.BIOME, FourWinds.id("tidal_shore"));
    private static final TagKey<Fluid> SALT = TagKey.create(RoadApi.FLUID, RoadGame.id("tfc", "salt_water"));
    private static final ResourceKey<Biome> TIDAL_FLATS = ResourceKey.create(RoadApi.BIOME,
            RoadGame.id("tfc", "tidal_flats"));
    private static final RoadColumn VOID = new RoadColumn(-1000, Blocks.AIR.defaultBlockState(), false, false);
    static final int TUNNEL_HEIGHT = 6;
    private static final int RIDER = 3;

    public record RoadColumn(int y, BlockState state, boolean water, boolean sea) {
        public boolean valid() { return this != VOID; }

        // Only a road below standing water needs a roof and walls. A cutting, however deep, is open to the sky,
        // so no lip of turf is left hanging over it.
        boolean needsTunnel(int grade) { return water && y > grade; }
    }

    public final WorldGenRegion level;
    public final RoadNetwork network;
    public final RoadMaterials materials;
    public final RoadClearance clearance = new RoadClearance();
    public final Trees.Canopy canopy = new Trees.Canopy();
    public final RoadFinish finish = new RoadFinish(this);
    private final RegionBiomes shoreBiomes;
    private final Long2ObjectOpenHashMap<RoadColumn> samples = new Long2ObjectOpenHashMap<>();
    private final Map<Long, Boolean> coast = new HashMap<>();
    private final Map<Long, Boolean> tidePools = new HashMap<>();
    private final GroundSurvey groundSurvey;

    private record ProtectedPiece(BoundingBox box, boolean street, boolean pixies) {}

    private final Map<Long, List<ProtectedPiece>> structuresByChunk = new HashMap<>();

    public RoadTerrain(WorldGenRegion level, RoadNetwork network) {
        this.level = level;
        this.network = network;
        groundSurvey = network.ground;
        materials = RoadMaterials.forChunk(level);
        shoreBiomes = new RegionBiomes(level);
    }

    public RouteSurvey survey(Route route) { return network.survey(route); }

    public RouteCharacter character(Route route) { return RouteCharacter.of(network, route); }

    public int surveyed(Point p) { return groundSurvey.surface(p.x(), p.z()); }

    /**
     * A mod can carve a waterfall here after decoration.
     * Leave the footprint clear even if the route planner couldn't avoid it.
     */
    public boolean falls(Point p) {
        var forms = network.places.landforms;
        return forms != null && forms.blocks(p.x(), p.z(), false);
    }

    /** The tested box is smaller than a waterfall footprint. */
    public boolean falls(Point a, Point b) {
        return network.places.landforms != null
                && (falls(a) || falls(b) || falls(new Point(a.x(), b.z())) || falls(new Point(b.x(), a.z())));
    }

    public String quarry(Point p) { return groundSurvey.quarry(p.x(), p.z()); }

    public BridgeBay ravine(Route route, int t) {
        var rows = ravines.computeIfAbsent(route, r -> new HashMap<>());
        var known = rows.get(t);
        if (known != null) return known.orElse(null);
        var bay = Ravines.find(this, route, t);
        // The bridge itself changes the blocks the bay was found by, so all its rows are settled at once.
        if (bay != null && !bay.endless())
            for (int row = bay.left() + 1; row < bay.right(); row++)
                rows.putIfAbsent(row, java.util.Optional.of(bay));
        rows.put(t, java.util.Optional.ofNullable(bay));
        return bay;
    }

    private final Map<Route, Map<Integer, java.util.Optional<BridgeBay>>> ravines = new java.util.IdentityHashMap<>();

    public MiniBridge mini(Route route, int t) {
        return minis.computeIfAbsent(route, r -> new HashMap<>())
                .computeIfAbsent(t, k -> MiniBridge.find(this, route, k)).orElse(null);
    }

    private final Map<Route, Map<Integer, java.util.Optional<MiniBridge>>> minis = new java.util.IdentityHashMap<>();

    int grade(Route route, Point p) { return survey(route).grade(route.along(p)); }

    /** True for a point in the chunk being decorated or one next to it. Blocks further away must not be read. */
    public boolean atHand(Point p) {
        var chunk = RoadCompat.center(level);
        return Math.abs((p.x() >> 4) - RoadGame.chunkX(chunk)) <= 1
                && Math.abs((p.z() >> 4) - RoadGame.chunkZ(chunk)) <= 1;
    }

    public boolean owns(Point p) {
        var chunk = RoadCompat.center(level);
        return (p.x() >> 4) == RoadGame.chunkX(chunk) && (p.z() >> 4) == RoadGame.chunkZ(chunk);
    }

    public boolean onRoad(Route route, Point p, int margin) {
        int t = route.along(p);
        return route.contains(t) && finish.depth(route, t, survey(route).offset(p)) >= -margin;
    }

    private List<ProtectedPiece> protection(Point p) {
        var chunk = new ChunkPos(p.x() >> 4, p.z() >> 4);
        return structuresByChunk.computeIfAbsent(RoadGame.chunkKey(chunk), key -> {
            var structures = RoadApi.registry(level.registryAccess(), RoadApi.STRUCTURE);
            return VillageAccess.inChunk(level, chunk).stream()
                    .flatMap(start -> {
                        var holder = RoadApi.holder(structures,
                                RoadApi.key(structures, VillageAccess.type(start)).orElseThrow());
                        boolean village = holder.is(VillageAccess.DESTINATIONS);
                        boolean pixies = Places.PIXIES.equals(structures.getKey(VillageAccess.type(start)));
                        return start.getPieces().stream().map(piece -> new ProtectedPiece(RoadCompat.box(piece),
                                village && RoadCompat.street(piece), pixies));
                    })
                    .filter(piece -> piece.box.intersects(chunk.getMinBlockX(), chunk.getMinBlockZ(),
                            chunk.getMaxBlockX(), chunk.getMaxBlockZ()))
                    .toList();
        });
    }

    public RoadColumn column(Point p) {
        long key = Column.key(p.x(), p.z());
        RoadColumn known = samples.get(key);
        if (known != null) return known;
        var pos = new BlockPos.MutableBlockPos(p.x(), 0, p.z());
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, p.x(), p.z()) - 1;
        RoadColumn found = VOID;
        for (int y = top; y >= RoadGame.minY(level); y--) {
            pos.setY(y);
            BlockState state = level.getBlockState(pos);
            boolean ice = state.is(RoadBlocks.ICE);
            boolean water = RoadBlocks.water(state) || ice && waterUnderIce(pos);
            if (water || ice || RoadBlocks.naturalGround(state) || state.is(RoadCompat.DIRT_PATH)) {
                int tide = level.getSeaLevel() - 1;
                // TFC tide pools can expose isolated boulders in otherwise submerged columns.
                boolean shoal = !water && y >= tide && y <= tide + 1 && unstableTidalShelf(p, tide);
                found = new RoadColumn(y, state, water, shoal || water && marine(pos, state));
                break;
            }
            if (!RoadBlocks.canClear(state) && !wildFruit(p, pos, state)) break;
        }
        samples.put(key, found);
        return found;
    }

    // TFC generates wild fruit with a block entity. Never add the whole block type to roadside_growth.
    // Only the decorating chunk may inspect the fruit, and only outside protected structures.
    private boolean wildFruit(Point p, BlockPos pos, BlockState state) {
        if (materials.usesLanterns() || !RoadCompat.hasBlockEntity(state) || !owns(p)) return false;
        String id = RoadApi.blockId(state.getBlock()).toString();
        if (!WildFruit.fruit(id) || protectedAt(p, pos.getY(), pos.getY(), false)) return false;
        var entity = level.getBlockEntity(pos.immutable());
        return entity != null && WildFruit.matches(id, RoadVersion.saveEntity(entity, level));
    }

    private boolean waterUnderIce(BlockPos surface) {
        var probe = surface.mutable();
        while (probe.getY() > RoadGame.minY(level)) {
            var below = level.getBlockState(probe.move(Direction.DOWN));
            if (RoadBlocks.water(below)) return true;
            if (!below.is(RoadBlocks.ICE)) return false;
        }
        return false;
    }

    private int seabed(Point p) {
        var world = level.getLevel();
        return RoadGame.baseHeight(world, p.x(), p.z(), Heightmap.Types.OCEAN_FLOOR_WG) - 1;
    }

    private boolean unstableTidalShelf(Point p, int water) {
        if (materials.usesLanterns()) return false;
        int cx = p.x() >> 4, cz = p.z() >> 4;
        // A TFC tide pool extends seven blocks from its origin, even across a biome or chunk edge.
        boolean tidal = tidePools.computeIfAbsent(RoadGame.chunkKey(cx, cz), ignored -> {
            var chunks = level.getLevel().getChunkSource();
            for (int x = cx * 4 - 2; x <= cx * 4 + 5; x++)
                for (int z = cz * 4 - 2; z <= cz * 4 + 5; z++) {
                    if (RoadGame.biome(chunks, x, water >> 2, z).is(TIDAL_FLATS)) return true;
                }
            return false;
        });
        return tidal && seabed(p) < water - 1;
    }

    private boolean marine(BlockPos pos, BlockState water) {
        var biome = shoreBiomes.at(pos);
        if (biome.is(RoadBlocks.SEA)) return true;
        if (!biome.is(SHORE) && !water.getFluidState().is(SALT)) return false;
        int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
        return coast.computeIfAbsent(RoadGame.chunkKey(cx, cz), key -> nearOpenWater(cx, cz));
    }

    private boolean nearOpenWater(int cx, int cz) {
        int x = cx * 16 + 8, z = cz * 16 + 8;
        for (Direction face : Direction.Plane.HORIZONTAL) {
            if (seaLevelBiome(x + face.getStepX() * 40, z + face.getStepZ() * 40).is(RoadBlocks.SEA)) return true;
        }
        return false;
    }

    private Holder<Biome> seaLevelBiome(int x, int z) {
        var chunks = level.getLevel().getChunkSource();
        return RoadGame.biome(chunks, x >> 2, level.getSeaLevel() >> 2, z >> 2);
    }

    public boolean protectedAt(Point p, int bottom, int top, boolean villageApproach) {
        return protectedAt(p, bottom, top, villageApproach, false);
    }

    /**
     * Treat village planks over water as a crossing for the bridge above. Rejecting each plank as a building
     * would leave isolated piers and gaps in the deck.
     */
    RoadColumn plankStreet(Point p, int deck) {
        if (!BridgeLook.on()) return null;
        for (var piece : protection(p)) {
            if (!piece.street || !piece.box.intersects(p.x(), p.z(), p.x(), p.z())) continue;
            for (int y = deck - 2; y >= Math.max(deck - 8, RoadGame.minY(level)); y--) {
                var state = level.getBlockState(new BlockPos(p.x(), y, p.z()));
                if (state.is(BlockTags.PLANKS)) return new RoadColumn(y, state, true, false);
                if (!RoadBlocks.canClear(state) && !state.isAir()) return null;
            }
        }
        return null;
    }

    boolean openStreetVerge(Point p, RoadColumn ground, int deck) {
        if (protection(p).isEmpty()) return false;
        if (ground.water()) return true;
        if (BridgeLook.on() && deck - ground.y() >= 3 && ground.state().is(RoadCompat.DIRT_PATH)) return true;
        if (deck - ground.y() < 3 || !ground.state().is(RoadBlocks.SOIL) && !ground.state().is(Blocks.GRAVEL)
                && !(BridgeLook.on() && RoadBlocks.naturalGround(ground.state())))
            return false;
        // Street template boxes include stream banks and standing trees. Recognise an actual crown
        // before treating any vertical logs as vegetation in the right of way.
        boolean logs = false, leaves = false;
        var pos = new BlockPos.MutableBlockPos(p.x(), ground.y(), p.z());
        for (int y = ground.y() + 1; y <= Math.min(RoadGame.maxY(level) - 1,
                Math.max(deck + 6, ground.y() + 15)); y++) {
            var block = level.getBlockState(RoadCompat.atY(pos, y));
            if (!RoadBlocks.canClear(block) || RoadCompat.hasBlockEntity(block)) return false;
            logs |= block.is(BlockTags.LOGS);
            leaves |= block.is(BlockTags.LEAVES);
        }
        return !logs || leaves;
    }

    public boolean protectedAt(Point p, int bottom, int top, boolean villageApproach, boolean clearOfStreet) {
        for (ProtectedPiece piece : protection(p)) {
            if ((villageApproach || clearOfStreet) && piece.street || villageApproach && piece.pixies) continue;
            BoundingBox box = piece.box;
            if (RoadCompat.maxY(box) >= bottom && RoadCompat.minY(box) <= top
                    && box.intersects(p.x(), p.z(), p.x(), p.z()))
                return true;
        }
        return false;
    }

    public boolean crossesAboveStreet(Point p, int bottom, int deck) {
        boolean street = false;
        for (ProtectedPiece piece : protection(p)) {
            var box = piece.box;
            if (!box.intersects(p.x(), p.z(), p.x(), p.z()) || RoadCompat.maxY(box) < bottom
                    || RoadCompat.minY(box) > deck + 6)
                continue;
            if (!piece.street || deck < RoadCompat.maxY(box) + 5) return false;
            street = true;
        }
        return street;
    }

    public boolean clear(Point p, int surface, int natural) {
        return clear(p, surface, natural, column(p).needsTunnel(surface) ? TUNNEL_HEIGHT : 0);
    }

    public boolean clear(Point p, int surface, int natural, int headroom) {
        var pos = new BlockPos.MutableBlockPos(p.x(), surface, p.z());
        boolean tunnel = headroom > 0;
        // Clear enough room for a rider, keeping higher branches in place.
        int top = tunnel ? surface + headroom : Math.max(natural, surface + RIDER);
        while (!tunnel && top < RoadGame.maxY(level) - 1) {
            BlockState above = level.getBlockState(RoadCompat.atY(pos, top + 1));
            // In a deep cut the fruit can be just above the last layer we remove.
            if (above.isAir() || above.is(BlockTags.LEAVES)
                    || top > natural && Trees.woody(above) && !Trees.woody(level.getBlockState(pos.below()))
                    || !RoadBlocks.canClear(above) && !wildFruit(p, pos, above))
                break;
            top++;
        }
        for (int y = surface + 1; y <= top; y++) {
            BlockState s = level.getBlockState(RoadCompat.atY(pos, y));
            if (!RoadBlocks.canClear(s) && !RoadBlocks.naturalGround(s) && !RoadBlocks.water(s) && !s.is(RoadBlocks.ICE)
                    && !(tunnel && s.getFluidState().is(FluidTags.LAVA)) && !wildFruit(p, pos, s))
                return false;
        }
        // A spring can sit in a hollow immediately above a road under water. Preserve the streambed when
        // the last solid course is excavated, before flowing water receives its first tick.
        var roof = new BlockPos(p.x(), top + 1, p.z());
        boolean springBed = tunnel && RoadBlocks.naturalGround(level.getBlockState(roof.below()))
                && level.isEmptyBlock(roof)
                && springAtCrown(roof) && !protectedAt(p, top + 1, top + 1, false);
        for (int y = surface + 1; y <= top; y++) {
            var state = level.getBlockState(RoadCompat.atY(pos, y));
            if (Trees.woody(state)) Trees.fell(this, pos.immutable());
            if (state.is(BlockTags.LEAVES)) canopy.cut(pos);
            if (!level.getBlockState(pos).isAir()) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
        if (springBed) put(p, top + 1, Blocks.STONE_BRICKS);
        return true;
    }

    // The feature may change the chunk being decorated and its eight neighbours.
    public boolean reachable(BlockPos at) {
        var center = RoadCompat.center(level);
        return Math.abs((at.getX() >> 4) - RoadGame.chunkX(center)) <= 1
                && Math.abs((at.getZ() >> 4) - RoadGame.chunkZ(center)) <= 1
                && at.getY() >= RoadGame.minY(level) && at.getY() < RoadGame.maxY(level);
    }

    private boolean springAtCrown(BlockPos roof) {
        var probe = new BlockPos.MutableBlockPos();
        for (int dx = -4; dx <= 4; dx++)
            for (int dz = -4; dz <= 4; dz++)
                for (int dy = -1; dy <= 3; dy++) {
                    var fluid = level.getFluidState(probe.set(roof.getX() + dx, roof.getY() + dy, roof.getZ() + dz));
                    if (fluid.is(RoadBlocks.WATER) && fluid.isSource()) return true;
                }
        return false;
    }

    void sealRoof(Point p, int y) {
        var pos = new BlockPos(p.x(), y, p.z());
        var state = level.getBlockState(pos);
        if (state.isAir()) {
            // The road can open into a larger natural cavern. Only pack a joint that meets its roof.
            int join = 1;
            while (join <= 2 && level.getBlockState(pos.above(join)).isAir())
                join++;
            if (join > 2) return;
            lineOpening(p, y, y + join - 1);
            return;
        }
        if (!RoadCompat.hasBlockEntity(state) && !protectedAt(p, y, y, false)
                && (state.getBlock() instanceof FallingBlock
                        || !state.getFluidState().isEmpty() || state.is(BlockTags.SAND)
                        || RoadApi.blockId(state.getBlock()).getPath().startsWith("rock/gravel/")))
            put(p, y, Blocks.COBBLESTONE);
        else
            lineOpening(p, y, y);
    }

    void sealSide(Point p, int low, int high) {
        // Water needs a retaining face. A dry joint at a neighbouring arch stays open.
        for (int y = low; y <= high; y++)
            if (!level.getFluidState(new BlockPos(p.x(), y, p.z())).isEmpty()) lineOpening(p, y, y);
    }

    void lineOpening(Point p, int low, int high) {
        if (protectedAt(p, low, high, false)) return;
        var pos = new BlockPos.MutableBlockPos(p.x(), low, p.z());
        for (int y = low; y <= high; y++) {
            var state = level.getBlockState(RoadCompat.atY(pos, y));
            if (!RoadCompat.hasBlockEntity(state)
                    && (state.isAir() || RoadApi.replaceable(state) || state.is(RoadBlocks.ICE)
                            || !state.getFluidState().isEmpty() && !state.isCollisionShapeFullBlock(level, pos))) {
                put(p, y, Blocks.STONE_BRICKS);
            }
        }
    }

    void faceBank(Point p, int low, int high) { faceBank(p, low, high, Blocks.COBBLESTONE); }

    void faceBank(Point p, int low, int high, Block stone) {
        if (protectedAt(p, low, high, false)) return;
        var pos = new BlockPos.MutableBlockPos(p.x(), low, p.z());
        for (int y = low; y <= high; y++) {
            var state = level.getBlockState(RoadCompat.atY(pos, y));
            if (RoadBlocks.looseBank(state) && !RoadCompat.hasBlockEntity(state)
                    && RoadApi.solid(level.getBlockState(pos.above())))
                put(p, y, stone);
        }
    }

    private static final int DEEP_WATER = 6;

    void foundation(Point p, RoadColumn ground, int deck, Block stone, boolean countryTrack) {
        var pos = new BlockPos.MutableBlockPos(p.x(), ground.y(), p.z());
        int bottom = ground.y();
        // A fill can bury the stem without ever hitting it in the clearance above.
        // Only do this for an actual foundation, never in the open space under a bridge.
        if (deck > bottom && !ground.water()) {
            var base = pos.above();
            if (Trees.woody(level.getBlockState(base))) Trees.fell(this, base);
        }
        // Use the local soil for a low bank. High fills and rocky ground need a stone core.
        if (countryTrack && bottom < deck && !ground.water() && deck - bottom <= 8
                && RoadBlocks.softVerge(ground.state())) {
            var earth = level.getBlockState(RoadCompat.atY(pos, bottom - 1));
            if (earth.is(RoadBlocks.GROUND) && !RoadCompat.hasBlockEntity(earth) && earth.getFluidState().isEmpty()
                    && !(earth.getBlock() instanceof FallingBlock) && earth.isFaceSturdy(level, pos, Direction.UP)) {
                for (int y = bottom; y < deck; y++)
                    if (!RoadCompat.hasBlockEntity(level.getBlockState(RoadCompat.atY(pos, y))))
                        level.setBlock(pos, earth, 2);
                return;
            }
        }
        if (ground.water()) {
            while (bottom > RoadGame.minY(level) && bottom > ground.y() - 18) {
                var state = level.getBlockState(RoadCompat.atY(pos, bottom - 1));
                if (RoadCompat.hasBlockEntity(state) || !RoadBlocks.water(state)
                        || !(RoadApi.liquid(state) || RoadApi.replaceable(state))
                        || protectedAt(p, bottom - 1, bottom - 1, false))
                    break;
                bottom--;
            }
            // Stop after two courses over a flooded ravine. Extending to the bed would dam the channel.
            if (BridgeLook.on() && ground.y() - bottom > DEEP_WATER) bottom = ground.y() - 1;
        }
        for (int y = bottom; y < deck; y++)
            if (!RoadCompat.hasBlockEntity(level.getBlockState(RoadCompat.atY(pos, y)))) put(p, y, stone);
    }

    void blendShoulder(Point p, RoadColumn ground, int target) {
        // Finish the toe at the waterline when there is no room for another course of soil.
        if (target > ground.y() + 1) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                int adjacent = surveyed(new Point(p.x() + side.getStepX(), p.z() + side.getStepZ()));
                if (Column.wet(adjacent)) target = Math.min(target, Math.max(ground.y(), Column.top(adjacent) + 1));
            }
            if (target == ground.y()) return;
        }
        var pos = new BlockPos.MutableBlockPos(p.x(), ground.y(), p.z());
        boolean openLip = false;
        if (target < ground.y()) {
            // A daylight cut can uncover a cave roof. Seat the turf on rock or expose the hollow.
            // Keeping the old cap here would isolate a pillar once the adjoining banks have been graded.
            int planned = target;
            while (target >= planned - 2) {
                var bed = new BlockPos(p.x(), target - 1, p.z());
                var state = level.getBlockState(bed);
                if (state.isFaceSturdy(level, bed, Direction.UP) && !RoadBlocks.caveSpike(state)) break;
                target--;
            }
            if (target < planned - 2) {
                openLip = true;
                target = planned;
            }
        }
        BlockState cap = level.getBlockState(pos);
        if (cap != ground.state() || RoadCompat.hasBlockEntity(cap)) return;
        BlockState subsoil = level.getBlockState(RoadCompat.atY(pos, ground.y() - 1));
        if (!subsoil.is(RoadBlocks.GROUND) || RoadCompat.hasBlockEntity(subsoil))
            subsoil = materials.state(Blocks.COARSE_DIRT.defaultBlockState());
        BlockState cover = level.getBlockState(RoadCompat.atY(pos, ground.y() + 1));
        if (openLip && cover.is(BlockTags.LOGS)
                || protectedAt(p, Math.min(target, ground.y()) - (openLip ? 4 : 1), Math.max(target, ground.y()) + 1,
                        false))
            return;
        boolean extendTrunk = cover.is(BlockTags.LOGS) && target < ground.y() && target >= ground.y() - 4;
        int bottom = Math.min(ground.y(), target), top = Math.max(ground.y(), target);
        for (int y = bottom; y <= top + 1; y++) {
            var state = level.getBlockState(RoadCompat.atY(pos, y));
            if (extendTrunk && y == ground.y() + 1) continue;
            if (RoadCompat.hasBlockEntity(state) || Trees.woody(state) || !state.getFluidState().isEmpty()
                    || (!RoadBlocks.naturalGround(state) && !RoadBlocks.canClear(state)
                            && !(target < ground.y() && RoadBlocks.caveSpike(state))))
                return;
        }
        if (!extendTrunk && Trees.woody(level.getBlockState(RoadCompat.atY(pos, ground.y() + 2)))) return;
        if (!extendTrunk && !cover.isAir() && !cover.is(BlockTags.LEAVES)) {
            // Remove the upper half of a tall plant when lowering its turf.
            for (int y = ground.y() + 1; y <= ground.y() + 4; y++) {
                var above = level.getBlockState(RoadCompat.atY(pos, y));
                if (above.isAir() || above.is(BlockTags.LEAVES) || RoadCompat.hasBlockEntity(above)
                        || !RoadBlocks.canClear(above))
                    break;
                if (Trees.woody(above)) {
                    Trees.fell(this, pos.immutable());
                    break;
                }
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
        }
        for (int y = bottom; y <= top; y++) {
            BlockState next = openLip ? Blocks.AIR.defaultBlockState()
                    : y == target ? cap : y < target ? subsoil : extendTrunk ? cover : Blocks.AIR.defaultBlockState();
            level.setBlock(RoadCompat.atY(pos, y), next, 2);
        }
        if (openLip) {
            for (int y = target - 1; y >= target - 4; y--) {
                var spike = RoadCompat.atY(pos, y);
                if (!RoadBlocks.caveSpike(level.getBlockState(spike))) break;
                level.setBlock(spike, Blocks.AIR.defaultBlockState(), 2);
            }
            return;
        }
        if ((RoadBlocks.tfc(cover, "groundcover/") || cover.is(RoadVersion.SHORT_GRASS) || cover.is(Blocks.FERN)
                || cover.is(BlockTags.SMALL_FLOWERS))
                && level.isEmptyBlock(RoadCompat.atY(pos, target + 1)) && cover.canSurvive(level, pos)) {
            level.setBlock(pos, cover, 2);
        }
    }

    void bed(Point p, int deck, int along) {
        var pos = new BlockPos.MutableBlockPos(p.x(), deck - 1, p.z());
        if (level.getBlockState(pos).isFaceSturdy(level, pos, Direction.UP)) return;
        int start = along - Math.floorMod(along, 8);
        var bay = new BridgeBay(start, start + 8);
        int depth = bay.masonryPier(along) ? deck - RoadGame.minY(level) : Math.max(2, bay.soffit(along));
        for (int d = 1; d <= depth; d++) {
            var old = level.getBlockState(RoadCompat.atY(pos, deck - d));
            if (RoadCompat.hasBlockEntity(old) || old.isFaceSturdy(level, pos, Direction.UP)
                    || protectedAt(p, deck - d, deck - d, false))
                break;
            put(p, deck - d, Blocks.COBBLESTONE.defaultBlockState(), materials.construction("andesite"));
        }
    }

    private RoadSwaps swaps;

    public RoadSwaps swaps() {
        if (swaps == null) {
            var c = RoadCompat.center(level);
            int x = RoadCompat.midX(c), z = RoadCompat.midZ(c);
            swaps = RoadSwaps.of(RoadConfig.ROAD_PATTERN.near(x, z, 7));
        }
        return swaps;
    }

    public void decorate(BlockPos pos, BlockState state) {
        if (level.setBlock(pos, state, 2) && state.is(Blocks.BARREL))
            level.getChunk(pos).setBlockEntityNbt(RoadMaterials.barrelTag(pos, level.getSeed()));
    }

    public void put(Point p, int y, Block block) { put(p, y, block.defaultBlockState()); }

    public void put(Point p, int y, BlockState state) {
        put(p, y, state, materials);
    }

    public void put(Point p, int y, BlockState state, RoadMaterials palette) {
        level.setBlock(new BlockPos(p.x(), y, p.z()), palette.state(state), 2);
    }
}
