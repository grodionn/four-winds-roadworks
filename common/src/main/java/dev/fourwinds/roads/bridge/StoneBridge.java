package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.BridgeBay;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadCell;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.gen.RoadMix;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.route.RouteSurvey;
import dev.fourwinds.roads.terrain.Column;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Build two narrow supports under each pier so water can pass between them.
 * The vault connects the arches under the parapets.
 */
final class StoneBridge {
    private enum Part { FOOT, SHAFT, PIER, RIB, BAND, PARAPET, POST, DECK }

    private static final int TIE = 9, TALL = 11;

    private StoneBridge() {}

    static boolean on(RoadMaterials palette) { return BridgeLook.on() && palette.usesLanterns(); }

    /** One tile and all that carries it. {@code look} is null on a viaduct over a dry hollow. */
    static void build(RoadTerrain terrain, RoadCell c, BridgeBay bay, BridgeLook look) {
        var survey = terrain.survey(c.route());
        var style = look != null ? look.style : terrain.character(c.route()).style(c.row());
        long salt = terrain.level.getSeed() ^ c.route().route() * 0x9e3779b97f4a7c15L;
        int t = c.row(), y = c.y();
        boolean half = look != null && look.slab(t), steps = look == null && c.rise() != 0, edge = c.edgeTile();
        boolean first = look != null ? t <= look.left : bay.left() == t || !survey.raised(t - 1),
                last = look != null ? t >= look.right : !survey.raised(t + 1);
        BlockState deck;
        if (edge)
            deck = stone(style, salt, c.point(), y, Part.PARAPET);
        else if (half)
            deck = cut(style, salt, t, c.offset(), "slab");
        else if (steps)
            deck = BlockBits.facing(cut(style, salt, t, c.offset(), "stairs"),
                    RoadBlocks.direction(c.route().eastWest(), c.rise()));
        else {
            deck = null;
            int in = look == null ? 9 : Math.min(t - look.left, look.right - t);
            if (in < 5 && roll(salt + 71, t, c.offset(), 100) < 92 - 18 * in) {
                var block = RoadMix.block(style, PAVED, salt, c.point().x(), c.point().z(), t, c.offset(), 2, 5, 0,
                        true, false);
                var own = terrain.swaps().swap(style, PAVED, block);
                if (own != null) block = own;
                if (block != null && !(block instanceof FallingBlock)
                        && block.defaultBlockState().requiresCorrectToolForDrops())
                    deck = block.defaultBlockState();
            }
            if (deck == null) deck = cut(style, salt, t, c.offset(), "");
        }
        set(terrain, c.point(), y, deck);
        boolean low = look != null && look.low();
        if (c.parapet()) parapet(terrain, c, style, salt, bay.support(t) || first || last, first || last,
                half || low && look.type != BridgeLook.Type.STONE_HUMP, steps);
        if (terrain.crossesAboveStreet(c.point(), c.ground().y(), y)) {
            if (edge) under(terrain, c, y - 1, stone(style, salt, c.point(), y - 1, Part.BAND));
            return;
        }
        if (first || last) {
            for (int h = y - 1; h >= y - 9; h--)
                if (!under(terrain, c, h,
                        stone(style, salt, c.point(), h,
                                edge && h == y - 1 ? Part.BAND : h <= c.ground().y() + 2 ? Part.FOOT : Part.SHAFT)))
                    return;
            return;
        }
        int s = pier(survey, bay, look, t), across = c.offset() + survey.center(t);
        var vault = new Vault(survey, bay, look, low, look == null ? Integer.MIN_VALUE / 4 : look.water);
        if (s != Integer.MIN_VALUE) {
            int l = leg(survey, s, t, -1, low), r = leg(survey, s, t, 1, low);
            if ((across == l || across == r) && (!low || t == s)) {
                for (int h = y - 1; h >= RoadGame.minY(terrain.level); h--) {
                    boolean foot = !c.ground().water() && h <= c.ground().y() + 2;
                    var state = h == y - 1 && edge
                            ? low ? cutStone(style, salt, c.point(), h, "ring", "")
                                    : stone(style, salt, c.point(), h, Part.BAND)
                            : stone(style, salt, c.point(), h, foot ? Part.FOOT : Part.PIER);
                    if (!under(terrain, c, h, state)) return;
                }
                return;
            }
            if (across > l && across < r && (!low || t == s) && look != null && c.ground().water())
                ties(terrain, c, style, salt, look.water, across == l + 1 ? -1 : across == r - 1 ? 1 : 0);
            if (across > l && across < r && !low) {
                int beam = 2;
                for (int d = 1; d <= beam; d++)
                    if (!under(terrain, c, y - d, stone(style, salt, c.point(), y - d, Part.SHAFT))) return;
                boolean corner = across == l + 1 || across == r - 1;
                var brace = corner ? BlockBits.with(BlockBits.facing(step(style, salt, c.point(), y),
                        RoadBlocks.direction(!c.route().eastWest(), across == l + 1 ? -1 : 1)), "half", "top") : null;
                if (corner) under(terrain, c, y - beam - 1, brace);
                int top = survey.grade(s), ground = Column.top(terrain.surveyed(survey.point(s, 0)));
                for (int h = top - TIE; h > ground + 4; h -= TIE) {
                    under(terrain, c, h, stone(style, salt, c.point(), h, Part.SHAFT));
                    if (corner) under(terrain, c, h - 1, brace);
                }
                return;
            }
        }
        vault.build(terrain, c, style, salt, across, edge);
    }

    private static void ties(RoadTerrain terrain, RoadCell c, RoadStyle style, long salt, int water, int corner) {
        int bed = PierFeet.bed(terrain, c.point(), water);
        for (int h = water - TIE / 2; h > bed + 3; h -= TIE) {
            if (!under(terrain, c, h, stone(style, salt, c.point(), h, Part.PIER))) return;
            if (corner != 0) under(terrain, c, h - 1, BlockBits.with(BlockBits.facing(step(style, salt, c.point(), h),
                    RoadBlocks.direction(!c.route().eastWest(), corner)), "half", "top"));
        }
    }

    static void span(RoadTerrain terrain, RoadCell c, BridgeBay bay, RoadStyle style, long salt, int water) {
        var survey = terrain.survey(c.route());
        new Vault(survey, bay, null, false, water).build(terrain, c, style, salt, c.offset() + survey.center(c.row()),
                c.edgeTile());
    }

    /**
     * The vault's thickness and drop use half blocks. On a sloping viaduct the curve follows the grade. On a
     * humped deck it follows the crown.
     */
    private static final class Vault {
        private static final int RIBS = 3, SPRING = 4;
        private final RouteSurvey survey;
        private final BridgeBay bay;
        private final BridgeLook look;
        private final boolean low, sloping;
        private final double mid, half;
        private final int crown, water, room, rise;

        Vault(RouteSurvey survey, BridgeBay bay, BridgeLook look, boolean low, int water) {
            this.survey = survey;
            this.bay = bay;
            this.look = look;
            this.low = low;
            sloping = look == null || look.type == BridgeLook.Type.VIADUCT;
            // The first and last open rows of the bay: a tall pier fills two rows, a low one or a bank fills one.
            int a = bay.left() + (!low && pier(survey, bay, look, bay.left()) != Integer.MIN_VALUE ? 2 : 1),
                    b = bay.right() - 1;
            mid = (a + b) / 2.0;
            half = Math.max(1, (b - a + 1) / 2.0);
            int top = Math.max(level((int) Math.floor(mid)), level((int) Math.ceil(mid)));
            crown = top;
            this.water = water;
            room = clamp(top - 1 - water, 0, 64);
            int width = bay.right() - bay.left();
            // Limit the rise of a low arch to the space above the water.
            rise = low ? Math.min(Math.min(3, 2 * room), (int) (1.3 * half))
                    : 2 * (int) (width <= 16 ? Math.min(6, (width - 2) * .5) : Math.min(10, (width - 2) * .44));
        }

        private int level(int t) { return look != null ? look.level(t) : survey.grade(t); }

        /** The lining at the crown. A stream just under the deck keeps its headroom for a boat. */
        private int skin(boolean edge) {
            return edge ? room >= 3 ? 2 : room >= 2 ? 1 : 0 : room >= 2 ? 1 : 0;
        }

        // The normalised distance is 0 at the crown and 1 at the pier. This is the drop along a quarter circle.
        private static double curve(double x) { return 1 - Math.sqrt(Math.max(0, 1 - x * x)); }

        /** Depth below the deck before adding a rib. Measure {@code across} from the route axis. */
        private int hang(int t, int across, boolean edge) {
            double fall = rise * curve(Math.min(1, Math.abs(t - mid) / half));
            if (!edge) fall = Math.min(fall, side(t, across));
            int d = skin(edge) + (int) Math.round(fall);
            if (!sloping) d += 2 * (level(t) - crown);
            int most = most(t);
            return clamp(d, edge ? Math.min(most, Math.min(1, skin(true))) : 0, most);
        }

        // With a single row of air over the water, a whole block would close it like a wall.
        private int most(int t) {
            return Math.min(room <= 1 ? 1 : Integer.MAX_VALUE, Math.max(0, 2 * (level(t) - 1 - water)));
        }

        // Beside a pier the vault springs from its two legs, so the way between them stays open.
        private double side(int t, int across) {
            int s = pier(survey, bay, look, t < mid ? bay.left() : bay.right());
            if (s == Integer.MIN_VALUE) return Integer.MAX_VALUE;
            int l = leg(survey, s, s, -1, low) + survey.center(t) - survey.center(s),
                    r = leg(survey, s, s, 1, low) + survey.center(t) - survey.center(s);
            return SPRING * curve(Math.min(1, Math.abs(2 * across - l - r) / (double) Math.max(1, r - l - 1)));
        }

        void build(RoadTerrain terrain, RoadCell c, RoadStyle style, long salt, int across, boolean edge) {
            int t = c.row(), y = c.y(), d = hang(t, across, edge);
            boolean bent = low && (t == bay.left() || t == bay.right()),
                    rib = !edge && skin(false) > 0 && (bent || (int) Math.abs(t - mid) % RIBS == 0);
            int inward = t < mid ? 1 : -1;
            Direction facing = null;
            if (!rib && d > 0 && d % 2 == 0) {
                if (!bent && Math.abs(t - mid) >= 1
                        && 2 * level(t + inward) - hang(t + inward, across, edge) > 2 * level(t) - d)
                    facing = RoadBlocks.direction(c.route().eastWest(), -inward);
                else if (!edge)
                    for (int k = -1; k <= 1; k += 2)
                        if (hang(t, across + k, false) < d && hang(t, across - k, false) >= d)
                            facing = RoadBlocks.direction(!c.route().eastWest(), -k);
            }
            if (rib) d = Math.min(d + 1, most(t));
            String kind = edge ? "ring" : rib ? "rib" : "lining";
            for (int k = 1; 2 * k <= d + 1; k++) {
                boolean last = 2 * k >= d;
                BlockState state = !last
                        ? stone(style, salt, c.point(), y - k, k == 1 && edge && !low ? Part.BAND : Part.RIB)
                        : d % 2 == 1
                                ? BlockBits.with(cutStone(style, salt, c.point(), y - k, kind, "_slab"), "type", "top")
                                : facing != null
                                        ? BlockBits.with(BlockBits.facing(
                                                cutStone(style, salt, c.point(), y - k, kind, "_stairs"), facing),
                                                "half", "top")
                                        : cutStone(style, salt, c.point(), y - k, kind, "");
                if (!under(terrain, c, y - k, state)) return;
            }
            if (rib && d == 2 && room >= 5 && c.offset() == 0 && t == (int) Math.floor(mid)
                    && RoadConfig.ROAD_LIGHTS.near(c.point().x(), c.point().z(), 8)
                    && RoadConfig.LIGHTS_AT_BRIDGES.near(c.point().x(), c.point().z(), 8))
                under(terrain, c, y - 2, RoadCompat.hangingLantern());
        }
    }

    private static BlockState cutStone(RoadStyle style, long salt, Point p, int y, String kind, String shape) {
        String name;
        if (sandy(style)) {
            String red = style == RoadStyle.BADLANDS ? "red_" : "";
            name = kind.equals("ring") ? "smooth_" + red + "sandstone"
                    : kind.equals("rib") && !shape.equals("_stairs") ? "cut_" + red + "sandstone" : red + "sandstone";
        } else if (!kind.equals("lining"))
            name = "polished_andesite";
        else {
            name = blotch(salt + 19, p.x() + p.z(), y * 2 + 9) < damp(style) ? "mossy_stone_bricks" : "stone_bricks";
            if (!shape.isEmpty()) name = name.replace("bricks", "brick");
        }
        return BlockBits.of(name + shape);
    }

    /** First row of the pier, or MIN_VALUE in the open span. */
    private static int pier(RouteSurvey survey, BridgeBay bay, BridgeLook look, int t) {
        for (int s : new int[]{bay.left(), bay.right()}) {
            if (t != s && t != s + 1) continue;
            boolean end = look != null ? s <= look.left || s >= look.right - 1
                    : !survey.raised(s - 1) || !survey.raised(s + 2);
            if (!end) return s;
        }
        return Integer.MIN_VALUE;
    }

    /** The two rows of a tall diagonal pier follow the same corners as the parapet. A low pier has just one row. */
    private static int leg(RouteSurvey survey, int s, int t, int side, boolean low) {
        var span = survey.built(s);
        if (span != null && span.diagonalStone() != null) return span.diagonalStone().rim(t, side);
        if (low) return survey.center(s) + rim(survey, s, side);
        int a = survey.center(s) + rim(survey, s, side), b = survey.center(s + 1) + rim(survey, s + 1, side);
        return side < 0 ? Math.max(a, b) : Math.min(a, b);
    }

    private static int rim(RouteSurvey survey, int t, int side) {
        int o = edge(5, side);
        while (Math.abs(o) < 6 && survey.deckDepth(t, o + side) >= 0)
            o += side;
        return o;
    }

    // Keep the top of the parapet one block above the surface, including half steps.
    private static void parapet(RoadTerrain terrain, RoadCell c, RoadStyle style, long salt, boolean post, boolean end,
            boolean half, boolean steps) {
        var p = c.point();
        int y = c.y() + 1;
        if (post) {
            set(terrain, p, y, stone(style, salt, p, y, Part.POST));
            if (end) set(terrain, p, ++y, stone(style, salt, p, y, Part.POST));
            boolean lit = RoadConfig.ROAD_LIGHTS.near(p.x(), p.z(), 8)
                    && RoadConfig.LIGHTS_AT_BRIDGES.near(p.x(), p.z(), 8);
            set(terrain, p, y + 1, lit ? Blocks.LANTERN.defaultBlockState() : slab(style, salt, p, y + 1));
        } else if (half || steps)
            set(terrain, p, y, slab(style, salt, p, y));
        else
            set(terrain, p, y, stone(style, salt, p, y, Part.PARAPET));
    }

    static void fittings(RoadTerrain terrain, RouteSurvey survey, BridgeLook look, BridgeBay bay, int t, int side,
            int outside) {
        long salt = terrain.level.getSeed() ^ survey.route.route() * 0x9e3779b97f4a7c15L;
        var style = look.style;
        boolean ew = survey.route.eastWest();
        var outward = RoadBlocks.direction(!ew, side);
        int y = look.level(t);
        var p = survey.point(t, outside);
        if (bay.support(t) && terrain.owns(p)) {
            BridgeDress.set(terrain, p, y,
                    BlockBits.with(BlockBits.facing(step(style, salt, p, y), outward.getOpposite()), "half", "top"),
                    terrain.materials);
            if (BlockBits.of("stone_button") != null) BridgeDress.set(terrain, p, y + 1,
                    BlockBits.facing(BlockBits.with(BlockBits.of("stone_button"), "face", "wall"), outward),
                    terrain.materials);
        }
        feet(terrain, survey, look, bay, t, side, style, salt);
        int s = pier(survey, bay, look, t);
        if (s == Integer.MIN_VALUE || look.low()) return;
        var q = survey.point(t, leg(survey, s, t, side, false) + side - survey.center(t));
        if (!terrain.owns(q)) return;
        int ground = Column.top(terrain.surveyed(q)), height = look.level(s) - ground;
        if (height < TALL) return;
        int top = ground + height * 2 / 5;
        if (!BridgeDress.set(terrain, q, top, BlockBits.facing(step(style, salt, q, top), outward.getOpposite()),
                terrain.materials))
            return;
        for (int h = top - 1; h > RoadGame.minY(terrain.level); h--)
            if (!BridgeDress.set(terrain, q, h, stone(style, salt, q, h, h <= ground + 3 ? Part.FOOT : Part.SHAFT),
                    terrain.materials))
                return;
    }

    private static void feet(RoadTerrain terrain, RouteSurvey survey, BridgeLook look, BridgeBay bay, int t, int side,
            RoadStyle style, long salt) {
        boolean low = look.low(), ew = survey.route.eastWest();
        for (int s : new int[]{bay.left(), bay.right()}) {
            int last = low ? s : s + 1;
            if (t < s - 1 || t > last + 1 || pier(survey, bay(survey, s, bay), look, s) != s) continue;
            int row = clamp(t, s, last), line = leg(survey, s, row, side, low);
            // A narrow opening keeps its whole width at the surface, for a boat.
            boolean wide = bay.right() - bay.left() >= 8;
            for (int k = -1; k <= 1; k++) {
                if (t == row && k == 0) continue;
                boolean corner = t != row && k != 0;
                var p = survey.point(t, line + k - survey.center(t));
                if (!terrain.owns(p)) continue;
                var leg = corner ? null : t != row ? RoadBlocks.direction(ew, row - t) : RoadBlocks.direction(!ew, -k);
                boolean wet = Column.wet(terrain.surveyed(p));
                int from = wet ? look.water : look.level(s) - 4, bed = PierFeet.bed(terrain, p, from),
                        height = (wet ? look.water : look.level(s)) - bed, top;
                if (wet)
                    top = corner ? height >= 5 ? bed + 2 : bed : height >= 2 ? look.water - (wide ? 0 : 1) : bed;
                else
                    top = corner ? bed : height >= 9 ? bed + 2 : height >= 5 ? bed + 1 : bed;
                PierFeet.column(terrain, p, bed, top, leg,
                        h -> stone(style, salt, p, h, h <= bed + 2 ? Part.FOOT : Part.PIER),
                        h -> corner ? slab(style, salt, p, h) : step(style, salt, p, h));
            }
        }
    }

    private static BridgeBay bay(RouteSurvey survey, int s, BridgeBay near) {
        var span = survey.span(s);
        return span != null && span.bay() != null ? span.bay() : near;
    }

    private static boolean under(RoadTerrain terrain, RoadCell c, int y, BlockState state) {
        var pos = new BlockPos(c.point().x(), y, c.point().z());
        var old = terrain.level.getBlockState(pos);
        boolean wet = RoadBlocks.water(old);
        if (RoadCompat.hasBlockEntity(old)
                || !(old.isAir() || wet || old.is(RoadBlocks.ICE) || RoadBlocks.canClear(old))
                || terrain.protectedAt(c.point(), y, y, c.route().entersStreet(c.row()), c.streetVerge()))
            return false;
        set(terrain, c.point(), y, BlockBits.with(state, "waterlogged", String.valueOf(wet)));
        return true;
    }

    private static void set(RoadTerrain terrain, Point p, int y, BlockState state) { terrain.put(p, y, state); }

    private static int damp(RoadStyle style) {
        return style == null ? 20 : switch (style) {
            case JUNGLE, WETLAND -> 52;
            case DEEP_FOREST -> 40;
            case SNOWY, SAVANNA -> 6;
            default -> 22;
        };
    }

    private static boolean sandy(RoadStyle style) { return style == RoadStyle.DESERT || style == RoadStyle.BADLANDS; }

    private static BlockState stone(RoadStyle style, long salt, Point p, int y, Part part) {
        int v = roll(salt ^ y * 0x9e3779b97f4a7c15L, p.x(), p.z(), 100),
                patch = blotch(salt + 37, p.x() + p.z(), y * 2);
        boolean moss = blotch(salt + 19, p.x() + p.z(), y * 2 + 9) < damp(style);
        if (sandy(style)) {
            String red = style == RoadStyle.BADLANDS ? "red_" : "", other = style == RoadStyle.BADLANDS ? "" : "red_";
            return BlockBits.of(switch (part) {
                case FOOT -> v < 70 ? red + "sandstone" : "smooth_" + red + "sandstone";
                case BAND -> "cut_" + other + "sandstone";
                case POST -> "chiseled_" + red + "sandstone";
                case PIER -> "cut_" + red + "sandstone";
                case SHAFT, RIB -> patch > 62 ? red + "sandstone" : "cut_" + red + "sandstone";
                default -> "smooth_" + red + "sandstone";
            });
        }
        return BlockBits.of(switch (part) {
            case FOOT -> v < 48 ? "mossy_cobblestone" : v < 82 ? "cobblestone" : "mossy_stone_bricks";
            case PIER ->
                blotch(salt + 19, p.x() + p.z(), y * 2 + 9) < damp(style) + 14 ? "mossy_stone_bricks" : "stone_bricks";
            case BAND -> "deepslate_tiles|polished_blackstone_bricks";
            case POST -> "polished_andesite";
            case SHAFT, RIB -> patch > 70 ? v < 55 ? "andesite" : "cobblestone"
                    : moss ? "mossy_stone_bricks" : v > 93 ? "cracked_stone_bricks" : "stone_bricks";
            default -> moss ? "mossy_stone_bricks" : "stone_bricks";
        });
    }

    private static BlockState cut(RoadStyle style, long salt, int t, int offset, String shape) {
        int patch = (blotch(salt + 41, t, offset) * 65 + roll(salt + 43, t, offset, 100) * 35) / 100;
        String name;
        if (sandy(style)) {
            String red = style == RoadStyle.BADLANDS ? "red_" : "";
            name = patch > 60 ? red + "sandstone" : "smooth_" + red + "sandstone";
            if (shape.isEmpty() && patch < 34) name = "cut_" + red + "sandstone";
        } else
            name = patch > 66 ? "andesite"
                    : patch > 52 ? "cobblestone" : patch < damp(style) * 2 / 3 ? "mossy_stone_bricks" : "stone_bricks";
        return BlockBits.of(shape.isEmpty() ? name : name.replace("bricks", "brick") + "_" + shape);
    }

    private static BlockState slab(RoadStyle style, long salt, Point p, int y) {
        if (sandy(style))
            return BlockBits.of(style == RoadStyle.BADLANDS ? "smooth_red_sandstone_slab" : "smooth_sandstone_slab");
        return BlockBits.of(blotch(salt + 19, p.x() + p.z(), y * 2 + 9) < damp(style) ? "mossy_stone_brick_slab"
                : "stone_brick_slab");
    }

    private static BlockState step(RoadStyle style, long salt, Point p, int y) {
        if (sandy(style))
            return BlockBits.of(style == RoadStyle.BADLANDS ? "red_sandstone_stairs" : "sandstone_stairs");
        return BlockBits.of(blotch(salt + 19, p.x() + p.z(), y * 2 + 9) < damp(style) ? "mossy_stone_brick_stairs"
                : "stone_brick_stairs");
    }
}
