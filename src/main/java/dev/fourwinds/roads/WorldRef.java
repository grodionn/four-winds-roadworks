package dev.fourwinds.roads;

import java.lang.ref.WeakReference;
import java.util.concurrent.CancellationException;
import net.minecraft.server.level.ServerLevel;

/**
 * The world that something was made for. It is held weakly: surveys and networks are the values of maps keyed by world,
 * and a strong reference back would keep a closed world in memory for as long as the game runs.
 */
final class WorldRef {
    private final WeakReference<ServerLevel> level;

    WorldRef(ServerLevel level) { this.level=new WeakReference<>(level); }

    /** The world itself. Work still going on after it was closed is cancelled. */
    ServerLevel get() {
        var found=level.get();
        if (found==null) throw new CancellationException("The world was closed");
        return found;
    }
}
