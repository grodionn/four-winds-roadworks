package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.RoadLog;
import dev.fourwinds.roads.config.RoadConfig;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Write one entry per rammer pass to {@code logs/fourwinds-rammers.log}. Each block still goes through the
 * loader's protection checks in {@link ToolLoader}.
 */
final class RammerLog {
    static final RoadConfig.Flag LOG = RoadConfig.flag("roadToolLog", RoadConfig.NOW, RoadConfig.ADVANCED, true,
            "Record rammer passes and /fourwinds rammers commands in logs/fourwinds-rammers.log. Each pass "
                    + "includes the player, location and amounts dug and filled.");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static BufferedWriter out;
    private static boolean failed;

    private RammerLog() {}

    static synchronized void line(String text) {
        if (failed || !LOG.get()) return;
        try {
            if (out == null) {
                var file = RoadConfig.gameFolder().resolve("logs").resolve("fourwinds-rammers.log");
                Files.createDirectories(file.getParent());
                out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
            }
            out.write(LocalDateTime.now().format(TIME));
            out.write(' ');
            out.write(text);
            out.newLine();
            out.flush();
        } catch (IOException e) {
            failed = true;
            RoadLog.LOG.warn("Cannot write the rammer log; it stays off until the next start", e);
        }
    }

    static synchronized void close() {
        if (out == null) return;
        try {
            out.close();
        } catch (IOException ignored) {}
        out = null;
    }
}
