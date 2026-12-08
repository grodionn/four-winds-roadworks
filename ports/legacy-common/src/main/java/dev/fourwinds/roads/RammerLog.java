package dev.fourwinds.roads;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * {@code logs/fourwinds-rammers.log}: a line for every stretch of road a rammer laid, who laid it, where, and how many
 * blocks were dug out and banked up, and a line when an operator turns the rammers off or on. The same file and lines
 * as on the newer versions ({@code src/main/java/dev/fourwinds/roads/RammerLog.java}).
 */
final class RammerLog {
    static final RoadConfig.Flag LOG = RoadConfig.flag("roadToolLog", true,
            "Writes logs/fourwinds-rammers.log: a line for every stretch of road a rammer lays (who, where, how many "
          + "blocks were dug and banked) and for every /fourwinds rammers command. false writes nothing.");
    private static final Logger LOGGER = LogManager.getLogger("Four Winds Roadworks");
    private static BufferedWriter out;
    private static boolean failed;

    private RammerLog() {}

    static synchronized void line(String text) {
        if (failed || !LOG.get()) return;
        try {
            if (out == null) {
                Path file = RoadConfig.gameFolder().resolve("logs").resolve("fourwinds-rammers.log");
                Files.createDirectories(file.getParent());
                out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            out.write(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
            out.write(' ');
            out.write(text);
            out.newLine();
            out.flush();
        } catch (IOException e) {
            failed = true;
            LOGGER.warn("Cannot write the rammer log; it stays off until the next start", e);
        }
    }

    static synchronized void close() {
        if (out == null) return;
        try { out.close(); } catch (IOException ignored) {}
        out = null;
    }
}
