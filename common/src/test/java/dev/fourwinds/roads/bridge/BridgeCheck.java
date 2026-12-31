package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.BridgeBay;
import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.RoadLayoutCheck;
import java.util.List;
import java.util.function.IntBinaryOperator;
import static dev.fourwinds.roads.RoadLayout.*;

public final class BridgeCheck {
    private static void checkBanks() {
        var random = new java.util.Random(38473917);
        for (int run = 0; run < 24; run++) {
            int[] rows = new int[384];
            for (int i = 0; i < rows.length; i++) {
                int value = random.nextInt(50);
                rows[i] = value == 0 ? -1 : value <= run ? 1 : 0;
            }
            java.util.function.IntUnaryOperator shore = i -> i < -192 || i >= 192 ? -1 : rows[i + 192];
            var banks = new BridgeSurvey.Banks(shore);
            for (int query = 0; query < 1400; query++) {
                int start = random.nextInt(410) - 205, side = random.nextBoolean() ? 1 : -1;
                int expected = Integer.MIN_VALUE, dry = 0;
                for (int d = 0; d <= 114; d++) {
                    int i = start + side * d;
                    if (shore.applyAsInt(i) < 0) break;
                    dry = d > 0 && shore.applyAsInt(i) > 0 ? dry + 1 : 0;
                    if (dry == 2) {
                        expected = i - side;
                        break;
                    }
                }
                assert banks.find(start, side) == expected : run + " " + start + " " + side;
            }
        }
        int[] probes = {0};
        var banks = new BridgeSurvey.Banks(i -> {
            probes[0]++;
            return i > 0 && i < 113 ? 0 : 1;
        });
        for (int i = 1; i <= 112; i++) {
            assert banks.find(i, -1) == 0 && banks.find(i, 1) == 113;
        }
        assert probes[0] < 600 : probes[0];
    }

    public static void checkSharedBridge() {
        checkBanks();
        // The low approach at the south bank must not become a second deck. Both travel
        // directions stop on dry ground, at least twelve clear rows beyond the masonry.
        java.util.function.IntPredicate river = i -> i >= 61 && i <= 108;
        for (int row = 61; row <= 108; row++) {
            assert BridgeSharing.bank(row, -1, 180, river, i -> 79) == 48;
            assert BridgeSharing.bank(row, 1, 180, river, i -> 70) == 121;
        }
        // The ramp just above the abutment is too steep for a five-block junction.
        int end = BridgeSharing.bank(105, -1, 180, river, i -> i <= 42 ? 79 : 79 - (i - 42));
        assert end == 39 : end;
        // Two river arms with an island too short for a fork, then a short dead end.
        assert BridgeSharing.bank(30, 1, 160, i -> i <= 38 || i >= 55 && i <= 79, i -> 66) == 92;
        assert BridgeSharing.bank(30, 1, 48, i -> i <= 38, i -> 66) == -1;
        assert BridgeSharing.bank(20, -1, 80, i -> i >= 10, i -> 70) == -1;
        assert BridgeSharing.bank(50, 1, 160, i -> i <= 50, i -> i) == -1;
    }

    public static void checkBridgeHeights() {
        assert BridgeHeights.bankGrade(64, 65) == 65;
        assert BridgeHeights.bankGrade(65, 64) == 65;
        assert BridgeHeights.canUseTimber(4, 16, 67, 62, false);
        assert !BridgeHeights.canUseTimber(5, 16, 67, 62, false);
        assert !BridgeHeights.canUseTimber(4, 17, 67, 62, false);
        assert !BridgeHeights.canUseTimber(4, 16, 68, 62, false);
        assert !BridgeHeights.canUseTimber(4, 16, 67, 62, true);

        // A hill behind one bank, flat shores on both sides, then a gorge.
        assert BridgeHeights.deck(68, 62, true, 63, 80) == 64;
        assert BridgeHeights.deck(68, 62, false, 63, 80) == 65;
        assert BridgeHeights.deck(72, 62, false, 65, 65) == 66;
        assert BridgeHeights.deck(72, 62, false, 65, 80) == 72;
        assert BridgeHeights.deck(63, 62, false, 66, 80) == 66;
        assert BridgeHeights.aboveShips(62, 5) == 69;

        // Three level rows leave five rows of ramp. Only two full blocks fit.
        assert BridgeHeights.reachable(70, 64, 8, 3) == 66;
        assert BridgeHeights.reachable(60, 64, 8, 3) == 62;
        assert BridgeHeights.reachable(70, 64, 2, 3) == 64;
    }

    public static void checkBridgeApproach() {
        // Abridged 2.0.2, seed 38473917. The locator is in the river at 664,664.
        var deck = new BridgeApproach();
        deck.include(631, 663, 632, 664, 90);
        assert deck.empty();
        for (int x = 632; x <= 712; x += 16)
            deck.include(x, 664, x + 15, 668, 103);
        deck.include(719, 663, 720, 664, 90);
        assert deck.threshold() == 104;
        assert deck.ends().equals(List.of(new Point(631, 666), new Point(728, 666)));
        var north = new BridgeApproach();
        north.include(-9, -16, -5, -1, 62);
        north.include(-9, -32, -5, -17, 62);
        assert north.threshold() == 63;
        assert north.ends().equals(List.of(new Point(-7, -33), new Point(-7, 0)));
    }

    public static void checkBridgeSeats() {
        var bank = new BridgeAlignment(0, 14, new BridgeAlignment.Line(0, 0, 0));
        assert bank.timberBanks(4, 65, (t, c) -> 128) == null;
        assert new BridgeBay(1, 7).equals(bank.timberBanks(4, 65, (t, c) -> t >= 2 && t <= 6 && c == 1 ? 125 : 130));
        assert new BridgeBay(1, 10).equals(bank.timberBanks(4, 65, (t, c) -> t == 2 ? 125 : t == 9 ? 120 : 130));
        Road diagonal = RoadLayoutCheck.testRoad(42, true, t -> Math.floorDiv(t + 1, 2));
        var skewed = BridgeAlignment.fit(diagonal, -5, 5, 83, 36, -48, 48, (t, c) -> {
            if (Math.abs(c - diagonal.center(t)) > 3) return 108 * 2;
            return Math.abs(t) <= 4 ? 62 * 2 + 1 : Math.min(84, 62 + 2 * (Math.abs(t) - 4)) * 2;
        });
        assert skewed != null && skewed.center(skewed.left()) < skewed.center(skewed.right());
        // A high, dry gravel bar in the middle of an otherwise wet approach is no bridge seat.
        Road floodplain = RoadLayoutCheck.testRoad(17, true, t -> 0);
        var wide = BridgeAlignment.fit(floodplain, -37, 37, 65, 100, -80, 80,
                (t, c) -> Math.abs(t) < 36 && !(t >= 24 && t <= 27) ? 125 : 126);
        assert wide != null && wide.left() == -36 && wide.right() == 36;
        for (int t = 0; t <= 20; t++) {
            int rise = BridgeAlignment.availableRise(t);
            assert t > 2 || rise == 0;
            assert BridgeAlignment.availableRise(t + 1) - rise <= 1;
            assert 2 * rise <= t;
        }
        for (boolean ew : new boolean[]{false, true})
            for (int sign : new int[]{-1, 1}) {
                for (int c : new int[]{-894, 0, 15}) {
                    assert BridgeAlignment.deckDepth(sign * 2, c, c, c) == 0;
                    assert BridgeAlignment.deckDepth(3 * sign, c - sign, c, c + sign) == 0;
                    for (int o = -2; o <= 2; o++)
                        assert BridgeAlignment.deckDepth(o, c - sign, c, c + sign) >= 1;
                }
                Road path = RoadLayoutCheck.testRoad(17, ew, t -> sign * RoadLayout.clamp(t / 3, -8, 8));
                // Five dry rows on either bank are still far below the road. The outer corner seats last.
                var terrain = (IntBinaryOperator) (t, c) -> {
                    if (Math.abs(t) <= 4) return 62 * 2 + 1;
                    return Math.min(84, 63 + 2 * (Math.abs(t) - 4) - Math.floorMod(c, 3)) * 2;
                };
                var deck = BridgeAlignment.fit(path, -5, 5, 83, 36, -48, 48, terrain);
                assert deck != null && deck.left() < -10 && deck.right() > 10;
                for (int foot : new int[]{deck.left(), deck.right()})
                    for (int o = -2; o <= 2; o++)
                        assert (terrain.applyAsInt(foot, deck.center(foot) + o) >> 1) >= 80;
                for (int side : new int[]{-1, 1}) {
                    int end = side < 0 ? deck.left() : deck.right(), bearing = deck.center(end), last = bearing;
                    for (int d = 1; d <= 24; d++) {
                        int c = BridgeAlignment.approach(path.center(end + side * d), bearing, d);
                        assert Math.abs(c - last) <= 1 && (d > 2 || c == bearing);
                        last = c;
                    }
                }
                assert BridgeAlignment.fit(path, -5, 5, 83, 36, -48, 48,
                        (t, c) -> t > 0 ? 125 : terrain.applyAsInt(t, c)) == null;
                assert BridgeAlignment.fit(path, -5, 5, 83, 36, -48, 48,
                        (t, c) -> t > 0 ? Integer.MIN_VALUE : terrain.applyAsInt(t, c)) == null;
            }
    }

    public static void checkBridgeRounding() {
        assert edge(4, -1) == -2 && edge(4, 1) == 1 : "even width shifted to the opposite side";
        for (int skew = -8; skew <= 8; skew++) {
            var line = new BridgeAlignment.Line(-16, -32, skew);
            for (int row = -32; row <= 0; row++) {
                long expected = Math.round(-32 + (row + 16) * skew / 8.0);
                assert line.at(row) == expected : "wrong bridge centre at row " + row + ", skew " + skew;
                assert line.at(row + 8) - line.at(row) == skew : "drift over eight bridge rows";
            }
        }
    }

    public static void checkDiagonalStone() {
        // Seed 4371712517692686236. On the first and last rows the approach is straight for two blocks.
        var reported = new BridgeAlignment.Line(-1675, -244, -8);
        assert reported.rim(-1675, -1) == -247 && reported.rim(-1675, 1) == -241;
        assert reported.rim(-1659, -1) == -263 && reported.rim(-1659, 1) == -257;
        for (int skew = -8; skew <= 8; skew++) {
            var line = new BridgeAlignment.Line(-1675, -244, skew);
            assert line.diagonal() == (skew == -8 || skew == 8);
            if (!line.diagonal()) continue;
            for (int dir : new int[]{1, -1})
                for (int i = 0; i <= 16; i++) {
                    int t = dir > 0 ? -1675 + i : -1659 - i;
                    for (int side : new int[]{-1, 1}) {
                        int rim = line.rim(t, side);
                        assert line.depth(t, rim - line.at(t)) == 0;
                        assert line.depth(t, rim - line.at(t) + side) == -1;
                        if (i > 0) assert rim - line.rim(t - dir, side) == dir * Integer.signum(skew);
                    }
                    for (int off = -2; off <= 2; off++)
                        assert line.depth(t, off) > 0;
                }
        }
    }

    public static void checkApproachGrade() {
        for (int t = 1; t < 48; t++) {
            int y = BridgeAlignment.approachGrade(64, t, 70, 48, null);
            assert y == (t < 13 ? 70 - (t - 1) / 2 : 64);
        }
        assert BridgeAlignment.approachGrade(63, 7, 68, 7, 76) == 72;
    }
}
