package dev.fourwinds.roads;

import net.minecraft.server.MinecraftServer;

/** What the mod does when a server starts making its levels and when it stops; called by {@code WorldSettingsMixin}. */
public final class ServerHooks {
    private ServerHooks() {}

    /** At the start of {@code MinecraftServer.createLevels}: before any level, chunk or road exists. */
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
     * Up to 1.21.1 a rotation's table of directions is filled the first time it is asked, and another thread can read
     * it while it is still being filled. Two threads planning roads at once then lost a village on 1.16.5 (a
     * NullPointerException in FrontAndTop.lookupKey, the village left without roads). The game's own generation can hit
     * the same race. Filling every table on one thread before any level exists closes it; 26.x builds them whole.
     */
    static void warmRotations() {
        for (var group:com.mojang.math.OctahedralGroup.values())
            for (var side:net.minecraft.core.Direction.values()) group.rotate(side);
    }
}
