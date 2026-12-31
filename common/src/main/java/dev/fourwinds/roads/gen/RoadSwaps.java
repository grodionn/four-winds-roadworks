package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.config.RoadConfig;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Map entries such as {@code desert/road/sandstone=bricks} to block replacements. Either selector
 * can be {@code all}. Keep the original surface if the replacement is missing or unsafe to walk on.
 */
public final class RoadSwaps {
    public static final RoadSwaps NONE = new RoadSwaps(Map.of());
    static final String ALL = "all";
    public static final List<String> ROADS = List.of("track", "road", "paved", "highway");
    private static final Pattern ENTRY = Pattern.compile("([a-z_]+)/([a-z]+)/([a-z0-9_.:/-]+)=([a-z0-9_.:/-]+)");

    private final Map<String, Block> swaps;

    private RoadSwaps(Map<String, Block> swaps) { this.swaps = swaps; }

    public static String road(int level) {
        return ROADS.get(level >= DRESSED_STONE ? 3 : level >= PAVED ? 2 : level >= GRAVELLED ? 1 : 0);
    }

    public static int level(String road) {
        return switch (ROADS.indexOf(road)) {
            case 3 -> DRESSED_STONE;
            case 2 -> PAVED;
            case 1 -> GRAVELLED;
            default -> TRODDEN;
        };
    }

    static String country(RoadStyle style) { return style.name().toLowerCase(Locale.ROOT); }

    static String id(Block block) {
        String id = RoadApi.blockId(block).toString();
        return id.startsWith("minecraft:") ? id.substring(10) : id;
    }

    static Block block(String id) { return BlockIds.block(id.contains(":") ? id : "minecraft:" + id); }

    /** Ignore malformed entries. For duplicate keys the last value wins. */
    public static Map<String, String> entries(String text) {
        var out = new LinkedHashMap<String, String>();
        for (String one : text.split(",")) {
            var m = ENTRY.matcher(one.trim());
            if (!m.matches() || !m.group(1).equals(ALL) && !known(m.group(1))
                    || !m.group(2).equals(ALL) && !ROADS.contains(m.group(2)))
                continue;
            out.put(m.group(1) + "/" + m.group(2) + "/" + bare(m.group(3)), bare(m.group(4)));
        }
        return out;
    }

    public static String text(Map<String, String> entries) {
        var out = new ArrayList<String>();
        entries.forEach((from, to) -> out.add(from + "=" + to));
        return String.join(",", out);
    }

    private static String bare(String id) { return id.startsWith("minecraft:") ? id.substring(10) : id; }

    private static boolean known(String country) {
        for (var style : RoadStyle.values())
            if (country(style).equals(country)) return true;
        return false;
    }

    private record Read(String text, RoadSwaps swaps) {}

    private static volatile Read last = new Read("", NONE);

    public static RoadSwaps of(String text) {
        if (text.isBlank()) return NONE;
        var kept = last;
        if (!kept.text.equals(text)) last = kept = new Read(text, read(text));
        return kept.swaps;
    }

    private static RoadSwaps read(String text) {
        var found = new LinkedHashMap<String, Block>();
        entries(text).forEach((from, to) -> {
            var block = block(to);
            if (block == null || !(from.endsWith("_stairs") ? steps(block) : walkable(block))) {
                RoadConfig.warnOnce("pattern " + from + "=" + to,
                        "Road pattern: " + to + " cannot be laid here. The pattern keeps its own block.");
                return;
            }
            found.put(from, block);
        });
        return found.isEmpty() ? NONE : new RoadSwaps(found);
    }

    /**
     * Try an exact match first.
     * A country-specific rule wins over a road-specific rule when each uses one wildcard.
     */
    public Block swap(RoadStyle style, int level, Block block) {
        if (swaps.isEmpty() || block == null) return null;
        String country = country(style), road = road(level), id = id(block);
        for (String key : new String[]{country + "/" + road + "/" + id, country + "/" + ALL + "/" + id,
                ALL + "/" + road + "/" + id, ALL + "/" + ALL + "/" + id}) {
            var to = swaps.get(key);
            if (to != null) return to;
        }
        return null;
    }

    /** A single stair rule also chooses the matching slab for half steps. */
    Block step(RoadStyle style, int level, Block block) {
        if (swaps.isEmpty()) return null;
        if (!(block instanceof SlabBlock)) return swap(style, level, block);
        var stairs = twin(block, "_slab", "_stairs");
        var to = stairs == null ? null : swap(style, level, stairs);
        return to == null ? null : twin(to, "_stairs", "_slab");
    }

    private static Block twin(Block block, String from, String to) {
        String id = id(block);
        return id.endsWith(from) ? block(id.substring(0, id.length() - from.length()) + to) : null;
    }

    static boolean steps(Block block) {
        return block instanceof StairBlock && !RoadCompat.hasBlockEntity(block.defaultBlockState())
                && twin(block, "_stairs", "_slab") != null;
    }

    /**
     * Require a full walking surface at least as high as a dirt path. Reject leaves because they can decay.
     */
    static boolean walkable(Block block) {
        BlockState state = block.defaultBlockState();
        if (state.isAir() || !state.getFluidState().isEmpty() || RoadCompat.hasBlockEntity(state)
                || block instanceof StairBlock || block instanceof SlabBlock)
            return false;
        if (block == RoadCompat.DIRT_PATH) return true;
        if (block == Blocks.BEDROCK || block == Blocks.BARRIER || block == Blocks.MAGMA_BLOCK
                || block instanceof LeavesBlock)
            return false;
        try {
            var shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            if (shape.toAabbs().size() != 1) return false; // nothing there, or hollow like a cauldron
            var box = shape.bounds();
            return box.minX <= 0 && box.minZ <= 0 && box.maxX >= 1 && box.maxZ >= 1 && box.minY <= 0 && box.maxY > .87
                    && box.maxY <= 1
                    && shape.max(Direction.Axis.Y) > .87;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
