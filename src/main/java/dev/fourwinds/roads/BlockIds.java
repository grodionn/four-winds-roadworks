package dev.fourwinds.roads;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Blocks looked up by id, for blocks that only some game versions or mods have: {@code minecraft:leaf_litter} (1.21.5),
 * {@code minecraft:mud} (1.19), {@code minecraft:cherry_fence} (1.20), {@code tfc:...}. Each answer is cached; a block
 * the running game does not have is null, so the caller falls back to a block every version has.
 *
 * <pre>{@code
 * Block litter = BlockIds.block("minecraft:leaf_litter");           // null before 1.21.5
 * Block mud = BlockIds.or("minecraft:mud", Blocks.COARSE_DIRT);       // never null
 * Block chain = BlockIds.first("minecraft:iron_chain", "minecraft:chain"); // renamed in 1.21.9
 * }</pre>
 *
 * A block found here is not known to {@link RoadMaterials}' TerraFirmaCraft substitutions: check
 * {@code terrain.materials.supports(block)} before placing it through {@code terrain.put}.
 */
final class BlockIds {
    private static final ConcurrentHashMap<String,Optional<Block>> KNOWN=new ConcurrentHashMap<>();

    private BlockIds() {}

    /** The block with this id, or null when the running game has none. An id without a namespace is a vanilla one. */
    static Block block(String id) {
        return KNOWN.computeIfAbsent(id,BlockIds::find).orElse(null);
    }

    /** The block's default state, or null when the running game has no such block. */
    static BlockState state(String id) {
        var block=block(id);
        return block==null?null:block.defaultBlockState();
    }

    /** True when the running game has this block. */
    static boolean has(String id) { return block(id)!=null; }

    /** The block, or the fallback when the running game has none. */
    static Block or(String id,Block fallback) {
        var block=block(id);
        return block!=null?block:fallback;
    }

    /** The first of these blocks the running game has, or null. */
    static Block first(String... ids) {
        for (String id:ids) {
            var block=block(id);
            if (block!=null) return block;
        }
        return null;
    }

    private static Optional<Block> find(String id) {
        int split=id.indexOf(':');
        String namespace=split<0?"minecraft":id.substring(0,split),path=split<0?id:id.substring(split+1);
        try {
            var key=RoadGame.id(namespace,path);
            if (key==null) return Optional.empty();
            // The block registry answers an unknown id with air from get(); getOptional() says it is missing.
            return RoadApi.BLOCKS.getOptional(key);
        } catch (RuntimeException e) {
            // An id with characters the game refuses names no block.
            return Optional.empty();
        }
    }
}
