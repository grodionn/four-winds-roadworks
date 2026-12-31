package dev.fourwinds.roads.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Minecraft owns the current screen through 26.1.2. From 26.2 the screen belongs to Minecraft.gui. */
public final class SettingsGui {
    private SettingsGui() {}

    static void openFolder(java.nio.file.Path folder) { net.minecraft.Util.getPlatform().openFile(folder.toFile()); }

    public static Screen current(Minecraft mc) { return mc.screen; }
    public static void show(Minecraft mc, Screen screen) { mc.setScreen(screen); }
}
