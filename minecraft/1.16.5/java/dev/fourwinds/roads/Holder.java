package dev.fourwinds.roads;

import java.util.Optional;
import net.minecraft.resources.ResourceKey;

/** Backport the biome key and tag lookups used by shared code. Minecraft 1.16.5 has no Holder type. */
public final class Holder<T> {
    private final T value;
    private final ResourceKey<T> key;

    Holder(T value, ResourceKey<T> key) {
        this.value = value;
        this.key = key;
    }

    public T value() { return value; }
    public Optional<ResourceKey<T>> unwrapKey() { return Optional.ofNullable(key); }
    public boolean is(TagKey<T> tag) { return key != null && Tags116.has(tag, key.location()); }
    public boolean is(ResourceKey<T> wanted) { return key == wanted; }

    @Override public boolean equals(Object other) { return other instanceof Holder<?> h && h.value == value; }
    @Override public int hashCode() { return System.identityHashCode(value); }
}
