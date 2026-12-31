package dev.fourwinds.roads.rammer;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;

/** The test player used by {@link RammerCheck} has no network connection. Don't send feedback packets. */
final class RammerWalker extends ServerPlayer {
    private static final GameProfile PROFILE = new GameProfile(UUID.fromString("41c82c87-7afb-4024-ba57-13d2c99cae77"), "[Rammer check]");

    RammerWalker(ServerLevel level) { super(level.getServer(), level, PROFILE, new ServerPlayerGameMode(level)); }

    @Override public void displayClientMessage(Component message, boolean actionBar) {}

    /** Pass the command without a leading slash. */
    static void command(MinecraftServer server, CommandSourceStack source, String command) {
        server.getCommands().performCommand(source, command);
    }
}
