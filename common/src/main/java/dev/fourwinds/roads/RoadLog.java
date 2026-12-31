package dev.fourwinds.roads;

import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.*; // 1.16.5 resolves Logger in this package. Keep the wildcard.

public final class RoadLog {
    public static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");
    private static final int LIMIT = 32;
    private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

    private RoadLog() {}

    public static void failed(String what, Throwable error) {
        // The world was closed while a road was still being planned.
        if (error instanceof CancellationException) return;
        var at = error.getStackTrace();
        // Ignore coordinates in the message so a generator
        // failure repeated in every chunk produces one log entry.
        String kind = what.replaceAll("-?[0-9]+", "#") + error.getClass().getName()
                + (at.length > 0 ? at[0].toString() : "");
        if (SEEN.size() >= LIMIT || !SEEN.add(kind)) return;
        LOG.error("{} failed and was left out. The game carries on; the same failure is not logged again. "
                + "Please report it at https://github.com/grodionn/four-winds-roadworks/issues", what, error);
    }
}
