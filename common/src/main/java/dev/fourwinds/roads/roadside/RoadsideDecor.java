package dev.fourwinds.roads.roadside;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.gen.RouteCharacter;
import dev.fourwinds.roads.network.RegionBiomes;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteImportance;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Plan each roadside scene as one unit.
 * Reject the site if the parts that need level ground would cross a chunk boundary.
 */
public final class RoadsideDecor {
    private static final int CELL = 9;
    private static final int[] SHIFTS = {0, 2, -2, 4, -4};

    private final RoadsideDressing dressing;
    private final RoadsideFurniture furniture;
    private final RoadTerrain terrain;

    RoadsideDecor(RoadsideDressing dressing, RoadsideFurniture furniture) {
        this.dressing = dressing;
        this.furniture = furniture;
        terrain = furniture.terrain;
    }

    /** Use persistent leaves so a free-standing bush won't decay. */
    public static BlockState leaves(RoadStyle style, RoadsideFlora flora, int pick) {
        String kind = switch (style) {
            case SAVANNA -> "acacia_leaves";
            case JUNGLE -> "jungle_leaves";
            case CHERRY -> pick < 62 ? "cherry_leaves|birch_leaves" : "flowering_azalea_leaves|birch_leaves";
            case SNOWY -> "spruce_leaves";
            case DEEP_FOREST ->
                flora == RoadsideFlora.TAIGA || flora == RoadsideFlora.OLD_TAIGA ? "spruce_leaves" : "dark_oak_leaves";
            case WETLAND -> pick < 50 ? "mangrove_leaves|oak_leaves" : "oak_leaves";
            default -> switch (flora) {
                case BIRCH -> "birch_leaves";
                case TAIGA, OLD_TAIGA, SNOWY_TAIGA -> "spruce_leaves";
                default -> pick < 34 ? "flowering_azalea_leaves|oak_leaves"
                        : pick < 74 ? "azalea_leaves|oak_leaves" : "oak_leaves";
            };
        };
        return BlockBits.with(BlockBits.of(kind), "persistent", "true");
    }

    static BlockState tall(RoadsideFlora flora, int pick) {
        String[] kinds = switch (flora) {
            case PLAINS, OTHER -> new String[]{"tall_grass", "lilac", "peony"};
            case FOREST, BIRCH, FLOWER, MEADOW -> new String[]{"lilac", "peony", "rose_bush", "large_fern"};
            case DARK, PALE -> new String[]{"large_fern", "rose_bush"};
            case TAIGA, OLD_TAIGA -> new String[]{"large_fern"};
            case SAVANNA, SWAMP -> new String[]{"tall_grass"};
            case JUNGLE -> new String[]{"large_fern", "tall_grass"};
            case CHERRY -> new String[]{"peony", "lilac"};
            default -> null;
        };
        return kinds == null ? null : BlockBits.of(kinds[pick % kinds.length]);
    }

    public static void sprout(RoadTerrain terrain, Point p, RoadStyle style, int near, long salt) {
        var ground = terrain.column(p);
        if (!ground.valid() || ground.water() || ground.sea() || Math.abs(ground.y() - near) > 4
                || !RoadBlocks.naturalGround(ground.state()))
            return;
        var flora = RoadsideFlora.of(RegionBiomes.sample(terrain.level, p.x(), ground.y(), p.z()));
        int kind = blotch(salt + 61, p.x(), p.z()), pick = roll(salt + 62, p.x(), p.z(), 100);
        BlockState state;
        int height = 1;
        if (style == RoadStyle.DESERT || style == RoadStyle.BADLANDS)
            state = pick < 40 ? Blocks.DEAD_BUSH.defaultBlockState() : null;
        else if (kind > 58) {
            state = leaves(style, flora, roll(salt + 63, p.x(), p.z(), 100));
            height = pick < 38 ? 2 : 1;
        } else if (kind < 26)
            state = tall(flora, pick);
        else
            state = flora.plant(salt + 64, p.x() / 2, p.z() / 2);
        if (state != null) grow(terrain, p, ground.y(), state, height);
    }

    static boolean grow(RoadTerrain terrain, Point p, int floor, BlockState state, int height) {
        var level = terrain.level;
        var pos = new BlockPos(p.x(), floor, p.z());
        var ground = level.getBlockState(pos);
        if (RoadCompat.hasBlockEntity(ground) || !RoadBlocks.naturalGround(ground)
                || !ground.isFaceSturdy(level, pos, Direction.UP)
                || terrain.protectedAt(p, floor, floor + 2, false))
            return false;
        var above = level.getBlockState(pos.above());
        boolean bush = state.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock;
        if (bush && !RoadBlocks.softVerge(ground)) return false;
        if (above.getBlock() instanceof DoublePlantBlock || !(above.isAir() || bush && RoadBlocks.softCover(above)))
            return false;
        boolean two = state.getBlock() instanceof DoublePlantBlock;
        if ((two || height > 1) && !level.getBlockState(pos.above(2)).isAir()) {
            if (two) return false;
            height = 1;
        }
        if (!bush && !state.canSurvive(level, pos.above())) return false;
        level.setBlock(pos.above(), state, 2);
        if (two)
            level.setBlock(pos.above(2), BlockBits.with(state, "half", "upper"), 2);
        else if (height > 1) level.setBlock(pos.above(2), state, 2);
        return true;
    }

    private enum Scene { BED, BOULDER, TRUNK, BENCH, BARRELS, PLANTER, LAMP, DRY }

    private static Scene pick(RoadStyle style, boolean settled, int roll) {
        if (style == RoadStyle.DESERT || style == RoadStyle.BADLANDS)
            return settled && roll < 22 ? Scene.BARRELS : settled && roll < 40 ? Scene.LAMP : Scene.DRY;
        if (settled) return roll < 30 ? Scene.BED
                : roll < 44 ? Scene.BENCH
                        : roll < 58 ? Scene.BARRELS
                                : roll < 72 ? Scene.PLANTER : roll < 88 ? Scene.LAMP : Scene.BOULDER;
        return switch (style) {
            case SNOWY -> roll < 34 ? Scene.BED : roll < 70 ? Scene.BOULDER : Scene.TRUNK;
            case SAVANNA -> roll < 52 ? Scene.BED : roll < 74 ? Scene.BOULDER : Scene.TRUNK;
            case DEEP_FOREST -> roll < 38 ? Scene.BED : roll < 62 ? Scene.BOULDER : Scene.TRUNK;
            default -> roll < 56 ? Scene.BED : roll < 76 ? Scene.BOULDER : roll < 93 ? Scene.TRUNK : Scene.BENCH;
        };
    }

    private static boolean dry(RoadStyle style) { return style == RoadStyle.DESERT || style == RoadStyle.BADLANDS; }

    void plan(Route route, RouteCharacter look, int from, int to) {
        boolean ancient = look.importance() == RouteImportance.ANCIENT;
        for (int side = -1; side <= 1; side += 2) {
            long salt = dressing.salt(route, side > 0 ? 0xdec1 : 0xdec2);
            for (int cell = Math.floorDiv(from - 9, CELL); cell <= Math.floorDiv(to + 9, CELL); cell++) {
                int t = cell * CELL + roll(salt, cell, 0, CELL - 3);
                int busy = field(salt + 1, cell, 0, 5, 2);
                boolean settled = !ancient && RoadsideDressing.toVillage(look, t) <= 150;
                if (roll(salt + 2, cell, 0, 100) >= (settled ? 84 : ancient ? 46 : route.width() <= 3 ? 66 : 74)
                        + (busy - 50) / 2)
                    continue;
                var style = look.mixedStyle(t, roll(salt + 4, cell, 0, 100));
                var scene = pick(style, settled, roll(salt + 3, cell, 0, 100));
                for (int shift : SHIFTS) {
                    int at = t + shift;
                    if (!route.contains(at) || !furniture.open(route, at)) continue;
                    var set = new Set(route, look, at, side, style, salt + cell * 31L);
                    if (!set.whole(scene)) {
                        // If none of the nearby sites is flat enough, fall back to plants.
                        if (shift != SHIFTS[SHIFTS.length - 1] || !set.valid) continue;
                        if (set.mine) {
                            set.build(dry(style) ? Scene.DRY : Scene.BED);
                            set.finish();
                        }
                        break;
                    }
                    if (set.mine && set.build(scene)) set.finish();
                    break;
                }
            }
        }
    }

    /** A scene being laid out. Rows run along the road, columns away from it, counted from the boundary column. */
    private final class Set {
        final Route route;
        final RouteCharacter look;
        final int t, side, across;
        final RoadStyle style;
        final long salt;
        final Point base;
        final int ground;
        final boolean valid;
        boolean mine;
        final List<RoadsideDressing.Part> parts = new ArrayList<>();
        final List<RoadsideDressing.Foot> feet = new ArrayList<>();
        final List<Object[]> plants = new ArrayList<>();
        final Direction along, out;

        Set(Route route, RouteCharacter look, int t, int side, RoadStyle style, long salt) {
            this.route = route;
            this.look = look;
            this.t = t;
            this.side = side;
            this.style = style;
            this.salt = salt;
            int column = furniture.boundaryColumn(route, t, side),
                    clear = terrain.finish.edge(route, t, side) + 2 * side;
            base = terrain.survey(route).point(t, side < 0 ? Math.min(column, clear) : Math.max(column, clear));
            across = base.across(route.eastWest());
            Integer level = furniture.level(base, furniture.grade(route, t));
            valid = level != null;
            ground = valid ? level : 0;
            mine = terrain.owns(base);
            along = RoadBlocks.direction(route.eastWest(), 1);
            out = RoadBlocks.direction(!route.eastWest(), side);
        }

        Point at(int r, int k) {
            return route.eastWest() ? new Point(t + r, across + k * side) : new Point(across + k * side, t + r);
        }

        // The rows and columns a scene covers with blocks that must stand together on level ground.
        private int[] size(Scene scene) {
            return switch (scene) {
                case BED -> new int[]{0, 0, 0};
                case BOULDER, DRY -> new int[]{0, 1, 1};
                case TRUNK -> new int[]{-1, 2, 0};
                case BENCH -> new int[]{-1, 3, 0};
                case BARRELS -> new int[]{0, 2, 1};
                case PLANTER -> new int[]{-1, 1, 2};
                case LAMP -> new int[]{-1, 1, 0};
            };
        }

        boolean whole(Scene scene) {
            if (!valid) return false;
            var size = size(scene);
            int cx = base.x() >> 4, cz = base.z() >> 4;
            for (int r = size[0]; r <= size[1]; r++)
                for (int k = 0; k <= size[2]; k++) {
                    Point p = at(r, k);
                    if ((p.x() >> 4) != cx || (p.z() >> 4) != cz) return false;
                    Integer level = furniture.level(p, furniture.grade(route, t + r));
                    if (level == null || level != ground || furniture.crowded(route, p) || dressing.built(p))
                        return false;
                }
            return true;
        }

        boolean build(Scene scene) {
            var size = size(scene);
            for (int r = size[0]; r <= size[1]; r++)
                for (int k = 0; k <= size[2]; k++) {
                    Point p = at(r, k);
                    if (!dressing.free(p) || dressing.nearSign(p, 2)) return false;
                }
            var area = look.region(t).timber();
            var wood = BridgeLook.Timber.of(style, area, terrain.materials);
            var flora = dressing.flora(base, ground);
            switch (scene) {
                case BED -> bed(flora, 3, 70);
                case BOULDER -> {
                    boulder();
                    bed(flora, 2, 34);
                }
                case TRUNK -> {
                    if (!trunk(flora)) return false;
                    bed(flora, 3, 26);
                }
                case BENCH -> {
                    bench(wood);
                    bed(flora, 3, 40);
                }
                case BARRELS -> {
                    barrels(wood);
                    bed(flora, 2, 30);
                }
                case PLANTER -> planter(wood, flora);
                case LAMP -> {
                    lamp(wood);
                    bed(flora, 2, 30);
                }
                case DRY -> dry();
            }
            return true;
        }

        void put(int r, int k, int h, BlockState state) {
            if (state != null) parts.add(new RoadsideDressing.Part(at(r, k), ground + h, state, null, false));
        }

        void put(int r, int k, int h, Block block) { put(r, k, h, block.defaultBlockState()); }

        void foot(int r, int k) { feet.add(new RoadsideDressing.Foot(at(r, k), ground, false, false)); }

        void finish() {
            if (!parts.isEmpty()) dressing.add(parts, feet, null);
            var taken = new java.util.HashSet<Point>();
            for (var part : parts)
                if (taken.add(part.p())) dressing.claim(part.p(), false);
            for (var plant : plants) {
                Point p = (Point) plant[0];
                if (!terrain.owns(p) || !dressing.free(p) || furniture.crowded(route, p) || dressing.nearSign(p, 1))
                    continue;
                dressing.plant(p, ground, (BlockState) plant[1], (Integer) plant[2]);
                dressing.claim(p, false);
            }
        }

        void bed(RoadsideFlora flora, int reach, int thick) {
            if (!flora.green() && style != RoadStyle.SNOWY) return;
            boolean wide = thick >= 60;
            for (int r = -reach - 1; r <= reach + 1; r++)
                for (int k = -1; k <= (wide ? 3 : 2); k++) {
                    Point p = at(r, k);
                    double d = Math.hypot(r / (reach + .5), (k - 1) / 2.2);
                    int n = roll(salt + 71, p.x(), p.z(), 100);
                    if (d > 1.2 || n >= thick + 30 - 26 * d) continue;
                    boolean heart = d < .62 && k >= 0;
                    BlockState state;
                    int height = 1;
                    if (heart && roll(salt + 72, p.x(), p.z(), 100) < (wide ? 66 : 46)) {
                        state = leaves(style, flora, roll(salt + 73, r / 2, k, 100));
                        height = k >= 1 && roll(salt + 74, p.x(), p.z(), 100) < 34 ? 2 : 1;
                    } else if (style == RoadStyle.SNOWY)
                        continue;
                    else if (k >= 1 && roll(salt + 75, p.x(), p.z(), 100) < 28)
                        state = tall(flora, roll(salt + 76, 0, 0, 100));
                    else
                        state = flora.plant(salt + 77, Math.floorDiv(r, 2), 0);
                    if (state != null) plants.add(new Object[]{p, state, height});
                }
        }

        void boulder() {
            boolean cold = style == RoadStyle.SNOWY, dry = style == RoadStyle.SAVANNA;
            Block rock = cold ? Blocks.STONE : dry ? Blocks.GRANITE : Blocks.MOSSY_COBBLESTONE,
                    other = cold ? Blocks.ANDESITE : dry ? Blocks.COBBLESTONE : Blocks.STONE;
            Block cap = cold ? Blocks.STONE_SLAB : dry ? Blocks.GRANITE_SLAB : Blocks.MOSSY_COBBLESTONE_SLAB;
            foot(0, 0);
            foot(1, 0);
            foot(0, 1);
            foot(1, 1);
            put(0, 1, 1, rock);
            put(0, 1, 2, cap);
            put(1, 1, 1, other);
            put(0, 0, 1, cap);
            if (roll(salt + 81, 0, 0, 100) < 55)
                put(1, 0, 1, other == Blocks.STONE ? Blocks.STONE_SLAB : Blocks.ANDESITE_SLAB);
            if (!cold && !dry) put(1, 1, 2, BlockBits.of("moss_carpet"));
        }

        boolean trunk(RoadsideFlora flora) {
            var tree = flora.wildWood(roll(salt + 83, 0, 0, 100));
            if (tree == null) return false;
            var log = BlockBits.axis(tree.log().defaultBlockState(), RoadBlocks.axis(route.eastWest()));
            int length = 3 + roll(salt + 84, 0, 0, 2);
            boolean green = style != RoadStyle.SNOWY && style != RoadStyle.SAVANNA;
            for (int r = -1; r < length - 1; r++) {
                foot(r, 0);
                put(r, 0, 1, log);
                int top = roll(salt + 85, r, 0, 100);
                if (green && top < 56)
                    put(r, 0, 2, BlockBits.of("moss_carpet"));
                else if (green && top < 70) put(r, 0, 2, top < 63 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM);
            }
            var knot = BlockBits.of((tree == RoadsideFlora.Wood.CHERRY ? "cherry"
                    : tree == RoadsideFlora.Wood.SPRUCE ? "spruce" : "oak") + "_button|oak_button");
            put(roll(salt + 86, 0, 0, 2), -1, 1,
                    BlockBits.facing(BlockBits.with(knot, "face", "wall"), out.getOpposite()));
            return true;
        }

        void bench(BridgeLook.Timber wood) {
            var seat = BlockBits.facing(wood.stairs().defaultBlockState(), out);
            for (int r = -1; r <= 3; r++)
                foot(r, 0);
            put(0, 0, 1, seat);
            put(1, 0, 1, seat);
            put(-1, 0, 1, BlockBits.facing(wood.trap(), along.getOpposite()));
            put(2, 0, 1, BlockBits.facing(wood.trap(), along));
            put(3, 0, 1, BlockBits.axis(wood.log().defaultBlockState(), Direction.Axis.Y));
            put(3, 0, 2, wood.fence());
            put(3, 0, 3, wood.fence());
            put(3, 0, 4, lantern() ? Blocks.LANTERN.defaultBlockState() : wood.slab().defaultBlockState());
        }

        void barrels(BridgeLook.Timber wood) {
            var barrel = Blocks.BARREL.defaultBlockState();
            foot(0, 0);
            foot(1, 0);
            foot(0, 1);
            put(0, 1, 1, BlockBits.with(barrel, "facing", "up"));
            put(0, 1, 2, BlockBits.facing(barrel, out.getOpposite()));
            put(0, 0, 1, BlockBits.facing(barrel, out.getOpposite()));
            put(1, 0, 1, BlockBits.with(barrel, "facing", "up"));
            put(1, 0, 2, BlockBits.with(BlockBits.with(wood.trap(), "open", "false"), "half", "bottom"));
            if (lantern())
                put(0, 0, 2, Blocks.LANTERN);
            else
                put(0, 0, 2, wood.slab());
            if (roll(salt + 91, 0, 0, 2) == 0) {
                foot(2, 0);
                put(2, 0, 1, Blocks.COMPOSTER);
            }
        }

        void planter(BridgeLook.Timber wood, RoadsideFlora flora) {
            var bush = style == RoadStyle.SNOWY ? BlockBits.of("spruce_leaves[persistent=true]")
                    : BlockBits.of("flowering_azalea|poppy");
            for (int r = 0; r <= 1; r++) {
                foot(r, 1);
                put(r, 1, 1, RoadCompat.ROOTED_DIRT);
                put(r, 1, 2, r == 0 ? bush : style == RoadStyle.SNOWY ? bush : BlockBits.of("azalea|dandelion"));
                foot(r, 0);
                put(r, 0, 1, BlockBits.facing(wood.trap(), out.getOpposite()));
                foot(r, 2);
                put(r, 2, 1, BlockBits.facing(wood.trap(), out));
            }
            foot(-1, 1);
            put(-1, 1, 1, BlockBits.facing(wood.trap(), along.getOpposite()));
        }

        void lamp(BridgeLook.Timber wood) {
            var arm = wood.fence().defaultBlockState();
            foot(0, 0);
            var post = BlockBits.axis(wood.log().defaultBlockState(), Direction.Axis.Y);
            put(0, 0, 1, post);
            put(0, 0, 2, wood.fence());
            put(0, 0, 3, wood.fence());
            put(0, 0, 4, BlockBits.with(BlockBits.with(arm, along.getSerializedName(), "true"),
                    along.getOpposite().getSerializedName(), "true"));
            put(0, 0, 5, BlockBits.with(BlockBits.with(wood.trap(), "open", "false"), "half", "bottom"));
            for (int d = -1; d <= 1; d += 2) {
                var to = d < 0 ? along : along.getOpposite();
                put(d, 0, 4, BlockBits.with(arm, to.getSerializedName(), "true"));
                put(d, 0, 3, lantern() ? RoadCompat.hangingLantern() : null);
            }
            put(0, -1, 1, BlockBits.facing(wood.trap(), out.getOpposite()));
            foot(1, 0);
            put(1, 0, 1, style == RoadStyle.DESERT ? Blocks.SANDSTONE_SLAB
                    : style == RoadStyle.BADLANDS ? Blocks.RED_SANDSTONE_SLAB : Blocks.MOSSY_COBBLESTONE_SLAB);
        }

        void dry() {
            boolean red = style == RoadStyle.BADLANDS;
            foot(0, 0);
            foot(1, 0);
            foot(0, 1);
            foot(1, 1);
            put(0, 1, 1, red ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE);
            put(0, 1, 2, red ? Blocks.RED_SANDSTONE_SLAB : Blocks.SANDSTONE_SLAB);
            put(1, 1, 1, red ? Blocks.CUT_RED_SANDSTONE : Blocks.CUT_SANDSTONE);
            if (roll(salt + 93, 0, 0, 2) == 0) put(1, 1, 2, Blocks.POTTED_CACTUS);
            put(0, 0, 1, red ? Blocks.RED_SANDSTONE_SLAB : Blocks.SANDSTONE_SLAB);
            for (int r = -3; r <= 4; r++)
                for (int k = 0; k <= 3; k++)
                    if (roll(salt + 94, r, k, 100) < 20)
                        plants.add(new Object[]{at(r, k), Blocks.DEAD_BUSH.defaultBlockState(), 1});
        }

        private boolean lantern() { return RoadConfig.ROAD_LIGHTS.near(base.x(), base.z(), 8); }
    }
}
