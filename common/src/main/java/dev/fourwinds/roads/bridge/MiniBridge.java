package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.BridgeBay;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadCell;
import dev.fourwinds.roads.gen.RoadMix;
import dev.fourwinds.roads.gen.RoadPaving;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.roadside.RoadsideDecor;
import dev.fourwinds.roads.route.Ravines;
import dev.fourwinds.roads.route.RouteSurvey;
import dev.fourwinds.roads.structure.SiteDump;
import dev.fourwinds.roads.terrain.Column;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Short crossings over water or gaps. The deck can rise in half steps while its kerbs sit outside the road.
 * Very short crossings keep the road's existing grade.
 */
public final class MiniBridge {
    private static final int RUN = 2;
    private static final int ARCH = 5;
    /** Both end rows are over water. The next row beyond each end is a bank. */
    private final int left, right;
    // Heights in half blocks relative to base. A null profile follows the road.
    private final int base;
    private final int[] half;
    private final boolean brook;
    private final boolean timber;
    private final boolean boards;
    private final RoadStyle style;
    private final long salt;
    private final BridgeLook.Timber wood;

    private MiniBridge(int left, int right, int base, int[] half, boolean brook, boolean timber, RoadStyle style,
            long salt, BridgeLook.Timber wood) {
        this.left = left;
        this.right = right;
        this.base = base;
        this.half = half;
        this.brook = brook;
        this.timber = timber;
        this.style = style;
        this.boards = !timber && style != RoadStyle.DESERT && style != RoadStyle.BADLANDS
                && roll(salt + 95, left, 0, 100) < 55;
        this.salt = salt;
        this.wood = wood;
    }

    public static Optional<MiniBridge> find(RoadTerrain terrain, Route route, int t) {
        if (!BridgeLook.on() || !route.contains(t)) return Optional.empty();
        var survey = terrain.survey(route);
        if (survey.built(t) != null || survey.viaduct(t) != null) return Optional.empty();
        var bay = terrain.ravine(route, t);
        if (bay == null) return Optional.empty();
        int left = bay.left() + 1, right = bay.right() - 1, rows = right - left + 1;
        boolean endless = bay.endless();
        long salt = terrain.level.getSeed() ^ route.route() * 0x9e3779b97f4a7c15L;
        var look = terrain.character(route);
        // Use one reference row for the whole span so the material can't change at a chunk boundary.
        int own = endless ? t : clamp(left, route.start(), route.end());
        var style = look.style(own);
        boolean sandy = style == RoadStyle.DESERT || style == RoadStyle.BADLANDS;
        boolean timber = route.width() < 5 && !sandy && roll(salt + 91, endless ? 0 : left, 0, 100) >= 30;
        boolean brook = wet(terrain, survey.point((left + right) / 2, 0), survey.grade((left + right) / 2));
        var half = rows < 3 || endless || !alone(terrain, route, left, right)
                || !across(terrain, route, (left + right) / 2) ? null
                        : shape(rows, 2 * (survey.grade(right + 1) - survey.grade(left - 1)));
        // Red mangrove is too loud for a few planks over a brook.
        var wood = BridgeLook.Timber.of(style == RoadStyle.WETLAND ? RoadStyle.DEEP_FOREST : style,
                look.region(own).timber(), terrain.materials);
        return Optional.of(new MiniBridge(left, right, survey.grade(left - 1), half, brook, timber, style, salt, wood));
    }

    /** Both the hump and the difference in bank heights use half blocks. */
    private static int[] shape(int rows, int rise) {
        var half = new int[rows];
        for (int i = 0; i < rows; i++)
            half[i] = Math.min(rows < 5 ? 1 : 2, Math.min(i, rows - 1 - i));
        return rise == 0 ? half : BridgeBay.meeting(half, 0, rise);
    }

    private static boolean wet(RoadTerrain terrain, Point p, int y) {
        if (Column.wet(terrain.surveyed(p))) return true;
        if (terrain.atHand(p))
            for (int d = 1; d <= 4; d++)
                if (RoadBlocks.water(terrain.level.getBlockState(new BlockPos(p.x(), y - d, p.z())))) return true;
        return false;
    }

    // Leave a straight approach at either end before giving the deck its own profile.
    private static boolean alone(RoadTerrain terrain, Route route, int left, int right) {
        var survey = terrain.survey(route);
        for (int t = left - RUN; t <= right + RUN; t++) {
            if (!route.contains(t)) return false;
            for (int side = -1; side <= 1; side++) {
                Point p = survey.point(t, edge(route.width(), side < 0 ? -1 : 1) * Math.abs(side));
                for (Route other : terrain.network.near(new ChunkPos(p.x() >> 4, p.z() >> 4)))
                    if (other != route && other.mayReach(p, 2) && terrain.onRoad(other, p, 1)) return false;
            }
        }
        return true;
    }

    // Require the gap to cross the centre so a single unsupported corner doesn't trigger a bridge.
    private static boolean across(RoadTerrain terrain, Route route, int middle) {
        var survey = terrain.survey(route);
        for (int t = middle; t <= middle + 1; t++) {
            int open = 0;
            for (int side = -1; side <= 1; side++) {
                Point p = survey.point(t, edge(route.width(), side < 0 ? -1 : 1) * Math.abs(side));
                int surveyed = terrain.surveyed(p), y = survey.grade(t);
                if (Column.wet(surveyed) ? Column.top(surveyed) < y
                        : Column.top(surveyed) < y - 1 || Ravines.hollow(terrain, p, y))
                    open++;
            }
            if (open >= 2) return true;
        }
        return false;
    }

    private static boolean ashore(RoadTerrain terrain, Point p, int y) {
        return !Ravines.bare(terrain, p, y - 1) && !Ravines.bare(terrain, p, y - 2);
    }

    /** A shaped deck supplies its own steps. */
    public boolean shaped() { return half != null; }

    private boolean endless() { return right - left + 2 >= BridgeBay.ENDLESS; }

    private int at(int t) { return half == null ? 0 : half[clamp(t, left, right) - left]; }

    public int level(RouteSurvey survey, int t) { return half == null ? survey.grade(t) : base + Math.floorDiv(at(t) + 1, 2); }

    public boolean slab(int t) { return Math.floorMod(at(t), 2) == 1; }

    private int crown() { return half == null ? 0 : Math.max(half[(left + right) / 2 - left], 0); }

    void deck(RoadTerrain terrain, RoadCell c) {
        terrain.put(c.point(), c.y(), tread(terrain, c));
        if (!terrain.crossesAboveStreet(c.point(), c.ground().y(), c.y()))
            arch(terrain, c.route(), c.point(), c.row(), c.y());
    }

    // Step down from two courses at the bank to one, rounding the opening under the deck.
    private void arch(RoadTerrain terrain, Route route, Point p, int t, int y) {
        if (brook || endless() || Column.wet(terrain.surveyed(p))) return;
        int in = Math.min(t - left, right - t), courses = right - left + 1 < ARCH ? 1 - in : 2 - in;
        var bank = RoadBlocks.direction(route.eastWest(), t - left <= right - t ? -1 : 1);
        for (int k = 1; k <= courses; k++)
            if (!BridgeDress.set(terrain, p, y - k, k == courses ? stair(p, y - k, bank, true) : plain(route, p, y - k),
                    terrain.materials))
                return;
    }

    private BlockState tread(RoadTerrain terrain, RoadCell c) {
        int t = c.row();
        if (timber || boards && t > left && t < right) {
            boolean dark = roll(salt + 3, t, 0, 100) < 24;
            if (c.rise() != 0) return RoadPaving.floorState(c, wood.stairs());
            return (slab(t) ? dark ? wood.darkSlab() : wood.slab() : dark ? wood.dark() : wood.planks())
                    .defaultBlockState();
        }
        if (c.rise() != 0) return BlockBits.facing(rubble(c.point(), c.y(), "_stairs"),
                RoadBlocks.direction(c.route().eastWest(), c.rise()));
        if (slab(t)) return rubble(c.point(), c.y(), "_slab");
        // Continue the paving across the opening only if the material can support itself.
        if (roll(salt + 71, t, c.offset(), 100) < 70) {
            var block = RoadMix.block(style, PAVED, salt, c.point().x(), c.point().z(), t, c.offset(), 2, 5, 0, true,
                    false);
            var own = terrain.swaps().swap(style, PAVED, block);
            if (own != null) block = own;
            if (block != null && !(block instanceof FallingBlock)
                    && block.defaultBlockState().requiresCorrectToolForDrops())
                return block.defaultBlockState();
        }
        return rubble(c.point(), c.y(), "");
    }

    private BlockState rubble(Point p, int y, String shape) {
        int v = roll(salt ^ y * 0x9e3779b97f4a7c15L, p.x(), p.z(), 100);
        if (style == RoadStyle.DESERT || style == RoadStyle.BADLANDS) {
            String red = style == RoadStyle.BADLANDS ? "red_" : "";
            return BlockBits.of((v < 45 ? "smooth_" + red + "sandstone"
                    : shape.isEmpty() && v >= 80 ? "cut_" + red + "sandstone" : red + "sandstone") + shape);
        }
        int moss = switch (style) {
            case JUNGLE, WETLAND, DEEP_FOREST -> 40;
            case SNOWY, SAVANNA -> 6;
            default -> 22;
        };
        String name = v < moss ? "mossy_cobblestone"
                : v < moss + (100 - moss) * 45 / 100 ? "cobblestone"
                        : v < moss + (100 - moss) * 65 / 100 ? "andesite" : "stone_bricks";
        if (right - left + 1 >= ARCH)
            name = blotch(salt + 19, p.x() + p.z(), y * 2) < moss + 12 ? "mossy_stone_bricks" : "stone_bricks";
        return BlockBits.of(shape.isEmpty() ? name : name.replace("bricks", "brick") + shape);
    }

    private BlockState stair(Point p, int y, Direction facing, boolean upsideDown) {
        var state = BlockBits.facing(
                timber ? (upsideDown ? wood.stairs() : wood.darkStairs()).defaultBlockState() : rubble(p, y, "_stairs"),
                facing);
        return upsideDown ? BlockBits.with(state, "half", "top") : state;
    }

    static boolean fittings(RoadTerrain terrain, Route route) {
        var chunk = RoadCompat.center(terrain.level);
        int lo = route.eastWest() ? chunk.getMinBlockX() : chunk.getMinBlockZ();
        boolean placed = false;
        MiniBridge last = null;
        var survey = terrain.survey(route);
        for (int t = Math.max(route.start(), lo - GREEN - 1); t <= Math.min(route.end(), lo + 16 + GREEN); t++) {
            var mini = terrain.mini(route, t);
            if (mini == null) continue;
            // A crack a step wide only gets a floor.
            if (!mini.brook && mini.half == null && mini.right - mini.left < 2) continue;
            for (int side = -1; side <= 1; side += 2)
                mini.kerb(terrain, route, survey, t, side);
            placed = true;
            if (last != null && last.left == mini.left || mini.endless()) continue;
            last = mini;
            for (int side = -1; side <= 1; side += 2) {
                mini.pier(terrain, route, survey, mini.left - 1, side);
                mini.pier(terrain, route, survey, mini.right + 1, side);
            }
            if (SiteDump.wanted() && terrain.owns(survey.point(mini.left, 0)))
                SiteDump.note("mini " + SiteDump.xz(survey.point(mini.left, 0)) + " y=" + survey.grade(mini.left)
                        + " " + (route.eastWest() ? "x" : "z") + " rows=" + (mini.right - mini.left + 1) + " crown="
                        + mini.crown() + " " + (mini.brook ? "brook " : "gap ") + (mini.shaped() ? "shaped " : "plain ")
                        + (mini.timber ? "timber" : "stone") + " " + mini.style + " width=" + route.width());
            if (terrain.materials.usesLanterns()) mini.greenery(terrain, route, survey);
        }
        return placed;
    }

    /** Keep the kerb straight across a one-block jog. Follow the centre line on a diagonal crossing. */
    private int line(Route route, RouteSurvey survey, int t, int side) {
        int own = survey.center(t) + BridgeLook.outside(survey, t, side), out = own;
        if (endless()) return own;
        for (int row = left; row <= right; row++) {
            if (!route.contains(row)) return own;
            int at = survey.center(row) + BridgeLook.outside(survey, row, side);
            if (Math.abs(at - own) > 1) return own;
            if ((at - out) * side > 0) out = at;
        }
        return out;
    }

    private void kerb(RoadTerrain terrain, Route route, RouteSurvey survey, int t, int side) {
        if (!route.contains(t)) return;
        int road = survey.grade(t), y = level(survey, t), line = line(route, survey, t, side) - survey.center(t);
        for (int o = BridgeLook.outside(survey, t, side); o != line; o += side) {
            Point gap = survey.point(t, o);
            if (BridgeLook.crossed(terrain, route, gap)) continue;
            set(terrain, gap, y, rubble(gap, y, slab(t) ? "_slab" : ""));
            if (terrain.owns(gap)) arch(terrain, route, gap, t, y);
        }
        Point p = survey.point(t, line);
        if (!terrain.owns(p) || BridgeLook.crossed(terrain, route, p) || half == null && ashore(terrain, p, road))
            return;
        int up = t == left && at(t + 1) > at(t) ? 1 : t == right && at(t - 1) > at(t) ? -1 : 0;
        if (up != 0)
            set(terrain, p, y,
                    brook ? stair(p, y, RoadBlocks.direction(route.eastWest(), -up), true) : plain(route, p, y));
        else
            set(terrain, p, y, plain(route, p, y));
        arch(terrain, route, p, t, y);
        if (up != 0) {
            set(terrain, p, y + 1, stair(p, y + 1, RoadBlocks.direction(route.eastWest(), up), false));
            return;
        }
        // A row or two of water needs no kerb: the stones or logs lie flush with the road.
        if (right - left < 2) return;
        if (!slab(t)) set(terrain, p, y + 1, timber ? wood.darkSlab().defaultBlockState() : rubble(p, y + 1, "_slab"));
    }

    private BlockState plain(Route route, Point p, int y) {
        return timber ? BlockBits.axis(wood.log().defaultBlockState(), RoadBlocks.axis(route.eastWest()))
                : rubble(p, y, "");
    }

    private void pier(RoadTerrain terrain, Route route, RouteSurvey survey, int t, int side) {
        if (!route.contains(t)) return;
        // Stay aligned with the kerb even when the road shifts at the bank.
        int next = t < left ? left : right;
        int line = line(route, survey, next, side);
        if (half == null && ashore(terrain, survey.point(next, line - survey.center(next)), survey.grade(next))) return;
        Point p = survey.point(t, line - survey.center(t));
        if (terrain.onRoad(route, p, 0)) p = survey.point(t, BridgeLook.outside(survey, t, side));
        if (!terrain.owns(p) || BridgeLook.crossed(terrain, route, p)) return;
        int y = survey.grade(t), surveyed = terrain.surveyed(p), ground = Column.top(surveyed);
        if (ground > y + 2 || y - ground > 5) return;
        y = Math.max(y, ground);
        for (int h = ground + 1; h <= y; h++)
            if (!set(terrain, p, h, rubble(p, h, ""))) return;
        if (right - left < 2) return;
        boolean first = t < left, lamp = first == (roll(salt + 93, left, 0, 2) == 0 ? side < 0 : side > 0);
        if (timber) {
            if (!set(terrain, p, y + 1, BlockBits.axis(wood.post().defaultBlockState(), Direction.Axis.Y))) return;
            if (lamp && BridgeLook.lit(terrain, p)) set(terrain, p, y + 2, Blocks.LANTERN.defaultBlockState());
            return;
        }
        if (!lamp) {
            set(terrain, p, y + 1, rubble(p, y + 1, "_slab"));
            return;
        }
        if (!set(terrain, p, y + 1, rubble(p, y + 1, ""))) return;
        if (BridgeLook.lit(terrain, p))
            set(terrain, p, y + 2, Blocks.LANTERN.defaultBlockState());
        else
            set(terrain, p, y + 2, rubble(p, y + 2, "_slab"));
    }

    private static final int GREEN = 3;

    private void greenery(RoadTerrain terrain, Route route, RouteSurvey survey) {
        for (int end = -1; end <= 1; end += 2)
            for (int d = 1; d <= GREEN; d++)
                for (int side = -1; side <= 1; side += 2) {
                    int t = end < 0 ? left - d : right + d;
                    if (!route.contains(t)) continue;
                    int first = BridgeLook.outside(survey, t, side);
                    for (int k = d == 1 ? 1 : 0; k <= 2; k++) {
                        Point p = survey.point(t, first + side * k);
                        if (!terrain.owns(p) || roll(salt + 53, p.x(), p.z(), 100) >= 84 - 16 * d - 8 * k
                                || BridgeLook.crossed(terrain, route, p) || terrain.onRoad(route, p, 0))
                            continue;
                        RoadsideDecor.sprout(terrain, p, style, survey.grade(t), salt);
                    }
                }
    }

    private static boolean set(RoadTerrain terrain, Point p, int y, BlockState state) {
        return state != null && terrain.owns(p) && BridgeDress.set(terrain, p, y, state, terrain.materials);
    }
}
