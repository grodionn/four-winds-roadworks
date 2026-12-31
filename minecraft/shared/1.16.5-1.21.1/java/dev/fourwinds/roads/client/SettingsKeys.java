package dev.fourwinds.roads.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** Leave the shortcut unbound so it won't take a key another mod already uses. */
public final class SettingsKeys {
    public static final KeyMapping OPEN = new KeyMapping("key.fourwindsroadworks.settings", -1,
            "key.categories.fourwindsroadworks");

    private SettingsKeys() {}

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        SavedWorldEditor.checkCancelled(mc);
        while (OPEN.consumeClick())
            if (SettingsGui.current(mc) == null && mc.level != null) SettingsGui.show(mc, SettingsCore.open(null));
        if (!SettingsTest.MODE.isEmpty()) SettingsTest.tick(mc);
    }
}
