package dev.fourwinds.roads;

import dev.fourwinds.roads.config.WorldSettings;
import dev.fourwinds.roads.preview.WorldPreview;
import net.minecraft.server.MinecraftServer;

public final class ServerHooks {
    private ServerHooks() {}

    public static void creatingLevels(MinecraftServer server) {
        warmRotations();
        WorldSettings.open(server);
    }

    /** When the server has stopped: a client back at the title screen reads the shared settings file again. */
    public static void stopped(MinecraftServer server) {
        WorldPreview.stopped(server);
        WorldSettings.close(server);
    }

    /**
     * Up through 1.21.1 the game fills rotation tables lazily. Two concurrent village searches could see a
     * partially filled table and fail in FrontAndTop.lookupKey on 1.16.5. Initialise all directions on the
     * server thread before starting world generation.
     */
    static void warmRotations() {
        for (var group : com.mojang.math.OctahedralGroup.values())
            for (var side : net.minecraft.core.Direction.values()) group.rotate(side);
    }
}
