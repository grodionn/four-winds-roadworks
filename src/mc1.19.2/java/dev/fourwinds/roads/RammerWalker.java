package dev.fourwinds.roads;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** QA: the stand-in player {@link RammerCheck} walks with rammers. It has no connection, so it is told nothing. */
final class RammerWalker extends ServerPlayer {
    private static final GameProfile PROFILE = new GameProfile(UUID.fromString("41c82c87-7afb-4024-ba57-13d2c99cae77"), "[Rammer check]");

    RammerWalker(ServerLevel level) { super(level.getServer(), level, PROFILE, null); }

    @Override public void displayClientMessage(Component message, boolean actionBar) {}

    /** Runs a command as the source would type it, without the slash. */
    static void command(MinecraftServer server, CommandSourceStack source, String command) {
        server.getCommands().performPrefixedCommand(source, command);
    }
}
