package dev.fourwinds.roads.network;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;

/**
 * Pass the height samples from village discovery to layout once. Guava's weak keys compare by identity, so two
 * hubs at the same coordinates still get separate samples.
 */
final class VillagePrediction<K> {
    private record Entry(int y, HeightMemo memo) {}

    private final Cache<K, Entry> located = CacheBuilder.newBuilder().weakKeys().maximumSize(128).build();

    void keep(K hub, int y, HeightMemo memo) {
        if (memo.reusable()) located.put(hub, new Entry(y, memo));
    }

    HeightMemo take(K hub, int y) {
        // A second lookup must start fresh even if the first requested the wrong height.
        var entry = located.asMap().remove(hub);
        return entry != null && entry.y() == y ? entry.memo() : new HeightMemo();
    }
}
