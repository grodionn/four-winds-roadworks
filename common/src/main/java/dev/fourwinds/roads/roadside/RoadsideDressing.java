package dev.fourwinds.roads.roadside;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.gen.RouteCharacter;
import dev.fourwinds.roads.network.RegionBiomes;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteImportance;
import dev.fourwinds.roads.route.RouteSurvey;
import dev.fourwinds.roads.structure.RoadSites;
import dev.fourwinds.roads.structure.RoadsideStop;
import dev.fourwinds.roads.structure.Waysides;
import dev.fourwinds.roads.terrain.Column;
import dev.fourwinds.roads.travel.Signpost;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MushroomBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.levelgen.Heightmap;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Plan whole roadside features from the route and the original terrain. Reserve space in a fixed order so a
 * tree, sign or pile of logs never depends on which neighbouring chunk generated first.
 */
public final class RoadsideDressing {
    /** A null palette leaves the block unchanged. Crown leaves yield to existing foliage. */
    record Part(Point p, int y, BlockState state, RoadMaterials palette, boolean crown) {}

    record Foot(Point p, int ground, boolean soil, boolean approach) {}

    private record Sign(Point p, int y, List<Component> front, List<Component> back) {}

    private record Piece(List<Part> parts, List<Foot> feet, Sign sign, boolean loose) {}

    private record Plant(Point p, int grade, BlockState state, int height) {}

    record Timber(Block log, Block slab, Block stairs, Block fence, Block sign) {}

    private static final int POLE = 12, CAIRN = 45, AVENUE = 7, LAMP = 5;
    private final RoadsideFurniture furniture;
    private final RoadTerrain terrain;
    private final long seed;
    private final boolean tfc;
    private final RoadsideDecor decor;
    private final RoadsideEdge edge;
    private final List<int[]> grounds;
    private final List<Signpost> signs;
    private final List<Piece> pieces = new ArrayList<>();
    private final List<Plant> plants = new ArrayList<>();
    private final Set<Point> claimed = new HashSet<>();
    private final Map<Long, RoadsideFlora> floras = new HashMap<>();

    RoadsideDressing(RoadsideFurniture furniture, List<Signpost> signs, List<Waysides.Plot> waysides) {
        this.furniture = furniture;
        this.terrain = furniture.terrain;
        this.seed = furniture.seed;
        this.signs = signs;
        tfc = !terrain.materials.usesLanterns();
        decor = !tfc && BridgeLook.on() ? new RoadsideDecor(this, furniture) : null;
        edge = decor == null ? null : new RoadsideEdge(this, furniture);
        grounds = new ArrayList<>(decor == null ? List.of() : RoadSites.grounds(terrain, furniture.routes()));
        for (var plot : waysides) {
            grounds.add(plot.land());
            // The footpaths stay open, with a block to spare on either side.
            for (var step : plot.path())
                if (furniture.near(step.p(), 2))
                    grounds.add(new int[]{step.p().x() - 1, step.p().z() - 1, step.p().x() + 1, step.p().z() + 1});
        }
    }

    void plan(Route route, int from, int to) {
        var look = terrain.character(route);
        int stone = boundaryStone(route, look, from, to);
        markers(route, look, from, to, stone);
        avenue(route, look, from, to);
        woods(route, look, from, to);
        if (decor != null) {
            decor.plan(route, look, from, to);
            edge.plan(route, look, from, to);
        } else
            fields(route, look, from, to);
        dressVerge(route, from, to);
        // Keep these rolls separate so enabling verge detail doesn't move larger features.
        lights(route, look, from, to);
    }

    long salt(Route route, long kind) {
        return seed ^ (route.route() * 0x9e3779b97f4a7c15L) ^ (route.eastWest() ? 0x51afd7edL : 0x2f9a1b3dL)
                ^ (kind * 0xc2b2ae3d27d4eb4fL);
    }

    private boolean owns(Point p) { return terrain.owns(p); }

    // An avenue uses one setting for the last 120 rows before the village.
    private static final int AVENUE_BOX = 120;

    // Include the 16-block margin when reading settings. Some features reach into the next chunk.
    private <T> T here(RoadConfig.Key<T> key) {
        if (!key.varies()) return key.get();
        var chunk = RoadCompat.center(terrain.level);
        int x = RoadCompat.midX(chunk), z = RoadCompat.midZ(chunk);
        return key.at(x - 24, z - 24, x + 24, z + 24);
    }

    boolean built(Point p) {
        for (int[] b : grounds)
            if (p.x() >= b[0] && p.z() >= b[1] && p.x() <= b[2] && p.z() <= b[3]) return true;
        return false;
    }

    boolean free(Point p) { return !built(p) && !claimed.contains(p) && !furniture.boundaryAt(p); }

    void claim(Point p, boolean around) {
        claimed.add(p);
        if (around)
            for (Direction d : Direction.Plane.HORIZONTAL)
                claimed.add(new Point(p.x() + d.getStepX(), p.z() + d.getStepZ()));
    }

    boolean nearSign(Point p, int distance) {
        for (var sign : signs)
            if (sign.p().gridStepsTo(p) <= distance) return true;
        return false;
    }

    private boolean nearStation(Route route, int t, int rows) {
        for (int station : RoadsideStop.stations(seed, terrain.network.tfc, route, t))
            if (Math.abs(t - station) <= rows) return true;
        return false;
    }

    private boolean raised(Route route, int t, int rows) {
        var lane = terrain.survey(route);
        for (int d = -rows; d <= rows; d++)
            if (lane.raised(t + d)) return true;
        return false;
    }

    public static int toVillage(RouteCharacter look, int t) {
        var road = look.road();
        int s = look.alongRoad(t), best = Integer.MAX_VALUE;
        if (road.head().kind() == Route.End.VILLAGE) best = s;
        if (road.tail().kind() == Route.End.VILLAGE) best = Math.min(best, road.length() - 1 - s);
        return best;
    }

    // 0 for the village at the head of the road, 1 for the one at its tail.
    private static int villageEnd(RouteCharacter look, int t) {
        var road = look.road();
        if (road.head().kind() != Route.End.VILLAGE) return 1;
        if (road.tail().kind() != Route.End.VILLAGE) return 0;
        int s = look.alongRoad(t);
        return s <= road.length() - 1 - s ? 0 : 1;
    }

    // Only query biomes inside this chunk. Terrain surveys can extend beyond the biome data available here.
    RoadsideFlora flora(Point p, int y) {
        if (!owns(p)) return RoadsideFlora.OTHER;
        long key = Column.key(p.x() >> 2, p.z() >> 2);
        var known = floras.get(key);
        if (known == null) {
            known = RoadsideFlora.of(RegionBiomes.sample(terrain.level, p.x(), y, p.z()));
            floras.put(key, known);
        }
        return known;
    }

    private boolean earth(Point p) {
        var ground = terrain.column(p);
        return ground.valid() && !ground.water() && !ground.sea() && RoadBlocks.softVerge(ground.state())
                && !ground.state().is(BlockTags.SAND);
    }

    private Point verge(Route route, int t, int side, int k) {
        return terrain.survey(route).point(t, terrain.finish.laneEdge(route, t, side) + k * side);
    }

    // Choose one marker from the plan for each region boundary.
    // Chunks on either side must agree on its position.
    private int boundaryStone(Route route, RouteCharacter look, int from, int to) {
        if (look.importance() != RouteImportance.MAIN && look.importance() != RouteImportance.ORDINARY)
            return Integer.MIN_VALUE;
        int border = Integer.MIN_VALUE;
        for (int t = from - 8; t <= to + 8 && border == Integer.MIN_VALUE; t++)
            if (look.regionBorder(t)) border = t;
        if (border == Integer.MIN_VALUE) return border;
        var lane = terrain.survey(route);
        long salt = salt(route, 0xb0d);
        int first = roll(salt, border, 0, 2) == 0 ? -1 : 1;
        for (int d : new int[]{0, 1, -1, 2, -2, 3, -3, 4, -4}) {
            int t = border + d;
            if (!route.contains(t) || route.fromStop(t) <= 12 || raised(route, t, 2) || furniture.mileRow(route, t))
                continue;
            for (int side : new int[]{first, -first}) {
                int across = terrain.finish.edge(route, t, side) + side;
                if (across == furniture.boundaryColumn(route, t, side)) continue;
                Point p = lane.point(t, across);
                Integer ground = furniture.level(p, furniture.grade(route, t));
                if (ground == null || furniture.crowded(route, p)) continue;
                if (owns(p) && free(p)) {
                    var stone = terrain.materials.construction(terrain.quarry(p));
                    add(List.of(new Part(p, ground + 1, Blocks.CHISELED_STONE_BRICKS.defaultBlockState(), stone, false),
                            new Part(p, ground + 2, Blocks.STONE_BRICK_SLAB.defaultBlockState(), stone, false)),
                            List.of(new Foot(p, ground, false, false)), null);
                    claim(p, true);
                }
                return t;
            }
        }
        return border;
    }

    private void markers(Route route, RouteCharacter look, int from, int to, int stone) {
        long salt = salt(route, 0x901e);
        for (int cell = Math.floorDiv(from - 4, POLE); cell <= Math.floorDiv(to, POLE); cell++) {
            int t = cell * POLE + roll(salt, cell, 0, 4);
            if (t < from || t > to || look.style(t) != RoadStyle.SNOWY) continue;
            int side = ((cell + roll(salt + 1, Math.floorDiv(cell, 3), 0, 2)) & 1) == 0 ? -1 : 1;
            Point p = marker(route, t, side, 1, stone);
            if (p == null) continue;
            int ground = furniture.level(p, furniture.grade(route, t));
            var palette = terrain.materials;
            var parts = new ArrayList<Part>();
            int height = 2 + (roll(salt + 2, cell, 0, 5) < 2 ? 1 : 0);
            for (int h = 1; h <= height; h++)
                parts.add(new Part(p, ground + h, Blocks.SPRUCE_FENCE.defaultBlockState(), palette, false));
            if (roll(salt + 3, cell, 0, 4) == 0)
                parts.add(new Part(p, ground + height + 1, Blocks.SPRUCE_SLAB.defaultBlockState(), palette, false));
            add(parts, List.of(new Foot(p, ground, false, false)), null);
            claim(p, true);
        }
        salt = salt(route, 0xca1);
        for (int cell = Math.floorDiv(from - 16, CAIRN); cell <= Math.floorDiv(to, CAIRN); cell++) {
            int t = cell * CAIRN + roll(salt, cell, 0, 16);
            if (t < from || t > to) continue;
            RoadStyle style = look.style(t);
            if (style != RoadStyle.DESERT && style != RoadStyle.BADLANDS) continue;
            int side = ((cell + roll(salt + 1, Math.floorDiv(cell, 3), 0, 2)) & 1) == 0 ? -1 : 1;
            boolean imperial = look.imperial();
            Point p = marker(route, t, side, imperial || roll(salt + 2, cell, 0, 2) == 0 ? 1 : 2, stone);
            if (p == null) continue;
            cairn(route, t, side, p, furniture.level(p, furniture.grade(route, t)), style == RoadStyle.BADLANDS,
                    roll(salt + 3, cell, 0, 100));
        }
    }

    private Point marker(Route route, int t, int side, int k, int stone) {
        if (!furniture.rural(route, t) || stone != Integer.MIN_VALUE && Math.abs(t - stone) <= 2
                || furniture.mileRow(route, t))
            return null;
        Point p = terrain.survey(route).point(t, terrain.finish.edge(route, t, side) + k * side);
        if (!owns(p) || !free(p)) return null;
        Integer ground = furniture.level(p, furniture.grade(route, t));
        return ground == null || furniture.crowded(route, p) ? null : p;
    }

    private void cairn(Route route, int t, int side, Point p, int ground, boolean red, int shape) {
        var palette = terrain.materials;
        Block block = red ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE,
                slab = red ? Blocks.RED_SANDSTONE_SLAB : Blocks.SANDSTONE_SLAB;
        Block wall = red ? Blocks.RED_SANDSTONE_WALL : Blocks.SANDSTONE_WALL;
        if (!palette.supports(slab)) {
            block = Blocks.SANDSTONE;
            slab = Blocks.SANDSTONE_SLAB;
        }
        if (!palette.supports(wall) && shape >= 40 && shape < 85) shape = 0;
        var parts = new ArrayList<Part>();
        var feet = new ArrayList<Foot>();
        feet.add(new Foot(p, ground, false, false));
        var post = wall.defaultBlockState().setValue(WallBlock.UP, true);
        if (shape < 40) {
            parts.add(new Part(p, ground + 1, block.defaultBlockState(), palette, false));
            parts.add(new Part(p, ground + 2, slab.defaultBlockState(), palette, false));
        } else if (shape < 65) {
            parts.add(new Part(p, ground + 1, block.defaultBlockState(), palette, false));
            parts.add(new Part(p, ground + 2, post, palette, false));
        } else if (shape < 85) {
            parts.add(new Part(p, ground + 1, post, palette, false));
            parts.add(new Part(p, ground + 2, slab.defaultBlockState(), palette, false));
        } else {
            Point beside = terrain.survey(route).point(t, terrain.survey(route).offset(p) + side);
            Integer low = furniture.level(beside, furniture.grade(route, t));
            parts.add(new Part(p, ground + 1, block.defaultBlockState(), palette, false));
            if (low != null && low == ground && owns(beside) && free(beside) && !furniture.crowded(route, beside)) {
                parts.add(new Part(beside, ground + 1, slab.defaultBlockState(), palette, false));
                feet.add(new Foot(beside, ground, false, false));
                claim(beside, false);
            } else
                parts.add(new Part(p, ground + 2, slab.defaultBlockState(), palette, false));
        }
        add(parts, feet, null);
        claim(p, true);
    }

    /**
     * Return false to use the standard milestone. Highways suppress it and forgotten roads use a broken one.
     */
    boolean milestone(Route road, int t, int side, Point p, int ground, RoadMaterials stone) {
        var look = terrain.character(road);
        if (look.imperial()) return true;
        if (look.importance() == RouteImportance.ANCIENT) {
            Point fallen = terrain.survey(road).point(t, terrain.survey(road).offset(p) + side);
            Block shaft = stone.supports(Blocks.MOSSY_STONE_BRICK_SLAB) ? Blocks.MOSSY_STONE_BRICK_SLAB
                    : Blocks.STONE_BRICK_SLAB;
            var parts = new ArrayList<Part>();
            var feet = new ArrayList<Foot>();
            parts.add(new Part(p, ground + 1,
                    Blocks.MOSSY_COBBLESTONE_WALL.defaultBlockState().setValue(WallBlock.UP, true), stone, false));
            feet.add(new Foot(p, ground, false, false));
            Integer low = furniture.level(fallen, furniture.grade(road, t));
            if (low != null && low == ground && owns(fallen) && free(fallen) && !furniture.crowded(road, fallen)) {
                parts.add(new Part(fallen, ground + 1, shaft.defaultBlockState(), stone, false));
                feet.add(new Foot(fallen, ground, false, false));
            }
            add(parts, feet, null);
            claim(p, true);
            return true;
        }
        return false;
    }

    /** The name board can stand on its own if the gate doesn't fit. */
    void nameBoard(Route spur, boolean first, int gateSet) {
        if (spur.length() < 14 + gateSet) return;
        int out = first ? 1 : -1;
        int preferred = roll(seed ^ 0x4e414d45L, spur.route(), first ? 1 : 2, 2) == 0 ? -1 : 1;
        var lane = terrain.survey(spur);
        // Pick the first valid position from the plan. Only its owning chunk places the sign.
        for (int row = gateSet + 2; row <= gateSet + 6; row++) {
            int t = (first ? spur.start() : spur.end()) + out * row;
            if (!spur.contains(t) || raised(spur, t, 2)) continue;
            for (int side : new int[]{preferred, -preferred})
                for (int k : new int[]{2, 1, 3}) {
                    int across = terrain.finish.edge(spur, t, side) + k * side;
                    if (across == furniture.boundaryColumn(spur, t, side)) continue;
                    Point p = lane.point(t, across);
                    if (furniture.boundaryAt(p) || nearSign(p, 1)) continue;
                    Integer ground = furniture.level(p, furniture.grade(spur, t));
                    if (ground == null || furniture.crowded(spur, p)) continue;
                    if (owns(p) && free(p)) board(spur, first, t, p, ground, out);
                    return;
                }
        }
    }

    private void board(Route spur, boolean first, int t, Point p, int ground, int out) {
        var look = terrain.character(spur);
        var timber = timber(look, t);
        Direction facing = RoadBlocks.direction(spur.eastWest(), out);
        var board = timber.sign().defaultBlockState().setValue(StandingSignBlock.ROTATION, facing.get2DDataValue() * 4);
        // The first line is plain text, so the client does not take the board for a waypost.
        var end = first ? spur.first() : spur.last();
        var biome = Signpost.villageBiome(terrain.network, end);
        var lines = List.<Component>of(RoadGame.literal(""), Signpost.destination(terrain.network, end),
                biome == null ? RoadGame.literal("") : biome, RoadGame.literal(""));
        add(List.of(new Part(p, ground + 1, timber.fence().defaultBlockState(), terrain.materials, false),
                new Part(p, ground + 2, board, terrain.materials, false)),
                List.of(new Foot(p, ground, false, true)), new Sign(p, ground + 2, lines, lines));
        claim(p, true);
    }

    Timber timber(RouteCharacter look, int t) {
        var area = look.region(t).timber();
        Timber wood = switch (look.style(t)) {
            case SAVANNA -> new Timber(Blocks.STRIPPED_ACACIA_LOG, Blocks.ACACIA_SLAB, Blocks.ACACIA_STAIRS,
                    Blocks.ACACIA_FENCE, Blocks.ACACIA_SIGN);
            case JUNGLE -> new Timber(Blocks.STRIPPED_JUNGLE_LOG, Blocks.JUNGLE_SLAB, Blocks.JUNGLE_STAIRS,
                    Blocks.JUNGLE_FENCE, Blocks.JUNGLE_SIGN);
            case CHERRY -> new Timber(BlockIds.or("minecraft:stripped_cherry_log", area.strippedLog()),
                    BlockIds.or("minecraft:cherry_slab", area.slab()),
                    BlockIds.or("minecraft:cherry_stairs", area.stairs()),
                    BlockIds.or("minecraft:cherry_fence", area.fence()),
                    BlockIds.or("minecraft:cherry_sign", area.sign()));
            default -> new Timber(area.strippedLog(), area.slab(), area.stairs(), area.fence(), area.sign());
        };
        // For woods missing from TerraFirmaCraft, use spruce for the frame and oak for the board.
        var palette = terrain.materials;
        return new Timber(palette.supports(wood.log()) ? wood.log() : Blocks.STRIPPED_SPRUCE_LOG,
                palette.supports(wood.slab()) ? wood.slab() : Blocks.SPRUCE_SLAB,
                palette.supports(wood.stairs()) ? wood.stairs() : Blocks.SPRUCE_STAIRS,
                palette.supports(wood.fence()) ? wood.fence() : Blocks.SPRUCE_FENCE,
                palette.supports(wood.sign()) ? wood.sign() : Blocks.OAK_SIGN);
    }

    private void avenue(Route route, RouteCharacter look, int from, int to) {
        if (tfc || !RoadConfig.AVENUES.varies() && !RoadConfig.AVENUES.get()) return;
        var road = look.road();
        if (road.head().kind() != Route.End.VILLAGE && road.tail().kind() != Route.End.VILLAGE) return;
        long roadSalt = seed ^ (road.leg(0).route() * 0x2545f4914f6cdd1dL);
        for (int t = from; t <= to; t++) {
            if (!route.contains(t)) continue;
            int d = toVillage(look, t);
            if (d > 80) continue;
            int end = villageEnd(look, t);
            // Use one setting for the full approach so the avenue can't stop at a chunk border.
            if (!RoadSites.on(RoadConfig.AVENUES, road, end == 0 ? 0 : road.length() - 1, AVENUE_BOX)) continue;
            int reach = 40 + roll(roadSalt, end, 7, 41);
            if (d >= 26 && d <= reach)
                for (int side = -1; side <= 1; side += 2)
                    tree(route, look, t, d, side, roadSalt + end);
            if (d >= 7 && d <= 22) {
                int side = roll(roadSalt, end, 11, 2) == 0 ? -1 : 1;
                int cell = Math.floorDiv(d, LAMP);
                if (d == cell * LAMP + roll(roadSalt + 3, end, cell, 3) && roll(roadSalt + 5, end, cell, 4) != 0)
                    lamp(route, look, t, side);
            }
        }
    }

    private void tree(Route route, RouteCharacter look, int t, int d, int side, long salt) {
        salt ^= side > 0 ? 0x7f4a7c15L : 0x1b873593L;
        int cell = Math.floorDiv(d, AVENUE);
        if (d != cell * AVENUE + roll(salt, cell, 1, 3) || roll(salt + 1, cell, 2, 100) < 22) return;
        if (raised(route, t, 4) || nearStation(route, t, 10)) return;
        int across = furniture.boundaryColumn(route, t, side)
                + side * (1 + (roll(salt + 2, cell, 3, 100) < 40 ? 1 : 0));
        var lane = terrain.survey(route);
        Point trunk = lane.point(t, across);
        boolean young = roll(salt + 3, cell, 4, 100) < 30;
        int reach = young ? 1 : 2;
        // The whole crown lies in this chunk, so no chunk border can cut it.
        int lx = trunk.x() & 15, lz = trunk.z() & 15;
        if (!owns(trunk) || lx < reach || lx > 15 - reach || lz < reach || lz > 15 - reach) return;
        int grade = furniture.grade(route, t);
        Integer ground = furniture.level(trunk, grade);
        if (ground == null || !free(trunk) || furniture.crowded(route, trunk) || !earth(trunk)) return;
        // A tree needs a level verge between the trunk and the road. Skip cuttings and raised banks.
        for (int off = terrain.finish.laneEdge(route, t, side) + side; off != across; off += side)
            if (furniture.level(lane.point(t, off), grade) == null) return;
        var wood = flora(trunk, ground).avenueWood(look.style(t), roll(salt + 4, cell, 5, 100));
        if (wood == null) return;
        var parts = new ArrayList<Part>();
        int height = RoadsideTrees.height(wood, young, roll(salt + 5, cell, 6, 6));
        RoadsideTrees.grow(wood, young, height, salt + cell, (dx, dy, dz, distance) -> {
            Point q = new Point(trunk.x() + dx, trunk.z() + dz);
            int y = ground + dy;
            if (distance == 0) {
                parts.add(new Part(q, y,
                        wood.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y), null,
                        false));
                return;
            }
            // Nothing hangs over a carriageway or its worn edge, so the road keeps its headroom.
            for (Route other : furniture.routes)
                if (other.mayReach(q, 4) && terrain.onRoad(other, q, 1)) return;
            var leaves = wood.leaves().defaultBlockState();
            if (leaves.hasProperty(LeavesBlock.PERSISTENT)) leaves = leaves.setValue(LeavesBlock.PERSISTENT, false);
            if (leaves.hasProperty(LeavesBlock.DISTANCE))
                leaves = leaves.setValue(LeavesBlock.DISTANCE, Math.min(7, distance));
            parts.add(new Part(q, y, leaves, null, true));
        });
        add(parts, List.of(new Foot(trunk, ground, true, false)), null);
        claim(trunk, true);
    }

    private void lamp(Route route, RouteCharacter look, int t, int side) {
        if (raised(route, t, 2)) return;
        Point p = terrain.survey(route).point(t, furniture.boundaryColumn(route, t, side));
        if (!owns(p) || !free(p) || nearSign(p, 2)) return;
        Integer ground = furniture.level(p, furniture.grade(route, t));
        if (ground == null || furniture.crowded(route, p)) return;
        var fence = timber(look, t).fence().defaultBlockState();
        add(List.of(new Part(p, ground + 1, fence, terrain.materials, false),
                new Part(p, ground + 2, fence, terrain.materials, false),
                new Part(p, ground + 3, Blocks.LANTERN.defaultBlockState(), null, false)),
                List.of(new Foot(p, ground, false, true)), null);
        claim(p, true);
    }

    private void woods(Route route, RouteCharacter look, int from, int to) {
        if (tfc) return;
        for (int side = -1; side <= 1; side += 2) {
            long salt = salt(route, side > 0 ? 0x57a3 : 0x57a4);
            for (int cell = Math.floorDiv(from, 12); cell <= Math.floorDiv(to, 12); cell++) {
                int t = cell * 12 + roll(salt, cell, 0, 12);
                if (t < from || t > to || !furniture.rural(route, t)) continue;
                boolean deep = look.style(t) == RoadStyle.DEEP_FOREST;
                if (roll(salt + 1, cell, 0, 100) >= (deep ? 55 : 18)) continue;
                int k = 1 + roll(salt + 2, cell, 0, 3);
                if (look.imperial() && k == 2) k = 3;
                Point p = verge(route, t, side, k);
                if (!owns(p) || !free(p) || furniture.crowded(route, p)) continue;
                Integer ground = furniture.level(p, furniture.grade(route, t));
                if (ground == null || !earth(p)) continue;
                var flora = flora(p, ground);
                if (!flora.woodland && !deep) continue;
                var wood = flora.wildWood(roll(salt + 3, cell, 0, 100));
                if (wood == null) continue;
                var parts = new ArrayList<Part>();
                parts.add(new Part(p, ground + 1,
                        wood.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y), null,
                        false));
                int top = roll(salt + 4, cell, 0, 100);
                boolean dark = flora == RoadsideFlora.DARK || flora == RoadsideFlora.PALE;
                if (dark && top < 30)
                    parts.add(new Part(p, ground + 2,
                            (top < 20 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState(), null, false));
                else if (top < 45)
                    parts.add(new Part(p, ground + 2, RoadCompat.MOSS_CARPET.defaultBlockState(), null, false));
                add(parts, List.of(new Foot(p, ground, true, false)), null);
                claim(p, true);
            }
            for (int cell = Math.floorDiv(from - 3, 96); cell <= Math.floorDiv(to, 96); cell++) {
                int t = cell * 96 + roll(salt + 5, cell, 0, 96);
                if (t < from || t > to) continue;
                boolean deep = look.style(t) == RoadStyle.DEEP_FOREST;
                if (roll(salt + 6, cell, 0, 100) >= (deep ? 45 : 25)) continue;
                int rows = 2 + roll(salt + 7, cell, 0, 2), width = 2 + roll(salt + 8, cell, 0, 2),
                        shape = roll(salt + 9, cell, 0, 100);
                // Only consider a log pile when at least one candidate overlaps this chunk. The others must
                // stay within reach of the neighbouring chunks.
                if (!pileTouches(route, look, t, side, rows, width)) continue;
                for (int shift : PILE_SHIFTS) {
                    int at = t + shift;
                    if (!route.contains(at) || !furniture.rural(route, at)) continue;
                    int across = terrain.finish.laneEdge(route, at, side) + (look.imperial() ? 3 : 2) * side;
                    if (logPile(route, look, at, side, across, rows, width, shape) >= 0) break;
                }
            }
        }
    }

    private static final int[] PILE_SHIFTS = {0, 3, -3, 6, -6};

    private boolean pileTouches(Route route, RouteCharacter look, int t, int side, int rows, int width) {
        var lane = terrain.survey(route);
        for (int shift : PILE_SHIFTS) {
            int at = t + shift;
            if (!route.contains(at)) continue;
            int across = terrain.finish.laneEdge(route, at, side) + (look.imperial() ? 3 : 2) * side;
            int crossing = lane.point(at, across).across(route.eastWest());
            for (int r = 0; r < rows; r++)
                for (int c = 0; c < width; c++) {
                    int row = at + r;
                    if (owns(route.eastWest() ? new Point(row, crossing + c * side)
                            : new Point(crossing + c * side, row)))
                        return true;
                }
        }
        return false;
    }

    // Return -1 to try another site, 1 after building, or 0 when the site fits but crosses the boundary. Stop
    // on 0 so another chunk won't choose a different spot.
    private int logPile(Route route, RouteCharacter look, int t, int side, int across, int rows, int width, int shape) {
        var lane = terrain.survey(route);
        Point base = lane.point(t, across);
        Integer ground = furniture.level(base, furniture.grade(route, t));
        if (ground == null) return -1;
        int crossing = base.across(route.eastWest());
        var cells = new ArrayList<Point>();
        boolean mine = true;
        for (int r = 0; r < rows; r++)
            for (int c = 0; c < width; c++) {
                int row = t + r;
                Point q = route.eastWest() ? new Point(row, crossing + c * side) : new Point(crossing + c * side, row);
                if (!route.contains(row) || furniture.crowded(route, q) || !earth(q)) return -1;
                Integer level = furniture.level(q, furniture.grade(route, row));
                if (level == null || level.intValue() != ground) return -1;
                mine &= owns(q);
                cells.add(q);
            }
        if (!mine) return 0;
        var flora = flora(base, ground);
        var wood = flora.woodland || look.style(t) == RoadStyle.DEEP_FOREST ? flora.wildWood(shape) : null;
        if (wood == null) return -1;
        for (var q : cells)
            if (!free(q)) return -1;
        var log = wood.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS, RoadBlocks.axis(route.eastWest()));
        int topAt = shape < 50 ? 0 : width - 1;
        boolean top = shape % 3 != 0;
        var feet = new ArrayList<Foot>();
        var parts = new ArrayList<Part>();
        for (int i = 0; i < cells.size(); i++) {
            var q = cells.get(i);
            feet.add(new Foot(q, ground, false, false));
            parts.add(new Part(q, ground + 1, log, null, false));
            if (top && i % width == topAt) parts.add(new Part(q, ground + 2, log, null, false));
        }
        add(parts, feet, null);
        for (var q : cells)
            claim(q, false);
        return 1;
    }

    private void fields(Route route, RouteCharacter look, int from, int to) {
        if (look.importance() == RouteImportance.ANCIENT) return;
        var lane = terrain.survey(route);
        for (int side = -1; side <= 1; side += 2) {
            long salt = salt(route, side > 0 ? 0xfa1 : 0xfa2);
            for (int cell = Math.floorDiv(from, 12); cell <= Math.floorDiv(to, 12); cell++) {
                int t = cell * 12 + roll(salt, cell, 0, 12);
                if (t < from || t > to || !route.contains(t)) continue;
                boolean savanna = look.style(t) == RoadStyle.SAVANNA;
                if (!savanna && toVillage(look, t) > 160) continue;
                int fence = furniture.boundaryColumn(route, t, side);
                if (!furniture.fenceAt(lane.point(t, fence))) continue;
                int pick = roll(salt + 1, cell, 0, 100);
                if (pick < (savanna ? 30 : 22))
                    hay(route, t, side, fence, roll(salt + 2, cell, 0, 100));
                else if (pick < (savanna ? 55 : 38) && !tfc)
                    trough(route, t, side, fence, 1 + roll(salt + 3, cell, 0, 3));
            }
        }
    }

    private void hay(Route route, int t, int side, int fence, int shape) {
        int count = shape < 40 ? 1 : shape < 75 ? 2 : 3;
        int across = fence + side * (1 + shape % 2);
        var lane = terrain.survey(route);
        int crossing = lane.point(t, across).across(route.eastWest());
        Integer ground = null;
        var parts = new ArrayList<Part>();
        var feet = new ArrayList<Foot>();
        for (int r = 0; r < Math.min(count, 2); r++) {
            int row = t + r;
            Point q = route.eastWest() ? new Point(row, crossing) : new Point(crossing, row);
            if (!route.contains(row) || !owns(q) || !free(q) || furniture.crowded(route, q) || !earth(q)) return;
            Integer level = furniture.level(q, furniture.grade(route, row));
            if (level == null || ground != null && level.intValue() != ground) return;
            ground = level;
            Direction.Axis axis = roll(seed + r, q.x(), q.z(), 3) == 0 ? Direction.Axis.Y
                    : RoadBlocks.axis(roll(seed + 7, q.x(), q.z(), 2) == 0);
            feet.add(new Foot(q, ground, false, false));
            parts.add(new Part(q, ground + 1,
                    Blocks.HAY_BLOCK.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis), null, false));
            if (count == 3 && r == 0) parts.add(new Part(q, ground + 2, Blocks.HAY_BLOCK.defaultBlockState()
                    .setValue(RotatedPillarBlock.AXIS, RoadBlocks.axis(route.eastWest())), null, false));
        }
        add(parts, feet, null);
        for (var foot : feet)
            claim(foot.p(), false);
    }

    private void trough(Route route, int t, int side, int fence, int length) {
        var lane = terrain.survey(route);
        int crossing = lane.point(t, fence + side).across(route.eastWest());
        Integer ground = null;
        var parts = new ArrayList<Part>();
        var feet = new ArrayList<Foot>();
        var water = RoadCompat.fullCauldron();
        for (int r = 0; r < length; r++) {
            int row = t + r;
            Point q = route.eastWest() ? new Point(row, crossing) : new Point(crossing, row);
            if (!route.contains(row) || !owns(q) || !free(q) || furniture.crowded(route, q) || !earth(q)) return;
            Integer level = furniture.level(q, furniture.grade(route, row));
            if (level == null || ground != null && level.intValue() != ground) return;
            ground = level;
            feet.add(new Foot(q, ground, false, false));
            parts.add(new Part(q, ground + 1, water, null, false));
        }
        add(parts, feet, null);
        for (var foot : feet)
            claim(foot.p(), false);
    }

    private void dressVerge(Route route, int from, int to) {
        if (tfc || !here(RoadConfig.VERGE_PLANTS)) return;
        long salt = salt(route, 0x91a);
        boolean details = decor != null || here(RoadConfig.VERGE_DETAILS);
        for (int t = from; t <= to; t++) {
            if (!(decor != null ? furniture.open(route, t) : furniture.rural(route, t))) continue;
            int grade = furniture.grade(route, t);
            for (int side = -1; side <= 1; side += 2)
                for (int k = 1; k <= 4; k++) {
                    // The broken inner fringe follows the bend of the road. Leave long gaps and keep the
                    // same local flora, air, footing and structure checks as the outer patches.
                    boolean fringe = details && k <= 2 && field(salt + 83 * side, t, k, 9, 2) > (k == 1 ? 48 : 64);
                    if (!fringe && blotch(salt + side, t, k) < (decor != null ? 60 : 74)) continue;
                    Point p = verge(route, t, side, k);
                    if (!owns(p) || !free(p) || furniture.crowded(route, p) || nearSign(p, 1)) continue;
                    var flora = flora(p, grade);
                    if (!flora.green()) continue;
                    if (fringe && flora.woodland) {
                        var litter = BlockIds.state("minecraft:leaf_litter");
                        var state = litter == null ? Blocks.FERN.defaultBlockState()
                                : RoadsideFlora.withFacing(
                                        RoadsideFlora.withInt(litter, "segment_amount", 1 + roll(salt + 1, t, k, 3)),
                                        Direction.from2DDataValue(roll(salt + 2, t, k, 4)));
                        plants.add(new Plant(p, grade, state, 1));
                        continue;
                    }
                    if (roll(salt + 3, p.x(), p.z(), 100) >= (fringe ? Math.max(55, flora.density()) : flora.density()))
                        continue;
                    if (decor != null && k >= 3 && roll(salt + 7, p.x(), p.z(), 100) < 18) {
                        var tall = RoadsideDecor.tall(flora, roll(salt + 8, Math.floorDiv(t, 9), side, 100));
                        if (tall != null) {
                            plants.add(new Plant(p, grade, tall, 1));
                            continue;
                        }
                    }
                    boolean patch = roll(salt + 4, p.x(), p.z(), 100) < 65;
                    var state = patch ? flora.plant(salt + 5, Math.floorDiv(t, 6), side * 8 + k / 3)
                            : flora.plant(salt + 6, p.x(), p.z());
                    if (state != null) plants.add(new Plant(p, grade, state, 1));
                }
        }
    }

    private enum Light { TORCH, WOOD, STONE, IMPERIAL }

    private static final int WOOD_SPACING = 96, STONE_SPACING = 72, IMPERIAL_SPACING = 64;
    // Separate rolls leave some entire routes and some entire regions unlit.
    private static final int DARK_ROADS = 20, DARK_AREAS = 33;
    /** No light nearer a village than this along the road: its own lamps light the last stretch. */
    private static final int CLEAR_OF_VILLAGE = 100;
    private static final long LIGHT_SALT = 0x11647_3c6ef372L, DARK_AREA_SALT = 0x0da7_a4ea5L;

    private void lights(Route route, RouteCharacter look, int from, int to) {
        if (tfc || !here(RoadConfig.ROAD_LIGHTS) || look.importance() == RouteImportance.ANCIENT) return;
        Light kind = switch (route.tier()) {
            case TRACK -> here(RoadConfig.LIGHTS_ON_TRACKS) ? Light.TORCH : null;
            case LANE -> here(RoadConfig.LIGHTS_ON_LANES) ? Light.WOOD : null;
            case TRUNK -> !here(RoadConfig.LIGHTS_ON_HIGHWAYS) ? null : look.imperial() ? Light.IMPERIAL : Light.STONE;
        };
        if (kind == null) return;
        var road = look.road();
        long roadSalt = seed ^ LIGHT_SALT ^ (road.leg(0).route() * 0x3c6ef372fe94f82bL);
        if (roll(roadSalt, 0, 0, 100) < DARK_ROADS) return;
        // Pick the post height once for the road.
        boolean tall = roll(roadSalt, 1, 0, 2) == 0;
        double density = here(RoadConfig.ROAD_LIGHT_DENSITY);
        int keep = (int) Math.round(60 * density); // Chance per open-road candidate, as a percentage.
        int spacing = kind == Light.IMPERIAL ? IMPERIAL_SPACING : kind == Light.STONE ? STONE_SPACING : WOOD_SPACING;
        var lane = terrain.survey(route);
        for (int t = from; t <= to; t++) {
            if (!route.contains(t) || toVillage(look, t) <= CLEAR_OF_VILLAGE || darkArea(look, t)) continue;
            int s = look.alongRoad(t);
            boolean light = false;
            if (kind != Light.TORCH) {
                int cell = Math.floorDiv(s, spacing);
                light = s == cell * spacing + roll(roadSalt + 2, cell, 0, spacing / 3)
                        && roll(roadSalt + 3, cell, 0, 100) < keep
                        && furniture.rural(route, t) && route.fromStop(t) > 16;
            }
            if (!light && kind != Light.TORCH && here(RoadConfig.LIGHTS_AT_CROSSROADS))
                light = nearCrossroads(route, t, roadSalt, density);
            if (!light && decor == null && here(RoadConfig.LIGHTS_AT_BRIDGES))
                light = bridgeEnd(lane, t, roadSalt, density);
            if (!light) continue;
            int first = roll(roadSalt + 4, s, 0, 2) == 0 ? -1 : 1;
            if (kind == Light.IMPERIAL) {
                lantern(route, look, t, first, kind, tall);
                lantern(route, look, t, -first, kind, tall);
            } else if (!lantern(route, look, t, first, kind, tall)) lantern(route, look, t, -first, kind, tall);
        }
    }

    private boolean darkArea(RouteCharacter look, int t) {
        var region = look.region(t);
        return roll(seed ^ DARK_AREA_SALT, region.ax(), region.az(), 100) < DARK_AREAS;
    }

    private static boolean nearCrossroads(Route route, int t, long salt, double density) {
        int chance = (int) Math.round(65 * Math.min(density, 1.5));
        for (int end = 0; end < 2; end++) {
            var terminal = end == 0 ? route.first() : route.last();
            if (terminal.kind() != Route.End.WAYPOINT && terminal.kind() != Route.End.TEE) continue;
            int at = terminal.point().along(route.eastWest());
            int row = end == 0 ? route.start() + 6 + roll(salt + 5, at, 0, 3)
                    : route.end() - 6 - roll(salt + 5, at, 0, 3);
            if (t == row && roll(salt + 6, at, end, 100) < chance) return true;
        }
        return false;
    }

    // Leave two clear rows between the light and the first raised row.
    private static boolean bridgeEnd(RouteSurvey lane, int t, long salt, double density) {
        int chance = (int) Math.round(70 * Math.min(density, 1.4));
        for (int dir = -1; dir <= 1; dir += 2) {
            if (lane.raised(t) || lane.raised(t + dir) || lane.raised(t + 2 * dir) || !lane.raised(t + 3 * dir))
                continue;
            if (roll(salt + 7, t, dir, 100) < chance) return true;
        }
        return false;
    }

    private static Direction towardRoad(Route route, int side) {
        return route.eastWest() ? (side > 0 ? Direction.NORTH : Direction.SOUTH)
                : (side > 0 ? Direction.WEST : Direction.EAST);
    }

    // Leave a block between the post and the lane for the hanging lantern.
    private boolean lantern(Route route, RouteCharacter look, int t, int side, Light kind, boolean tall) {
        if (raised(route, t, 2) || nearStation(route, t, 8)) return false;
        var lane = terrain.survey(route);
        int edge = terrain.finish.edge(route, t, side);
        Point post = lane.point(t, edge + 2 * side), arm = lane.point(t, edge + side);
        if (!owns(post) || !owns(arm) || !free(post) || !free(arm) || nearSign(post, 2)
                || furniture.crowded(route, post) || furniture.crowded(route, arm))
            return false;
        int grade = furniture.grade(route, t);
        Integer ground = furniture.level(post, grade), under = furniture.level(arm, grade);
        if (ground == null || under == null || under > ground) return false;
        var parts = new ArrayList<Part>();
        int g = ground;
        if (kind == Light.TORCH) {
            var fence = lightWood(look, t)[1].defaultBlockState();
            parts.add(new Part(post, g + 1, fence, null, false));
            parts.add(new Part(post, g + 2, fence, null, false));
            parts.add(new Part(post, g + 3, Blocks.TORCH.defaultBlockState(), null, false));
            add(parts, List.of(new Foot(post, g, false, false)), null);
            claim(post, true);
            return true;
        }
        Direction in = towardRoad(route, side);
        int top = g + (tall ? 4 : 3);
        BlockState foot, shaft, cap;
        BlockState beam = connect(lightWood(look, t)[1].defaultBlockState(), in.getOpposite());
        switch (kind) {
            case WOOD -> {
                if (look.style(t) == RoadStyle.DESERT) {
                    foot = Blocks.CUT_SANDSTONE.defaultBlockState();
                    shaft = Blocks.SANDSTONE_WALL.defaultBlockState();
                    cap = Blocks.CHISELED_SANDSTONE.defaultBlockState();
                    beam = corbel(Blocks.SANDSTONE_STAIRS, in);
                } else {
                    var wood = lightWood(look, t);
                    foot = upright(wood[0].defaultBlockState());
                    shaft = wood[1].defaultBlockState();
                    cap = connect(shaft, in);
                }
            }
            case STONE -> {
                var region = look.region(t);
                foot = region.kerb().block().defaultBlockState();
                shaft = (switch (region.wall()) {
                    case COBBLE -> Blocks.COBBLESTONE_WALL;
                    case MOSSY -> Blocks.MOSSY_COBBLESTONE_WALL;
                    case STONE_BRICK -> Blocks.STONE_BRICK_WALL;
                }).defaultBlockState();
                cap = region.kerb().dressed().defaultBlockState();
                beam = corbel(switch (region.wall()) {
                    case COBBLE -> Blocks.COBBLESTONE_STAIRS;
                    case MOSSY -> Blocks.MOSSY_COBBLESTONE_STAIRS;
                    case STONE_BRICK -> Blocks.STONE_BRICK_STAIRS;
                }, in);
            }
            default -> {
                foot = Blocks.CHISELED_STONE_BRICKS.defaultBlockState();
                shaft = Blocks.STONE_BRICK_WALL.defaultBlockState();
                cap = Blocks.STONE_BRICKS.defaultBlockState();
                beam = corbel(Blocks.STONE_BRICK_STAIRS, in);
            }
        }
        parts.add(new Part(post, g + 1, foot, null, false));
        for (int y = g + 2; y < top; y++)
            parts.add(new Part(post, y, shaft, null, false));
        parts.add(new Part(post, top, cap, null, false));
        parts.add(new Part(arm, top, beam, null, false));
        if (tall) parts.add(new Part(arm, top - 1, CHAIN.defaultBlockState(), null, false));
        parts.add(new Part(arm, tall ? top - 2 : top - 1, RoadCompat.hangingLantern(), null, false));
        add(parts, List.of(new Foot(post, g, false, false)), null);
        claim(post, true);
        claim(arm, false);
        return true;
    }

    /** Face the full side of the upside-down stair toward the post. */
    private static BlockState corbel(Block stairs, Direction towardRoad) {
        return stairs.defaultBlockState().setValue(StairBlock.FACING, towardRoad.getOpposite())
                .setValue(StairBlock.HALF, Half.TOP);
    }

    private static final Block CHAIN = BlockIds.first("minecraft:iron_chain", "minecraft:chain");

    private Block[] lightWood(RouteCharacter look, int t) {
        return switch (look.style(t)) {
            case SNOWY -> new Block[]{Blocks.STRIPPED_SPRUCE_LOG, Blocks.SPRUCE_FENCE};
            case SAVANNA -> new Block[]{Blocks.STRIPPED_ACACIA_LOG, Blocks.ACACIA_FENCE};
            case JUNGLE -> new Block[]{BlockIds.or("minecraft:stripped_bamboo_block", Blocks.STRIPPED_JUNGLE_LOG),
                    BlockIds.or("minecraft:bamboo_fence", Blocks.JUNGLE_FENCE)};
            case DEEP_FOREST -> new Block[]{Blocks.STRIPPED_DARK_OAK_LOG, Blocks.DARK_OAK_FENCE};
            default -> {
                var wood = timber(look, t);
                yield new Block[]{wood.log(), wood.fence()};
            }
        };
    }

    private static BlockState upright(BlockState state) {
        return state.hasProperty(RotatedPillarBlock.AXIS) ? state.setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y)
                : state;
    }

    // World generation skips neighbour updates. Set the fence connection explicitly.
    private static BlockState connect(BlockState fence, Direction side) {
        var property = switch (side) {
            case NORTH -> CrossCollisionBlock.NORTH;
            case SOUTH -> CrossCollisionBlock.SOUTH;
            case EAST -> CrossCollisionBlock.EAST;
            default -> CrossCollisionBlock.WEST;
        };
        return fence.hasProperty(property) ? fence.setValue(property, true) : fence;
    }

    void plant(Point p, int grade, BlockState state, int height) { plants.add(new Plant(p, grade, state, height)); }

    void add(List<Part> parts, List<Foot> feet, Sign sign) { pieces.add(new Piece(parts, feet, sign, false)); }

    /** Place this column on the graded bank if the ground moved by at most two blocks. */
    void settle(List<Part> parts, Foot foot) {
        pieces.add(new Piece(parts, List.of(foot), null, true));
    }

    private Piece settled(Piece piece) {
        var foot = piece.feet().get(0);
        var level = terrain.level;
        var pos = new BlockPos.MutableBlockPos();
        for (int y = foot.ground() + 2; y >= foot.ground() - 2; y--) {
            var state = level.getBlockState(pos.set(foot.p().x(), y, foot.p().z()));
            if (state.isAir() || RoadBlocks.softCover(state)) continue;
            int by = y - foot.ground();
            if (by == 0) return piece;
            var parts = new ArrayList<Part>();
            for (var part : piece.parts())
                parts.add(new Part(part.p(), part.y() + by, part.state(), part.palette(), part.crown()));
            return new Piece(parts, List.of(new Foot(foot.p(), y, foot.soil(), foot.approach())), piece.sign(), true);
        }
        return piece;
    }

    boolean build() {
        boolean placed = false;
        for (var piece : pieces)
            placed |= place(piece.loose() ? settled(piece) : piece);
        for (var plant : plants)
            placed |= plant(plant);
        return placed;
    }

    private boolean stands(Foot foot) {
        var level = terrain.level;
        var pos = new BlockPos(foot.p().x(), foot.ground(), foot.p().z());
        var floor = level.getBlockState(pos);
        if (RoadCompat.hasBlockEntity(floor) || !RoadBlocks.naturalGround(floor)
                || !floor.isFaceSturdy(level, pos, Direction.UP)
                || foot.soil() && !RoadBlocks.softVerge(floor)
                || terrain.protectedAt(foot.p(), foot.ground(), foot.ground() + 3, foot.approach()))
            return false;
        var above = level.getBlockState(pos.above());
        return !RoadCompat.hasBlockEntity(above) && !above.is(BlockTags.LOGS)
                && (above.isAir() || RoadBlocks.canClear(above));
    }

    private boolean place(Piece piece) {
        var level = terrain.level;
        for (var foot : piece.feet())
            if (!stands(foot)) return false;
        boolean approach = !piece.feet().isEmpty() && piece.feet().get(0).approach();
        var skip = new boolean[piece.parts().size()];
        for (int i = 0; i < skip.length; i++) {
            var part = piece.parts().get(i);
            var pos = new BlockPos(part.p().x(), part.y(), part.p().z());
            if (!terrain.reachable(pos) || !terrain.owns(part.p())
                    || terrain.protectedAt(part.p(), part.y(), part.y(), approach))
                return false;
            var old = level.getBlockState(pos);
            if (old.isAir()) continue;
            if (RoadCompat.hasBlockEntity(old) || !old.getFluidState().isEmpty()) return false;
            if (part.crown() && old.is(BlockTags.LEAVES)) {
                skip[i] = true;
                continue;
            }
            if (Trees.woody(old) || old.is(BlockTags.LEAVES) || !RoadBlocks.canClear(old)) return false;
        }
        for (int i = 0; i < skip.length; i++) {
            if (skip[i]) continue;
            var part = piece.parts().get(i);
            var pos = new BlockPos(part.p().x(), part.y(), part.p().z());
            var old = level.getBlockState(pos);
            // Clear both halves of a tall plant.
            if (old.getBlock() instanceof DoublePlantBlock)
                for (var other : new BlockPos[]{pos.above(), pos.below()})
                    if (level.getBlockState(other).is(old.getBlock()))
                        level.setBlock(other, Blocks.AIR.defaultBlockState(), 2);
            if (part.palette() == null)
                terrain.decorate(pos, part.state());
            else
                terrain.put(part.p(), part.y(), part.state(), part.palette());
        }
        if (piece.sign() != null) {
            var sign = piece.sign();
            var pos = new BlockPos(sign.p().x(), sign.y(), sign.p().z());
            // A protochunk's sign has no Level yet. Store its vanilla NBT for promotion to a live block entity.
            var tag = RoadMaterials.entityTag(pos, level.getBlockState(pos), level);
            RoadApi.writeSign(level, tag, sign.front(), sign.back());
            level.getChunk(pos).setBlockEntityNbt(tag);
        }
        return true;
    }

    private boolean plant(Plant plant) {
        var level = terrain.level;
        Point p = plant.p();
        var pos = new BlockPos.MutableBlockPos(p.x(), plant.grade() + 3, p.z());
        int floor = Integer.MIN_VALUE;
        for (int y = plant.grade() + 3; y >= plant.grade() - 3; y--) {
            var state = level.getBlockState(RoadCompat.atY(pos, y));
            if (state.isAir()) continue;
            if (!RoadCompat.hasBlockEntity(state) && RoadBlocks.naturalGround(state)
                    && state.isFaceSturdy(level, pos, Direction.UP))
                floor = y;
            break;
        }
        if (floor == Integer.MIN_VALUE || terrain.protectedAt(p, floor, floor + 2, false)) return false;
        var ground = level.getBlockState(RoadCompat.atY(pos, floor));
        var at = RoadCompat.atY(pos, floor + 1).immutable();
        var weed = level.getBlockState(at);
        if (decor != null && !weed.isAir() && !(weed.getBlock() instanceof DoublePlantBlock)
                && RoadBlocks.softCover(weed))
            level.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
        // Allow shade from leaves, but reject a buried verge or a solid overhang.
        if (!level.getBlockState(at).isAir()
                || at.getY() < level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.x(), p.z()))
            return false;
        var state = plant.state();
        if (state.getBlock() instanceof LeavesBlock || state.getBlock() instanceof DoublePlantBlock)
            return RoadsideDecor.grow(terrain, p, floor, state, plant.height());
        // Lighting hasn't run yet. Use the forest type to decide whether there's enough shade for mushrooms.
        boolean fits = state.getBlock() instanceof MushroomBlock ? RoadBlocks.softVerge(ground)
                : state.canSurvive(level, at);
        if (!fits) return false;
        level.setBlock(at, state, 2);
        return true;
    }
}
