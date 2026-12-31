package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.BridgeBay;
import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.RoadSection;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RegionCharacter;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RouteCharacter;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteHeights;
import dev.fourwinds.roads.route.RouteImportance;
import dev.fourwinds.roads.route.RoutePlanner;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import static dev.fourwinds.roads.RoadLayout.*;

/** Reads the pre-decoration riverbed. Every tile of a crossing sees the same two banks. */
public final class BridgeSurvey {
    private static final int DRY = Integer.MIN_VALUE, APPROACH = 48, LANDING = 10, MAX_RIVER_WIDTH = 112;
    private static final int GULLY_DEPTH = 6, WIDEST_GULLY = 20;
    private static final int TURN = 24;

    /** A row of the crossing. A null {@code dress} keeps the original bridge design. */
    public record Span(int y, int center, boolean timber, BridgeBay bay, RoadMaterials palette, BridgeDress dress,
            BridgeAlignment.Line diagonalStone) {
        Span(int y, int center, boolean timber, BridgeBay bay, RoadMaterials palette) {
            this(y, center, timber, bay, palette, null, null);
        }
    }

    private record Crossing(BridgeAlignment deck, BridgeBay seats, int y, boolean timber, boolean singleArch,
            RoadMaterials palette,
            BridgeDress dress) {
        Span row(int t) {
            if (dress != null && !dress.carries(t)) return null;
            BridgeBay bay = null;
            if (seats != null && t >= seats.left() && t <= seats.right())
                bay = dress != null && dress.look != null && dress.look.type == BridgeLook.Type.VIADUCT
                        ? BridgeBay.even(t, seats.left(), seats.right(), dress.look.pitch)
                        : singleArch ? seats : BridgeBay.at(t, seats.left(), seats.right(), true, timber, 0);
            var look = dress == null ? null : dress.look;
            var diagonal = !timber && look != null && deck.line().diagonal() && palette.usesLanterns() ? deck.line()
                    : null;
            return new Span(look != null ? look.level(t) : y, deck.center(t), timber, bay, palette, dress, diagonal);
        }
    }

    private static final int WIDEST_HOLLOW = 48;
    private final RoadNetwork world;
    private final Route route;

    private final Map<Integer, Integer> water = new HashMap<>(), shelves = new HashMap<>(), surfaces = new HashMap<>();
    private final Map<Integer, Span> spans = new HashMap<>();
    private final Map<Integer, Crossing> crossings = new HashMap<>();
    private final Map<Integer, BridgeBay> viaducts = new HashMap<>();
    private final Map<Integer, Boolean> hollows = new HashMap<>();
    private final Map<Integer, Crossing> valleys = new HashMap<>(), wide = new HashMap<>(), narrow = new HashMap<>();
    private final Map<Integer, Boolean> gaps = new HashMap<>();
    private final Map<Point, Integer> soundings = new HashMap<>();
    private final Map<Integer, Integer> centers = new HashMap<>();
    private final Map<Integer, Integer> departures = new HashMap<>();
    private final Map<Integer, Boolean> landings = new HashMap<>();

    // A segment owns its survey. An editor probe is shared under its own lock.
    private final boolean probing;
    private boolean ordered;
    private final boolean looks = BridgeLook.on();
    private final boolean easy = RoadConfig.GENTLE_CLIMBS.get();
    /** Requested air gap above the water, in blocks. Zero disables the extra clearance for boats. */
    private final int ships = RoadConfig.BRIDGE_CLEARANCE.get();
    private final Map<Integer, Integer> widths = new HashMap<>();
    private final Map<Integer, Integer> finals = new HashMap<>(), eased = new HashMap<>();
    private final int widest = looks ? WIDEST_HOLLOW : WIDEST_GULLY;

    public BridgeSurvey(RoadNetwork world, Route route) { this(world, route, false); }

    public BridgeSurvey(RoadNetwork world, Route route, boolean probing) {
        this.world = world;
        this.route = route;
        this.probing = probing;
    }

    public boolean needsSegment() { return ordered; }

    private int surface(Point p) { return world.ground.surface(p.x(), p.z()); }

    private String quarry(Point p) { return world.ground.quarry(p.x(), p.z()); }

    private RoadMaterials stone(String rock) { return RoadMaterials.construction(world.tfc, rock); }

    private int nearestEnd(int t) {
        return Math.abs(t - route.start()) <= Math.abs(t - route.end()) ? route.start() : route.end();
    }

    private int water(int t) {
        return water.computeIfAbsent(t, key -> {
            if (!route.contains(key)) return DRY;
            Point p = route.point(key, 0);
            int survey = surface(p);
            if (!Column.wet(survey)) return DRY;
            int y = Column.top(survey);
            return world.places.ocean(p.x(), y, p.z()) ? DRY : y;
        });
    }

    private int shelf(int t) {
        return shelves.computeIfAbsent(t, key -> {
            int y = water(key);
            if (y != DRY) return y;
            if (!route.contains(key)) return DRY;
            // Carry the same span across low gravel bars between arms of a braided stream.
            int l = key - 1, r = key + 1;
            while (key - l <= 3 && water(l) == DRY)
                l--;
            while (r - key <= 3 && water(r) == DRY)
                r++;
            if (r - l > 4 || water(l) == DRY || water(l) != water(r)) return DRY;
            int level = water(l);
            for (int i = l + 1; i < r; i++) {
                int ground = surface(route.point(i, 0));
                if (Column.top(ground) > level + 2) return DRY;
            }
            return level;
        });
    }

    private boolean channel(int t) {
        return shelf(t) != DRY
                && (shelf(t - 1) != DRY && shelf(t + 1) != DRY || shelf(t - 1) != DRY && shelf(t - 2) != DRY
                        || shelf(t + 1) != DRY && shelf(t + 2) != DRY);
    }

    public Span span(int t) {
        Span guide = guide(t);
        return guide != null && guide.bay() != null ? guide : null;
    }

    // A surveyed line can run out onto dry ground. Keep its alignment through the landing.
    private Span guide(int t) {
        if (spans.containsKey(t)) return spans.get(t);
        Span result = null;
        if (channel(t)) {
            var fit = crossing(t);
            if (fit == null)
                result = measure(t);
            else if (fit.deck.distance(t) == 0) result = fit.row(t);
        } else if (route.contains(t)) {
            // Keep the deck aligned until it reaches the load-bearing bank.
            for (int side : new int[]{-1, 1}) {
                for (int d = 1; d <= BridgeAlignment.BANK_SEARCH + 1; d++) {
                    int wet = t + side * d;
                    if (!channel(wet)) continue;
                    var fit = crossing(wet);
                    if (fit != null && fit.deck.distance(t) == 0) result = fit.row(t);
                    break;
                }
                if (result != null) break;
            }
        }
        if (looks && (ships > 0 || result == null || channel(t) && crossing(t) == null)) {
            var valley = valley(t);
            if (valley != null) result = valley.row(t);
        }
        spans.put(t, result);
        return result;
    }

    private int original(int t, int across) {
        Point p = route.eastWest() ? new Point(t, across) : new Point(across, t);
        return soundings.computeIfAbsent(p, key -> surface(key));
    }

    private int firstDryRow(int wet, int direction) {
        int row = wet + direction;
        while (Math.abs(row - wet) <= MAX_RIVER_WIDTH && shelf(row) != DRY)
            row += direction;
        return row;
    }

    private Crossing crossing(int wet) {
        if (crossings.containsKey(wet)) return crossings.get(wet);
        int left = firstDryRow(wet, -1);
        int right = firstDryRow(wet, 1);
        int distance = right - left;
        int wetRows = distance - 1;

        // The first sounding chooses a water level for the entire channel. A preview must use
        // the full survey if a different starting row could give it a different bridge.
        if (probing && distance <= MAX_RIVER_WIDTH) {
            if (bank(left + 1, 1) == DRY || bank(right - 1, -1) == DRY) ordered = true;
            for (int row = left + 1; row < right && !ordered; row++) {
                if (shelf(row) != shelf(wet) || shore(row) < 0) ordered = true;
            }
        }

        Crossing result = null;
        if (distance <= MAX_RIVER_WIDTH && bank(wet, -1) != DRY && bank(wet, 1) != DRY) {
            result = fit(left, right, shelf(wet));
        }
        // Cache failed crossings too. No other row needs to repeat the same bank search.
        for (int row = left + 1; row < right; row++) {
            crossings.put(row, result);
            widths.put(row, wetRows);
        }
        return result;
    }

    private static final int SHIP_RIVER = 8;
    private static final int SHIP_BAY = 17;

    private int shipHeight(int waterY) {
        return BridgeHeights.aboveShips(waterY, ships);
    }

    private boolean low(int row) {
        if (ships <= 0 || !channel(row)) return false;
        var usual = crossing(row);
        if (widths.getOrDefault(row, 0) < SHIP_RIVER) return false;
        if (usual == null) return true;
        var span = usual.row(row);
        return span == null || span.y() < shipHeight(shelf(row));
    }

    private int ramp() {
        return ships > 0 ? 2 * ships + 12 : 0;
    }

    // A short bank may force the deck down to meet the nearest bend or crossroads.
    private int settle(int row, int deckY, int waterY) {
        if (!looks || world.tfc) return deckY;
        for (var end : new Route.Terminal[]{route.first(), route.last()}) {
            int distance = Math.max(0, end == route.first() ? row - route.start() : route.end() - row);
            if (distance > 24) continue;
            deckY = BridgeHeights.reachable(deckY, end.height(), distance, flat(end));
        }
        return Math.max(deckY, waterY + 1);
    }

    private int deckHeight(int left, int right, int grade, int waterY, boolean timber) {
        int highestBank = waterY;
        for (int distance = 0; distance <= 8; distance += 4) {
            int before = original(left - distance, route.center(left - distance));
            int after = original(right + distance, route.center(right + distance));
            if (!Column.wet(before)) highestBank = Math.max(highestBank, Column.top(before));
            if (!Column.wet(after)) highestBank = Math.max(highestBank, Column.top(after));
        }
        int leftShore = Column.top(original(left, route.center(left)));
        int rightShore = Column.top(original(right, route.center(right)));
        int deck = BridgeHeights.deck(grade, waterY, timber, Math.min(leftShore, rightShore), highestBank);

        // Older bridges rely on earth banks for their ramps. Reserve ship clearance on the whole deck.
        int wetRows = right - left - 1;
        if (ships > 0 && (!looks || world.tfc) && wetRows >= SHIP_RIVER) {
            return Math.max(deck, shipHeight(waterY));
        }
        return deck;
    }

    private BridgeAlignment align(int left, int right, int y, int junction, int leftTie, int rightTie) {
        return looks ? BridgeAlignment.fitSquare(route, left, right, y, junction, leftTie, rightTie, this::original)
                : BridgeAlignment.fit(route, left, right, y, junction, leftTie, rightTie, this::original);
    }

    private Crossing fit(int left, int right, int waterY) {
        int junction = nearestEnd((left + right) / 2);
        int grade = BridgeHeights.bankGrade(route.elevation(left), route.elevation(right));
        boolean nearJunction = junction >= left - LANDING && junction <= right + LANDING;
        boolean timber = BridgeHeights.canUseTimber(route.width(), right - left, grade, waterY, nearJunction);
        int deckY = deckHeight(left, right, grade, waterY, timber);
        int leftTie = dryTie(left, -1);
        int rightTie = dryTie(right, 1);
        var deck = align(left, right, deckY, junction, leftTie, rightTie);
        if (deck == null) return null;

        // Squaring the crossing to the banks may stretch a short timber bridge beyond its limit.
        if (timber && deck.right() - deck.left() > 20) {
            timber = false;
            deckY = deckHeight(left, right, grade, waterY, false);
            deck = align(left, right, deckY, junction, leftTie, rightTie);
            if (deck == null) return null;
        }
        if (crossesOcean(deck)) return null;

        int highEnd = route.elevation(left) >= route.elevation(right) ? deck.left() : deck.right();
        Point seat = route.point(highEnd, deck.center(highEnd) - route.center(highEnd));
        String material = world.tfc ? quarry(seat) : "andesite";
        boolean singleArch = !timber && deckY - waterY >= 8 && deck.right() - deck.left() <= 30;
        BridgeBay seats = timber ? deck.timberBanks(route.width(), deckY, this::original)
                : new BridgeBay(deck.left(), deck.right());
        var crossing = new Crossing(deck, seats, deckY, timber, singleArch, stone(material), null);
        if (!RoadConfig.styles() && !BridgeDress.dumping()) return crossing;
        var styled = restyle(crossing, left, right, waterY, junction, grade);
        return RoadConfig.styles() ? styled : crossing;
    }

    private boolean crossesOcean(BridgeAlignment deck) {
        for (int row = deck.left(); row <= deck.right(); row++) {
            int center = deck.center(row);
            int surface = original(row, center);
            if (!Column.wet(surface)) continue;
            int x = route.eastWest() ? row : center;
            int z = route.eastWest() ? center : row;
            if (world.places.ocean(x, Column.top(surface), z)) return true;
        }
        return false;
    }

    private static final int FORD_WIDTH = 20, FORD_REACH = 10, FORD_CUT = 2;
    private static final int TRESTLE_HEIGHT = 6, TRESTLE_STREAM = 8, TRESTLE_LENGTH = 28;
    private static final int COVER_HEIGHT = 9, COVER_TIMBER = 20, COVER_STONE = 32, COVER_MIN = 6;
    private static final int BOOTH_LENGTH = 24;

    /**
     * A ford replaces just the wet rows at water level. Other styles keep the surveyed alignment and landings.
     */
    private Crossing restyle(Crossing plain, int left, int right, int waterY, int junction, int bankGrade) {
        var look = RouteCharacter.of(world, route);
        var deck = plain.deck();
        int mid = Math.floorDiv(deck.left() + deck.right(), 2), length = deck.right() - deck.left(),
                stream = right - left - 1;
        var style = look.style(mid);
        var importance = look.importance();
        boolean lesser = importance == RouteImportance.ORDINARY || importance == RouteImportance.MINOR;
        boolean clear = junction < left - LANDING || junction > right + LANDING;
        long salt = world.seed ^ (route.route() * 0x9e3779b97f4a7c15L) ^ (mid * 0xc2b2ae3d27d4eb4fL) ^ 0x5b1d6e0fL;
        var wood = look.region(mid).timber();
        Crossing chosen = plain;
        String why = "";
        int depth = lesser && clear && style != RoadStyle.SNOWY && stream <= FORD_WIDTH && bankGrade <= waterY + 3
                ? fordDepth(deck, left, right, waterY)
                : -1;
        if (depth == 1) {
            chosen = new Crossing(deck, new BridgeBay(left + 1, right - 1), waterY, true, false, plain.palette(),
                    BridgeDress.ford(left + 1, right - 1, waterY, salt));
        } else if (lesser && !plain.timber() && plain.y() - waterY >= TRESTLE_HEIGHT && stream <= TRESTLE_STREAM
                && length <= TRESTLE_LENGTH) {
            var seats = deck.timberBanks(route.width(), plain.y(), this::original);
            if (seats != null)
                chosen = new Crossing(deck, seats, plain.y(), true, false, plain.palette(),
                        BridgeDress.trestle(deck.left(), deck.right(), plain.y(), deck.line().skew() == 0, wood, salt));
            else
                why = "no trestle seats";
        } else if ((style == RoadStyle.SNOWY || style == RoadStyle.DEEP_FOREST) && look.style(deck.left()) == style
                && look.style(deck.right()) == style && plain.seats() != null) {
            int width = plain.timber() ? route.width() : 5;
            int[] run = coverRun(deck, plain.seats(), plain.y(), width, mid);
            if (route.width() < 4)
                why = "track too narrow to cover";
            else if (deck.line().skew() != 0)
                why = "skewed deck";
            else if (!clear || settle(deck.left(), plain.y(), waterY) != plain.y()
                    || settle(deck.right(), plain.y(), waterY) != plain.y())
                why = "junction";
            else if (plain.y() - waterY > COVER_HEIGHT)
                why = "too high to cover";
            else if (length > (plain.timber() ? COVER_TIMBER : COVER_STONE))
                why = "too long to cover";
            else if (run == null)
                why = "banks in the way of a roof";
            else
                chosen = new Crossing(deck, plain.seats(), plain.y(), plain.timber(), plain.singleArch(),
                        plain.palette(),
                        BridgeDress.covered(deck.left(), deck.right(), plain.y(), run[0], run[1], deck.center(mid),
                                width,
                                wood == RegionCharacter.Wood.BIRCH ? RegionCharacter.Wood.SPRUCE : wood, false, salt));
        }
        if (looks && (chosen.dress() == null || (chosen.dress().kind == BridgeDress.Kind.TRESTLE
                || chosen.dress().kind == BridgeDress.Kind.COVERED && roll(salt + 21, mid, 0, 100) < 45)))
            chosen = look(plain, waterY, lesser, clear, style, wood, salt);
        if (importance == RouteImportance.MAIN && length >= BOOTH_LENGTH && chosen.dress() != null
                && chosen.dress().look != null)
            chosen = new Crossing(deck, chosen.seats(), chosen.y(), chosen.timber(), chosen.singleArch(),
                    chosen.palette(), chosen.dress().withBooth());
        else if (importance == RouteImportance.MAIN && length >= BOOTH_LENGTH && chosen.dress() == null)
            chosen = new Crossing(deck, plain.seats(), plain.y(), plain.timber(), plain.singleArch(), plain.palette(),
                    BridgeDress.classic(deck.left(), deck.right(), plain.y(), salt));
        else if (importance == RouteImportance.MAIN && length >= BOOTH_LENGTH
                && chosen.dress().kind == BridgeDress.Kind.COVERED)
            chosen = new Crossing(deck, chosen.seats(), chosen.y(), chosen.timber(), chosen.singleArch(),
                    chosen.palette(), chosen.dress().withBooth());
        if (BridgeDress.dumping()) {
            Point a = route.point(deck.left(), deck.center(deck.left()) - route.center(deck.left()));
            Point b = route.point(deck.right(), deck.center(deck.right()) - route.center(deck.right()));
            var d = chosen.dress();
            // Mark preview-only spans as built=no in the dump. See RoadNetwork.laidMark.
            String kind = d != null && d.look != null ? "LOOK-" + d.look.type : null;
            world.dumpWhenLaid(route, route.route() + ":" + deck.left() + ":" + deck.right(),
                    "bridge route=" + route.route() + " " + route.tier() + " " + importance
                            + " style=" + style + " kind="
                            + (kind != null ? kind
                                    : d == null ? (plain.timber() ? "TIMBER" : "STONE")
                                            : d.kind + (d.kind == BridgeDress.Kind.CLASSIC
                                                    ? (plain.timber() ? "-TIMBER" : "-STONE")
                                                    : ""))
                            + (d != null && d.booth ? "+booth" : "") + " from=" + a.x() + "," + a.z() + " to=" + b.x()
                            + "," + b.z() + " length=" + length + " stream=" + stream
                            + " water=" + waterY + " deck="
                            + (d != null && d.look != null
                                    ? d.look.level(deck.left()) + "/" + plain.y() + "/" + d.look.level(deck.right())
                                    : plain.y())
                            + " ends=" + route.first().kind() + route.first().height() + "@"
                            + (deck.left() - route.start()) + "," + route.last().kind() + route.last().height() + "@"
                            + (route.end() - deck.right()) + " banks=" + bankGrade + " depth="
                            + (depth < 0 ? fordDepth(deck, left, right, waterY) : depth)
                            + " skew=" + deck.line().skew() + " singleArch=" + plain.singleArch() + " junction="
                            + (clear ? "clear" : "near")
                            + (d != null && d.kind == BridgeDress.Kind.COVERED
                                    ? " cover=" + d.coverFrom + ".." + d.coverTo
                                    : "")
                            + (why.isEmpty() ? "" : " note=" + why.replace(' ', '_')));
        }
        return chosen;
    }

    private static final int HANG_LEAST = 14, HANG_MOST = 46, HANG_HEIGHT = 5;
    private static final int HUMP_MOST = 24, HUMP_HEIGHT = 5, BEAM_MOST = 64, BEAM_HEIGHT = 9;

    private Crossing look(Crossing plain, int waterY, boolean lesser, boolean clear, RoadStyle style,
            RegionCharacter.Wood wood, long salt) {
        var deck = plain.deck();
        int left = deck.left(), right = deck.right(), length = right - left + 1, y = plain.y(), height = y - waterY;
        boolean square = deck.line().skew() == 0, sand = style == RoadStyle.DESERT || style == RoadStyle.BADLANDS;
        int pick = roll(salt + 23, left, right, 100);
        int leftY = settle(left, y, waterY), rightY = settle(right, y, waterY);
        boolean firm = leftY == y && rightY == y;
        var bay = new BridgeBay(left, right);
        if (firm && square && lesser && clear && !world.tfc && length >= HANG_LEAST && length <= HANG_MOST
                && (height >= HANG_HEIGHT || length >= 17 && pick < 58)) {
            for (int sag = Math.min(Math.min(10, length / 5), 2 * (y - waterY - 1)); sag >= 2; sag--) {
                var look = BridgeLook.hanging(left, right, y, waterY, sag, style, wood, salt);
                if (!hangsFree(deck, look)) continue;
                return new Crossing(deck, bay, y, true, true, plain.palette(), BridgeDress.look(look, false, salt));
            }
        }
        if (square && clear && length <= HUMP_MOST && height <= HUMP_HEIGHT) {
            int a = original(left, deck.center(left)), b = original(right, deck.center(right));
            int bank = RoadLayout.clamp(Math.max(Column.top(a), Column.top(b)), waterY + 1, y);
            boolean stone = !lesser || sand || pick >= 62;
            return new Crossing(deck, bay, bank, !stone, !stone || length <= 12, plain.palette(),
                    BridgeDress.look(BridgeLook.hump(stone, left, right, bank, waterY, style, wood, salt)
                            .meeting(settle(left, bank, waterY), settle(right, bank, waterY)), false, salt));
        }
        if (lesser && !sand && length <= BEAM_MOST && height <= BEAM_HEIGHT && (plain.timber() || pick < 66))
            return new Crossing(deck, bay, y, true, true, plain.palette(),
                    BridgeDress.look(
                            BridgeLook.level(BridgeLook.Type.BEAM, left, right, y, waterY, square, style, wood, salt)
                                    .meeting(leftY, rightY),
                            false, salt));
        return new Crossing(deck, bay, y, false, plain.singleArch() || length <= 16, plain.palette(),
                BridgeDress
                        .look(BridgeLook.level(BridgeLook.Type.ARCH, left, right, y, waterY, square, style, wood, salt)
                                .meeting(leftY, rightY), false, salt));
    }

    // Between its towers a hanging deck clears the banks as it sags.
    private boolean hangsFree(BridgeAlignment deck, BridgeLook look) {
        for (int t = deck.left() + 3; t <= deck.right() - 3; t++)
            for (int off = -2; off <= 2; off++)
                if (Column.top(original(t, deck.center(t) + off)) >= look.level(t)) return false;
        return true;
    }

    /**
     * A ford needs depth 1. Stop at the first deeper sample. Zero means no measurable depth, and -1 rules out
     * the banks or water level.
     */
    private int fordDepth(BridgeAlignment deck, int left, int right, int waterY) {
        if (world.tfc) return 0;
        for (int side : new int[]{-1, 1})
            for (int d = 0; d <= FORD_REACH; d++) {
                int t = side < 0 ? left - d : right + d;
                if (!route.contains(t)) continue;
                int ground = original(t, route.center(t));
                if (!Column.wet(ground)
                        && Column.top(ground) > waterY + BridgeAlignment.availableRise(d + 1) + FORD_CUT)
                    return -1;
            }
        int deepest = 0;
        for (int t = left + 1; t < right; t++)
            for (int off = -1; off <= 1; off++) {
                if (off != 0 && (t - left) % 2 != 0) continue;
                int c = deck.center(t) + off;
                int top = original(t, c);
                if (!Column.wet(top)) {
                    if (Column.top(top) > waterY + 1) return -1;
                    continue;
                }
                if (Column.top(top) != waterY) return -1;
                Point p = route.eastWest() ? new Point(t, c) : new Point(c, t);
                deepest = Math.max(deepest, waterY - world.ground.bed(p.x(), p.z()));
                if (deepest > 1) return deepest;
            }
        return deepest;
    }

    /**
     * Find a continuous run around midspan where both eaves clear the banks.
     * Reject roofs shorter than COVER_MIN rows.
     */
    private int[] coverRun(BridgeAlignment deck, BridgeBay seats, int y, int width, int mid) {
        int lo = mid, hi = mid;
        if (!roofClear(deck, mid, y, width)) return null;
        while (lo - 1 >= Math.max(deck.left(), seats.left()) && roofClear(deck, lo - 1, y, width))
            lo--;
        while (hi + 1 <= Math.min(deck.right(), seats.right()) && roofClear(deck, hi + 1, y, width))
            hi++;
        return hi - lo + 1 >= COVER_MIN ? new int[]{lo, hi} : null;
    }

    private boolean roofClear(BridgeAlignment deck, int t, int y, int width) {
        // The framed bridge stands its walls outside the deck and its eaves a block beyond them.
        int reach = RoadConfig.NEW_BUILDINGS.get() ? 2 : 1;
        for (int off = RoadLayout.edge(width, -1) - reach; off <= RoadLayout.edge(width, 1) + reach; off++)
            if (Column.top(original(t, deck.center(t) + off)) > y) return false;
        return true;
    }

    private static final int VALLEY_LEAST = 5, VALLEY_MOST = 112, SEAT = 12;
    private static final int CUT = 2, LIFT = 3;
    /** A narrow ridge can sit under one bridge. A wide ridge separates two crossings. */
    private static final int[] KNOLLS = {16, 8};

    private boolean hollow(int t) {
        return hollows.computeIfAbsent(t, k -> {
            if (!route.contains(k)) return false;
            if (channel(k)) return (crossing(k) == null || low(k)) && bank(k, -1) != DRY && bank(k, 1) != DRY;
            int ground = original(k, route.center(k));
            return !Column.wet(ground) && landGrade(k) - Column.top(ground) >= GULLY_DEPTH;
        });
    }

    private Crossing valley(int t) {
        if (valleys.containsKey(t)) return valleys.get(t);
        int from = t;
        for (int d = 0; d <= Math.max(SEAT, ramp()) + 1 && !hollow(from); d++)
            from = hollow(t - d) ? t - d : t + d;
        Crossing found = null;
        for (int knoll : KNOLLS) {
            if (!hollow(from)) break;
            int l = from, r = from;
            for (int d = 1; d <= knoll + 1 && from - l <= VALLEY_MOST; d++)
                if (hollow(l - d)) {
                    l -= d;
                    d = 0;
                }
            for (int d = 1; d <= knoll + 1 && r - from <= VALLEY_MOST; d++)
                if (hollow(r + d)) {
                    r += d;
                    d = 0;
                }
            var known = knoll == KNOLLS[0] ? wide : narrow;
            if (!known.containsKey(l))
                known.put(l, r - l + 1 >= VALLEY_LEAST && r - l <= VALLEY_MOST ? span(l, r, knoll) : null);
            found = known.get(l);
            if (found == null) continue;
            if (found.deck().distance(t) > 0) found = null;
            break;
        }
        valleys.put(t, found);
        return found;
    }

    // Try a straight crossing first, leaving the turns to the approaches.
    private Crossing span(int l, int r, int knoll) {
        if (world.tfc) return null;
        int a = DRY, b = DRY;
        for (int t = l; t <= r; t++)
            if (low(t)) {
                if (a == DRY) a = t;
                b = t;
            }
        Crossing high = a == DRY ? null : span(l, r, knoll, a, b);
        return high != null ? high : span(l, r, knoll, DRY, DRY);
    }

    // With ships from row a to row b the deck is lifted there, and its ramps start further out on the banks.
    private Crossing span(int l, int r, int knoll, int first, int last) {
        boolean lift = first != DRY;
        boolean river = false;
        int waterY = DRY;
        for (int t = l; t <= r; t++)
            if (channel(t)) {
                if (crossing(t) != null && !(lift && low(t))) return null;
                river = true;
                waterY = Math.max(waterY, shelf(t));
            }
        if (route.width() < 5 && !river) return null;
        int mid = Math.floorDiv(l + r, 2), turn = route.center(r) - route.center(l), run = Math.max(1, r - l);
        int sign = turn < 0 ? -1 : 1, own = Math.abs(turn) * 8 / run;
        int[] skews = own <= 5 ? new int[]{0, 2 * sign, 4 * sign} : new int[]{8 * sign, 4 * sign};
        var region = RouteCharacter.of(world, route);
        long salt = world.seed ^ (route.route() * 0x9e3779b97f4a7c15L) ^ (mid * 0xc2b2ae3d27d4eb4fL) ^ 0x76616c65L;
        BridgeAlignment best = null;
        BridgeLook chosen = null;
        double least = Double.MAX_VALUE;
        int noSeat = 0, noReach = 0, steep = 0, high = 0;
        // The straightest bearing that fits, and on it the gentlest slope nearest to the road.
        for (int i = 0; i < skews.length && best == null; i++)
            for (int k = 0; k <= (skews[i] == 0 ? 20 : 12); k++) {
                int skew = skews[i];
                int shift = (k & 1) == 0 ? k / 2 : -(k + 1) / 2;
                var line = new BridgeAlignment.Line(mid, route.center(mid) + shift, skew);
                int left = seat(l, -1, line, knoll, lift ? shipHeight(waterY) * 2 - (first - l) : DRY),
                        right = seat(r, 1, line, knoll, lift ? shipHeight(waterY) * 2 - (r - last) : DRY);
                if (left == DRY || right == DRY) {
                    noSeat++;
                    continue;
                }
                var deck = new BridgeAlignment(left, right, line);
                if (!deck.reaches(route, route.start()) || !deck.reaches(route, route.end())
                        || !deck.reaches(route, left - 24) || !deck.reaches(route, right + 24)) {
                    noReach++;
                    continue;
                }
                int from = rest(left, line), to = rest(right, line);
                // Split the height difference between a cut on the high bank and fill on the low bank. The ramp can
                // climb at most half a block per row.
                int spare = Math.abs(to - from) - Math.max(0, right - left - 3) / 2;
                if (spare > 0) {
                    int a = Column.top(original(left, line.at(left))), b = Column.top(original(right, line.at(right)));
                    int down = Math.min(spare, from > to ? from - a + CUT : to - b + CUT),
                            up = Math.min(spare - down, from > to ? b + LIFT - to : a + LIFT - from);
                    if (down + up < spare) {
                        steep++;
                        continue;
                    }
                    if (from > to) {
                        from -= down;
                        to += up;
                    } else {
                        to -= down;
                        from += up;
                    }
                }
                var half = BridgeBay.slope(right - left + 1, to - from);
                if (lift) {
                    half = BridgeBay.lifted(half, 2 * (shipHeight(waterY) - from), first - left, last - left);
                    if (half[0] != 0 || half[1] != 0 || half[right - left] != 2 * (to - from)
                            || half[right - left - 1] != 2 * (to - from)) {
                        steep++;
                        continue;
                    }
                }
                var look = BridgeLook.viaduct(left, right, from, half, lift && ships >= 5 ? SHIP_BAY : 11,
                        waterY == DRY ? Integer.MIN_VALUE / 2 : waterY, skew == 0, region.style(mid),
                        region.region(mid).timber(), salt);
                if (!clears(deck, look)) {
                    high++;
                    continue;
                }
                double price = 3 * Math.abs(to - from) + Math.abs(shift) + 4 * Math.max(0, spare)
                        + (right - left) / 2.0;
                if (price >= least) continue;
                least = price;
                best = deck;
                chosen = look;
            }
        if (BridgeDress.dumping()) {
            Point a = route.point(l, 0), b = route.point(r, 0);
            if (best == null)
                world.dumpWhenLaid(route, route.route() + ":valley:" + l + ":" + r, "valley without a bridge route="
                        + route.route() + " from=" + a.x() + "," + a.z() + " to=" + b.x() + "," + b.z()
                        + " noBank=" + noSeat + " noReach=" + noReach + " steep=" + steep + " groundInTheWay=" + high);
            else
                world.dumpWhenLaid(route, route.route() + ":" + best.left() + ":" + best.right(),
                        "bridge route=" + route.route() + " " + route.tier() + " style=" + chosen.style
                                + " kind=LOOK-VIADUCT from="
                                + a.x() + "," + a.z() + " to=" + b.x() + "," + b.z() + " length="
                                + (best.right() - best.left()) + " water=" + (waterY == DRY ? "none" : waterY)
                                + " deck=" + chosen.level(best.left()) + (lift ? ".." + shipHeight(waterY) : "") + ".."
                                + chosen.level(best.right()) + " skew=" + best.line().skew());
        }
        if (best != null) return new Crossing(best, new BridgeBay(best.left(), best.right()), chosen.base, false, false,
                stone("andesite"), BridgeDress.look(chosen, false, salt));
        return null;
    }

    // Use the first firm bank near road level, falling back to the highest row we found.
    private int seat(int edge, int side, BridgeAlignment.Line line, int knoll, int need) {
        int best = DRY, least = GULLY_DEPTH;
        for (int d = 1; d <= (need == DRY ? Math.min(SEAT, knoll) : ramp()); d++) {
            int t = edge + side * d, ground = original(t, line.at(t));
            if (!route.contains(t) || channel(t)) return best;
            for (int out = 1; out <= BridgeAlignment.BANK_SEARCH + 1; out++) {
                int far = t + side * out;
                if (out <= d + 1 && (hollow(far) || channel(far))) return best;
                if (channel(far) && crossing(far) != null && crossing(far).deck().distance(t) == 0) return best;
            }
            if (Math.abs(route.center(t) - line.at(t)) > BridgeAlignment.MAX_SHIFT || Column.wet(ground)) continue;
            // Too near for a ramp that climbs half a block a row.
            if (need != DRY && 2 * rest(t, line) + d - 1 < need) continue;
            int depth = landGrade(t) - Column.top(ground);
            if (depth <= 2) return t;
            if (depth < least) {
                least = depth;
                best = t;
            }
        }
        return best;
    }

    private int rest(int t, BridgeAlignment.Line line) {
        return Math.max(landGrade(t), Column.top(original(t, line.at(t))));
    }

    private boolean clears(BridgeAlignment deck, BridgeLook look) {
        for (int t = deck.left(); t <= deck.right(); t++)
            for (int off = -2; off <= 2; off++) {
                int ground = original(t, deck.center(t) + off), y = look.level(t);
                if (Column.wet(ground) ? y < Column.top(ground) + 3 : Column.top(ground) > y + 6) return false;
            }
        return true;
    }

    // Two nearby rivers share a dry point on the original road so their approaches always meet.
    private int dryTie(int bank, int side) {
        for (int d = 1; d <= 2 * TURN; d++)
            if (channel(bank + side * d)) return bank + side * (d / 2);
        return bank + side * (TURN + BridgeAlignment.BANK_SEARCH);
    }

    public Span built(int t) {
        Span s = span(t);
        if (s != null) return s;
        Span bank = channel(t - 1) && crossing(t - 1) == null ? span(t - 1) : null;
        if (bank == null && channel(t + 1) && crossing(t + 1) == null) bank = span(t + 1);
        return bank == null ? null : new Span(bank.y, center(t), bank.timber, new BridgeBay(t, t + 1), bank.palette);
    }

    public boolean reachesLand(int t) {
        if (!channel(t) && span(t) != null) return true;
        return landings.computeIfAbsent(t, k -> {
            int left = bank(k, -1);
            if (left == DRY) return false;
            int right = bank(k, 1);
            return right != DRY && right - left <= MAX_RIVER_WIDTH;
        });
    }

    private final Banks banks = new Banks(this::shore);

    // A river biome can run well out into a bay. Its boundary in the water is no abutment.
    private int shore(int i) {
        if (!route.contains(i)) return -1;
        int ground = original(i, route.center(i));
        if (Column.wet(ground)) return water(i) == DRY ? -1 : 0;
        return shelf(i) == DRY ? 1 : 0;
    }

    private int bank(int t, int side) { return banks.find(t, side); }

    /** The first pair of dry rows beyond a sounding. Reuse only a proven interval.
     * A limit reached from one row says nothing about a nearer starting point. */
    static final class Banks {
        private final java.util.function.IntUnaryOperator shore;
        private final Map<Integer, Integer> west = new HashMap<>(), east = new HashMap<>();

        Banks(java.util.function.IntUnaryOperator shore) { this.shore = shore; }

        int find(int t, int side) {
            var known = side < 0 ? west : east;
            Integer result = known.get(t);
            if (result != null) return result;
            if (shore.applyAsInt(t) < 0) return DRY;
            int dry = 0;
            for (int d = 1; d <= MAX_RIVER_WIDTH + 2; d++) {
                int i = t + side * d;
                int state = shore.applyAsInt(i);
                if (state < 0) return DRY;
                dry = state > 0 ? dry + 1 : 0;
                if (dry == 2)
                    result = i - side;
                else
                    result = known.get(i);
                if (result == null) continue;
                // If i was the first dry row, its cached search excluded that row.
                // Test the following row as well before using the cached answer.
                if (dry == 1 && shore.applyAsInt(i + side) > 0) result = i;
                if ((result - t) * side > MAX_RIVER_WIDTH + 1) return DRY;
                for (int row = t; row != result; row += side) {
                    if (known.putIfAbsent(row, result) != null) break;
                }
                return result;
            }
            return DRY;
        }
    }

    public boolean surveyedWet(int t) {
        return Column.wet(original(t, route.center(t)));
    }

    // Fall back to a single span if the full survey couldn't align both ends.
    private Span measure(int row) {
        int left = firstDryRow(row, -1);
        int right = firstDryRow(row, 1);
        int distance = right - left;
        boolean whole = distance <= MAX_RIVER_WIDTH && shelf(left) == DRY && shelf(right) == DRY;
        int nearest = nearestEnd(row);
        boolean junction = !whole || nearest >= left - LANDING && nearest <= right + LANDING;
        int waterY = shelf(row);
        int deckY = waterY + 5;
        int center = route.center(row);
        int leftY = whole ? route.elevation(left) : deckY;
        int rightY = whole ? route.elevation(right) : deckY;
        int design = BridgeHeights.bankGrade(leftY, rightY);
        boolean timber = whole && BridgeHeights.canUseTimber(route.width(), distance, design, waterY, junction);
        if (whole) deckY = deckHeight(left, right, design, waterY, timber);
        deckY = settle(row, deckY, waterY);

        String material = "andesite";
        if (whole && !junction) {
            int straight = RoadSection.interpolate(route.center(left), route.center(right), row - left, distance);
            center = clamp(straight, center - BridgeAlignment.MAX_SHIFT, center + BridgeAlignment.MAX_SHIFT);
            int lowBank = Math.min(Column.top(surface(route.point(left, 0))),
                    Column.top(surface(route.point(right, 0))));
            if (!timber && deckY - lowBank < 5 && world.tfc) {
                material = quarry(route.point(leftY >= rightY ? left : right, 0));
            }
        }
        int phase = roll(world.seed, route.route(), route.eastWest() ? 19 : 23, 11);
        BridgeBay bay = BridgeBay.at(row, left, right, whole, timber, phase);
        return new Span(deckY, center, timber, bay, stone(material));
    }

    int grade(int t) { return surfaces.computeIfAbsent(t, this::approach); }

    public int finalGrade(int t) {
        if (!easy || !route.contains(t) || guide(t) != null) return plannedGrade(t);
        Integer known = finals.get(t);
        if (known != null) return known;
        int y = EasyGrade.landing(t, this::eased,
                row -> row >= route.start() + 4 && row <= route.end() - 4 && guide(row) == null,
                k -> roll(world.seed, route.route(), k, 9) - 4);
        finals.put(t, y);
        return y;
    }

    private int eased(int t) {
        if (guide(t) != null) return plannedGrade(t);
        return eased.computeIfAbsent(t, key -> {
            // Keep bridges and endpoints fixed. Adjust the slope between them.
            var holds = new ArrayList<EasyGrade.Hold>(4);
            for (int side = -1; side <= 1; side += 2)
                for (int d = 1; d <= EasyGrade.REACH; d++) {
                    var span = guide(key + side * d);
                    if (span == null) continue;
                    holds.add(new EasyGrade.Hold(key + side * d, plannedGrade(key + side * d), 1));
                    break;
                }
            for (var end : new Route.Terminal[]{route.first(), route.last()}) {
                int row = end == route.first() ? route.start() : route.end();
                if (Math.abs(key - row) <= EasyGrade.REACH)
                    holds.add(new EasyGrade.Hold(row, plannedGrade(row), flat(end)));
            }
            return EasyGrade.at(key, this::plannedGrade, route.start(), route.end(), holds);
        });
    }

    // A crossroads and the bend where one leg hands over to the next are laid level.
    private static int flat(Route.Terminal end) {
        return end.kind() == Route.End.WAYPOINT || end.kind() == Route.End.JUNCTION || end.kind() == Route.End.TEE ? 3
                : 1;
    }

    private int plannedGrade(int t) {
        int y = grade(t);
        if (span(t) != null) return y;
        for (var end : new Route.Terminal[]{route.first(), route.last()}) {
            int d = Math.abs(t - (end == route.first() ? route.start() : route.end()));
            if (d > 24) continue;
            int flat = flat(end);
            y = RoadLayout.clamp(y, end.height() - Math.max(0, d - flat), end.height() + Math.max(0, d - flat));
        }
        return y;
    }

    public int center(int t) { return centers.computeIfAbsent(t, this::alignment); }

    private int alignment(int t) {
        Span here = guide(t);
        if (here != null) return here.center;
        int wanted = route.center(t), lo = Integer.MIN_VALUE, hi = Integer.MAX_VALUE;
        int left = 0, right = 0, leftDistance = 0, rightDistance = 0;
        for (int side : new int[]{-1, 1}) {
            for (int d = 1; d < TURN; d++) {
                Span s = guide(t + side * d);
                if (s == null) continue;
                if (side < 0) {
                    left = s.center;
                    leftDistance = d;
                } else {
                    right = s.center;
                    rightDistance = d;
                }
                int projected = BridgeAlignment.approach(wanted, s.center, d);
                if (projected > wanted) lo = Math.max(lo, projected);
                if (projected < wanted) hi = Math.min(hi, projected);
                break;
            }
        }
        return lo <= hi ? RoadLayout.clamp(wanted, lo, hi)
                : RoadSection.interpolate(left, right, leftDistance, leftDistance + rightDistance);
    }

    private int approach(int t) {
        Span here = guide(t);
        if (here != null) return here.y;
        int wanted = landGrade(t);
        int left = 1, right = 1;
        while (left < APPROACH && guide(t - left) == null)
            left++;
        while (right < APPROACH && guide(t + right) == null)
            right++;
        if (left == APPROACH && right == APPROACH) return wanted;
        return BridgeAlignment.approachGrade(wanted, left, left == APPROACH ? null : guide(t - left).y,
                right, right == APPROACH ? null : guide(t + right).y);
    }

    // Follow the terrain through long dips so the road doesn't turn into a high embankment.
    private int landGrade(int t) {
        return (int) Math.round(route.exactElevation(t) + RouteHeights.follow(this::departure, t));
    }

    // Height relative to the planned centre line, ignoring isolated spikes and pits.
    private int departure(int t) {
        return departures.computeIfAbsent(t, k -> {
            int[] near = new int[7];
            int n = 0;
            for (int i = k - 3; i <= k + 3; i++) {
                if (!route.contains(i)) continue;
                int g = original(i, route.center(i));
                if (Column.wet(g)) continue;
                near[n++] = Column.top(g) - route.elevation(i);
            }
            if (n < 4) return RoutePlanner.UNKNOWN;
            Arrays.sort(near, 0, n);
            return near[n / 2];
        });
    }

    private boolean gap(int t) {
        return gaps.computeIfAbsent(t, k -> {
            if (!route.contains(k) || built(k) != null) return false;
            int c = center(k), g = original(k, c);
            if (Column.wet(g)) return false;
            int y = finalGrade(k);
            return y - Column.top(g) >= GULLY_DEPTH;
        });
    }

    // Only a narrow gully or ravine is bridged. A wider hollow is crossed on an earth bank.
    public BridgeBay viaduct(int t) {
        if (viaducts.containsKey(t)) return viaducts.get(t);
        BridgeBay bay = null;
        if (gap(t)) {
            int l = t, r = t;
            while (t - l <= widest && gap(l - 1))
                l--;
            while (r - t <= widest && gap(r + 1))
                r++;
            // A one- to three-block cleft is carried by the two neighbouring banks.
            if (r - l < 3)
                bay = new BridgeBay(l - 1, r + 1);
            else if (r - l <= widest) bay = BridgeBay.at(t, l, r, true, route.width() < 5, 0);
        }
        viaducts.put(t, bay);
        return bay;
    }
}
