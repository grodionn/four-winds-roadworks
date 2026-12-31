package dev.fourwinds.roads.roadside;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadMix;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.Route;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Weather exposed cuttings after grading the banks.
 * Sample only this chunk because neighbouring banks may still be untouched.
 */
public final class RockFaces {
    private static final int REACH = 9, TALLEST = 16;
    private final RoadTerrain terrain;
    private final List<Route> routes;
    private final int x0, z0;
    private final long salt;
    private final int[] top = new int[256], away = new int[256], deck = new int[256];
    private final RoadStyle[] style = new RoadStyle[256];

    private RockFaces(RoadTerrain terrain, List<Route> routes) {
        this.terrain = terrain;
        this.routes = routes;
        var chunk = RoadCompat.center(terrain.level);
        x0 = chunk.getMinBlockX();
        z0 = chunk.getMinBlockZ();
        salt = terrain.level.getSeed() ^ 0x5f3759dfL;
    }

    public static void dress(RoadTerrain terrain, List<Route> routes) {
        if (RoadMix.on(terrain)) new RockFaces(terrain, routes).dress();
    }

    private void dress() {
        boolean any = false;
        for (int i = 0; i < 256; i++)
            any |= read(i);
        if (!any) return;
        int[] was = top.clone();
        for (int i = 0; i < 256; i++)
            if (away[i] > 1) crumble(i, was);
        for (int i = 0; i < 256; i++)
            if (away[i] > 0) rock(i);
        for (int i = 0; i < 256; i++)
            if (away[i] > 0) foot(i);
        for (int i = 0; i < 256; i++)
            if (away[i] >= 0) creepers(i);
    }

    private Point at(int i) { return new Point(x0 + (i & 15), z0 + (i >> 4)); }

    private BlockState get(Point p, int y) { return terrain.level.getBlockState(new BlockPos(p.x(), y, p.z())); }

    private void set(Point p, int y, BlockState state) {
        if (state != null) terrain.level.setBlock(new BlockPos(p.x(), y, p.z()), state, 2);
    }

    // The neighbour of a block on one side, or -1 beyond the chunk.
    private static int beside(int i, Direction side) {
        int x = (i & 15) + side.getStepX(), z = (i >> 4) + side.getStepZ();
        return x < 0 || z < 0 || x > 15 || z > 15 ? -1 : z * 16 + x;
    }

    private boolean read(int i) {
        away[i] = -1;
        Point p = at(i);
        int best = REACH + 1;
        for (Route route : routes) {
            int t = route.along(p);
            if (!route.contains(t) || !route.mayReach(p, REACH + 2)) continue;
            var survey = terrain.survey(route);
            int d = Math.max(0, -terrain.finish.depth(route, t, survey.offset(p)));
            if (d >= best || survey.raised(t) || survey.surveyedWet(t)) continue;
            best = d;
            away[i] = d;
            deck[i] = survey.grade(t);
            style[i] = terrain.character(route).style(t);
        }
        if (away[i] < 0) return false;
        if (away[i] == 0) {
            top[i] = deck[i];
            return false;
        }
        var ground = terrain.column(p);
        if (!ground.valid() || ground.water() || ground.sea()) {
            away[i] = -1;
            return false;
        }
        int y = ground.y() + 5;
        while (y > ground.y() - TALLEST && !solid(get(p, y)))
            y--;
        top[i] = y;
        if (y <= ground.y() - TALLEST || terrain.protectedAt(p, Math.min(y, deck[i]), y + 3, false)) {
            away[i] = -1;
            return false;
        }
        return y >= deck[i] + 2;
    }

    private static boolean solid(BlockState state) {
        return RoadBlocks.naturalGround(state) || state.is(Blocks.COBBLESTONE) || state.is(Blocks.SANDSTONE)
                || state.is(Blocks.RED_SANDSTONE);
    }

    private int drop(int i, int[] tops) {
        int low = tops[i];
        for (Direction side : Direction.Plane.HORIZONTAL) {
            int n = beside(i, side);
            if (n >= 0 && away[n] >= 0) low = Math.min(low, tops[n]);
        }
        return tops[i] - low;
    }

    private void crumble(int i, int[] was) {
        int drop = drop(i, was);
        if (drop < 3 || was[i] < deck[i] + 3) return;
        Point p = at(i);
        int wear = blotch(salt + 3, p.x(), p.z());
        int take = drop >= 6 && wear > 74 ? 3 : drop >= 4 && wear > 58 ? 2 : wear > 42 ? 1 : 0;
        take = Math.min(take, drop - 1);
        if (take == 0) return;
        var above = get(p, was[i] + 1);
        if (!RoadBlocks.softCover(above) || !RoadBlocks.softCover(get(p, was[i] + 2))) return;
        var cover = get(p, was[i]);
        if (RoadCompat.hasBlockEntity(cover) || !get(p, was[i] - take).getFluidState().isEmpty()
                || !solid(get(p, was[i] - take - 1)))
            return;
        for (int y = was[i] + 2; y > was[i] - take; y--)
            if (!get(p, y).isAir()) set(p, y, Blocks.AIR.defaultBlockState());
        top[i] = was[i] - take;
        if (RoadBlocks.softVerge(cover)) set(p, top[i], cover);
    }

    private void rock(int i) {
        Point p = at(i);
        int low = top[i] + 1;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            int n = beside(i, side);
            // At the chunk edge assume the face continues down to the road instead of reading a neighbour.
            low = Math.min(low, n < 0 ? Math.max(deck[i], top[i] - 6) : away[n] < 0 ? top[i] : top[n]);
        }
        for (int y = Math.max(low, deck[i] - 1); y <= top[i]; y++) {
            var state = get(p, y);
            if (!RoadBlocks.rockSurface(state) && !state.is(Blocks.COBBLESTONE)) continue;
            // Shift the pattern with height to tilt the rock layers.
            int bed = blotch(salt + 11, p.x() + p.z() / 2, y * 3 + p.x() / 3),
                    patch = blotch(salt + 13, p.x() - p.z(), y * 2), grain = roll(salt + 17 + y, p.x(), p.z(), 100);
            boolean damp = style[i] == RoadStyle.JUNGLE || style[i] == RoadStyle.WETLAND
                    || style[i] == RoadStyle.DEEP_FOREST;
            String kind = null;
            if (y - low <= 1 && patch > (damp ? 34 : 58) && style[i] != RoadStyle.SNOWY
                    && style[i] != RoadStyle.SAVANNA)
                kind = "mossy_cobblestone";
            else if (y >= top[i] - 1 && patch > 54)
                kind = grain < 50 ? "coarse_dirt" : "rooted_dirt|coarse_dirt";
            else if (bed > 70)
                kind = style[i] == RoadStyle.SAVANNA ? "granite" : "andesite";
            else if (bed < 24)
                kind = grain < 70 ? "cobblestone" : "gravel|cobblestone";
            else if (patch > 80)
                kind = "tuff|andesite";
            else if (state.is(Blocks.COBBLESTONE) && grain < 55) kind = "stone";
            if ("gravel|cobblestone".equals(kind) && !solid(get(p, y - 1))) kind = "cobblestone";
            if (kind != null) set(p, y, BlockBits.of(kind));
        }
    }

    private void foot(int i) {
        Point p = at(i);
        int high = 0;
        boolean rocky = false;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            int n = beside(i, side);
            if (n < 0 || away[n] <= 0 || top[n] - top[i] < 2) continue;
            high = Math.max(high, top[n] - top[i]);
            var face = get(at(n), top[i] + 1);
            rocky |= RoadBlocks.rockSurface(face) || face.is(Blocks.COBBLESTONE) || face.is(Blocks.MOSSY_COBBLESTONE);
        }
        if (high < 2) return;
        int y = top[i] + 1, wear = blotch(salt + 23, p.x(), p.z()), pick = roll(salt + 29, p.x(), p.z(), 100);
        if (!RoadBlocks.softCover(get(p, y)) || !RoadBlocks.softCover(get(p, y + 1))
                || terrain.protectedAt(p, y, y + 1, false))
            return;
        var floor = get(p, y - 1);
        boolean turf = RoadBlocks.softVerge(floor),
                dry = style[i] == RoadStyle.DESERT || style[i] == RoadStyle.BADLANDS;
        if (rocky && wear > 58 && away[i] >= 2) {
            String stone = dry ? style[i] == RoadStyle.DESERT ? "sandstone" : "red_sandstone"
                    : pick % 3 == 0 && style[i] != RoadStyle.SNOWY ? "mossy_cobblestone" : "cobblestone";
            if (wear > 68 && high >= 3 && away[i] >= 3) {
                set(p, y, BlockBits.of(stone));
                if (pick < 45) set(p, y + 1, BlockBits.of(stone + "_slab"));
            } else if (pick < 62) set(p, y, BlockBits.of(stone + "_slab"));
            return;
        }
        if (dry) {
            if (pick < 9 && (floor.is(BlockTags.SAND) || floor.is(Blocks.TERRACOTTA))) grow(p, y, "dead_bush");
            return;
        }
        if (style[i] == RoadStyle.SNOWY) return;
        if (!turf) return;
        if (away[i] >= 2 && pick < 18)
            set(p, y, RoadsideDecor.leaves(style[i], RoadsideFlora.OTHER, roll(salt + 31, p.x(), p.z(), 100)));
        else if (pick < 58) grow(p, y, pick < 38 ? "fern" : "short_grass|grass");
    }

    private void grow(Point p, int y, String plant) {
        var state = BlockBits.of(plant);
        if (state != null && state.canSurvive(terrain.level, new BlockPos(p.x(), y, p.z()))) set(p, y, state);
    }

    private void creepers(int i) {
        int often = switch (style[i]) {
            case JUNGLE -> 60;
            case WETLAND, DEEP_FOREST -> 42;
            case TEMPERATE, CHERRY -> 26;
            default -> 0;
        };
        if (often == 0) return;
        Point p = at(i);
        if (blotch(salt + 37, p.x(), p.z()) >= often) return;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            int n = beside(i, side);
            if (n < 0 || away[n] < 1 || top[n] - top[i] < 3) continue;
            var vine = BlockBits.with(Blocks.VINE.defaultBlockState(), side.getSerializedName(), "true");
            int length = 1 + roll(salt + 41, p.x(), p.z(), Math.min(5, top[n] - top[i] - 1));
            int floor = away[i] == 0 ? deck[i] + 3 : top[i] + 1;
            for (int y = top[n]; y > top[n] - length && y >= floor; y--) {
                if (!get(p, y).isAir() || !solid(get(at(n), y))) break;
                set(p, y, vine);
            }
            return;
        }
    }
}
