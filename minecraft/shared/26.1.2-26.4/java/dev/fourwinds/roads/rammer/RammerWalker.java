package dev.fourwinds.roads.rammer;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** The test player used by {@link RammerCheck} has no network connection. Don't send feedback packets. */
final class RammerWalker extends ServerPlayer {
    private static final GameProfile PROFILE = new GameProfile(UUID.fromString("41c82c87-7afb-4024-ba57-13d2c99cae77"), "[Rammer check]");

    RammerWalker(ServerLevel level) { super(level.getServer(), level, PROFILE, ClientInformation.createDefault()); }

    @Override public void sendOverlayMessage(Component message) {}
}
