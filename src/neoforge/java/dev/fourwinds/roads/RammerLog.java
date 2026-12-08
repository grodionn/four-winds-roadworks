package dev.fourwinds.roads;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code logs/fourwinds-rammers.log}: a line for every stretch of road a rammer laid, who laid it, where, and how many
 * blocks were dug out and banked up, and a line when an operator turns the rammers off or on. For server staff
 * looking into a complaint. A block-logging mod sees every block too: each one a rammer digs, banks or turns into
 * road goes through NeoForge's break and place events for the player, as if they had done it by hand.
 */
final class RammerLog {
    static final RoadConfig.Flag LOG = RoadConfig.flag("roadToolLog", true,
            "Writes logs/fourwinds-rammers.log: a line for every stretch of road a rammer lays (who, where, how many "
          + "blocks were dug and banked) and for every /fourwinds rammers command. false writes nothing.");
    private static final Logger LOGGER = LoggerFactory.getLogger("Four Winds Roadworks");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static BufferedWriter out;
    private static boolean failed;

    private RammerLog() {}

    static synchronized void line(String text) {
        if (failed || !LOG.get()) return;
        try {
            if (out == null) {
                var file = FMLPaths.GAMEDIR.get().resolve("logs").resolve("fourwinds-rammers.log");
                Files.createDirectories(file.getParent());
                out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            out.write(LocalDateTime.now().format(TIME));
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
