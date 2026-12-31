package dev.fourwinds.roads;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Resolves vanilla block states in palette order.
 * In {@code mangrove_stairs|oak_stairs[half=top]} the suffix applies to both choices.
 * If any earlier choice has its own brackets, each choice uses only its own properties.
 */
public final class BlockBits {
    private static final ConcurrentHashMap<String, Optional<BlockState>> KNOWN = new ConcurrentHashMap<>();

    private BlockBits() {}

    /** Returns null if every choice is missing or air. */
    public static BlockState of(String spec) {
        return KNOWN.computeIfAbsent(spec, BlockBits::read).orElse(null);
    }

    private static Optional<BlockState> read(String spec) {
        int bar = spec.lastIndexOf('|'), first = spec.indexOf('[');
        String shared = bar >= 0 && first > bar ? spec.substring(first) : "";
        for (String one : spec.split("\\|")) {
            if (one.indexOf('[') < 0) one += shared;
            int open = one.indexOf('[');
            var state = BlockIds.state("minecraft:" + (open < 0 ? one : one.substring(0, open)));
            if (state == null || state.isAir()) continue;
            if (open >= 0)
                for (String pair : one.substring(open + 1, one.length() - 1).split(",")) {
                    int split = pair.indexOf('=');
                    state = with(state, pair.substring(0, split), pair.substring(split + 1));
                }
            return Optional.of(state);
        }
        return Optional.empty();
    }

    /** Ignore unknown names and values so a palette can span game versions. */
    public static BlockState with(BlockState state, String name, String value) {
        var property = state.getBlock().getStateDefinition().getProperty(name);
        return property == null ? state : set(state, property, value);
    }

    public static BlockState facing(BlockState state, Direction facing) {
        return with(state, "facing", facing.getSerializedName());
    }

    public static BlockState axis(BlockState state, Direction.Axis axis) {
        return with(state, "axis", axis.getSerializedName());
    }

    private static <T extends Comparable<T>> BlockState set(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
    }
}
