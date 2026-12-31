package dev.fourwinds.roads.roadside;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadMix;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.gen.RouteCharacter;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteImportance;
import dev.fourwinds.roads.terrain.Column;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Unlike a single-chunk scene, a strip can cross a border. Plan it on the original terrain and let each chunk
 * place the blocks it owns.
 */
final class RoadsideEdge {
    private static final int CELL = 8;
    private static final int[] SHIFTS = {0, 2, -2};

    /*
     * Each character is one block along the road.
     * After the slash, start a second strip one block farther out.
     * L bush, T tall bush, g low plant, t tall plant, b pebble, .
     * empty M main stone, C second stone, S slab, W wall, O stump F fence, G fence with lantern,
     * H log with lantern, I plain log, P short lantern post B seat, K barrel
     */
    private static final String[] GREEN = {"LFFLg/.gg.T", "gMLg/.CTg", "SMCg/gLTg", "LSMLg/gT.gL", "gGFLg/..gTL",
            "TLgS/LMg.", "gCSbg/tLg", "LgPg/T.gL", "gBBgL/tg.gT", "gSMg/.tLg"},
            WOODED = {"LSMLg/gT.gT", "gOgL/tgLT", "MCSg/LTgt", "TLgg/LgSM", "gFFL/tg.T", "gLMbg/tTCg", "LgGg/T.gt",
                    "gSOg/.gLt"},
            BLOSSOM = {"LSMg/T.Lg", "gLLSg/.gTg", "LgPg/T.gL", "gFFLg/.tgT", "SMbg/gLtg", "gBBL/tg.T"},
            COLD = {"MSL/.LT", "SMCb/.T.L", "LGF/T..", "FFS/.LM", "LTS/.LM", "bSM/.CL"},
            DRY = {"gLSg/t.gg", "MSgb/.Lg", "gFFg/t.Lg", "gLLg/tT.g", "SMCg/g.Lt", "gGFg/..tg"},
            TROPIC = {"LTMg/gLgT", "MSgL/tLgg", "gMPg/LT.g", "gLLT/tgLg", "SMMg/tgLg"},
            MARSH = {"gLOg/tT.g", "OgLg/.tLg", "gGFg/.gtL", "MSgg/gLt.", "gLTg/tg.O"},
            SANDY = {"MSg/.Wg", "gWMS/..Cg", "SPg/gM.", "gCSg/.g.W", "KSg/.Mg", "WgSb/.g.M", "gGFF/..g."},
            RED = {"MSg/.Wg", "gCMS/..Cg", "SPg/gM.", "gCSg/.g.W", "FFGg/..g.", "WgSb/.g.M"};

    private static final String[] CLIMB = {"HLMLg/.gTg", "MLIgLS/gT.Lg", "gMSLH/tg.gT", "ILgMSL/.gTg", "LMHLg/gT.tg"},
            CLIMB_DRY = {"HMSg/.g.W", "gMSIg/W.g.", "MCgHS/.g.g", "IgMSg/..W."};

    private static String[] climbs(RoadStyle style) {
        return style == RoadStyle.DESERT || style == RoadStyle.BADLANDS ? CLIMB_DRY : CLIMB;
    }

    // At least three blocks up or down within a dozen rows.
    private boolean climbs(Route route, int t) {
        return route.contains(t - 6) && route.contains(t + 6)
                && Math.abs(furniture.grade(route, t + 6) - furniture.grade(route, t - 6)) >= 3;
    }

    private static String[] groups(RoadStyle style) {
        return switch (style) {
            case DESERT -> SANDY;
            case BADLANDS -> RED;
            case SAVANNA -> DRY;
            case SNOWY -> COLD;
            case DEEP_FOREST -> WOODED;
            case JUNGLE -> TROPIC;
            case WETLAND -> MARSH;
            case CHERRY -> BLOSSOM;
            default -> GREEN;
        };
    }

    private record Stones(Block main, Block other, Block slab, Block wall) {
        static final Stones MOSSY = new Stones(Blocks.MOSSY_COBBLESTONE, Blocks.COBBLESTONE,
                Blocks.MOSSY_COBBLESTONE_SLAB, Blocks.MOSSY_COBBLESTONE_WALL);
        static final Stones GREY = new Stones(Blocks.STONE, Blocks.ANDESITE, Blocks.STONE_SLAB, Blocks.ANDESITE_WALL);
        static final Stones PLAIN = new Stones(Blocks.COBBLESTONE, Blocks.ANDESITE, Blocks.COBBLESTONE_SLAB,
                Blocks.COBBLESTONE_WALL);
        static final Stones SAND = new Stones(Blocks.SANDSTONE, Blocks.CUT_SANDSTONE, Blocks.SANDSTONE_SLAB,
                Blocks.SANDSTONE_WALL);
        static final Stones RED_SAND = new Stones(Blocks.RED_SANDSTONE, Blocks.CUT_RED_SANDSTONE,
                Blocks.RED_SANDSTONE_SLAB, Blocks.RED_SANDSTONE_WALL);

        static Stones of(RoadStyle style) {
            return switch (style) {
                case DESERT -> SAND;
                case BADLANDS -> RED_SAND;
                case SAVANNA -> PLAIN;
                case SNOWY, CHERRY -> GREY;
                default -> MOSSY;
            };
        }
    }

    private final RoadsideDressing dressing;
    private final RoadsideFurniture furniture;
    private final RoadTerrain terrain;
    // On a climb, align posts and stones to the newly graded bank.
    private boolean rising;

    RoadsideEdge(RoadsideDressing dressing, RoadsideFurniture furniture) {
        this.dressing = dressing;
        this.furniture = furniture;
        terrain = furniture.terrain;
    }

    void plan(Route route, RouteCharacter look, int from, int to) {
        if (look.importance() == RouteImportance.ANCIENT) return;
        for (int side = -1; side <= 1; side += 2) {
            long salt = dressing.salt(route, side > 0 ? 0xed61 : 0xed62);
            for (int cell = Math.floorDiv(from - 9, CELL); cell <= Math.floorDiv(to + 9, CELL); cell++) {
                int busy = field(salt + 1, cell, 0, 4, 2);
                int t = cell * CELL + roll(salt, cell, 0, 4);
                boolean climb = climbs(route, cell * CELL + 4);
                if (roll(salt + 2, cell, 0, 100) >= (climb ? 96 : 80 + (busy - 50))) continue;
                var style = look.mixedStyle(t, roll(salt + 4, cell, 0, 100));
                var groups = climb ? climbs(style) : groups(style);
                // Avoid using the same pattern in adjacent cells.
                int pick = Math.floorMod(
                        roll(salt + 3, Math.floorDiv(cell, groups.length), 0, groups.length) + cell * 3, groups.length);
                if (groups.length % 3 == 0)
                    pick = Math.floorMod(pick + Math.floorDiv(cell, groups.length / 3), groups.length);
                var strips = groups[pick].split("/");
                boolean turned = roll(salt + 5, cell, 0, 2) == 0;
                int length = Math.max(strips[0].length(), strips.length > 1 ? strips[1].length() : 0);
                for (int shift : SHIFTS) {
                    if (!clear(route, t + shift, side, length, climb)) continue;
                    lay(route, look, t + shift, side, style, strips, length, turned, climb, salt + cell * 37L);
                    break;
                }
            }
        }
    }

    private Point at(Route route, int t, int side, int k) {
        return terrain.survey(route).point(t, terrain.finish.edge(route, t, side) + (1 + k) * side);
    }

    private boolean clear(Route route, int t, int side, int length, boolean climb) {
        int firm = 0;
        for (int r = 0; r < length; r++) {
            if (!furniture.open(route, t + r, climb) || !climb && furniture.mileRow(route, t + r)) return false;
            Point p = at(route, t + r, side, 0);
            if (ground(route, t + r, p, 0, climb) != null && !furniture.crowded(route, p)) firm++;
        }
        return 2 * firm > length;
    }

    private Integer ground(Route route, int t, Point p, int k, boolean climb) {
        int grade = furniture.grade(route, t);
        var level = furniture.level(p, grade);
        if (level != null || !climb) return level;
        int surveyed = terrain.surveyed(p), top = Column.top(surveyed);
        return Column.wet(surveyed) || Math.abs(top - grade) > 6 ? null : bankHeight(k + 1, top, grade, true);
    }

    private void lay(Route route, RouteCharacter look, int t, int side, RoadStyle style, String[] strips, int length,
            boolean turned, boolean climb, long salt) {
        var wood = BridgeLook.Timber.of(style, look.region(t).timber(), terrain.materials);
        var stones = Stones.of(style);
        rising = climb;
        for (int k = 0; k < strips.length; k++)
            for (int r = 0; r < length; r++) {
                char kind = letter(strips[k], length, r, turned);
                // Skip the row occupied by a milestone without shifting the rest of the group.
                if (kind == '.' || climb && furniture.mileRow(route, t + r)) continue;
                Point p = at(route, t + r, side, k);
                if (!terrain.owns(p) || !dressing.free(p) || dressing.nearSign(p, 1) || furniture.crowded(route, p))
                    continue;
                Integer ground = ground(route, t + r, p, k, climb);
                if (ground == null) continue;
                boolean before = rail(route, strips[k], length, r - 1, turned, t, side, k, ground),
                        after = rail(route, strips[k], length, r + 1, turned, t, side, k, ground);
                block(route, style, kind, p, ground, side, wood, stones, before, after, salt + k * 5L + r);
            }
    }

    private static char letter(String strip, int length, int r, boolean turned) {
        if (turned) r = length - 1 - r;
        return r < 0 || r >= strip.length() ? '.' : strip.charAt(r);
    }

    // Connect a rail only to a level neighbour in the same column.
    private boolean rail(Route route, String strip, int length, int r, boolean turned, int t, int side, int k,
            int ground) {
        char kind = letter(strip, length, r, turned);
        if (kind != 'F' && kind != 'G' && kind != 'M' && kind != 'C') return false;
        Point p = at(route, t + r, side, k), own = at(route, r < 0 ? t : t + r, side, k);
        Integer level = furniture.level(p, furniture.grade(route, t + r));
        return level != null && level == ground && p.equals(own);
    }

    private void block(Route route, RoadStyle style, char kind, Point p, int ground, int side, BridgeLook.Timber wood,
            Stones stones,
            boolean before, boolean after, long salt) {
        var flora = dressing.flora(p, ground);
        var road = RoadBlocks.direction(!route.eastWest(), -side);
        var along = RoadBlocks.direction(route.eastWest(), 1);
        switch (kind) {
            case 'L', 'T' -> {
                if (flora.green() || style == RoadStyle.SNOWY)
                    grow(p, ground, RoadsideDecor.leaves(style, flora, roll(salt + 1, p.x() >> 2, p.z() >> 2, 100)),
                            kind == 'T' ? 2 : 1);
                else
                    grow(p, ground, flora.plant(salt, p.x(), p.z()), 1);
            }
            case 'g' -> {
                var tall = roll(salt + 2, p.x(), p.z(), 100) < 16 ? RoadsideDecor.tall(flora, roll(salt + 3, 0, 0, 100))
                        : null;
                grow(p, ground, tall != null ? tall : flora.plant(salt + 4, p.x() >> 1, p.z() >> 1), 1);
            }
            case 't' -> {
                var tall = RoadsideDecor.tall(flora, roll(salt + 5, 0, 0, 100));
                grow(p, ground, tall != null ? tall : flora.plant(salt + 6, p.x(), p.z()), 1);
            }
            case 'M' -> stand(p, ground, state(stones.main));
            case 'C' -> stand(p, ground, state(stones.other));
            case 'S' -> stand(p, ground, state(stones.slab));
            case 'W' -> stand(p, ground, up(stones.wall));
            case 'O' -> {
                var tree = flora.wildWood(roll(salt + 7, 0, 0, 100));
                var log = tree == null ? wood.log().defaultBlockState() : tree.log().defaultBlockState();
                log = BlockBits.axis(log, Direction.Axis.Y);
                if (style == RoadStyle.SNOWY || roll(salt + 8, 0, 0, 100) < 45)
                    stand(p, ground, log);
                else
                    stand(p, ground, log, BlockBits.of("moss_carpet|brown_mushroom"));
            }
            case 'F' -> stand(p, ground, fence(wood, along, before, after));
            case 'G' -> {
                if (lantern(p))
                    stand(p, ground, fence(wood, along, before, after), Blocks.LANTERN.defaultBlockState());
                else
                    stand(p, ground, fence(wood, along, before, after));
            }
            case 'H', 'I' -> {
                var log = BlockBits.axis(wood.log().defaultBlockState(), Direction.Axis.Y);
                if (kind == 'H' && lantern(p))
                    stand(p, ground, log, Blocks.LANTERN.defaultBlockState());
                else
                    stand(p, ground, log);
            }
            case 'P' -> {
                if (lantern(p))
                    stand(p, ground, up(stones.wall), Blocks.LANTERN.defaultBlockState());
                else
                    stand(p, ground, up(stones.wall));
            }
            case 'B' -> stand(p, ground, BlockBits.facing(wood.stairs().defaultBlockState(), road.getOpposite()));
            case 'K' -> stand(p, ground, BlockBits.with(Blocks.BARREL.defaultBlockState(), "facing", "up"));
            case 'b' -> {
                var pebble = RoadMix.pebble(style, salt, p.x(), p.z(), 100);
                if (pebble != null) stand(p, ground, pebble);
            }
            default -> {
            }
        }
    }

    private boolean lantern(Point p) { return RoadConfig.ROAD_LIGHTS.near(p.x(), p.z(), 8); }

    private static BlockState state(Block block) { return block.defaultBlockState(); }

    private static BlockState up(Block wall) { return BlockBits.with(wall.defaultBlockState(), "up", "true"); }

    private static BlockState fence(BridgeLook.Timber wood, Direction along, boolean before, boolean after) {
        var state = wood.fence().defaultBlockState();
        if (after) state = BlockBits.with(state, along.getSerializedName(), "true");
        return before ? BlockBits.with(state, along.getOpposite().getSerializedName(), "true") : state;
    }

    private void grow(Point p, int ground, BlockState state, int height) {
        if (state == null) return;
        dressing.plant(p, ground, state, height);
        dressing.claim(p, false);
    }

    private void stand(Point p, int ground, BlockState... column) {
        var parts = new java.util.ArrayList<RoadsideDressing.Part>();
        for (int h = 0; h < column.length; h++)
            if (column[h] != null) parts.add(new RoadsideDressing.Part(p, ground + 1 + h, column[h], null, false));
        var foot = new RoadsideDressing.Foot(p, ground, false, false);
        if (rising)
            dressing.settle(parts, foot);
        else
            dressing.add(parts, List.of(foot), null);
        dressing.claim(p, false);
    }
}
