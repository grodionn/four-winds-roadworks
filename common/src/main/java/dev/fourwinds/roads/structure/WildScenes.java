package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.gen.StyleBiomes;
import dev.fourwinds.roads.network.RegionBiomes;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.roadside.RoadsideFlora;
import java.util.ArrayList;
import net.minecraft.server.level.WorldGenRegion;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Try one isolated feature per eligible chunk when generating new terrain.
 * The entire footprint must fit inside the chunk.
 */
public final class WildScenes {
    private static final int RARITY = 22;
    private static final String TURF = "short_grass|grass";

    enum Find {
        BOULDERS(9, 9, "TEMPERATE DEEP_FOREST CHERRY WETLAND JUNGLE"), LONE_ROCK(11, 11, "TEMPERATE DEEP_FOREST SNOWY"),
        FALLEN_GIANT(13, 5, "TEMPERATE DEEP_FOREST JUNGLE WETLAND SNOWY"),
        GREAT_STUMP(9, 9, "TEMPERATE DEEP_FOREST JUNGLE"), FAIRY_RING(9, 9, "TEMPERATE DEEP_FOREST CHERRY"),
        SPRING(11, 10, "TEMPERATE CHERRY DEEP_FOREST JUNGLE"),
        BENT_TREE(11, 10, "TEMPERATE SAVANNA WETLAND BADLANDS"), FLOWER_MEADOW(12, 12, "TEMPERATE CHERRY"),
        BERRY_THICKET(9, 8, "DEEP_FOREST SNOWY"),
        MUSHROOM_LOGS(9, 7, "DEEP_FOREST WETLAND"), OLD_OAK(13, 13, "TEMPERATE"),
        ICE_NEEDLES(9, 9, "SNOWY"), FROZEN_POOL(11, 10, "SNOWY"),
        SAND_ARCH(11, 5, "DESERT"), SAND_NEEDLES(9, 9, "DESERT"), BONES(12, 7, "DESERT BADLANDS"),
        CACTUS_GARDEN(10, 10, "DESERT"), DRY_POOL(11, 10, "DESERT BADLANDS SAVANNA"),
        HOODOOS(10, 10, "BADLANDS"), RED_ARCH(12, 5, "BADLANDS"),
        TERMITES(8, 8, "SAVANNA"), KOPJE(11, 10, "SAVANNA"), BAOBAB(13, 13, "SAVANNA"),
        ROOT_ROCK(9, 9, "JUNGLE"), BAMBOO_STAND(8, 8, "JUNGLE"),
        SUNKEN_TREE(11, 8, "WETLAND"), PETAL_POOL(11, 10, "CHERRY");

        final int w, d;
        private final String countries;

        Find(int w, int d, String countries) {
            this.w = w;
            this.d = d;
            this.countries = " " + countries + " ";
        }
    }

    private static final Find[][] BY_STYLE = new Find[RoadStyle.values().length][];
    static {
        for (var style : RoadStyle.values()) {
            var out = new ArrayList<Find>();
            for (var find : Find.values())
                if (find.countries.contains(" " + style.name() + " ")) out.add(find);
            BY_STYLE[style.ordinal()] = out.toArray(new Find[0]);
        }
    }

    private WildScenes() {}

    public static boolean place(WorldGenRegion level, RoadNetwork network) {
        var chunk = RoadCompat.center(level);
        int cx = RoadGame.chunkX(chunk), cz = RoadGame.chunkZ(chunk);
        long salt = level.getSeed() ^ 0x77696c64L;
        if (roll(salt, cx, cz, RARITY) != 0 || !RoadConfig.WILD_SCENES.get() || !BridgeLook.on()) return false;
        var terrain = new RoadTerrain(level, network);
        if (!terrain.materials.usesLanterns()) return false;
        var middle = terrain.column(new Point(chunk.getMinBlockX() + 8, chunk.getMinBlockZ() + 8));
        if (!middle.valid() || middle.sea()) return false;
        var biome = RegionBiomes.sample(level, chunk.getMinBlockX() + 8, middle.y(),
                chunk.getMinBlockZ() + 8);
        if (biome.is(RoadBlocks.SEA)) return false;
        var style = StyleBiomes.classify(biome);
        var finds = BY_STYLE[style.ordinal()];
        var flora = RoadsideFlora.of(biome);
        int first = roll(salt + 1, cx, cz, finds.length);
        for (int i = 0; i < Math.min(3, finds.length); i++) {
            var find = finds[(first + i) % finds.length];
            for (int tries = 0; tries < 4; tries++) {
                boolean eastWest = roll(salt + 2, cx, cz * 4 + tries, 2) == 0;
                int w = eastWest ? find.w : find.d, d = eastWest ? find.d : find.w;
                int x = chunk.getMinBlockX() + roll(salt + 3, cx, cz * 4 + tries, 17 - w),
                        z = chunk.getMinBlockZ() + roll(salt + 4, cx, cz * 4 + tries, 17 - d);
                int base = level(terrain, x, z, w, d);
                if (base == Integer.MIN_VALUE || terrain.falls(new Point(x, z), new Point(x + w - 1, z + d - 1)))
                    continue;
                var sketch = new BuildSketch(new Point(x, z), base, eastWest, 1, 1,
                        BuildSketch.palette(style, flora, roll(salt + 5, cx, cz, 100)),
                        salt ^ RoadGame.chunkKey(chunk));
                draw(find, sketch);
                if (!sketch.build(terrain, false)) continue;
                SiteDump.note("find " + find + " " + SiteDump.xz(new Point(x, z)) + " y=" + base);
                return true;
            }
        }
        return false;
    }

    // The middle height of a piece of dry, natural and fairly level ground, or MIN_VALUE.
    private static int level(RoadTerrain terrain, int x, int z, int w, int d) {
        var tops = new int[25];
        int n = 0, low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (int i = 0; i < 5; i++)
            for (int j = 0; j < 5; j++) {
                var ground = terrain.column(new Point(x + (w - 1) * i / 4, z + (d - 1) * j / 4));
                if (!ground.valid() || ground.water() || ground.sea()) return Integer.MIN_VALUE;
                low = Math.min(low, ground.y());
                high = Math.max(high, ground.y());
                if (high - low > 3) return Integer.MIN_VALUE;
                tops[n++] = ground.y();
            }
        java.util.Arrays.sort(tops);
        return tops[12];
    }

    private static void scatter(BuildSketch s, Find find, int percent, String... plants) {
        for (int v = 0; v < find.d; v++)
            for (int u = 0; u < find.w; u++)
                if (s.chance(percent) && !s.has(u, v, 1) && !s.has(u, v, 0)) s.grow(u, v, 1, s.any(plants));
    }

    private static void pool(BuildSketch s, Find find, String water, String[] bed, String[] bank, int banks) {
        double cu = (find.w - 1) / 2.0, cv = (find.d - 1) / 2.0;
        for (int u = 0; u < find.w; u++)
            for (int v = 0; v < find.d; v++) {
                double q = Math.sqrt((u - cu) * (u - cu) / (cu * cu) + (v - cv) * (v - cv) / (cv * cv))
                        + (s.roll(18) - 9) / 100.0;
                // The rim stays whole, so that the water cannot run out.
                boolean rim = u <= 1 || v <= 1 || u >= find.w - 2 || v >= find.d - 2;
                if (q < .68 && !rim) {
                    s.put(u, v, 0, water);
                    s.put(u, v, -1, q < .36 ? water : s.any(bed));
                    s.put(u, v, -2, s.any(bed));
                } else if (q < 1 && s.chance(banks)) s.put(u, v, 0, s.any(bank));
            }
    }

    /**
     * Vary the height of each stone column independently.
     * Keep the profile solid so broken edges don't leave floating blocks.
     */
    private static void needle(BuildSketch s, int u, int v, int high, String[] stone, int band) {
        int peak = s.roll(4);
        for (int a = -1; a <= 2; a++)
            for (int b = -1; b <= 2; b++) {
                boolean core = (a == 0 || a == 1) && (b == 0 || b == 1),
                        corner = (a == -1 || a == 2) && (b == -1 || b == 2);
                int column = (a == 1 ? 1 : 0) + (b == 1 ? 2 : 0), apart = core ? Integer.bitCount(column ^ peak) : 0;
                int top = core ? high - apart * (1 + high / 4) - (apart > 0 ? s.roll(2) : 0)
                        : corner ? s.chance(25) ? 0 : -1
                                : s.chance(high >= 5 ? 45 : 20) ? 1 + s.roll(Math.max(1, high / 3))
                                        : s.chance(55) ? 0 : -1;
                for (int h = 0; h <= top; h++)
                    s.put(u + a, v + b, h, band > 0 ? stone[(h + band) % stone.length] : s.any(stone));
            }
    }

    private static void arch(BuildSketch s, int w, int v, int high, String[] stone, boolean bands, String slab) {
        for (int u = 0; u < w; u++) {
            double x = (u - (w - 1) / 2.0) / ((w - 1) / 2.0);
            int top = (int) Math.round(high * Math.sqrt(Math.max(0, 1 - x * x * .82))),
                    under = (int) Math.round((high - 2) * Math.sqrt(Math.max(0, 1 - x * x * 1.75)));
            if (Math.abs(x) > .72) under = -1;
            for (int h = Math.max(0, under + 1); h <= top; h++)
                for (int b = -1; b <= 1; b++) {
                    if (b != 0 && (h == top || s.chance(Math.abs(x) > .6 ? 12 : 42))) continue;
                    s.put(u, v + b, h, bands ? stone[h % stone.length] : s.any(stone));
                }
            if (slab != null && s.chance(35)) s.put(u, v, top + 1, slab);
        }
    }

    static void draw(Find find, BuildSketch s) {
        String[] grey = {"%m", "%m", "%a", "stone", "stone"};
        switch (find) {
            case BOULDERS -> {
                BuildParts.rock(s, 3, 3, 2.3, 3, grey, "%ms", "%mt", "moss_carpet");
                BuildParts.rock(s, 6, 6, 1.6, 2, grey, "%ms", null, "moss_carpet");
                if (s.chance(60)) BuildParts.rock(s, 7, 2, 1.0, 1, grey, "%ms", null, "moss_carpet");
                scatter(s, find, 16, "fern", TURF);
            }
            case LONE_ROCK -> {
                BuildParts.rock(s, 5, 5, 3.7, 6 + s.roll(3), grey, "%ms", "%mt", "moss_carpet");
                BuildParts.rock(s, 9, 8, 1.1, 1, grey, "%ms", null, "moss_carpet");
                for (int i = 0; i < 4; i++)
                    s.put(1 + s.roll(9), 1 + s.roll(2), 1, "stone_button[face=floor,facing=@l]");
            }
            case FALLEN_GIANT -> {
                String log = s.any("%w_log", "%d_log");
                int from = 1 + s.roll(2), to = 11;
                for (int u = from; u <= to; u++)
                    for (int v = 1; v <= 2; v++)
                        for (int h = 1; h <= 2; h++) {
                            // Rotten hollow at the broken end.
                            if (u >= to - 1 && s.chance(45)) continue;
                            s.put(u, v, h, log + "[axis=@u]");
                        }
                s.put(from - 1, 1, 1, "rooted_dirt|coarse_dirt");
                s.put(from - 1, 2, 2, log + "[axis=y]");
                s.put(from - 1, 1, 3, log + "[axis=y]");
                s.put(from - 1, 3, 1, log + "[axis=@v]");
                s.put(from - 1, 0, 1, log + "[axis=@v]");
                s.put(from - 1, 2, 0, "coarse_dirt");
                s.put(from - 1, 1, 0, "coarse_dirt");
                s.put(6, 3, 2, log + "[axis=@v]");
                s.put(8, 0, 2, log + "[axis=@v]");
                for (int u = from; u <= to; u++)
                    for (int v = 1; v <= 2; v++)
                        if (s.has(u, v, 2) && s.chance(48))
                            s.grow(u, v, 3, s.any("moss_carpet", "moss_carpet", "fern", "brown_mushroom"));
                scatter(s, find, 24, "fern", TURF, "brown_mushroom", "moss_carpet");
            }
            case GREAT_STUMP -> {
                int high = 2 + s.roll(2);
                for (int a = -2; a <= 2; a++)
                    for (int b = -2; b <= 2; b++) {
                        if (a * a + b * b > 5) continue;
                        boolean core = a * a + b * b <= 1;
                        int top = core ? high - 1 : high - s.roll(2);
                        for (int h = 0; h <= top; h++)
                            s.put(4 + a, 4 + b, h, "%w_log[axis=y]");
                        if (!core && s.chance(40)) s.grow(4 + a, 4 + b, top + 1, "moss_carpet");
                    }
                s.put(4, 4, high, "moss_block|coarse_dirt");
                s.grow(4, 4, high + 1, s.any("fern", "red_mushroom", "azalea|fern"));
                s.put(1, 4, 1, "%w_log[axis=@u]");
                s.put(0, 4, 0, "%w_log[axis=@u]");
                s.put(7, 3, 1, "%w_log[axis=@u]");
                s.put(4, 7, 1, "%w_log[axis=@v]");
                s.put(3, 1, 1, "%w_log[axis=@v]");
                s.put(3, 0, 0, "%w_log[axis=@v]");
                scatter(s, find, 18, "fern", TURF, "brown_mushroom");
            }
            case FAIRY_RING -> {
                for (int i = 0; i < 16; i++) {
                    int u = 4 + (int) Math.round(3.4 * Math.cos(i * Math.PI / 8)),
                            v = 4 + (int) Math.round(3.4 * Math.sin(i * Math.PI / 8));
                    if (!s.chance(80)) continue;
                    s.put(u, v, 0, s.any("podzol", "moss_block|podzol"));
                    s.grow(u, v, 1, s.any("red_mushroom", "brown_mushroom", "brown_mushroom"));
                }
                for (int i = 0; i < 9; i++)
                    s.grow(2 + s.roll(5), 2 + s.roll(5), 1, s.any("lily_of_the_valley", "azure_bluet", TURF));
            }
            case SPRING, PETAL_POOL -> {
                pool(s, find, "water", new String[]{"gravel", "clay", "%m"},
                        new String[]{"%m", "moss_block|grass_block", "gravel", "coarse_dirt"}, 58);
                BuildParts.rock(s, 2, 2, 1.8, 2, grey, "%ms", "%mt", "moss_carpet");
                BuildParts.rock(s, 8, 8, 1.1, 1, grey, "%ms", null, "moss_carpet");
                for (int i = 0; i < 4; i++) {
                    int u = 3 + s.roll(5), v = 3 + s.roll(4);
                    s.grow(u, v, 1, "lily_pad");
                }
                if (find == Find.PETAL_POOL)
                    scatter(s, find, 55, "pink_petals[flower_amount=4]|poppy", "pink_petals[flower_amount=2]|" + TURF);
                else
                    scatter(s, find, 38, "fern", TURF, TURF, "azure_bluet", "blue_orchid");
            }
            case FROZEN_POOL -> {
                pool(s, find, "ice", new String[]{"packed_ice", "gravel"}, new String[]{"snow_block", "packed_ice"},
                        52);
                BuildParts.rock(s, 2, 2, 1.6, 2, new String[]{"packed_ice", "snow_block", "stone"}, "%ms", null, null);
            }
            case BENT_TREE -> {
                String log = s.any("%w_log", "%d_log");
                int b = BuildParts.bareTree(s, 4, 4, 3 + s.roll(2), log);
                s.crown(3, 4, b + 2, 2.3, 1.4, "%w_leaves");
                s.crown(8, 4, b + 2, 1.6, 1.1, "%w_leaves");
                BuildParts.rock(s, 7, 7, 1.2, 1, grey, "%ms", null, null);
                scatter(s, find, 16, TURF, "dead_bush");
            }
            case FLOWER_MEADOW -> {
                String[][] beds = {{"poppy", "cornflower", "oxeye_daisy"}, {"allium", "azure_bluet", "white_tulip"},
                        {"dandelion", "orange_tulip", "oxeye_daisy"}, {"pink_tulip", "lily_of_the_valley", "allium"}};
                var bed = beds[s.roll(4)];
                for (int u = 0; u < 12; u++)
                    for (int v = 0; v < 12; v++) {
                        double q = Math.sqrt((u - 5.5) * (u - 5.5) + (v - 5.5) * (v - 5.5)) / 6
                                + (s.roll(30) - 15) / 100.0;
                        if (q < 1 && s.chance(74))
                            s.grow(u, v, 1, q < .45 ? bed[0] : q < .75 ? bed[1] : s.any(bed[2], TURF));
                    }
            }
            case BERRY_THICKET -> {
                for (int i = 0; i < 24; i++)
                    s.grow(s.roll(9), s.roll(8), 1, "sweet_berry_bush[age=" + (1 + s.roll(3)) + "]");
                BuildParts.rock(s, 4, 4, 1.4, 1, grey, "%ms", null, "moss_carpet");
                scatter(s, find, 12, "fern");
            }
            case MUSHROOM_LOGS -> {
                for (int i = 0; i < 3; i++) {
                    int v = 1 + i * 2, from = s.roll(3);
                    for (int u = from; u < from + 5; u++) {
                        s.put(u, v, 1, "%w_log[axis=@u]");
                        if (s.chance(45)) s.grow(u, v, 2, s.any("moss_carpet", "brown_mushroom", "red_mushroom"));
                    }
                }
                s.put(7, 3, 1, "mushroom_stem");
                s.put(7, 3, 2, "mushroom_stem");
                s.box(6, 8, 2, 4, 3, 3, "brown_mushroom_block");
                scatter(s, find, 18, "fern", "brown_mushroom", "moss_carpet");
            }
            case OLD_OAK -> {
                String log = "%w_log";
                for (int u = 5; u <= 6; u++)
                    for (int v = 5; v <= 6; v++)
                        s.post(u, v, 0, 6, log + "[axis=y]");
                int[][] roots = {{4, 5}, {7, 6}, {5, 4}, {6, 7}, {4, 7}, {7, 4}};
                for (int[] r : roots) {
                    s.put(r[0], r[1], 1, log + "[axis=y]");
                    if (s.chance(50)) s.put(r[0], r[1], 2, log + "[axis=y]");
                }
                for (int u = 2; u <= 4; u++)
                    s.put(u, 5, 5 + (u < 3 ? 1 : 0), log + "[axis=@u]");
                for (int u = 7; u <= 9; u++)
                    s.put(u, 6, 6, log + "[axis=@u]");
                for (int v = 2; v <= 4; v++)
                    s.put(6, v, 6, log + "[axis=@v]");
                for (int v = 7; v <= 9; v++)
                    s.put(5, v, 5, log + "[axis=@v]");
                s.crown(6, 6, 9, 4.2, 2.6, "%w_leaves");
                s.crown(3, 5, 7, 2.4, 1.7, "%w_leaves");
                s.crown(9, 6, 8, 2.5, 1.7, "%w_leaves");
                s.crown(6, 3, 8, 2.4, 1.6, "%w_leaves");
                s.crown(5, 9, 7, 2.4, 1.6, "%w_leaves");
                scatter(s, find, 18, TURF, "fern", "lily_of_the_valley");
            }
            case ICE_NEEDLES -> {
                String[] ice = {"packed_ice", "packed_ice", "blue_ice"};
                needle(s, 3, 3, 5 + s.roll(4), ice, 0);
                needle(s, 6, 6, 3 + s.roll(3), ice, 0);
                s.post(7, 2, 0, 2 + s.roll(2), "packed_ice");
                s.put(2, 7, 0, "snow_block");
                s.put(2, 7, 1, "packed_ice");
            }
            case SAND_ARCH -> arch(s, 11, 2, 5 + s.roll(2), new String[]{"sandstone", "sandstone", "smooth_sandstone"},
                    false, "sandstone_slab");
            case RED_ARCH -> arch(s, 12, 2, 6 + s.roll(2),
                    new String[]{"terracotta", "orange_terracotta", "terracotta", "white_terracotta", "red_terracotta"},
                    true, null);
            case SAND_NEEDLES -> {
                String[] sand = {"sandstone", "smooth_sandstone", "sandstone"};
                needle(s, 3, 3, 4 + s.roll(4), sand, 0);
                needle(s, 6, 6, 2 + s.roll(3), sand, 0);
                s.put(7, 2, 1, "sandstone_slab");
                s.grow(1, 6, 1, "dead_bush");
            }
            case HOODOOS -> {
                String[] red = {"terracotta", "orange_terracotta", "yellow_terracotta", "terracotta",
                        "white_terracotta", "red_terracotta"};
                needle(s, 3, 3, 7 + s.roll(4), red, 1);
                needle(s, 7, 6, 5 + s.roll(3), red, 1);
                needle(s, 2, 7, 3 + s.roll(2), red, 1);
                s.grow(5, 2, 1, "dead_bush");
            }
            case BONES -> {
                for (int u = 1; u <= 10; u++)
                    if (s.chance(85)) s.put(u, 3, s.chance(60) ? 1 : 0, "bone_block[axis=@u]");
                for (int u = 2; u <= 8; u += 2) {
                    int r = u == 2 || u == 8 ? 1 : 2;
                    for (int v : new int[]{3 - r, 3 + r}) {
                        s.put(u, v, 1, "bone_block[axis=y]");
                        if (r == 2 && s.chance(75)) s.put(u, v, 2, "bone_block[axis=y]");
                    }
                    if (s.chance(45)) s.put(u, 3, 3, "bone_block[axis=@v]");
                    if (s.has(u, 3, 3))
                        for (int v : new int[]{2, 4})
                            s.put(u, v, 3, "bone_block[axis=@v]");
                }
                s.box(10, 11, 2, 4, 1, 1, "bone_block[axis=@u]");
                s.put(10, 3, 2, "bone_block[axis=@u]");
                s.put(11, 3, 1, "bone_block[axis=y]");
            }
            case CACTUS_GARDEN -> {
                for (int i = 0; i < 7; i++) {
                    int u = 1 + (i * 3) % 9, v = 1 + (i * 5 + s.roll(2)) % 9;
                    boolean open = true;
                    for (int[] q : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                        open &= !s.has(u + q[0], v + q[1], 1);
                    if (open && !s.has(u, v, 1)) {
                        s.put(u, v, 0, "sand");
                        for (int h = 1; h <= 1 + s.roll(3); h++)
                            s.put(u, v, h, "cactus");
                    }
                }
                scatter(s, find, 6, "dead_bush");
            }
            case DRY_POOL -> {
                for (int u = 0; u < 11; u++)
                    for (int v = 0; v < 10; v++) {
                        double q = Math.sqrt((u - 5) * (u - 5) / 25.0 + (v - 4.5) * (v - 4.5) / 20.0)
                                + (s.roll(24) - 12) / 100.0;
                        if (q < 1)
                            s.put(u, v, 0, q < .45 ? s.any("packed_mud|terracotta", "clay", "mud_bricks|terracotta")
                                    : s.any("packed_mud|terracotta", "terracotta", "coarse_dirt"));
                    }
                s.put(4, 4, 0, "water");
                s.put(5, 4, 0, "water");
                s.put(4, 4, -1, "clay");
                s.put(5, 4, -1, "clay");
                s.put(3, 4, 0, "clay");
                s.put(6, 4, 0, "clay");
                s.put(4, 3, 0, "clay");
                s.put(5, 3, 0, "clay");
                s.put(4, 5, 0, "clay");
                s.put(5, 5, 0, "clay");
                s.grow(8, 2, 1, "dead_bush");
                s.grow(2, 7, 1, "dead_bush");
                s.put(8, 7, 1, "bone_block[axis=@u]");
            }
            case TERMITES -> {
                String[] mud = {"packed_mud|terracotta", "terracotta", "brown_terracotta", "packed_mud|terracotta"};
                needle(s, 3, 3, 4 + s.roll(3), mud, 0);
                needle(s, 5, 5, 2 + s.roll(3), mud, 0);
                s.post(1, 6, 0, 1 + s.roll(2), "packed_mud|terracotta");
                scatter(s, find, 14, TURF);
            }
            case KOPJE -> {
                String[] warm = {"granite", "granite", "coarse_dirt", "stone"};
                BuildParts.rock(s, 4, 4, 3.2, 5, warm, "granite_slab", "granite_stairs", null);
                BuildParts.rock(s, 8, 7, 1.8, 3, warm, "granite_slab", "granite_stairs", null);
                BuildParts.rock(s, 8, 2, 1.2, 1, warm, "granite_slab", null, null);
                scatter(s, find, 18, TURF);
            }
            case BAOBAB -> {
                int high = 6 + s.roll(3);
                for (int h = 0; h <= high; h++)
                    for (int u = 4; u <= 8; u++)
                        for (int v = 4; v <= 8; v++) {
                            int a = Math.abs(u - 6), b = Math.abs(v - 6);
                            if (a + b <= (h < 2 ? 3 : h < high - 1 ? 2 : 1))
                                s.put(u, v, h, "stripped_acacia_log[axis=y]");
                        }
                int[][] arms = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                for (int[] a : arms) {
                    for (int i = 1; i <= 3; i++)
                        s.put(6 + a[0] * i, 6 + a[1] * i, high + (i > 1 ? 1 : 0),
                                "stripped_acacia_log[axis=" + (a[0] != 0 ? "@u" : "@v") + "]");
                    s.crown(6 + a[0] * 4, 6 + a[1] * 4, high + 2, 1.9, 1.1, "acacia_leaves");
                }
                s.crown(6, 6, high + 2, 2.4, 1.2, "acacia_leaves");
                scatter(s, find, 12, TURF);
            }
            case ROOT_ROCK -> {
                BuildParts.rock(s, 4, 4, 2.6, 4,
                        new String[]{"mossy_cobblestone", "cobblestone", "mossy_cobblestone", "stone"},
                        "mossy_cobblestone_slab", "mossy_cobblestone_stairs", "moss_carpet");
                for (int[] r : new int[][]{{1, 3}, {4, 1}, {7, 5}}) {
                    s.post(r[0], r[1], 0, 3, "jungle_log[axis=y]");
                }
                for (int h = 4; h <= 7; h++)
                    s.put(4, 4, h, "jungle_log[axis=y]");
                s.crown(4, 4, 8, 3.0, 1.6, "jungle_leaves");
                scatter(s, find, 40, "fern", TURF, "moss_carpet");
            }
            case BAMBOO_STAND -> {
                for (int i = 0; i < 16; i++) {
                    int u = 1 + s.roll(6), v = 1 + s.roll(6), high = 4 + s.roll(6);
                    s.put(u, v, 0, "podzol");
                    for (int h = 1; h <= high; h++)
                        s.put(u, v, h, "bamboo[age=1,leaves="
                                + (h >= high - 1 ? "large" : h == high - 2 ? "small" : "none") + "]");
                }
                scatter(s, find, 30, "fern");
            }
            case SUNKEN_TREE -> {
                pool(s, find, "water", new String[]{"mud|clay", "clay"},
                        new String[]{"mud|coarse_dirt", "moss_block|grass_block", "coarse_dirt"}, 60);
                for (int u = 2; u <= 8; u++)
                    s.put(u, 3, u < 5 ? 1 : 0, "%d_log[axis=@u]");
                s.post(1, 3, 0, 2, "%d_log[axis=y]");
                s.put(4, 4, 1, "%d_log[axis=@v]");
                s.grow(2, 3, 2, "moss_carpet");
                s.grow(3, 3, 2, "brown_mushroom");
                for (int i = 0; i < 4; i++)
                    s.grow(3 + s.roll(5), 4 + s.roll(2), 1, "lily_pad");
                scatter(s, find, 34, "blue_orchid", TURF, "fern");
            }
        }
    }
}
