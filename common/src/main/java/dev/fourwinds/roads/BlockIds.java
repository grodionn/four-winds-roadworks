package dev.fourwinds.roads;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Looks up optional blocks, including names added or renamed between game versions. Missing IDs are cached too.
 * Before using a result in {@code terrain.put}, check {@code terrain.materials.supports(block)} for the current
 * TerraFirmaCraft palette.
 */
public final class BlockIds {
    private static final ConcurrentHashMap<String, Optional<Block>> KNOWN = new ConcurrentHashMap<>();

    private BlockIds() {}

    /** Returns null for a missing or invalid ID. Bare paths use the Minecraft namespace. */
    public static Block block(String id) {
        return KNOWN.computeIfAbsent(id, BlockIds::find).orElse(null);
    }

    public static BlockState state(String id) {
        var block = block(id);
        return block == null ? null : block.defaultBlockState();
    }

    public static boolean has(String id) { return block(id) != null; }

    public static Block or(String id, Block fallback) {
        var block = block(id);
        return block != null ? block : fallback;
    }

    public static Block first(String... ids) {
        for (String id : ids) {
            var block = block(id);
            if (block != null) return block;
        }
        return null;
    }

    private static Optional<Block> find(String id) {
        int split = id.indexOf(':');
        String namespace = split < 0 ? "minecraft" : id.substring(0, split),
                path = split < 0 ? id : id.substring(split + 1);
        try {
            var key = RoadGame.id(namespace, path);
            if (key == null) return Optional.empty();
            // Registry.get can return air for a missing ID, which would stop the fallback search.
            return RoadApi.BLOCKS.getOptional(key);
        } catch (RuntimeException e) {
            // Some versions reject malformed IDs in the constructor, others return null.
            return Optional.empty();
        }
    }
}
