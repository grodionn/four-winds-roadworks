package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.roadside.RoadsideFlora;
import dev.fourwinds.roads.roadside.Trees;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Draw one chunk at a time. The local axes run along the road ({@code u}), away from it ({@code v})
 * and up ({@code h}). The top ground block is at height zero.
 * In a {@link BlockBits} pattern, {@code @f @k @l @r} mean front (road), back, left and right.
 * Use {@code @u @v} for axes and {@code %} for a name in the regional {@link Palette}.
 */
final class BuildSketch {
    record Palette(String wood, String dark, Map<String, String> stone, RoadStyle style) {
        Palette(String wood, String dark, Map<String, String> stone) { this(wood, dark, stone, RoadStyle.TEMPERATE); }

        Palette in(RoadStyle style) { return new Palette(wood, dark, stone, style); }
    }

    private record Cell(int u, int v, int h) {}

    private static final int TOLERANCE = 2;
    private static final Pattern NAME = Pattern.compile("%([a-z]{1,2})");
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    final Point origin;
    final int base;
    final long salt;
    private final boolean eastWest;
    private final int side, flip;
    private final Palette palette;
    private final Map<Cell, BlockState> blocks = new LinkedHashMap<>();
    /** Leaves, vines and plants: they take only empty places and hold nothing up. */
    private final HashSet<Cell> soft = new HashSet<>();
    private int rolls;
    private int w = Integer.MAX_VALUE, d = Integer.MAX_VALUE;

    BuildSketch(Point origin, int base, boolean eastWest, int side, int flip, Palette palette, long salt) {
        this.origin = origin;
        this.base = base;
        this.eastWest = eastWest;
        this.side = side;
        this.flip = flip;
        this.palette = palette;
        this.salt = salt;
    }

    void size(int w, int d) {
        this.w = w;
        this.d = d;
    }

    private boolean outside(int u, int v) { return w != Integer.MAX_VALUE && (u < 0 || v < 0 || u >= w || v >= d); }

    RoadStyle style() { return palette.style(); }

    String wood() { return palette.wood(); }

    Point at(int u, int v) {
        return eastWest ? new Point(origin.x() + u * flip, origin.z() + v * side)
                : new Point(origin.x() + v * side, origin.z() + u * flip);
    }

    /** Calls consume the drawing's random sequence. Changing their order changes existing layouts. */
    int roll(int bound) {
        return RoadLayout.roll(salt + 7919, rolls++, origin.x() * 31 + origin.z(), bound);
    }

    boolean chance(int percent) { return roll(100) < percent; }

    String any(String... specs) { return specs[roll(specs.length)]; }

    Direction direction(char c) {
        return switch (c) {
            case 'f' -> RoadBlocks.direction(!eastWest, -side);
            case 'k' -> RoadBlocks.direction(!eastWest, side);
            case 'l' -> RoadBlocks.direction(eastWest, -flip);
            default -> RoadBlocks.direction(eastWest, flip);
        };
    }

    private BlockState read(String spec) {
        if (spec.indexOf('%') >= 0) {
            var found = NAME.matcher(spec);
            var out = new StringBuilder();
            int last = 0;
            while (found.find()) {
                String key = found.group(1);
                out.append(spec, last, found.start()).append(
                        key.equals("w") ? palette.wood() : key.equals("d") ? palette.dark() : palette.stone().get(key));
                last = found.end();
            }
            spec = out.append(spec.substring(last)).toString();
        }
        int i;
        while ((i = spec.indexOf('@')) >= 0) {
            char c = spec.charAt(i + 1);
            String word = switch (c) {
                case 'u' -> eastWest ? "x" : "z";
                case 'v' -> eastWest ? "z" : "x";
                case 's' -> eastWest ? "east_west" : "north_south";
                case 't' -> eastWest ? "north_south" : "east_west";
                default -> direction(c).getSerializedName();
            };
            spec = spec.substring(0, i) + word + spec.substring(i + 2);
        }
        return BlockBits.of(spec);
    }

    void put(int u, int v, int h, String spec) {
        var state = read(spec);
        if (state == null || outside(u, v)) return;
        var cell = new Cell(u, v, h);
        blocks.put(cell, state);
        soft.remove(cell);
    }

    /** Leaves or a plant: only where nothing else is drawn, and only into empty air. */
    void grow(int u, int v, int h, String spec) {
        var cell = new Cell(u, v, h);
        if (blocks.containsKey(cell)) return;
        var state = read(spec);
        if (state == null || outside(u, v)) return;
        blocks.put(cell, BlockBits.with(state, "persistent", "true"));
        soft.add(cell);
    }

    void tall(int u, int v, int h, String spec) {
        if (blocks.containsKey(new Cell(u, v, h)) || blocks.containsKey(new Cell(u, v, h + 1))) return;
        grow(u, v, h, spec + "[half=lower]");
        grow(u, v, h + 1, spec + "[half=upper]");
    }

    void clear(int u, int v, int h) {
        var cell = new Cell(u, v, h);
        blocks.remove(cell);
        soft.remove(cell);
    }

    boolean has(int u, int v, int h) { return blocks.containsKey(new Cell(u, v, h)); }

    void post(int u, int v, int from, int to, String spec) {
        for (int h = from; h <= to; h++)
            put(u, v, h, spec);
    }

    void box(int u0, int u1, int v0, int v1, int h0, int h1, String... specs) {
        for (int h = h0; h <= h1; h++)
            for (int v = v0; v <= v1; v++)
                for (int u = u0; u <= u1; u++)
                    put(u, v, h, specs.length == 1 ? specs[0] : any(specs));
    }

    void walls(int u0, int u1, int v0, int v1, int h0, int h1, String... specs) {
        for (int h = h0; h <= h1; h++)
            for (int v = v0; v <= v1; v++)
                for (int u = u0; u <= u1; u++)
                    if (u == u0 || u == u1 || v == v0 || v == v1)
                        put(u, v, h, specs.length == 1 ? specs[0] : any(specs));
    }

    void crown(int u, int v, int h, double r, double high, String... leaves) {
        int n = (int) Math.ceil(r);
        for (int a = -n; a <= n; a++)
            for (int b = -n; b <= n; b++)
                for (int c = -(int) Math.ceil(high) + 1; c <= (int) Math.ceil(high); c++) {
                    // A little rounder than the bare numbers, so that a cap of leaves closes the top.
                    double wide = r + .25, tall = high + .4,
                            d = Math.sqrt((a * a + b * b) / (wide * wide) + c * c / (tall * tall));
                    if (d > 1.05 || d > .72 && chance(38)) continue;
                    grow(u + a, v + b, h + c, any(leaves));
                }
    }

    private boolean owned(RoadTerrain terrain) {
        for (var cell : blocks.keySet())
            if (!terrain.owns(at(cell.u(), cell.v()))) return false;
        return true;
    }

    /**
     * Check the entire footprint before levelling. A failed tree removal can still cancel the build after other
     * logs have been cleared.
     */
    boolean build(RoadTerrain terrain, boolean fell) {
        if (blocks.isEmpty() || !owned(terrain)) return false;
        var level = terrain.level;
        var lows = new HashMap<Long, Integer>();
        var tops = new HashMap<Long, Integer>();
        for (var cell : blocks.keySet()) {
            long key = Column.key(cell.u(), cell.v());
            lows.merge(key, cell.h(), Math::min);
            tops.merge(key, cell.h(), Math::max);
        }
        var logs = new ArrayList<BlockPos>();
        var pos = new BlockPos.MutableBlockPos();
        for (long key : lows.keySet()) {
            int u = (int) (key >> 32), v = (int) key, low = lows.get(key), top = tops.get(key);
            Point p = at(u, v);
            var ground = terrain.column(p);
            boolean stands = low <= 2;
            if (!ground.valid() || ground.sea() || terrain.protectedAt(p, base - 4, base + top + 2, false))
                return false;
            if (stands && (ground.water() || Math.abs(ground.y() - base) > TOLERANCE)) return false;
            if (!stands && ground.y() >= base + low) return false;
            if (base + top + 2 >= RoadGame.maxY(level)) return false;
            for (int y = Math.min(ground.y(), base) + 1; y <= base + top + 1; y++) {
                var state = level.getBlockState(pos.set(p.x(), y, p.z()));
                if (state.isAir() || y <= ground.y()) continue;
                if (RoadCompat.hasBlockEntity(state) || !state.getFluidState().isEmpty()) return false;
                if (Trees.woody(state)) {
                    if (Trees.dressed(state) || !fell) return false;
                    logs.add(pos.immutable());
                } else if (!state.is(BlockTags.LEAVES) && !RoadBlocks.canClear(state)) return false;
            }
        }
        for (var log : logs)
            if (Trees.woody(level.getBlockState(log))) Trees.fell(terrain, log);
        // A trunk that would not fall belongs to something else.
        for (var log : logs)
            if (Trees.woody(level.getBlockState(log))) return false;
        for (long key : lows.keySet())
            if (lows.get(key) <= 2) level(terrain, at((int) (key >> 32), (int) key), base, base + tops.get(key) + 1);
        ease(terrain, lows);
        connect();
        // Place supports before plants. The survival check reads the blocks already in the world.
        for (var entry : blocks.entrySet())
            if (!soft.contains(entry.getKey())) set(terrain, entry.getKey(), entry.getValue());
        for (var entry : blocks.entrySet())
            if (soft.contains(entry.getKey())) set(terrain, entry.getKey(), entry.getValue());
        return true;
    }

    private void set(RoadTerrain terrain, Cell cell, BlockState state) {
        var level = terrain.level;
        Point p = at(cell.u(), cell.v());
        var pos = new BlockPos(p.x(), base + cell.h(), p.z());
        var old = level.getBlockState(pos);
        if (soft.contains(cell)) {
            if (!old.isAir() && !RoadBlocks.softCover(old)) return;
            boolean plant = !(state.is(BlockTags.LEAVES) || state.is(Blocks.VINE));
            if (plant && !(state.getBlock() instanceof DoublePlantBlock) && !state.canSurvive(level, pos)
                    && !(state.getBlock() instanceof net.minecraft.world.level.block.MushroomBlock))
                return;
            if (plant && level.getBlockState(pos.below()).isAir()) return;
        } else if (old.is(BlockTags.LEAVES)) terrain.canopy.cut(pos);
        terrain.decorate(pos, state);
    }

    boolean moors(RoadTerrain terrain) {
        for (var cell : blocks.keySet()) {
            if (cell.v() <= 0 || cell.h() < 1 || soft.contains(cell)) continue;
            Point p = at(cell.u(), cell.v());
            if (!terrain.owns(p) || !terrain.level.getBlockState(new BlockPos(p.x(), base + cell.h(), p.z())).isAir())
                return false;
        }
        return true;
    }

    /**
     * Water level is {@code base}. Submerged parts can replace only water.
     * The bank is {@code bank} blocks above that level.
     */
    void moor(RoadTerrain terrain, int bank) {
        connect();
        for (int pass = 0; pass < 2; pass++)
            for (var entry : blocks.entrySet()) {
                var cell = entry.getKey();
                if (soft.contains(cell) != (pass == 1)) continue;
                Point p = at(cell.u(), cell.v());
                if (!terrain.owns(p)) continue;
                var old = terrain.level.getBlockState(new BlockPos(p.x(), base + cell.h(), p.z()));
                if (cell.v() <= 0) {
                    var ground = terrain.column(p);
                    if (!ground.valid() || ground.water() || ground.y() != base + bank
                            || !old.isAir() && !RoadBlocks.softCover(old)
                            || terrain.protectedAt(p, base + bank, base + bank + 3, false))
                        continue;
                } else if (cell.h() < 1 ? !RoadBlocks.water(old) : !old.isAir()) continue;
                set(terrain, cell, entry.getValue());
            }
    }

    private static void level(RoadTerrain terrain, Point p, int y, int top) {
        var level = terrain.level;
        var ground = terrain.column(p);
        var pos = new BlockPos.MutableBlockPos();
        // Clear from the top down so tall plants never leave one half behind.
        for (int at = Math.max(top, ground.y() + 2); at > Math.min(ground.y(), y); at--) {
            if (at <= ground.y() && at <= y) break;
            var state = level.getBlockState(pos.set(p.x(), at, p.z()));
            if (state.isAir() || Trees.woody(state)) continue;
            if (state.is(BlockTags.LEAVES)) {
                if (at > top) continue;
                terrain.canopy.cut(pos.immutable());
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
        var skin = ground.state();
        if (ground.y() < y) {
            var fill = RoadBlocks.softVerge(skin) ? Blocks.DIRT.defaultBlockState() : skin;
            for (int at = ground.y(); at < y; at++)
                level.setBlock(pos.set(p.x(), at, p.z()), fill, 2);
        }
        if (ground.y() != y) level.setBlock(pos.set(p.x(), y, p.z()), skin, 2);
    }

    /** Limit the change in ground height to one block per row as the slope leaves the plot. */
    static int eased(int ground, int base, int d) {
        return clamp(ground, base - (d - 1), base + (d - 1));
    }

    private void ease(RoadTerrain terrain, Map<Long, Integer> lows) {
        var done = new HashSet<Long>();
        for (long key : lows.keySet())
            if (lows.get(key) <= 2) done.add(key);
        var ring = new ArrayList<>(done);
        for (int d = 1; d <= 2; d++) {
            var next = new ArrayList<Long>();
            for (long key : ring)
                for (int[] step : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int u = (int) (key >> 32) + step[0], v = (int) key + step[1];
                    if (!done.add(Column.key(u, v))) continue;
                    next.add(Column.key(u, v));
                    Point p = at(u, v);
                    if (!terrain.owns(p)) continue;
                    var ground = terrain.column(p);
                    int y = eased(ground.y(), base, d);
                    if (!ground.valid() || ground.water() || y == ground.y() || Math.abs(y - ground.y()) > 3
                            || terrain.protectedAt(p, Math.min(y, ground.y()) - 1, Math.max(y, ground.y()) + 2, false))
                        continue;
                    var above = terrain.level.getBlockState(new BlockPos(p.x(), ground.y() + 1, p.z()));
                    if (Trees.woody(above) || !(above.isAir() || RoadBlocks.canClear(above)) || !terrain.level
                            .getBlockState(new BlockPos(p.x(), ground.y(), p.z())).equals(ground.state()))
                        continue;
                    level(terrain, p, y, Math.max(y, ground.y()) + 2);
                }
            ring = next;
        }
    }

    // Fences, walls, panes and vines are joined here: the generator places blocks without telling their neighbours.
    private void connect() {
        for (var entry : new ArrayList<>(blocks.entrySet())) {
            var state = entry.getValue();
            if (state.getBlock() instanceof StairBlock) {
                blocks.put(entry.getKey(), BlockBits.with(state, "shape", corner(entry.getKey(), state)));
                continue;
            }
            String name = RoadApi.blockId(state.getBlock()).getPath();
            boolean fence = name.endsWith("_fence"), wall = name.endsWith("_wall"),
                    pane = name.endsWith("_pane") || name.equals("iron_bars");
            if (!fence && !wall && !pane) continue;
            var cell = entry.getKey();
            int joins = 0;
            for (var d : SIDES) {
                var other = blocks.get(toward(cell, d));
                if (other == null) continue;
                String with = RoadApi.blockId(other.getBlock()).getPath();
                boolean joined = fence && with.endsWith("_fence")
                        || (wall || pane)
                                && (with.endsWith("_wall") || with.endsWith("_pane") || with.equals("iron_bars"))
                        || other.canOcclude() && !with.endsWith("_stairs") && !with.endsWith("_slab")
                                && !with.endsWith("_wall") && !with.endsWith("_fence")
                                && !with.endsWith("_path") && !with.equals("farmland") && !with.endsWith("pumpkin");
                if (!joined) continue;
                state = BlockBits.with(state, d.getSerializedName(), wall ? "low" : "true");
                joins |= 1 << d.get2DDataValue();
            }
            if (wall) {
                boolean straight = (joins == 5 || joins == 10)
                        && !blocks.containsKey(new Cell(cell.u(), cell.v(), cell.h() + 1));
                state = BlockBits.with(state, "up", straight ? "false" : "true");
            }
            blocks.put(cell, state);
        }
    }

    // Use vanilla stair shapes at corners.
    private String corner(Cell cell, BlockState state) {
        var facing = state.getValue(StairBlock.FACING);
        var ahead = blocks.get(toward(cell, facing));
        if (stairs(ahead, state)) {
            var d = ahead.getValue(StairBlock.FACING);
            if (d.getAxis() != facing.getAxis() && turns(cell, state, d.getOpposite()))
                return d == facing.getCounterClockWise() ? "outer_left" : "outer_right";
        }
        var behind = blocks.get(toward(cell, facing.getOpposite()));
        if (stairs(behind, state)) {
            var d = behind.getValue(StairBlock.FACING);
            if (d.getAxis() != facing.getAxis() && turns(cell, state, d))
                return d == facing.getCounterClockWise() ? "inner_left" : "inner_right";
        }
        return "straight";
    }

    private static boolean stairs(BlockState other, BlockState state) {
        return other != null && other.getBlock() instanceof StairBlock
                && other.getValue(StairBlock.HALF) == state.getValue(StairBlock.HALF);
    }

    private boolean turns(Cell cell, BlockState state, Direction side) {
        var other = blocks.get(toward(cell, side));
        return !stairs(other, state) || other.getValue(StairBlock.FACING) != state.getValue(StairBlock.FACING);
    }

    private Cell toward(Cell cell, Direction d) {
        for (char c : new char[]{'f', 'k', 'l', 'r'})
            if (direction(c) == d)
                return new Cell(cell.u() + (c == 'l' ? -1 : c == 'r' ? 1 : 0),
                        cell.v() + (c == 'f' ? -1 : c == 'k' ? 1 : 0), cell.h());
        return cell;
    }

    private static Map<String, String> stones(String main, String accent, String brick, String worn, String small) {
        var out = new HashMap<String, String>();
        out.put("m", main);
        out.put("a", accent);
        out.put("b", brick);
        out.put("c", worn);
        String one = small(main), two = small(brick);
        out.put("ms", one + "_slab");
        out.put("mt", one + "_stairs");
        out.put("mw", one + "_wall");
        out.put("bs", two + "_slab");
        out.put("bt", two + "_stairs");
        out.put("bw", (small == null ? two : small) + "_wall");
        return out;
    }

    // Brick variants use the singular stem, e.g. stone_brick_stairs.
    private static String small(String block) {
        return block.endsWith("bricks") ? block.substring(0, block.length() - 1) : block;
    }

    private static final Map<String, String> MOSSY = stones("mossy_cobblestone", "stone", "stone_bricks",
            "mossy_stone_bricks", null),
            GREY = stones("cobblestone", "andesite", "stone_bricks", "cracked_stone_bricks", null),
            WARM = stones("cobblestone", "granite", "stone_bricks", "cobblestone", null),
            SAND = stones("sandstone", "cut_sandstone", "smooth_sandstone", "chiseled_sandstone", "sandstone"),
            RED = stones("red_sandstone", "cut_red_sandstone", "smooth_red_sandstone", "chiseled_red_sandstone",
                    "red_sandstone");

    private static final String PATH = "dirt_path|grass_path", TURF = "short_grass|grass";

    String ground(boolean open) {
        String path = open ? PATH : "coarse_dirt";
        return switch (style()) {
            case DESERT -> any("sandstone", "smooth_sandstone", "cut_sandstone", "packed_mud|sandstone", "coarse_dirt");
            case BADLANDS -> any("coarse_dirt", "packed_mud|terracotta", "red_sandstone", "terracotta", "coarse_dirt");
            case SAVANNA -> any(path, "coarse_dirt", "packed_mud|coarse_dirt", "coarse_dirt", path);
            case SNOWY -> any("gravel", "coarse_dirt", "%m", path, "snow_block");
            case JUNGLE -> any("podzol", "coarse_dirt", "%m", "moss_block|coarse_dirt", path);
            case WETLAND -> any("podzol", "coarse_dirt", "packed_mud|coarse_dirt", "%m", path);
            case CHERRY -> any("gravel", path, "%a", "%m", path);
            case DEEP_FOREST -> any("podzol", "coarse_dirt", "%m", path, "rooted_dirt|podzol");
            default -> any(path, path, "coarse_dirt", "%m", "gravel");
        };
    }

    String plant() {
        return switch (style()) {
            case DESERT, BADLANDS -> any("dead_bush", "short_dry_grass|dead_bush", "dead_bush");
            case SAVANNA -> any(TURF, TURF, TURF, "dandelion");
            case SNOWY -> any("fern", TURF);
            case JUNGLE -> any("fern", "fern", TURF, "moss_carpet");
            case WETLAND -> any("fern", TURF, "blue_orchid", "moss_carpet");
            case CHERRY ->
                any("pink_petals[flower_amount=4]|poppy", "pink_petals[flower_amount=2]|" + TURF, TURF, "pink_tulip");
            case DEEP_FOREST -> any("fern", "fern", TURF, "brown_mushroom", "moss_carpet");
            default -> any(TURF, TURF, "fern", "dandelion", "poppy", "cornflower", "oxeye_daisy");
        };
    }

    String leaf() {
        return switch (style()) {
            case DEEP_FOREST, SNOWY -> any("spruce_leaves", "spruce_leaves", "%w_leaves");
            case DESERT, BADLANDS, SAVANNA -> any("acacia_leaves", "azalea_leaves|acacia_leaves", "oak_leaves");
            case CHERRY -> any("cherry_leaves|birch_leaves", "azalea_leaves|birch_leaves", "oak_leaves");
            default -> any("%w_leaves", "%w_leaves", "oak_leaves", "azalea_leaves|oak_leaves",
                    chance(35) ? "flowering_azalea_leaves|oak_leaves" : "%w_leaves");
        };
    }

    private static String known(String wood, String other) {
        return BlockIds.block("minecraft:" + wood + "_planks") != null ? wood : other;
    }

    static Palette palette(RoadStyle style, RoadsideFlora flora, int pick) {
        return woods(style, flora, pick).in(style);
    }

    private static Palette woods(RoadStyle style, RoadsideFlora flora, int pick) {
        return switch (style) {
            case DESERT -> new Palette(pick < 60 ? "birch" : "acacia", "acacia", SAND);
            case BADLANDS -> new Palette(pick < 50 ? "acacia" : "dark_oak", "dark_oak", RED);
            case SAVANNA -> new Palette("acacia", pick < 50 ? "dark_oak" : "acacia", WARM);
            case SNOWY -> new Palette("spruce", "dark_oak", GREY);
            case JUNGLE -> new Palette("jungle", known("mangrove", "dark_oak"), MOSSY);
            case CHERRY -> new Palette(known("cherry", "birch"), "dark_oak", GREY);
            case WETLAND -> new Palette(pick < 55 ? known("mangrove", "dark_oak") : "spruce", "dark_oak", MOSSY);
            case DEEP_FOREST ->
                new Palette(flora == RoadsideFlora.TAIGA || flora == RoadsideFlora.OLD_TAIGA ? "spruce" : "dark_oak",
                        "spruce", MOSSY);
            default -> switch (flora) {
                case BIRCH -> new Palette("birch", "spruce", GREY);
                case TAIGA, OLD_TAIGA -> new Palette("spruce", "dark_oak", MOSSY);
                default -> new Palette(pick < 60 ? "oak" : "spruce", pick < 60 ? "spruce" : "dark_oak",
                        pick % 2 == 0 ? MOSSY : GREY);
            };
        };
    }
}
