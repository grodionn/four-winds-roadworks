package dev.fourwinds.roads;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/**
 * QA: the stand-in player {@link RammerCheck} walks with rammers. Its connection goes nowhere, so it is told nothing; a
 * claim mod that refuses it sends it the block back, or a message.
 */
final class RammerWalker extends ServerPlayer {
    private static final GameProfile PROFILE = new GameProfile(UUID.fromString("41c82c87-7afb-4024-ba57-13d2c99cae77"), "[Rammer check]");

    RammerWalker(ServerLevel level) {
        super(level.getServer(), level, PROFILE, ClientInformation.createDefault());
        new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), this,
                CommonListenerCookie.createInitial(PROFILE, false)) {
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
    }

    @Override public void displayClientMessage(Component message, boolean actionBar) {}
    @Override public void sendSystemMessage(Component message, boolean overlay) {}
}
