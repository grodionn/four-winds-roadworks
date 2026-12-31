package dev.fourwinds.roads.config;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * The title screen and integrated server call these methods directly. A remote client sends the same changes as
 * commands and reads the settings through command suggestions.
 */
public final class SettingsLink {
    public static final String COMMAND = "fourwinds config ";
    public static final String SHEET_ASK = RoadConfigCommand.SHEET_ASK;

    private SettingsLink() {}

    /** Run on the server thread for an open world. A null server selects the template for new worlds. */
    public static String sheet(MinecraftServer server) {
        return SettingsSheet.write(Reply.to("", server, line -> {}));
    }

    /**
     * Each line contains the arguments after {@code /fourwinds config}.
     * At the title screen, apply them to the template.
     */
    public static void run(MinecraftServer server, UUID player, List<String> lines) {
        ServerPlayer who = server == null || player == null ? null : server.getPlayerList().getPlayer(player);
        Reply out = who != null ? Reply.of(who.createCommandSourceStack())
                : Reply.to("the settings screen", server, line -> RoadConfig.info("Settings: " + line.getString()));
        for (String line : lines)
            RoadConfigCommand.line(out, line);
    }

    public static void log(String message) { RoadConfig.info(message); }

    /** Settings for the next world only. Clear them once the new world takes them. */
    public static void forNewWorld(Map<String, String> texts) {
        WorldSettings.forNewWorld(texts);
    }

    public static Map<String, String> chosenForNewWorld() { return WorldSettings.forNewWorld(); }
}
