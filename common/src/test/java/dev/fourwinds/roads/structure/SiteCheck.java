package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.structure.SiteDrawing.Facing;
import dev.fourwinds.roads.structure.SiteDrawing.Part;
import dev.fourwinds.roads.structure.SiteDrawing.Piece;
import dev.fourwinds.roads.travel.RoadPasses;
import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static dev.fourwinds.roads.RoadLayout.Point;

public final class SiteCheck {
    private SiteCheck() {}

    private static void checkPlots() {
        var reachable = EnumSet.noneOf(WaysideKind.class);
        for (var style : RoadStyle.values()) {
            var choices = WaysideKind.of(style);
            assert choices.length > 0 : "no wayside sites for " + style;
            for (var kind : choices) {
                assert kind.w > 0 && kind.w <= 16 && kind.d > 0 && kind.d <= 16 : kind + " cannot fit a chunk";
                reachable.add(kind);
            }
        }
        var missing = EnumSet.complementOf(reachable);
        assert missing.isEmpty() : "no road style selects " + missing;
    }

    public static void check() {
        checkPlots();
        for (boolean roof : new boolean[]{true, false}) {
            int count = (2 * WaysidePlan.half(roof) + 1) * (WaysidePlan.back(roof) + 1);
            assert !WaysidePlan.lift(roof, count / 2, false);
            assert WaysidePlan.lift(roof, count / 2 + 1, false);
            assert WaysidePlan.lift(roof, 1, true);
            for (int u = -1; u <= 1; u++)
                assert WaysidePlan.framedFloor(roof, u, roof ? 1 : 0);
            assert !WaysidePlan.floor(roof, 1, roof ? 1 : 0) : "changed old approach";
        }
        for (int a = SiteDrawing.INN_MIN_SETBACK; a <= SiteDrawing.INN_MAX_SETBACK; a++) {
            var inn = SiteDrawing.inn(a);
            common("inn " + a, inn);
            closedRoom(inn, a);
            Set<Set<Long>> roofs = new HashSet<>();
            for (int shape = 0; shape < 4; shape++) {
                var framed = SiteDrawing.innFramed(a, shape);
                common("framed inn " + a + "/" + shape, framed);
                closedRoom(framed, a);
                guide("framed inn " + a + "/" + shape, framed);
                Set<Long> roof = new HashSet<>();
                for (Part p : framed)
                    if (p.h() >= 3 && (p.piece() == Piece.ROOF || p.piece() == Piece.ROOF_SLAB))
                        roof.add(SiteDrawing.key(p.u(), p.v(), p.h()));
                assert roofs.add(roof) : "repeated inn roof " + a + "/" + shape;
                var plan = SiteDrawing.byPosition(framed);
                int entrance = (shape & 1) == 0 ? a : a + 2;
                for (int h = 1; h <= 2; h++)
                    for (int u = -5; u <= -4; u++)
                        assert at(plan, u, entrance, h) == null : "obstructed stable " + a + "/" + shape;
                for (int u = -1; u <= 1; u++)
                    assert at(plan, u, a - 2, 0).piece() == Piece.DOORSTEP : "narrow porch " + a;
                assert at(plan, 0, a - 1, 3).piece() == Piece.ROOF_UNDER : "missing lintel";
                assert at(plan, 1, a + 3, 8).piece() == Piece.CAMPFIRE : "missing chimney smoke";
                for (var d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                    assert at(plan, 1 + d[0], a + 3 + d[1], 8).piece() == Piece.DRESSED_STAIRS : "exposed flue";
                assert at(plan, -6, entrance, 1).piece() == Piece.POST : "stable post missing its foot";
            }
        }
        for (int v = 0; v < 4; v++)
            common("well " + v, SiteDrawing.well((v & 1) != 0, (v & 2) != 0));
        for (int v = 0; v < 4; v++)
            common("shrine " + v, SiteDrawing.shrine((v & 1) != 0, (v & 2) != 0));
        common("cairn", SiteDrawing.cairn());
        common("camp", SiteDrawing.camp());
        common("board", SiteDrawing.board());
        for (int v = 0; v < 4; v++) {
            var basin = SiteDrawing.wellFramed((v & 1) != 0, (v & 2) != 0);
            common("framed well " + v, basin);
            var well = SiteDrawing.byPosition(basin);
            // Leave room between the water and the bucket for the player to reach in.
            assert at(well, 1, 1, 0).piece() == Piece.WATER && at(well, 1, 1, 1) == null : "blocked well " + v;
            assert at(well, 1, 1, 2).piece() == Piece.BUCKET && at(well, 1, 1, 3).piece() == Piece.CHAIN
                    : "no bucket " + v;
            common("tight well " + v, SiteDrawing.wellTight((v & 1) != 0));
            common("tight well " + v + " (TFC)", tfc(SiteDrawing.wellTight((v & 1) != 0)));
            common("framed shrine " + v, SiteDrawing.shrineFramed((v & 1) != 0, (v & 2) != 0));
            common("framed well " + v + " (TFC)", tfc(SiteDrawing.wellFramed((v & 1) != 0, (v & 2) != 0)));
            var shrine = SiteDrawing.shrineFramed((v & 1) != 0, (v & 2) != 0).stream()
                    .map(p -> p.piece() == Piece.CANDLE ? new Part(p.u(), p.v(), p.h(), Piece.DRESSED_SLAB, p.facing())
                            : p)
                    .toList();
            common("framed shrine " + v + " (TFC)", tfc(shrine));
            assert at(SiteDrawing.byPosition(shrine), 0, 0, 0).piece() == Piece.DRESSED : "dip in shrine entrance";
            common("well " + v + " (TFC)", tfc(SiteDrawing.well((v & 1) != 0, (v & 2) != 0)));
            common("shrine " + v + " (TFC)", tfc(SiteDrawing.shrine((v & 1) != 0, (v & 2) != 0)));
        }
        for (int shape = 0; shape < 16; shape++) {
            common("framed cairn " + shape, SiteDrawing.cairnFramed(shape));
            common("framed cairn " + shape + " (TFC)", tfc(SiteDrawing.cairnFramed(shape)));
        }
        common("framed camp", SiteDrawing.campFramed());
        common("framed board", SiteDrawing.boardFramed());
        int[] framedCamp = SiteDrawing.bounds(SiteDrawing.campFramed());
        assert framedCamp[0] >= -WaysidePlan.half(true) && framedCamp[1] <= WaysidePlan.half(true) && framedCamp[2] >= 0
                && framedCamp[3] <= WaysidePlan.back(true);
        int[] camp = SiteDrawing.bounds(SiteDrawing.camp());
        // The camp takes the place of a shelter, so it keeps to the shelter's footprint.
        assert camp[0] >= -WaysidePlan.half(true) && camp[1] <= WaysidePlan.half(true) && camp[2] >= 0
                && camp[3] <= WaysidePlan.back(true);
        checkPasses();
    }

    // Match the omissions in RoadSites.state for TerraFirmaCraft.
    private static final Set<Piece> TFC_MISSING = EnumSet.of(Piece.DOOR_LOW, Piece.DOOR_HIGH, Piece.WINDOW,
            Piece.SHUTTER, Piece.CHAIN,
            Piece.POT, Piece.BUCKET, Piece.TROUGH, Piece.BUSH, Piece.SIGN, Piece.BED_FOOT, Piece.BED_HEAD, Piece.TABLE,
            Piece.BARREL, Piece.LANTERN, Piece.HANGING_LANTERN,
            Piece.CANDLE, Piece.CLOTH, Piece.CLOTH_STRIPE, Piece.HAY);

    /** Check support again after removing the unavailable blocks. */
    private static List<Part> tfc(List<Part> parts) {
        return parts.stream().filter(p -> !TFC_MISSING.contains(p.piece())).toList();
    }

    private static int[] step(Facing f) {
        return switch (f) {
            case U_POS -> new int[]{1, 0};
            case U_NEG -> new int[]{-1, 0};
            case V_POS -> new int[]{0, 1};
            case V_NEG -> new int[]{0, -1};
            case NONE -> new int[]{0, 0};
        };
    }

    private static Part at(Map<Long, Part> map, int u, int v, int h) { return map.get(SiteDrawing.key(u, v, h)); }

    // Check shutters and flower pots against their supports, including the wall behind each sill.
    private static void guide(String name, List<Part> parts) {
        var map = SiteDrawing.byPosition(parts);
        for (var p : parts) {
            int[] s = step(p.facing());
            switch (p.piece()) {
                case SHUTTER -> {
                    var wall = at(map, p.u() - s[0], p.v() - s[1], p.h());
                    assert wall != null && (SiteDrawing.full(wall.piece()) || wall.piece() == Piece.WINDOW)
                            : name + ": shutter on nothing";
                }
                case SILL -> {
                    var wall = at(map, p.u() + s[0], p.v() + s[1], p.h());
                    assert wall != null && (SiteDrawing.full(wall.piece()) || wall.piece() == Piece.DRESSED)
                            : name + ": sill against nothing";
                }
                case POT -> {
                    var sill = at(map, p.u(), p.v(), p.h() - 1);
                    assert sill != null && (sill.piece() == Piece.SILL || SiteDrawing.full(sill.piece()))
                            : name + ": pot on nothing";
                }
                default -> {
                }
            }
        }
        // Every wall top has roof above it and a block of roof beyond it.
        int[] walls = SiteDrawing
                .bounds(parts.stream().filter(p -> p.piece() == Piece.PLANKS && p.h() >= 2 && p.h() <= 3).toList());
        int[] roof = SiteDrawing
                .bounds(parts.stream().filter(p -> p.piece() == Piece.ROOF || p.piece() == Piece.ROOF_SLAB).toList());
        assert roof[0] <= walls[0] - 1 && roof[1] >= walls[1] + 1 && roof[2] <= walls[2] - 1 && roof[3] >= walls[3] + 1
                : name + ": the roof does not overhang";
    }

    private static void common(String name, List<Part> parts) {
        var map = SiteDrawing.byPosition(parts);
        // Only the building must fit in one chunk. Its yard can extend into the next.
        int[] b = SiteDrawing.bounds(parts.stream().filter(p -> !p.yard()).toList());
        assert b[1] - b[0] < 16 && b[3] - b[2] < 16 : name + " does not fit in a chunk";
        for (var p : parts) {
            switch (p.piece()) {
                case DOOR_LOW -> {
                    var up = at(map, p.u(), p.v(), p.h() + 1);
                    assert up != null && up.piece() == Piece.DOOR_HIGH && up.facing() == p.facing()
                            : name + ": door without its upper half";
                }
                case DOOR_HIGH -> {
                    var down = at(map, p.u(), p.v(), p.h() - 1);
                    assert down != null && down.piece() == Piece.DOOR_LOW : name + ": door without its lower half";
                }
                case BED_FOOT -> {
                    int[] s = step(p.facing());
                    var head = at(map, p.u() + s[0], p.v() + s[1], p.h());
                    assert p.facing() != Facing.NONE && head != null && head.piece() == Piece.BED_HEAD
                            && head.facing() == p.facing() : name + ": half a bed";
                }
                case BED_HEAD -> {
                    int[] s = step(p.facing());
                    var foot = at(map, p.u() - s[0], p.v() - s[1], p.h());
                    assert foot != null && foot.piece() == Piece.BED_FOOT : name + ": half a bed";
                }
                case CAMPFIRE, CANDLE -> {
                    for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
                        var near = at(map, p.u() + d[0], p.v() + d[1], p.h() + d[2]);
                        assert near == null || !SiteDrawing.flammable(near.piece())
                                : name + ": fire beside " + near.piece();
                    }
                    assert p.piece() == Piece.CANDLE || at(map, p.u(), p.v(), p.h() + 1) == null
                            : name + ": campfire smoke under a block";
                    var bed = at(map, p.u(), p.v(), p.h() - 1);
                    assert bed != null && !SiteDrawing.flammable(bed.piece()) : name + ": fire not on stone";
                }
                case LANTERN -> {
                    var below = at(map, p.u(), p.v(), p.h() - 1);
                    assert below != null && SiteDrawing.full(below.piece()) : name + ": lantern standing on nothing";
                }
                case HANGING_LANTERN -> {
                    var above = at(map, p.u(), p.v(), p.h() + 1);
                    assert above != null && (above.piece() == Piece.ROOF || above.piece() == Piece.CHAIN
                            || SiteDrawing.full(above.piece()))
                            : name + ": lantern hanging from nothing";
                }
                case CHAIN -> {
                    var above = at(map, p.u(), p.v(), p.h() + 1);
                    assert above != null : name + ": chain hanging from nothing";
                    var below = at(map, p.u(), p.v(), p.h() - 1);
                    assert below != null && (below.piece() == Piece.CHAIN || below.piece() == Piece.HANGING_LANTERN
                            || below.piece() == Piece.BUCKET) : name + ": chain with nothing on it";
                }
                case SIGN -> {
                    int[] s = step(p.facing());
                    var behind = at(map, p.u() - s[0], p.v() - s[1], p.h());
                    assert behind != null && SiteDrawing.full(behind.piece()) : name + ": sign on nothing";
                }
                case WATER -> {
                    for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        var side = at(map, p.u() + d[0], p.v() + d[1], p.h());
                        assert side != null && (side.piece() == Piece.WATER || side.piece() == Piece.STONE
                                || side.piece() == Piece.DRESSED)
                                : name + ": water can run off";
                    }
                    var below = at(map, p.u(), p.v(), p.h() - 1);
                    assert p.h() == 0 || below != null && SiteDrawing.full(below.piece()) : name + ": water over a gap";
                }
                default -> {
                }
            }
            if (p.yard()) assert p.h() <= 1 : name + ": yard part above the ground";
        }
        // Flood from heights 0 and 1, where the builder supplies ground support.
        // Anything unreachable is floating.
        var reached = new HashSet<Long>();
        var queue = new ArrayDeque<Part>();
        for (var p : parts)
            if (p.h() <= 1 && reached.add(SiteDrawing.key(p.u(), p.v(), p.h()))) queue.add(p);
        while (!queue.isEmpty()) {
            var p = queue.poll();
            for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
                var next = at(map, p.u() + d[0], p.v() + d[1], p.h() + d[2]);
                if (next != null && reached.add(SiteDrawing.key(next.u(), next.v(), next.h()))) queue.add(next);
            }
        }
        for (var p : parts)
            assert reached.contains(SiteDrawing.key(p.u(), p.v(), p.h())) : name + ": " + p + " floats";
    }

    // Flood from inside the inn to catch a missing wall, door, window or roof block.
    private static void closedRoom(List<Part> parts, int a) {
        var map = SiteDrawing.byPosition(parts);
        int[] b = SiteDrawing.bounds(parts);
        var seen = new HashSet<Long>();
        var queue = new ArrayDeque<int[]>();
        queue.add(new int[]{0, a + 2, 1});
        seen.add(SiteDrawing.key(0, a + 2, 1));
        int room = 0;
        while (!queue.isEmpty()) {
            int[] c = queue.poll();
            room++;
            assert c[0] > b[0] && c[0] < b[1] && c[1] > b[2] && c[1] < b[3] && c[2] > 0 && c[2] < 10
                    : "the inn's room is open at " + c[0] + "," + c[1] + "," + c[2];
            for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
                int u = c[0] + d[0], v = c[1] + d[1], h = c[2] + d[2];
                var part = at(map, u, v, h);
                if (part != null && part.piece() != Piece.LANTERN) continue;
                if (seen.add(SiteDrawing.key(u, v, h))) queue.add(new int[]{u, v, h});
            }
        }
        // Five by four blocks, three high, and the loft under the roof.
        assert room >= 60 && room <= 90 : "the inn's room holds " + room + " blocks";
        var door = at(map, 0, a, 1);
        assert door != null && door.piece() == Piece.DOOR_LOW && door.facing() == Facing.V_POS
                : "the inn's door faces the road";
        var step = at(map, 0, a - 2, 0);
        assert step != null && step.piece() == Piece.DOORSTEP;
    }

    // Require a climb on both approaches. A road ending on a plateau has no pass.
    private static void checkPasses() {
        var hump = road(new int[]{0, 300, 500, 700, 999}, new int[]{64, 66, 90, 65, 64});
        int[] tops = RoadPasses.find(hump.chain());
        assert tops.length == 1 && Math.abs(tops[0] - 500) <= 8 : java.util.Arrays.toString(tops);
        assert RoadPasses.find(road(new int[]{0, 500, 999}, new int[]{64, 90, 110}).chain()).length == 0;
        assert RoadPasses
                .find(road(new int[]{0, 300, 500, 700, 999}, new int[]{64, 64, 72, 64, 64}).chain()).length == 0;
        assert RoadPasses.find(road(new int[]{0, 999}, new int[]{70, 70}).chain()).length == 0;
        // Two passes far apart are both found.
        var twin = road(new int[]{0, 200, 350, 500, 700, 850, 999}, new int[]{64, 64, 85, 64, 64, 88, 64});
        assert RoadPasses.find(twin.chain()).length == 2 : java.util.Arrays.toString(RoadPasses.find(twin.chain()));
    }

    private static Route road(int[] stations, int[] elevations) {
        int length = stations[stations.length - 1] + 1;
        var centers = new int[length];
        var a = new Route.Terminal(Route.End.VILLAGE, new Point(0, 0), 64, new Point(0, 0), "village");
        var b = new Route.Terminal(Route.End.VILLAGE, new Point(length - 1, 0), 64, new Point(length - 1, 0),
                "village");
        return new Route(17, Route.Tier.LANE, true, 0, centers, stations, elevations, a, b);
    }

    public static void checkWaysideStops() {
        for (boolean shelter : new boolean[]{true, false}) {
            var blocks = new HashMap<String, WaysidePlan.Piece>();
            WaysidePlan.draw(shelter, (u, v, h, p) -> {
                assert Math.abs(u) <= WaysidePlan.half(shelter) && v >= 0 && v <= WaysidePlan.back(shelter);
                assert h > 0 && h <= WaysidePlan.headroom(shelter, v);
                assert blocks.put(u + "," + v + "," + h, p) == null;
            });
            if (shelter) {
                assert blocks.get("0,1,3") == WaysidePlan.Piece.ROOF_IN
                        && blocks.get("0,5,3") == WaysidePlan.Piece.ROOF_OUT;
                assert blocks.get("0,3,5") == WaysidePlan.Piece.RIDGE && blocks.get("0,4,1") == WaysidePlan.Piece.SEAT;
                assert !blocks.containsKey("0,2,2") && !blocks.containsKey("0,1,1");
                assert blocks.get("-2,2,1") == WaysidePlan.Piece.BASE && blocks.get("-2,2,2") == WaysidePlan.Piece.POST;
            } else {
                assert blocks.size() == 4 && blocks.get("-1,1,1") == WaysidePlan.Piece.LOW_STEP;
                assert blocks.get("0,1,1") == WaysidePlan.Piece.STEP
                        && blocks.get("1,1,2") == WaysidePlan.Piece.LOW_STEP;
            }
        }
    }
}
