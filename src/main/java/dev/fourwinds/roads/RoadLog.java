package dev.fourwinds.roads;

import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Notes a failure that cost the world a stretch of road. Another mod's generator or structure can fail in a way
 * nobody here foresaw; the chunk is finished without its road, and the log says what went wrong.
 */
final class RoadLog {
    private static final Logger LOG=LoggerFactory.getLogger("Four Winds Roadworks");
    private static final int LIMIT=32;
    private static final Set<String> SEEN=ConcurrentHashMap.newKeySet();

    private RoadLog() {}

    /** Logs a failure the first time it is seen; the same one usually comes back with every chunk. */
    static void failed(String what,Throwable error) {
        // The world was closed while a road was still being planned.
        if (error instanceof CancellationException) return;
        var at=error.getStackTrace();
        String kind=what.replaceAll("-?[0-9]+","#")+error.getClass().getName()+(at.length>0?at[0].toString():"");
        if (SEEN.size()>=LIMIT || !SEEN.add(kind)) return;
        LOG.error("{} failed and was left out. The game carries on; the same failure is not logged again. "
                +"Please report it at https://github.com/grodionn/four-winds-roadworks/issues",what,error);
    }
}
