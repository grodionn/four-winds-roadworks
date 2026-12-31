package dev.fourwinds.roads.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/** Leave the shortcut unbound by default. The loader creates it after registering the key category. */
public final class SettingsKeys {
    public static final Identifier CATEGORY = Identifier.fromNamespaceAndPath("fourwindsroadworks", "settings");
    private static KeyMapping open;

    private SettingsKeys() {}

    public static KeyMapping create(KeyMapping.Category category) {
        // SDL and GLFW use different codes for an unbound key.
        return open = new KeyMapping("key.fourwindsroadworks.settings", InputConstants.UNKNOWN.getValue(), category);
    }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        SavedWorldEditor.checkCancelled(mc);
        if (open != null)
            while (open.consumeClick())
                if (SettingsGui.current(mc) == null && mc.level != null) SettingsGui.show(mc, SettingsCore.open(null));
        if (!SettingsTest.MODE.isEmpty()) SettingsTest.tick(mc);
    }
}
