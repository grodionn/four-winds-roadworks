package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import static dev.fourwinds.roads.RoadLayout.*;

public final class LegacyRoadsCheck {
    private static class Coast implements LegacyRoads.Land {
        final Map<Long, LegacyRoads.Material> blocks = new HashMap<>();
        final Set<Point> lights = new HashSet<>();
        int tileX, tileZ;
        boolean reserve;
        boolean signs = true;

        public boolean signposts() { return signs; }

        int signCount;

        public long seed() { return 38473917L; }

        public int sea() { return 63; }

        public boolean wet(int x, int z) { return Math.abs(x) > 228; }

        public boolean ocean(int x, int z) { return wet(x, z); }

        public int bed(int x, int z) { return wet(x, z) ? 57 : 64; }

        public boolean occupied(int x, int y, int z) { return reserve && x > 228; }

        public boolean natural(int x, int y, int z) { return true; }

        public List<Point> villages(int x, int z) { return Collections.emptyList(); }

        private long position(int x, int y, int z) {
            return ((long) (x & 0x3ffffff) << 38) | ((long) (z & 0x3ffffff) << 12) | y;
        }

        public void put(int x, int y, int z, LegacyRoads.Material material, int dx, int dz) {
            require(x >= tileX && x < tileX + 16 && z >= tileZ && z < tileZ + 16, "wrote outside population tile");
            require(!occupied(x, y, z), "overwrote another structure");
            blocks.put(position(x, y, z), material);
        }

        public boolean firm(int x, int y, int z) { return y <= bed(x, z); }

        public boolean openForStop(int x, int y, int z) { return y > bed(x, z); }

        public void waypost(int x, int y, int z, Spur destination) { signCount++; }

        public void lighthouse(PierLayout pier, int x, int z) {
            Point centre = pier.point(PierLayout.TOWER, PierLayout.TOWER_SIDE);
            if (centre.x() >= x && centre.x() < x + 16 && centre.z() >= z && centre.z() < z + 16) lights.add(centre);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static Coast generate(List<Point> tiles, boolean reserve) {
        Coast land = new Coast();
        land.reserve = reserve;
        generate(land, tiles);
        return land;
    }

    private static void generate(Coast land, List<Point> tiles) {
        LegacyRoads roads = new LegacyRoads();
        for (Point tile : tiles) {
            land.tileX = tile.x();
            land.tileZ = tile.z();
            roads.generate(land, land.tileX, land.tileZ);
        }
    }

    private static void checkRavine(boolean stream) {
        Coast land = new Coast() {
            @Override
            public int bed(int x, int z) { return x >= 66 && x <= 70 ? 50 : 70; }

            @Override
            public boolean wet(int x, int z) { return stream && x >= 67 && x <= 69; }

            @Override
            public boolean ocean(int x, int z) { return false; }

            @Override
            public boolean firm(int x, int y, int z) { return !(x == 83 && y == 69) && super.firm(x, y, z); }

            @Override
            public boolean openForStop(int x, int y, int z) { return x == 83 && y == 69 || super.openForStop(x, y, z); }
        };
        LegacyRoads roads = new LegacyRoads();
        Road lane = new Road(land.seed(), true, 1);
        for (int x = 48; x <= 80; x += 16)
            for (int z = 96; z <= 240; z += 16) {
                land.tileX = x;
                land.tileZ = z;
                roads.generate(land, x, z);
            }
        for (int x = 66; x <= 70; x++) {
            Point p = roads.on(land, lane, x);
            int y = roads.height(land, lane, x);
            require(land.blocks.get(land.position(x, y, p.z())) == LegacyRoads.Material.PLANK,
                    "missing narrow crossing at " + x + ", " + y + ", " + p.z() + ": "
                            + land.blocks.get(land.position(x, y, p.z())));
            for (int off : new int[]{-2, 1}) {
                if (x == 66 || x == 70) {
                    for (int h = 51; h < y - 1; h++)
                        require(land.blocks.get(land.position(x, h, p.z() + off)) == LegacyRoads.Material.POST,
                                "suspended trestle");
                } else
                    require(land.blocks.get(land.position(x, 52, p.z() + off)) == null, "gap filled with a solid wall");
            }
            require(land.blocks.get(land.position(x, y, p.z() + 2)) == null, "lane widened on crossing");
        }
        Point lip = roads.on(land, lane, 83);
        require(roads.height(land, lane, 83) == 70 && !land.blocks.containsKey(land.position(83, 70, lip.z())),
                "replaced the last natural block of a cave roof with a dirt track");
    }

    private static void checkRiverWidth(int bankDistance, boolean ocean, boolean expectDeck) {
        final int westBank = 40;
        final int eastBank = westBank + bankDistance;
        Coast land = new Coast() {
            @Override
            public boolean wet(int x, int z) { return x > westBank && x < eastBank; }

            @Override
            public boolean ocean(int x, int z) { return ocean && wet(x, z); }
        };
        LegacyRoads roads = new LegacyRoads();
        Road road = new Road(land.seed(), true, 1);
        int x = (westBank + eastBank) / 2;
        int z = roads.on(land, road, x).z();
        land.tileX = x & ~15;
        land.tileZ = z & ~15;
        roads.generate(land, land.tileX, land.tileZ);

        // Flat land at 64 on both banks. A bridge should carry its walking surface through the centre.
        LegacyRoads.Material top = land.blocks.get(land.position(x, 64, z));
        boolean deck = top == LegacyRoads.Material.STONE || top == LegacyRoads.Material.DRESSED
                || top == LegacyRoads.Material.PLANK;
        require(deck == expectDeck, "distance between banks " + bankDistance + ", ocean " + ocean + ", block " + top);
    }

    private static void checkGravelBar() {
        Coast land = new Coast() {
            @Override
            public int bed(int x, int z) { return x == 68 ? 66 : 70; }
        };
        LegacyRoads roads = new LegacyRoads();
        Road road = new Road(land.seed(), true, 1);
        int x = 68, z = roads.on(land, road, x).z();
        for (int tileZ = (z - 8) & ~15; tileZ <= z + 8; tileZ += 16) {
            land.tileX = x & ~15;
            land.tileZ = tileZ;
            roads.generate(land, land.tileX, tileZ);
        }
        int deck = roads.height(land, road, x);
        require(deck - land.bed(x, z) >= 3, "fixture needs a raised approach");
        for (int side : new int[]{-1, 1}) {
            int verge = z + edge(road.width(), side);
            for (int d = 1; d < deck - land.bed(x, z); d++) {
                int top = deck - d;
                require(land.blocks.get(land.position(x, top, verge + side * d)) == LegacyRoads.Material.BANK_SURFACE,
                        "missing turf at distance " + d + " from the approach");
                for (int y = land.bed(x, z) + 1; y < top; y++)
                    require(land.blocks.get(land.position(x, y, verge + side * d)) == LegacyRoads.Material.EARTH,
                            "hollow approach");
            }
        }
    }

    private static void checkBankClearance(boolean leavesAbove) {
        int x = 68;
        Coast land = new Coast() {
            @Override
            public int bed(int px, int pz) { return px == x ? 68 : 71; }

            @Override
            public boolean openForStop(int px, int y, int pz) {
                if (leavesAbove && px == x && y == 71) return false;
                return super.openForStop(px, y, pz);
            }
        };
        LegacyRoads roads = new LegacyRoads();
        Road road = new Road(land.seed(), true, 1);
        int centre = roads.on(land, road, x).z();
        int z = centre + edge(road.width(), 1) + 1;
        land.tileX = x & ~15;
        land.tileZ = z & ~15;
        roads.generate(land, land.tileX, land.tileZ);

        // The bank needs a free block above the turf. Low branches rule out the buried fill too.
        require(roads.height(land, road, x) == 71, "fixture needs a three-block rise");
        LegacyRoads.Material fill = land.blocks.get(land.position(x, 69, z));
        LegacyRoads.Material turf = land.blocks.get(land.position(x, 70, z));
        if (leavesAbove) {
            require(fill == null && turf == null, "partial bank under leaves");
        } else {
            require(fill == LegacyRoads.Material.EARTH && turf == LegacyRoads.Material.BANK_SURFACE,
                    "missing bank beside the road");
        }
    }

    private static void checkVaults() {
        for (int width : new int[]{3, 4, 5})
            for (boolean between : new boolean[]{false, true}) {
                int left = edge(width, -1), right = edge(width, 1);
                require(right + 2 - (left - 2) + 1 == width + 4, "side walks of the wrong width");
                require(LegacyRoads.vaultClearance(0, between) >= 7 && LegacyRoads.vaultClearance(1, between) >= 8,
                        "vault too low over the road");
                for (int off = left - 2; off <= right + 2; off++) {
                    int h = LegacyRoads.vaultClearance(depth(width, off), between);
                    require(h == LegacyRoads.vaultClearance(depth(width, left + right - off), between) && h >= 5,
                            "lopsided vault");
                    require(Math.abs(h - LegacyRoads.vaultClearance(depth(width, off + 1), between)) <= 1,
                            "stepped vault");
                }
            }
    }

    private static void checkSignposts() {
        Coast land = new Coast();
        LegacyRoads roads = new LegacyRoads();
        Point crossing = RoadSection.survey(0, 0, land.sea(), land::bed).point();
        land.tileX = crossing.x();
        land.tileZ = crossing.z();
        land.signs = false;
        roads.generate(land, land.tileX, land.tileZ);
        require(land.signCount == 0 && !land.blocks.isEmpty(), "turn off posts without removing roads");
        land.signs = true;
        roads.generate(land, land.tileX, land.tileZ);
        require(land.signCount == 1, "missing sign at a crossroads");
    }

    // A village in the middle of a dry cell needs a turnoff, on both population grids.
    private static void checkVillageSpur() {
        Point village = new Point(64, 64);
        class Village extends Coast {
            Spur turnoff;

            @Override
            public List<Point> villages(int x, int z) { return Collections.singletonList(village); }

            @Override
            public void waypost(int x, int y, int z, Spur destination) {
                if (destination == null) return;
                require(turnoff == null && destination.village().equals(village), "wrong or duplicate village sign");
                require(destination.sign().equals(new Point(x, z)) && y == bed(x, z) + 1, "misplaced village sign");
                turnoff = destination;
            }
        }
        for (int shift : new int[]{0, 8}) {
            List<Point> grid = new ArrayList<>();
            for (int x = -32; x <= 80; x += 16)
                for (int z = -32; z <= 80; z += 16)
                    grid.add(new Point(x + shift, z + shift));
            Village land = new Village();
            generate(land, grid);
            Spur spur = land.turnoff;
            require(spur != null && spur.point(spur.end(), 0).gridStepsTo(village) == 8, "missing village entrance");
            for (int t = Math.min(spur.turn(), spur.end()); t <= Math.max(spur.turn(), spur.end()); t++) {
                Point p = spur.point(t, 0);
                LegacyRoads.Material bed = land.blocks.get(((Coast) land).position(p.x(), 64, p.z()));
                require(bed != null && bed != LegacyRoads.Material.AIR, "broken village approach at " + t);
            }
            Collections.reverse(grid);
            Village reversed = new Village();
            generate(reversed, grid);
            require(spur.equals(reversed.turnoff) && land.blocks.equals(reversed.blocks),
                    "turnoff depends on chunk order");
            Coast empty = generate(grid, false);
            Point door = spur.point(spur.end(), 0);
            require(!empty.blocks.containsKey(empty.position(door.x(), 64, door.z())),
                    "fixture already had a village approach");
        }
    }

    public static void main(String[] args) {
        checkVillageSpur();
        checkSignposts();
        checkVaults();
        checkPiers();
        checkGravelBar();
        checkBankClearance(false);
        checkBankClearance(true);
        checkRavine(false);
        checkRavine(true);
        checkRiverWidth(56, false, true);
        checkRiverWidth(57, false, false);
        checkRiverWidth(12, true, false);
        checkRiverWidth(12, false, true);
        List<Point> tiles = new ArrayList<>();
        for (int offset : new int[]{-256, 192}) {
            for (int x = offset; x < offset + 64; x += 16)
                for (int z = 112; z < 256; z += 16)
                    tiles.add(new Point(x, z));
        }
        // Check both the aligned 1.16.5 population grid and the eight-block offset on 1.12.2.
        for (int shift : new int[]{0, 8}) {
            List<Point> grid = new ArrayList<>();
            for (Point tile : tiles)
                grid.add(new Point(tile.x() + shift, tile.z() + shift));
            Coast coast = generate(grid, false);
            require(coast.lights.size() == 2, "missing lighthouse on an eligible coast " + coast.lights.size());
            Point[] lights = coast.lights.toArray(new Point[0]);
            require(lights[0].gridStepsTo(lights[1]) >= 264, "adjacent lighthouses");
            for (Point light : lights) {
                long deck = coast.position(light.x(), 64, light.z());
                require(coast.blocks.get(deck) == LegacyRoads.Material.STONE, "missing tower foundation");
                boolean joined = false;
                for (int z = light.z() - 6; z <= light.z() + 6; z++) {
                    boolean continuous = true;
                    int facing = Integer.signum(light.x());
                    for (int d = -2; d <= 7; d++) {
                        int x = facing * (228 + d);
                        LegacyRoads.Material surface = coast.blocks.get(coast.position(x, 64, z));
                        if (surface == null || surface == LegacyRoads.Material.AIR) continuous = false;
                    }
                    joined |= continuous;
                }
                require(joined, "pier has no continuous approach");
            }
            Collections.shuffle(grid, new Random(903));
            Coast shuffled = generate(grid, false);
            require(shuffled.blocks.equals(coast.blocks) && shuffled.lights.equals(coast.lights), "chunk-order seam");
            Coast reserved = generate(grid, true);
            require(reserved.lights.size() == 1, "harbour overlapped a reserved structure");
        }
        System.out.println("Classic crossings, coasts, foundations, approaches, spacing and population order passed.");
    }

    private static void checkPiers() {
        IntPredicate sea = d -> d >= 0, land = d -> d < 0;
        IntFunction<PierLayout.Outlet> ocean = d -> d >= 20 ? PierLayout.Outlet.OPEN_SEA : PierLayout.Outlet.COAST;
        IntUnaryOperator bed = d -> d < 0 ? 65 : 54;
        require(PierLayout.suitableShore(62, 64, sea, land, bed, ocean), "pier layout");
        require(PierLayout.suitableShore(62, 68, sea, land, bed, ocean), "pier layout");
        require(!PierLayout.suitableShore(62, 69, sea, land, bed, ocean), "cliff");
        require(!PierLayout.suitableShore(62, 64, sea, land, bed, d -> PierLayout.Outlet.COAST), "inland lake");
        require(!PierLayout.suitableShore(62, 64, sea, land, bed,
                d -> d == 32 ? PierLayout.Outlet.PACK_ICE : ocean.apply(d)), "ice across the outlet");
        require(!PierLayout.suitableShore(62, 64, d -> false, land, bed, ocean), "freshwater inlet");
        require(!PierLayout.suitableShore(62, 64, sea, land, d -> d == 28 ? 62 : bed.applyAsInt(d), ocean),
                "opposite bank");
        require(!PierLayout.suitableShore(62, 64, d -> sea.test(d) && d != 4, land, bed, ocean), "disconnected water");
        require(!PierLayout.suitableShore(62, 64, d -> true, d -> false, d -> 54, ocean), "offshore");
        require(!PierLayout.suitableShore(62, 64, sea, d -> false, d -> 54, ocean), "no shore behind the road");
        require(!PierLayout.suitableShore(62, 64, d -> sea.test(d) || d == -6, land, bed, ocean), "narrow spit");
        require(!PierLayout.suitableShore(62, 64, sea, land,
                d -> d == -2 ? 60 : d == -8 ? 61 : d == -16 ? 62 : bed.applyAsInt(d), ocean), "exposed tidal boulder");
        require(PierLayout.suitableShore(62, 64, sea, land, d -> d == -2 ? 60 : bed.applyAsInt(d), ocean),
                "supported land behind a shallow bay");
        // Two approaches compete for one cove on the server seed, regardless of the order chunks open.
        require(PierLayout.hasHarbourPriority(new Road(20261121L, false, 9), 1790, -1), "pier layout");
        require(!PierLayout.hasHarbourPriority(new Road(20261121L, true, 10), 1612, -1), "pier layout");
        for (int x = -16; x < 16; x++)
            for (int z = -16; z < 16; z++) {
                for (boolean eastWest : new boolean[]{true, false})
                    for (int sign : new int[]{-1, 1}) {
                        for (int side : new int[]{-1, 1})
                            for (int rise = -2; rise <= 4; rise++) {
                                PierLayout pier = new PierLayout(new Point(x, z), eastWest, sign, side, 62, 64 + rise);
                                require(pier.floor(0) == 64 + rise && pier.floor(6) == 64, "pier layout");
                                for (int s = 0; s <= PierLayout.LENGTH; s++) {
                                    require(Math.abs(pier.floor(s + 1) - pier.floor(s)) <= 1, "pier layout");
                                    require(pier.platform(s, 0), "pier layout");
                                    for (int u : new int[]{PierLayout.MIN_SIDE, PierLayout.MAX_SIDE}) {
                                        Point p = pier.point(s, u);
                                        require(Math.abs((p.x() >> 4) - (x >> 4)) <= 1
                                                && Math.abs((p.z() >> 4) - (z >> 4)) <= 1, "pier layout");
                                    }
                                }
                                require(pier.point(0, 0).equals(pier.shore()), "pier layout");
                            }
                    }
            }
    }
}
