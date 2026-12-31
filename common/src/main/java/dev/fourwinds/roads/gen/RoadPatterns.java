package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Block choices and preview samples for the pattern editor. */
public final class RoadPatterns {
    public static final List<String> ROADS = RoadSwaps.ROADS;
    private static List<Block> blocks, stairs;

    private RoadPatterns() {}

    public static List<String> countries() {
        var out = new ArrayList<String>();
        for (var style : RoadStyle.values())
            out.add(RoadSwaps.country(style));
        return out;
    }

    private static RoadStyle style(String country) { return RoadStyle.valueOf(country.toUpperCase(Locale.ROOT)); }

    private static boolean tfc() { return BlockIds.has("rnr:hoggin") && BlockIds.has("tfc:rock/raw/granite"); }

    /** Use granite as the preview rock when both TerraFirmaCraft and Roads and Roofs are available. */
    public static Block shown(Block template) {
        return tfc() ? RoadMaterials.construction(true, "granite").laid(template, null).getBlock() : template;
    }

    public static List<Block> blocks(String country, String road) {
        return RoadMix.blocks(style(country), RoadSwaps.level(road), tfc());
    }

    /** Each stair also represents its matching slab. */
    public static List<Block> stairs(String country, String road) {
        return RoadMix.stairs(style(country), RoadSwaps.level(road), tfc());
    }

    public static int designs(String country, String road) {
        return RoadMix.count(style(country), RoadSwaps.level(road), tfc());
    }

    /** Include the ground on both sides so the preview shows how a replacement blends into the verge. */
    public static Block[][] sample(String country, String road, int design, int length, int width, int margin,
            String text) {
        var style = style(country);
        int level = RoadSwaps.level(road);
        var swaps = RoadSwaps.of(text);
        var out = new Block[length][width + 2 * margin];
        for (int t = 0; t < length; t++)
            for (int i = 0; i < out[t].length; i++) {
                var block = RoadMix.sample(style, level, design, t, i - margin - (width - 1) / 2, width, tfc());
                var own = swaps.swap(style, level, block);
                out[t][i] = own != null ? own : block != null ? shown(block) : switch (style) {
                    case DESERT -> Blocks.SAND;
                    case BADLANDS -> Blocks.RED_SAND;
                    case SNOWY -> Blocks.SNOW_BLOCK;
                    case DEEP_FOREST -> Blocks.PODZOL;
                    default -> Blocks.GRASS_BLOCK;
                };
            }
        return out;
    }

    public static synchronized List<Block> choices(boolean forSteps) {
        if (blocks == null) {
            blocks = new ArrayList<>();
            stairs = new ArrayList<>();
            for (Block block : RoadApi.BLOCKS) {
                if (block.asItem() == Items.AIR) continue;
                if (RoadSwaps.steps(block))
                    stairs.add(block);
                else if (RoadSwaps.walkable(block)) blocks.add(block);
            }
        }
        return forSteps ? stairs : blocks;
    }

    public static Map<String, String> entries(String text) { return RoadSwaps.entries(text); }

    public static String text(Map<String, String> entries) { return RoadSwaps.text(entries); }

    public static String id(Block block) { return RoadSwaps.id(block); }

    public static Block block(String id) { return RoadSwaps.block(id); }
}
