package dev.fourwinds.roads;

import java.lang.ref.WeakReference;
import java.util.concurrent.CancellationException;
import net.minecraft.server.level.ServerLevel;

/**
 * World caches have weak keys. A strong reference from a cached survey or network back to its level would keep
 * the key alive after the world closed.
 */
public final class WorldRef {
    private final WeakReference<ServerLevel> level;

    public WorldRef(ServerLevel level) { this.level = new WeakReference<>(level); }

    /** Cancel work that outlives the level. */
    public ServerLevel get() {
        var found = level.get();
        if (found == null) throw new CancellationException("The world was closed");
        return found;
    }
}
