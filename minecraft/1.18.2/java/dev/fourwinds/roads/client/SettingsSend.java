package dev.fourwinds.roads.client;

import net.minecraft.client.Minecraft;

/** On 1.18.2 commands still travel as chat messages with a leading slash. */
final class SettingsSend {
    private SettingsSend() {}

    static void command(Minecraft mc, String command) { mc.player.chat("/" + command); }
}
