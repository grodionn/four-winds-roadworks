package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteImportance;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Choose a surface from the world position, road grade and original terrain. Two chunks meeting at a biome
 * border must pick the same mix even when one has already placed its road.
 */
public final class RoadMix {
    /** Rows on each side of a border between two countries over which their roads mix. */
    static final int REACH = 36;
    /** Columns beyond the carriageway that can hold a loose patch. */
    static final int FRINGE = 3;
    private static final int HEART = 0, SIDE = 1, EDGE = 2, SPOTS = 3;

    /**
     * Each token starts with a single digit weight. The thresholds are cumulative percentages. A dash leaves
     * the underlying ground in place.
     */
    private record Mix(Block[] blocks, int[] upTo) {
        static Mix of(String spec) {
            var parts = spec.split(" ");
            var blocks = new Block[parts.length];
            var upTo = new int[parts.length];
            int total = 0, sum = 0;
            for (String part : parts)
                total += part.charAt(0) - '0';
            for (int i = 0; i < parts.length; i++) {
                sum += parts[i].charAt(0) - '0';
                upTo[i] = sum * 100 / total;
                String name = parts[i].substring(1);
                if (name.equals("-")) continue;
                blocks[i] = switch (name) {
                    case "path" -> RoadCompat.DIRT_PATH;
                    case "rooted" -> RoadCompat.ROOTED_DIRT;
                    case "moss" -> RoadCompat.MOSS_BLOCK;
                    case "hoggin" -> RoadMaterials.HOGGIN;
                    case "macadam" -> RoadCompat.TUFF;
                    case "flagstones" -> Blocks.POLISHED_ANDESITE;
                    default -> {
                        var state = BlockBits.of(name);
                        yield state == null ? Blocks.COARSE_DIRT : state.getBlock();
                    }
                };
            }
            return new Mix(blocks, upTo);
        }

        Block at(int share) {
            for (int i = 0; i < blocks.length; i++)
                if (share < upTo[i]) return blocks[i];
            return blocks[blocks.length - 1];
        }

        Block solid() {
            for (Block block : blocks)
                if (block != null) return block;
            return Blocks.COARSE_DIRT;
        }
    }

    private enum Layout {
        PLAIN,
        RUTS,
        STEPS,
        KERB,
        SLEEPERS
    }

    /**
     * A design combines four mixes with a layout. {@code stones} supplies stepping stones or sleepers.
     * {@code flat} supplies the occasional slab or board along the edge.
     */
    private record Design(String name, Mix[] parts, Layout layout, int pebbles, String[] flat, int flats, Mix stones) {
        static Design of(String name, Layout layout, int pebbles, String flat, int flats, String heart, String side,
                String edge, String spots) {
            return new Design(name, new Mix[]{Mix.of(heart), Mix.of(side), Mix.of(edge), Mix.of(spots)}, layout,
                    pebbles, flat.split(" "), flats, null);
        }

        Design logs(String spec) {
            return new Design(name, parts, Layout.SLEEPERS, pebbles, flat, flats, Mix.of(spec));
        }

        Design steps(String spec) { return new Design(name, parts, Layout.STEPS, pebbles, flat, flats, Mix.of(spec)); }
    }

    // Mixes are listed from the centre outwards, ending with loose patches beyond the edge.
    private static final String MUD = "packed_mud|granite", BRICKS = "mud_bricks|granite",
            DRIP = "dripstone_block|granite", TUFF = "tuff|andesite";
    private static final Design[] MEADOWS = {
            Design.of("path", Layout.PLAIN, 5, "cobblestone_slab", 2, "9path 1coarse_dirt", "7path 3coarse_dirt",
                    "3- 4coarse_dirt 2path 1gravel", "8- 1path 1coarse_dirt"),
            Design.of("stony moss", Layout.PLAIN, 13, "mossy_cobblestone_slab", 5, "4" + DRIP + " 3rooted 3gravel",
                    "4gravel 3" + DRIP + " 2rooted", "4- 3gravel 2" + DRIP + " 1mossy_cobblestone",
                    "7- 1" + DRIP + " 2gravel"),
            Design.of("ruts", Layout.RUTS, 6, "cobblestone_slab", 2, "8path 2coarse_dirt", "6path 3coarse_dirt 1gravel",
                    "4- 4coarse_dirt 1path", "8- 1coarse_dirt 1gravel"),
            Design.of("stepping stones", Layout.PLAIN, 6, "stone_slab", 4, "8path 2coarse_dirt", "6path 3coarse_dirt",
                    "4- 3coarse_dirt 2path", "8- 1stone 1coarse_dirt").steps("4stone 3andesite 2mossy_cobblestone"),
            Design.of("sunken logs", Layout.PLAIN, 6, "oak_trapdoor", 3, "8path 1rooted 1coarse_dirt",
                    "5path 4coarse_dirt 1rooted", "4- 3coarse_dirt 2path 1moss", "8- 1path 1coarse_dirt")
                    .logs("5stripped_oak_log 3stripped_spruce_log")},
            GRAVELS = {
                    Design.of("gravel", Layout.PLAIN, 8, "cobblestone_slab", 3, "7gravel 2andesite",
                            "6gravel 3coarse_dirt 1cobblestone", "2- 4coarse_dirt 1mossy_cobblestone 2path",
                            "7- 2coarse_dirt 1moss"),
                    Design.of("village lane", Layout.PLAIN, 8, "stone_brick_slab mossy_cobblestone_slab", 5,
                            "8gravel 2path", "6gravel 3path 1coarse_dirt", "3- 4coarse_dirt 3path",
                            "6- 3coarse_dirt 1moss"),
                    Design.of("stony moss", Layout.PLAIN, 13, "mossy_cobblestone_slab andesite_slab", 5,
                            "4gravel 3" + DRIP + " 2rooted", "3gravel 4" + DRIP + " 2rooted",
                            "3- 3gravel 2" + DRIP + " 2mossy_cobblestone", "7- 2" + DRIP + " 1gravel"),
                    Design.of("kerbed", Layout.KERB, 5, "mossy_stone_brick_slab", 6, "7gravel 2andesite 1coarse_dirt",
                            "6gravel 2coarse_dirt 1andesite", "4mossy_cobblestone 3cobblestone 2mossy_stone_bricks",
                            "8- 1mossy_cobblestone 1coarse_dirt")},
            COBBLES = {
                    Design.of("cobbles", Layout.PLAIN, 4, "cobblestone_slab", 4, "5stone 5andesite",
                            "5cobblestone 2andesite 2stone_bricks", "5mossy_cobblestone 2cobblestone 1moss 1-",
                            "7- 2moss 1mossy_cobblestone"),
                    Design.of("old bricks", Layout.PLAIN, 5, "stone_brick_slab mossy_stone_brick_slab", 5,
                            "5stone_bricks 2andesite 2cracked_stone_bricks", "3stone_bricks 3cobblestone 2gravel",
                            "3mossy_stone_bricks 3gravel 2mossy_cobblestone 1-", "7- 1gravel 1mossy_cobblestone 1moss"),
                    Design.of("tuff", Layout.PLAIN, 5, "andesite_slab cobblestone_slab", 4,
                            "5" + TUFF + " 3andesite 2stone", "4" + TUFF + " 3cobblestone 2gravel",
                            "4mossy_cobblestone 2" + TUFF + " 2-", "7- 1" + TUFF + " 2moss"),
                    Design.of("kerbed", Layout.KERB, 4, "stone_brick_slab", 5, "5andesite 3stone 2gravel",
                            "4cobblestone 3andesite 2gravel", "5stone_bricks 3mossy_stone_bricks 1cobblestone",
                            "8- 1moss 1mossy_cobblestone")},
            ASHLAR = {
                    Design.of("ashlar", Layout.PLAIN, 3, "stone_brick_slab", 3, "8stone_bricks 2cracked_stone_bricks",
                            "4stone_bricks 4mossy_stone_bricks 1andesite",
                            "3mossy_stone_bricks 3mossy_cobblestone 2moss 1-", "7- 3moss"),
                    Design.of("worn ashlar", Layout.PLAIN, 5, "stone_brick_slab mossy_stone_brick_slab", 4,
                            "5stone_bricks 3andesite 2stone", "3stone_bricks 3mossy_stone_bricks 2cobblestone",
                            "3mossy_stone_bricks 3gravel 2mossy_cobblestone", "7- 2moss 1gravel")},
            CHERRY = {
                    Design.of("pale gravel", Layout.PLAIN, 7, "cherry_trapdoor|birch_trapdoor", 4, "6gravel 3andesite",
                            "7gravel 2andesite", "4- 3gravel 2moss 1path", "8- 1gravel 1moss"),
                    Design.of("garden stones", Layout.PLAIN, 5, "diorite_slab", 4, "7path 2rooted 1coarse_dirt",
                            "5path 3coarse_dirt", "4- 3coarse_dirt 2moss", "8- 1moss 1polished_diorite")
                            .steps("5andesite 3polished_andesite 1diorite"),
                    Design.of("sunken logs", Layout.PLAIN, 5, "cherry_trapdoor|birch_trapdoor", 4,
                            "7path 2rooted 1gravel", "5path 3coarse_dirt 1gravel", "4- 3coarse_dirt 2moss",
                            "8- 1moss 1path").logs("5stripped_cherry_log|stripped_birch_log 2stripped_birch_log"),
                    Design.of("rose stone", Layout.PLAIN, 10, "polished_granite_slab", 4,
                            "4" + DRIP + " 3granite 3rooted", "3" + DRIP + " 3gravel 2granite",
                            "3- 3gravel 2moss 1granite", "8- 1granite 1moss")},
            SAVANNA = {
                    Design.of("red earth", Layout.PLAIN, 6, "acacia_trapdoor", 3, "8" + MUD + " 1path",
                            "5path 3" + MUD + " 1coarse_dirt", "4- 3path 2coarse_dirt", "8- 1path 1coarse_dirt"),
                    Design.of("ruts", Layout.RUTS, 6, "granite_slab", 2, "6" + MUD + " 3path",
                            "5path 3" + MUD + " 2coarse_dirt", "4- 3coarse_dirt 2path", "8- 1path 1coarse_dirt"),
                    Design.of("granite", Layout.PLAIN, 12, "granite_slab", 5, "4granite 3" + DRIP + " 3rooted",
                            "4rooted 3granite 2coarse_dirt", "4- 3coarse_dirt 2granite", "8- 1granite 1coarse_dirt")},
            SAVANNA_ROAD = {
                    Design.of("mud brick", Layout.PLAIN, 7, "mud_brick_slab|granite_slab", 5, "8" + MUD + " 1" + BRICKS,
                            "5" + MUD + " 3path 1coarse_dirt", "3- 3path 2coarse_dirt", "8- 1path 1coarse_dirt"),
                    Design.of("granite kerb", Layout.KERB, 8, "granite_slab", 5, "5" + MUD + " 3" + DRIP + " 1rooted",
                            "4" + MUD + " 2coarse_dirt 1rooted", "5granite 3polished_granite 1" + BRICKS,
                            "8- 1granite 1coarse_dirt")},
            SAVANNA_PAVED = {
                    Design.of("cobbles", Layout.PLAIN, 5, "granite_slab", 4, "5stone 5andesite",
                            "5cobblestone 2andesite 1" + MUD, "3cobblestone 3" + MUD + " 2path 1-",
                            "8- 1path 1cobblestone"),
                    Design.of("red paving", Layout.PLAIN, 6, "polished_granite_slab", 5,
                            "4" + BRICKS + " 3polished_granite 2" + MUD, "4granite 3" + MUD + " 2" + BRICKS,
                            "3granite 3coarse_dirt 2path 1-", "8- 1granite 1path")},
            CARAVAN = {
                    Design.of("packed", Layout.PLAIN, 8, "birch_trapdoor sandstone_slab", 4, "7" + MUD + " 2path",
                            "3" + MUD + " 1path 5stripped_birch_wood", "4stripped_birch_wood 5sand",
                            "8- 1stripped_birch_wood"),
                    Design.of("bone dry", Layout.PLAIN, 12, "smooth_sandstone_slab", 6,
                            "5" + DRIP + " 3" + MUD + " 1rooted", "3" + DRIP + " 3stripped_birch_wood 2" + MUD,
                            "3cut_sandstone 2" + DRIP + " 4sand", "8- 1cut_sandstone 1" + DRIP),
                    Design.of("stepping stones", Layout.PLAIN, 6, "sandstone_slab", 4, "7" + MUD + " 2rooted",
                            "4" + MUD + " 4stripped_birch_wood", "4stripped_birch_wood 5sand", "8- 1cut_sandstone")
                            .steps("4smooth_sandstone 3cut_sandstone")},
            CARAVAN_ROAD = {
                    Design.of("mud brick", Layout.PLAIN, 7, "sandstone_slab", 5, "5" + MUD + " 3" + BRICKS,
                            "4" + MUD + " 4stripped_birch_wood 1cut_sandstone",
                            "4stripped_birch_wood 2cut_sandstone 3sand", "8- 1stripped_birch_wood 1cut_sandstone"),
                    Design.of("sandstone kerb", Layout.KERB, 7, "cut_sandstone_slab", 7,
                            "5" + MUD + " 2" + DRIP + " 2" + BRICKS, "5" + MUD + " 2stripped_birch_wood 1" + DRIP,
                            "5cut_sandstone 3smooth_sandstone 1chiseled_sandstone",
                            "8- 1cut_sandstone 1stripped_birch_wood")},
            CARAVAN_PAVED = {
                    Design.of("mud brick", Layout.PLAIN, 5, "cut_sandstone_slab", 5, "5" + BRICKS + " 3" + MUD,
                            "4" + BRICKS + " 3" + MUD + " 2stripped_birch_wood",
                            "3cut_sandstone 3stripped_birch_wood 2sand", "8- 1cut_sandstone 1stripped_birch_wood"),
                    Design.of("terracotta", Layout.KERB, 5, "cut_sandstone_slab", 6,
                            "4" + BRICKS + " 3light_gray_terracotta 2" + DRIP,
                            "4light_gray_terracotta 3" + MUD + " 1" + BRICKS, "5cut_sandstone 3smooth_sandstone",
                            "8- 1cut_sandstone 1light_gray_terracotta")},
            BADLANDS = {
                    Design.of("terracotta", Layout.PLAIN, 8, "red_sandstone_slab", 4,
                            "6terracotta 3" + MUD + " 1" + BRICKS, "5terracotta 3orange_terracotta",
                            "4orange_terracotta 3red_sand 1terracotta", "8- 2orange_terracotta"),
                    Design.of("ash", Layout.PLAIN, 11, "granite_slab", 5,
                            "5light_gray_terracotta 3" + DRIP + " 2granite", "4" + DRIP + " 3terracotta 2granite",
                            "3terracotta 3red_sand 2orange_terracotta", "8- 1terracotta 1light_gray_terracotta"),
                    Design.of("mine road", Layout.RUTS, 8, "dark_oak_trapdoor", 5, "6" + MUD + " 3terracotta",
                            "5terracotta 3coarse_dirt", "4orange_terracotta 3red_sand",
                            "8- 1coarse_dirt 1orange_terracotta")},
            BADLANDS_PAVED = {
                    Design.of("bricks", Layout.PLAIN, 5, "cut_red_sandstone_slab", 5,
                            "5" + BRICKS + " 2" + MUD + " 2terracotta",
                            "3" + BRICKS + " 4terracotta 2cut_red_sandstone",
                            "3cut_red_sandstone 3orange_terracotta 2red_sand", "8- 2orange_terracotta"),
                    Design.of("red kerb", Layout.KERB, 5, "red_sandstone_slab", 6,
                            "5granite 3light_gray_terracotta 2" + BRICKS, "4granite 4terracotta",
                            "5cut_red_sandstone 3smooth_red_sandstone", "8- 1cut_red_sandstone 1orange_terracotta")},
            WINTER = {
                    Design.of("trodden", Layout.PLAIN, 5, "spruce_trapdoor", 3, "8path 1gravel 1coarse_dirt",
                            "5path 3gravel 1coarse_dirt 1snow_block", "4- 3snow_block 2gravel", "9- 1gravel"),
                    Design.of("frozen gravel", Layout.PLAIN, 9, "cobblestone_slab", 4, "5gravel 3andesite 2stone",
                            "5gravel 2andesite 2snow_block", "4snow_block 3- 2gravel", "9- 1stone"),
                    Design.of("pale stone", Layout.PLAIN, 7, "diorite_slab", 4,
                            "6diorite 3andesite 1calcite|polished_diorite", "4andesite 3diorite 2snow_block",
                            "4snow_block 3- 2diorite", "9- 1diorite")},
            WINTER_PAVED = {
                    Design.of("cobbles", Layout.PLAIN, 4, "cobblestone_slab", 4, "5stone 5andesite",
                            "4cobblestone 3andesite 2gravel", "3snow_block 3cobblestone 2-", "9- 1cobblestone"),
                    Design.of("kerbed", Layout.KERB, 4, "stone_brick_slab", 5, "5andesite 3stone 1polished_andesite",
                            "4stone_bricks 3andesite 2cobblestone", "5stone_bricks 2cracked_stone_bricks 2snow_block",
                            "9- 1stone_bricks")},
            WOODS = {
                    Design.of("forest path", Layout.PLAIN, 5, "spruce_trapdoor", 3, "7path 2rooted 1coarse_dirt",
                            "4coarse_dirt 3rooted 3podzol", "4podzol 3moss 2-", "6- 3podzol 1moss"),
                    Design.of("rooty", Layout.PLAIN, 8, "dark_oak_trapdoor mossy_cobblestone_slab", 5,
                            "5rooted 3coarse_dirt 2" + DRIP, "4coarse_dirt 3podzol 2rooted",
                            "4podzol 3moss 1mossy_cobblestone 2-", "6- 2podzol 2moss"),
                    Design.of("ruts", Layout.RUTS, 5, "spruce_slab", 2, "6path 3coarse_dirt 1rooted",
                            "5coarse_dirt 3podzol 1path", "4podzol 3moss 2-", "6- 3podzol 1moss"),
                    Design.of("stepping stones", Layout.PLAIN, 5, "mossy_cobblestone_slab", 5, "8path 2rooted",
                            "5coarse_dirt 3podzol", "4podzol 4moss 2-", "6- 2podzol 2moss")
                            .steps("5mossy_cobblestone 3stone 2mossy_stone_bricks"),
                    Design.of("sunken logs", Layout.PLAIN, 6, "spruce_trapdoor", 3, "7path 3rooted",
                            "4coarse_dirt 3rooted 2path 1podzol", "4podzol 3moss 2-", "6- 3podzol 1moss")
                            .logs("5stripped_spruce_log 3spruce_log")},
            WOODS_ROAD = {
                    Design.of("forest gravel", Layout.PLAIN, 7, "mossy_cobblestone_slab", 4, "4gravel 2path 2andesite",
                            "3gravel 3coarse_dirt 2mossy_cobblestone", "4podzol 3moss 2mossy_cobblestone",
                            "6- 3podzol 1moss"),
                    Design.of("dark stone", Layout.PLAIN, 7, "cobbled_deepslate_slab|cobblestone_slab", 4,
                            "5" + TUFF + " 3gravel 2andesite", "4" + TUFF + " 3coarse_dirt 2mossy_cobblestone",
                            "4moss 3podzol 2" + TUFF, "6- 2moss 2podzol"),
                    Design.of("kerbed", Layout.KERB, 6, "mossy_stone_brick_slab", 5, "6gravel 3coarse_dirt",
                            "5gravel 3coarse_dirt 1podzol", "5mossy_cobblestone 3mossy_stone_bricks 1moss",
                            "7- 2podzol 1moss")},
            JUNGLES = {
                    Design.of("jungle path", Layout.PLAIN, 5, "jungle_trapdoor", 4,
                            "7path 2coarse_dirt 1mossy_cobblestone", "4coarse_dirt 3moss 2mossy_cobblestone",
                            "4moss 3- 1mossy_cobblestone", "7- 3moss"),
                    Design.of("mud", Layout.PLAIN, 8, "mossy_cobblestone_slab", 4, "5" + MUD + " 3rooted",
                            "4rooted 3coarse_dirt 2moss", "5moss 2- 2rooted", "7- 2moss 1rooted"),
                    Design.of("sunken logs", Layout.PLAIN, 6, "jungle_trapdoor", 3, "7path 2coarse_dirt 1rooted",
                            "4coarse_dirt 3moss 2path", "4moss 3- 1mossy_cobblestone", "7- 3moss")
                            .logs("5stripped_jungle_log 2jungle_log"),
                    Design.of("temple stones", Layout.PLAIN, 5, "mossy_stone_brick_slab", 5, "8path 2coarse_dirt",
                            "4coarse_dirt 4moss", "5moss 3- 1mossy_stone_bricks", "7- 3moss")
                            .steps("5mossy_stone_bricks 3mossy_cobblestone")},
            JUNGLE_ROAD = {
                    Design.of("overgrown stone", Layout.PLAIN, 5, "mossy_cobblestone_slab", 5,
                            "5mossy_cobblestone 4mossy_stone_bricks 1cobblestone",
                            "3mossy_cobblestone 3moss 2coarse_dirt", "4moss 3- 1mossy_cobblestone", "7- 3moss"),
                    Design.of("temple kerb", Layout.KERB, 5, "mossy_stone_brick_slab", 6,
                            "4" + TUFF + " 3cobblestone 2mossy_cobblestone", "4mossy_cobblestone 3" + TUFF + " 2moss",
                            "7mossy_stone_bricks 1cracked_stone_bricks 3moss", "7- 3moss")},
            SWAMPS = {
                    Design.of("mud", Layout.PLAIN, 5, "mangrove_trapdoor|spruce_trapdoor", 5, "7" + MUD + " 2rooted",
                            "4coarse_dirt 2" + MUD + " 2rooted", "4- 3coarse_dirt 2podzol", "7- 2coarse_dirt 1podzol"),
                    Design.of("bog stones", Layout.PLAIN, 5, "mossy_cobblestone_slab", 5, "5rooted 3coarse_dirt",
                            "5coarse_dirt 2podzol 2rooted", "4podzol 2coarse_dirt 3-", "7- 2podzol")
                            .steps("6mossy_cobblestone 1cobblestone")},
            SWAMP_PAVED = {
                    Design.of("mud brick", Layout.PLAIN, 4, "mud_brick_slab|granite_slab", 5,
                            "5" + BRICKS + " 2" + MUD + " 1mossy_cobblestone",
                            "3" + BRICKS + " 3mossy_cobblestone 2" + MUD, "3mossy_cobblestone 2podzol 3-",
                            "7- 1podzol 1mossy_cobblestone"),
                    Design.of("mossy kerb", Layout.KERB, 4, "mossy_cobblestone_slab", 6,
                            "4" + TUFF + " 3mossy_cobblestone 2cobblestone", "4mossy_cobblestone 3cobblestone 1" + MUD,
                            "5mossy_stone_bricks 3mossy_cobblestone", "8- 1podzol 1mossy_cobblestone")};

    // With Roads and Roofs, names such as gravel and macadam select road blocks. Full blocks along the kerb
    // stand slightly above the road surface.
    private static final Design[] TFC_TRACK = {
            Design.of("path", Layout.PLAIN, 0, "cobblestone_slab", 0, "6path 4hoggin", "5path 3coarse_dirt 2hoggin",
                    "3- 4coarse_dirt 2path", "8- 1path 1coarse_dirt"),
            Design.of("hoggin", Layout.PLAIN, 0, "cobblestone_slab", 0, "7hoggin 2gravel", "5hoggin 3path 1gravel",
                    "3- 3coarse_dirt 2hoggin 1gravel", "8- 1hoggin 1coarse_dirt"),
            Design.of("ruts", Layout.RUTS, 0, "cobblestone_slab", 0, "6hoggin 3path", "5path 3coarse_dirt 1gravel",
                    "4- 4coarse_dirt 1path", "8- 1coarse_dirt 1gravel"),
            Design.of("stepping stones", Layout.PLAIN, 0, "cobblestone_slab", 0, "6path 3hoggin", "6path 3coarse_dirt",
                    "4- 3coarse_dirt 2path", "8- 1coarse_dirt").steps("5flagstones 3cobblestone")},
            TFC_ROAD = {
                    Design.of("macadam", Layout.PLAIN, 0, "cobblestone_slab", 0, "7macadam 2gravel",
                            "5gravel 3macadam 1hoggin", "3- 4gravel 2hoggin 1coarse_dirt", "8- 1gravel 1coarse_dirt"),
                    Design.of("village lane", Layout.PLAIN, 0, "cobblestone_slab", 0, "6gravel 3hoggin",
                            "5gravel 4hoggin", "3- 3hoggin 3coarse_dirt", "7- 2coarse_dirt 1gravel"),
                    Design.of("cobbled lane", Layout.PLAIN, 0, "cobblestone_slab", 0, "6cobblestone 3gravel",
                            "5gravel 3cobblestone 1hoggin", "3gravel 3coarse_dirt 2- 1mossy_cobblestone",
                            "8- 1gravel 1coarse_dirt"),
                    Design.of("kerbed", Layout.KERB, 0, "cobblestone_slab", 0, "7gravel 3macadam",
                            "6gravel 2hoggin 1macadam", "5mossy_cobblestone 3andesite", "8- 1gravel 1coarse_dirt")},
            TFC_PAVED = {
                    Design.of("cobbles", Layout.PLAIN, 0, "cobblestone_slab", 0, "7cobblestone 3stone_bricks",
                            "6cobblestone 3gravel", "4gravel 3cobblestone 1mossy_cobblestone 1-",
                            "7- 1gravel 1coarse_dirt"),
                    Design.of("setts", Layout.PLAIN, 0, "cobblestone_slab", 0, "8stone_bricks 2flagstones",
                            "5stone_bricks 4cobblestone", "4cobblestone 3gravel 1mossy_cobblestone 1-",
                            "7- 1gravel 1coarse_dirt"),
                    Design.of("kerbed", Layout.KERB, 0, "cobblestone_slab", 0, "6stone_bricks 3cobblestone",
                            "5cobblestone 3stone_bricks 1macadam", "6mossy_stone_bricks 3cracked_stone_bricks",
                            "8- 1gravel")},
            TFC_ASHLAR = {
                    Design.of("flagstones", Layout.KERB, 0, "cobblestone_slab", 0, "8flagstones 2stone_bricks",
                            "5flagstones 4stone_bricks", "5mossy_stone_bricks 4cracked_stone_bricks", "8- 1gravel"),
                    Design.of("worn flagstones", Layout.PLAIN, 0, "cobblestone_slab", 0, "6flagstones 3stone_bricks",
                            "5stone_bricks 3flagstones 1cobblestone", "4cobblestone 3stone_bricks 1mossy_stone_bricks",
                            "7- 2gravel")},
            TFC_SAND = {
                    Design.of("packed", Layout.PLAIN, 0, "cobblestone_slab", 0, "7hoggin 2gravel", "5hoggin 4sand",
                            "3hoggin 6sand", "8- 1hoggin"),
                    Design.of("stepping stones", Layout.PLAIN, 0, "cobblestone_slab", 0, "7hoggin 2sand",
                            "5hoggin 4sand", "3hoggin 6sand", "8- 1hoggin").steps("6cut_sandstone 2sandstone")},
            TFC_SAND_ROAD = {
                    Design.of("flagstones", Layout.PLAIN, 0, "cobblestone_slab", 0, "6cut_sandstone 3hoggin",
                            "5hoggin 4cut_sandstone", "3hoggin 2sandstone 4sand", "8- 1hoggin"),
                    Design.of("kerbed", Layout.KERB, 0, "cobblestone_slab", 0, "7hoggin 3gravel",
                            "6hoggin 2gravel 1cut_sandstone", "1sandstone", "8- 1hoggin")},
            TFC_SAND_PAVED = {
                    Design.of("flagstones", Layout.KERB, 0, "cobblestone_slab", 0, "8cut_sandstone 1hoggin",
                            "7cut_sandstone 2hoggin", "1sandstone", "8- 1cut_sandstone"),
                    Design.of("mixed paving", Layout.PLAIN, 0, "cobblestone_slab", 0, "6cut_sandstone 3cobblestone",
                            "6cut_sandstone 2hoggin 1cobblestone", "4sandstone 3sand 2cut_sandstone", "8- 1hoggin")};
    private static final Mix TFC_RIM = Mix.of("5cobblestone 3andesite 1mossy_cobblestone"),
            TFC_SAND_RIM = Mix.of("5cut_sandstone 3sandstone");

    private static boolean dry(RoadStyle style) { return style == RoadStyle.DESERT || style == RoadStyle.BADLANDS; }

    private static Design[] designs(RoadStyle style, int level, boolean tfc) {
        if (tfc) {
            if (dry(style)) return level >= PAVED ? TFC_SAND_PAVED : level >= GRAVELLED ? TFC_SAND_ROAD : TFC_SAND;
            return level >= DRESSED_STONE ? TFC_ASHLAR
                    : level >= PAVED ? TFC_PAVED : level >= GRAVELLED ? TFC_ROAD : TFC_TRACK;
        }
        if (level >= DRESSED_STONE && style != RoadStyle.DESERT && style != RoadStyle.BADLANDS) return ASHLAR;
        return switch (style) {
            case DESERT -> level >= PAVED ? CARAVAN_PAVED : level >= GRAVELLED ? CARAVAN_ROAD : CARAVAN;
            case BADLANDS -> level >= PAVED ? BADLANDS_PAVED : BADLANDS;
            case SAVANNA -> level >= PAVED ? SAVANNA_PAVED : level >= GRAVELLED ? SAVANNA_ROAD : SAVANNA;
            case SNOWY -> level >= PAVED ? WINTER_PAVED : WINTER;
            case DEEP_FOREST -> level >= PAVED ? COBBLES : level >= GRAVELLED ? WOODS_ROAD : WOODS;
            case JUNGLE -> level >= GRAVELLED ? JUNGLE_ROAD : JUNGLES;
            case WETLAND -> level >= PAVED ? SWAMP_PAVED : SWAMPS;
            case CHERRY -> level >= PAVED ? COBBLES : CHERRY;
            case TEMPERATE -> level >= PAVED ? COBBLES : level >= GRAVELLED ? GRAVELS : MEADOWS;
        };
    }

    private static final int DISTRICT = 150;

    /** Choose by world position so roads meeting at a junction share the same design. */
    private static Design design(RoadStyle style, int level, int x, int z, boolean tfc) {
        var all = designs(style, level, tfc);
        long salt = 0x64657369L + style.ordinal() * 31L;
        int bent = (field(salt + 1, x, z, 37, 37) - 50) / 2, stray = roll(salt + 2, x, z, 17) - 8;
        int i = Math.floorDiv(x + bent + stray, DISTRICT),
                j = Math.floorDiv(z + (field(salt + 3, x, z, 37, 37) - 50) / 2 + stray, DISTRICT);
        return all[Math.floorMod(roll(salt + 4, i >> 1, j >> 1, all.length) + i + j, all.length)];
    }

    private static final Mix[] RIMS = new Mix[RoadStyle.values().length];
    private static final String[][][] FLIGHTS = new String[RoadStyle.values().length][][];
    static {
        for (var style : RoadStyle.values()) {
            RIMS[style.ordinal()] = Mix.of(switch (style) {
                case DESERT -> "5cut_sandstone 3smooth_sandstone";
                case BADLANDS -> "5cut_red_sandstone 3smooth_red_sandstone";
                case SAVANNA -> "4granite 3polished_granite 1" + BRICKS;
                case SNOWY -> "4cobblestone 3stone 2andesite";
                case CHERRY -> "4andesite 3stone 2polished_andesite";
                case JUNGLE, WETLAND -> "5mossy_cobblestone 3mossy_stone_bricks";
                case DEEP_FOREST -> "5mossy_cobblestone 2stone 1moss";
                default -> "4mossy_cobblestone 3cobblestone 2andesite";
            });
            FLIGHTS[style.ordinal()] = switch (style) {
                case DESERT -> new String[][]{{"sandstone", "smooth_sandstone"},
                        {"mud_brick|sandstone", "mud_brick|sandstone", "sandstone"}, {"smooth_sandstone"},
                        {"mud_brick|sandstone", "sandstone"}};
                case BADLANDS -> new String[][]{{"red_sandstone", "granite"}, {"mud_brick|granite", "granite"},
                        {"smooth_red_sandstone"}, {"mud_brick|granite", "red_sandstone"}};
                case SAVANNA -> new String[][]{{"granite", "polished_granite"}, {"mud_brick|acacia", "acacia"},
                        {"polished_granite"}, {"mud_brick|granite", "cobblestone"}};
                case SNOWY -> new String[][]{{"cobblestone", "stone"}, {"spruce"}, {"stone_brick"},
                        {"andesite", "cobblestone", "stone"}};
                case DEEP_FOREST -> new String[][]{{"mossy_cobblestone"}, {"spruce", "spruce", "dark_oak"},
                        {"mossy_stone_brick"}, {"cobblestone", "andesite", "mossy_cobblestone"}};
                case JUNGLE -> new String[][]{{"mossy_cobblestone"}, {"jungle", "jungle", "mossy_cobblestone"},
                        {"mossy_stone_brick"}, {"mossy_cobblestone", "cobblestone"}};
                case WETLAND -> new String[][]{{"mossy_cobblestone"}, {"spruce", "dark_oak"}, {"mossy_stone_brick"},
                        {"mud_brick|cobblestone", "mossy_cobblestone"}};
                case CHERRY -> new String[][]{{"andesite", "stone"}, {"cherry|birch"}, {"polished_andesite"},
                        {"stone_brick", "andesite"}};
                default -> new String[][]{{"mossy_cobblestone", "cobblestone"}, {"oak", "oak", "spruce"},
                        {"mossy_stone_brick", "stone_brick"}, {"cobblestone", "andesite", "stone"}};
            };
        }
    }

    /** Select the slab or stair for this step. Each flight has distinct centre and edge materials. */
    static Block step(RoadStyle style, int level, long salt, int t, int offset, int depth, boolean half, boolean tfc) {
        if (tfc) {
            if (dry(style)) return half ? Blocks.SANDSTONE_SLAB : Blocks.SANDSTONE_STAIRS;
            if (level >= PAVED) return half ? Blocks.STONE_BRICK_SLAB : Blocks.STONE_BRICK_STAIRS;
            if (level >= GRAVELLED && depth <= 0) return half ? Blocks.COBBLESTONE_SLAB : Blocks.COBBLESTONE_STAIRS;
            if (level >= GRAVELLED || depth <= 0)
                return half ? Blocks.MOSSY_COBBLESTONE_SLAB : Blocks.MOSSY_COBBLESTONE_STAIRS;
            return half ? RoadGame.EARTH_SLAB : RoadGame.EARTH_STAIRS;
        }
        var flight = FLIGHTS[style.ordinal()];
        boolean lane = level < GRAVELLED;
        var names = flight[(lane ? 0 : 2) + (depth <= 0 ? 0 : 1)];
        // Use one board across each lane row. Pick stone colours in pairs of rows.
        int pick = lane && depth > 0 ? roll(salt + 621, t, 0, names.length)
                : roll(salt + 623, Math.floorDiv(t, 2), offset, names.length);
        String spec = "";
        for (String name : names[pick].split("\\|"))
            spec += (spec.isEmpty() ? "" : "|") + name + (half ? "_slab" : "_stairs");
        var state = BlockBits.of(spec);
        return state != null ? state.getBlock() : half ? Blocks.COBBLESTONE_SLAB : Blocks.COBBLESTONE_STAIRS;
    }

    private RoadMix() {}

    public static boolean on(RoadTerrain terrain) { return BridgeLook.on() && terrain.materials.usesLanterns(); }

    public static boolean tfc(RoadTerrain terrain) {
        return terrain.materials.hasRoadBlocks() && BridgeLook.on() && RoadConfig.ROADS_AND_ROOFS.get();
    }

    static boolean laid(RoadTerrain terrain) { return on(terrain) || tfc(terrain); }

    /**
     * Blend in more of the neighbouring style toward a border, up to half the tiles. Local ground can bias the
     * choice toward either side.
     */
    static RoadStyle style(RoadFinish.Rows rows, long salt, int t, int offset, BlockState ground) {
        var own = rows.style(t);
        int d = rows.toStyleBoundary(t);
        boolean sand = ground.is(BlockTags.SAND);
        var suited = sand ? (ground.is(Blocks.RED_SAND) ? RoadStyle.BADLANDS : RoadStyle.DESERT) : null;
        int n = (blotch(salt + 499, t, offset) * 17 + roll(salt + 500, t, offset, 100) * 3) / 20;
        // The averaged noise is stretched back over the whole range.
        n = clamp(50 + (n - 50) * 3 / 2, 0, 99);
        if (d < REACH) {
            var other = rows.otherStyle(t);
            if (other != null) {
                int share = 50 * (REACH - d) / REACH;
                boolean dry = own == RoadStyle.DESERT || own == RoadStyle.BADLANDS;
                if (sand && other == suited || dry && !sand && RoadBlocks.softVerge(ground))
                    share += 35;
                else if (sand && own == suited) share /= 2;
                if (n < share) return other;
            }
        }
        if (sand && own != RoadStyle.DESERT && own != RoadStyle.BADLANDS && n >= 45) return suited;
        return own;
    }

    static int count(RoadStyle style, int level, boolean tfc) { return designs(style, level, tfc).length; }

    /** The pattern editor needs blocks from every layout, including edge materials, in order of frequency. */
    static java.util.List<Block> blocks(RoadStyle style, int level, boolean tfc) {
        var share = new java.util.LinkedHashMap<Block, Integer>();
        for (var design : designs(style, level, tfc)) {
            for (int part = HEART; part <= SPOTS; part++)
                count(share, design.parts()[part], new int[]{6, 5, 3, 1}[part]);
            if (design.stones() != null) count(share, design.stones(), 1);
        }
        count(share, tfc ? dry(style) ? TFC_SAND_RIM : TFC_RIM : RIMS[style.ordinal()], 1);
        var out = new java.util.ArrayList<>(share.keySet());
        out.sort((a, b) -> share.get(b) - share.get(a));
        return out;
    }

    private static void count(java.util.Map<Block, Integer> share, Mix mix, int weight) {
        int from = 0;
        for (int i = 0; i < mix.blocks().length; i++) {
            if (mix.blocks()[i] != null) share.merge(mix.blocks()[i], (mix.upTo()[i] - from) * weight, Integer::sum);
            from = mix.upTo()[i];
        }
    }

    static java.util.List<Block> stairs(RoadStyle style, int level, boolean tfc) {
        var out = new java.util.LinkedHashSet<Block>();
        for (int depth = 1; depth >= 0; depth--)
            for (int i = 0; i < 60; i++)
                out.add(step(style, level, 7, i, i % 3, depth, false, tfc));
        return new java.util.ArrayList<>(out);
    }

    static Block sample(RoadStyle style, int level, int which, int t, int offset, int width, boolean tfc) {
        var all = designs(style, level, tfc);
        int half = (width - 1) / 2, depth = half - Math.abs(offset);
        return depth < -FRINGE ? null
                : block(all[Math.floorMod(which, all.length)], style, level, 0x5a3f1eL + which * 977L, t, offset, t,
                        offset, depth, width, 0, depth > 0, tfc);
    }

    /** Distance from the edge in hundredths of a block, including wear and local variation. */
    private static int rim(long salt, int t, int offset, int depth, int wear) {
        return -100 * depth + wear + (field(salt + 521, t, offset, 5, 3) - 50) * 23 / 10
                + (roll(salt + 523, t, offset, 100) - 50) * 9 / 10;
    }

    /**
     * A depth of zero is the edge. Negative depths are outside the road. Wear shifts the boundary in hundredths
     * of a block. A null result keeps the ground. Pass {@code whole} where the pattern must fill gaps.
     */
    public static Block block(RoadStyle style, int level, long salt, int x, int z, int t, int offset, int depth, int width,
            int wear, boolean whole, boolean tfc) {
        return block(design(style, level, x, z, tfc), style, level, salt, x, z, t, offset, depth, width, wear, whole,
                tfc);
    }

    private static Block block(Design design, RoadStyle style, int level, long salt, int x, int z, int t, int offset,
            int depth, int width, int wear, boolean whole, boolean tfc) {
        int d = rim(salt, t, offset, depth, wear);
        int part = d < (width >= 5 ? -80 : width == 4 ? -50 : -20) ? HEART : d < 50 ? SIDE : d < 150 ? EDGE : SPOTS;
        if (d >= 240) return null;
        // Keep the worn margin from erasing the middle of a narrow road.
        if (depth >= 1 && part > SIDE) part = SIDE;
        if (depth == 0 && part == SPOTS) part = EDGE;
        // Shift the worn centre gradually across neighbouring rows.
        if (depth >= 0 && width >= 3 && design.layout() != Layout.KERB && design.layout() != Layout.RUTS) {
            double bend = (field(salt + 613, t, 0, 19, 1) - 50) / 50.0 * (width >= 5 ? 1.5 : width == 4 ? 1.0 : .7);
            double away = Math.abs(offset - (edge(width, -1) + edge(width, 1)) / 2.0 - bend)
                    + (roll(salt + 615, t, offset, 100) - 50) / 170.0;
            part = away < (width >= 5 ? 1.25 : width == 4 ? 1.0 : .8) ? HEART
                    : depth == 0 && part == EDGE ? EDGE : SIDE;
            if (depth == 0 && field(salt + 617, t, Integer.signum(offset) * 7, 6, 1) > 57
                    && roll(salt + 619, t, offset, 100) < 84)
                return (tfc ? dry(style) ? TFC_SAND_RIM : TFC_RIM : RIMS[style.ordinal()])
                        .at(roll(salt + 620, t, offset, 100));
        }
        if (design.layout() == Layout.KERB && depth >= 0 && width >= 4 && panel(salt, t, offset, width)
                && roll(salt + 625, t, offset, 100) < 88)
            return design.parts()[EDGE].at(roll(salt + 626, t, offset, 100)) != null
                    ? design.parts()[EDGE].at(roll(salt + 626, t, offset, 100))
                    : design.parts()[EDGE].solid();
        if (design.layout() == Layout.SLEEPERS && depth >= 0 && sleeper(salt, t)
                && (depth > 0 || roll(salt + 627, t, offset, 100) < 70))
            return design.stones().at(roll(salt + 628, t, 0, 100));
        if (design.layout() == Layout.KERB && depth == 0)
            part = roll(salt + 587, t, offset, 100) < 84 ? EDGE : SIDE;
        else if (design.layout() == Layout.KERB && depth > 0 && part == EDGE) part = SIDE;
        if (between(design, level, depth, width)
                && field(salt + 593, t, 0, 7, 1) + roll(salt + 594, t, offset, 40) > 38)
            return whole ? design.parts()[SIDE].solid() : null;
        if (design.layout() == Layout.STEPS && depth >= 0 && stone(x, z))
            return design.stones().at(roll(salt + 599, x, z, 100));
        var mix = design.parts()[part];
        int share = level >= PAVED
                // Paving is laid in stones two rows long, each beside the middle of the next.
                ? (field(salt + 541 + part, t, offset, 5, 3) * 45
                        + roll(salt + 547, Math.floorDiv(t + (offset & 1), 2), offset, 100) * 55) / 100
                : (field(salt + 541 + part, t, offset, 4, 2) * 82 + roll(salt + 547, t, offset, 100) * 18) / 100;
        share = 50 + (share - 50) * 31 / 20 + (field(salt + 557, t, 0, 29, 1) - 50) / 3;
        var block = mix.at(clamp(share, 0, 99));
        return block == null && whole ? design.parts()[SIDE].solid() : block;
    }

    private static final int PANEL = 8;

    private static boolean panel(long salt, int t, int offset, int width) {
        int cell = Math.floorDiv(t, PANEL), row = Math.floorMod(t, PANEL);
        if (row == 0) return true;
        if (width < 5 || roll(salt + 631, cell, 0, 100) >= 62) return false;
        int a = Math.abs(row - 4), b = Math.abs(offset);
        return a + b == (roll(salt + 633, cell, 0, 2) == 0 ? 0 : 1);
    }

    private static boolean sleeper(long salt, int t) {
        int cell = Math.floorDiv(t, 5);
        return Math.floorMod(t, 5) == roll(salt + 629, cell, 0, 2) && roll(salt + 630, cell, 0, 100) < 88;
    }

    private static boolean between(Design design, int level, int depth, int width) {
        return design.layout() == Layout.RUTS && level < GRAVELLED && depth == (width - 1) / 2 && (width & 1) == 1;
    }

    static boolean rut(RoadStyle style, int level, int x, int z, int depth, int width, boolean tfc) {
        return between(design(style, level, x, z, tfc), level, depth, width);
    }

    // Select at most one stone per 2×2 square.
    private static boolean stone(int x, int z) {
        int i = Math.floorDiv(x, 2), j = Math.floorDiv(z, 2), pick = roll(0x57e9aL, i, j, 7);
        return pick < 4 && Math.floorMod(x, 2) == (pick & 1) && Math.floorMod(z, 2) == pick >> 1;
    }

    /** Loose things on a tile: {@code under} is the block to lay below it, or null to leave the tile as it is. */
    record Decal(BlockState state, Block under) {}

    /**
     * Keep raised details off the walking strip.
     * A button needs a full block underneath, so replace a dirt path before adding one.
     */
    static Decal decal(RoadStyle style, int level, long salt, int x, int z, int t, int offset, int depth) {
        var design = design(style, level, x, z, false);
        if (depth == 0 || depth == -1) {
            // Only consider every other tile for raised pieces.
            if (((t + offset) & 1) == 0 && roll(salt + 601, t, offset, 100) < design.flats()) {
                String name = design.flat()[roll(salt + 603, t, offset, design.flat().length)];
                var state = BlockBits.of(name);
                if (state != null) {
                    if (RoadApi.blockId(state.getBlock()).getPath().endsWith("_trapdoor"))
                        state = BlockBits.with(BlockBits.with(state, "half", "bottom"), "open", "false");
                    return new Decal(state, solid(design));
                }
            }
        }
        int near = field(salt + 607, t, offset, 6, 4), chance = design.pebbles()
                * (depth >= 2 ? 35 : depth == 1 ? 60 : depth == 0 ? 100 : 80) / 100 * (near + 20) / 60;
        var state = pebble(style, salt, t, offset, chance);
        return state == null ? null : new Decal(state, solid(design));
    }

    private static Block solid(Design design) {
        for (var part : new Mix[]{design.parts()[HEART], design.parts()[SIDE]})
            for (Block block : part.blocks())
                if (block != null && block != RoadCompat.DIRT_PATH) return block;
        return Blocks.COARSE_DIRT;
    }

    static int level(RoadTerrain terrain, Route route, int t, int offset) {
        long salt = RoadLayout.salt(terrain.level.getSeed(), route);
        int n = 50
                + ((field(salt + 571, t, offset, 6, 2) * 17 + roll(salt + 577, t, offset, 100) * 3) / 20 - 50) * 3 / 2;
        return finishLevel(terrain.finish.quality(route, t), clamp(n, 0, 99));
    }

    /** Don't carry moss onto dry sand when blending across a desert border. */
    public static Block onGround(Block block, BlockState ground) {
        if (block == null || !ground.is(BlockTags.SAND)) return block;
        if (block == Blocks.MOSSY_COBBLESTONE || block == RoadCompat.MOSS_BLOCK) return Blocks.COBBLESTONE;
        return block == Blocks.MOSSY_STONE_BRICKS ? Blocks.STONE_BRICKS : block;
    }

    static int wear(RouteImportance importance) {
        return importance == RouteImportance.MINOR || importance == RouteImportance.ANCIENT ? 35
                : importance == RouteImportance.MAIN ? -30 : 0;
    }

    /**
     * Run after structures and verges.
     * Limit loose patches to exposed natural ground so they can't overwrite a completed build.
     */
    static void fringe(RoadTerrain terrain, List<Route> routes, int x0, int z0) {
        if (!terrain.finish.styled || !laid(terrain)) return;
        for (int z = z0; z < z0 + 16; z++)
            for (int x = x0; x < x0 + 16; x++) {
                var p = new Point(x, z);
                Route nearest = null;
                int best = -FRINGE - 1;
                for (Route route : routes) {
                    int t = route.along(p);
                    if (!route.contains(t) || !route.mayReach(p, FRINGE + 2)) continue;
                    int depth = terrain.finish.depth(route, t, terrain.survey(route).offset(p));
                    if (depth > best) {
                        best = depth;
                        nearest = route;
                    }
                }
                if (nearest != null && best < 0) patch(terrain, nearest, p, best);
            }
    }

    private static void patch(RoadTerrain terrain, Route route, Point p, int depth) {
        int t = route.along(p);
        var survey = terrain.survey(route);
        if (survey.raised(t) || survey.surveyedWet(t)) return;
        var rows = terrain.finish.rows(route);
        if (rows.importance == RouteImportance.ANCIENT) return;
        var level = terrain.level;
        var floor = new BlockPos(p.x(), survey.grade(t), p.z());
        var above = level.getBlockState(floor.above());
        boolean lip = depth == -1 && above.is(Blocks.GRASS_BLOCK);
        if (!lip && !above.isAir() && !above.is(Blocks.SNOW)) return;
        var ground = level.getBlockState(floor);
        if (!(RoadBlocks.softVerge(ground) || ground.is(BlockTags.SAND))
                || !level.getBlockState(floor.below()).isFaceSturdy(level, floor.below(),
                        net.minecraft.core.Direction.UP)
                || terrain.protectedAt(p, floor.getY(), floor.getY() + 1, false))
            return;
        int offset = survey.offset(p);
        long salt = RoadLayout.salt(level.getSeed(), route);
        boolean tfc = !terrain.materials.usesLanterns();
        // A short patch can continue the paving one block beyond the edge without widening the carriageway.
        boolean worn = depth == -1 && !tfc && (lip || ground.is(Blocks.GRASS_BLOCK))
                && RoadMargins.worn(salt, t, Integer.signum(offset))
                && terrain.network.profile.customBlock(route.tier()) == null && route.fromStop(t) > 16
                && route.fromEnd(t) > 1
                && survey.grade(t - 1) == floor.getY() && survey.grade(t + 1) == floor.getY()
                && !survey.raised(t - 1) && !survey.raised(t + 1) && !survey.surveyedWet(t - 1)
                && !survey.surveyedWet(t + 1);
        if (lip) {
            if (!worn) return;
            RoadVerges.lowerLip(terrain, p, floor, above);
            if (!level.isEmptyBlock(floor.above())) return;
            ground = level.getBlockState(floor);
        }
        var style = style(rows, salt, t, offset, ground);
        boolean snow = above.is(Blocks.SNOW);
        int grade = level(terrain, route, t, offset);
        var block = onGround(block(style, grade, salt, p.x(), p.z(), t, offset, worn ? 0 : depth, survey.width(t),
                wear(rows.importance), false, tfc), ground);
        var own = terrain.swaps().swap(style, grade, block);
        if (own != null)
            level.setBlock(floor, own.defaultBlockState(), 2);
        else if (block != null && block != ground.getBlock()) {
            if (snow && block == RoadCompat.DIRT_PATH) block = Blocks.COARSE_DIRT;
            level.setBlock(floor, terrain.materials.laid(block, terrain.materials.localSoil(ground)), 2);
        }
        if (!snow && !tfc) lay(terrain, floor, decal(style, grade, salt, p.x(), p.z(), t, offset, depth));
    }

    public static BlockState pebble(RoadStyle style, long salt, int t, int offset, int chance) {
        if (roll(salt + 563, t, offset, 100) >= chance) return null;
        var facing = new String[]{"north", "east", "south", "west"}[roll(salt + 569, t, offset, 4)];
        String kind = switch (style) {
            case DESERT -> roll(salt + 570, t, offset, 3) == 0 ? "stone" : "birch";
            case BADLANDS, SAVANNA -> roll(salt + 570, t, offset, 3) == 0 ? "stone" : "acacia";
            case DEEP_FOREST -> roll(salt + 570, t, offset, 3) == 0 ? "spruce" : "stone";
            case JUNGLE -> roll(salt + 570, t, offset, 3) == 0 ? "jungle" : "stone";
            case CHERRY -> roll(salt + 570, t, offset, 3) == 0 ? "cherry_button|birch" : "stone";
            default -> roll(salt + 570, t, offset, 5) == 0 ? "oak" : "stone";
        };
        var state = BlockBits.of(kind + "_button");
        return BlockBits.with(BlockBits.with(state, "face", "floor"), "facing", facing);
    }

    static void lay(RoadTerrain terrain, BlockPos floor, Decal decal) {
        if (decal == null) return;
        var level = terrain.level;
        var here = level.getBlockState(floor);
        if (here.is(RoadCompat.DIRT_PATH)) {
            if (decal.under() == null) return;
            level.setBlock(floor, decal.under().defaultBlockState(), 2);
        }
        if (level.isEmptyBlock(floor.above()) && decal.state().canSurvive(level, floor.above()))
            level.setBlock(floor.above(), decal.state(), 2);
    }
}
