package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;

/**
 * A one-use handoff from locating a village to assembling its layout. One store belongs
 * to one Places. Weak keys compare by identity, so even another hub at this exact chunk
 * with the same name cannot consume the first hub's samples or structure.
 */
final class VillagePrediction<K> {
    private record Entry(int y,HeightMemo memo) {}
    private final Cache<K,Entry> located=CacheBuilder.newBuilder().weakKeys().maximumSize(128).build();

    void keep(K hub,int y,HeightMemo memo) {
        if (memo.reusable()) located.put(hub,new Entry(y,memo));
    }

    HeightMemo take(K hub,int y) {
        var entry=located.asMap().remove(hub);
        return entry!=null && entry.y()==y?entry.memo():new HeightMemo();
    }
}
