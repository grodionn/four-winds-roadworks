package dev.fourwinds.roads.client;

import net.minecraft.client.Minecraft;

/** Send a command packet without the slash. These settings commands have no signed chat arguments. */
final class SettingsSend {
    private SettingsSend() {}

    static void command(Minecraft mc, String command) { mc.player.commandUnsigned(command); }
}
