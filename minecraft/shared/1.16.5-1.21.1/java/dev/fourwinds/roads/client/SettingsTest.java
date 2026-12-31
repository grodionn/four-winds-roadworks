package dev.fourwinds.roads.client;

import dev.fourwinds.roads.config.SettingsLink;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.resources.language.I18n;

/**
 * Set {@code -Dfourwinds.settings.autotest=MODE}. Start MODE with title or create to open settings before
 * joining a world. Append change to edit values and press Done.
 */
final class SettingsTest {
    static final String MODE = System.getProperty("fourwinds.settings.autotest", "");
    private static int ticks, step;

    private SettingsTest() {}

    static void tick(Minecraft mc) {
        Screen now = SettingsGui.current(mc);
        if (MODE.startsWith("title")) {
            if (mc.level == null && now instanceof TitleScreen && ++ticks == 100)
                SettingsGui.show(mc, SettingsCore.open(now));
        } else if (MODE.startsWith("create")) {
            // Follow the normal create-world flow by matching the buttons' labels.
            if (++ticks < 60) return;
            if (step == 0 && now instanceof TitleScreen) {
                ticks = 0;
                step = press(now, "menu.singleplayer") ? 1 : 0;
            } else if (step == 1 && !(now instanceof CreateWorldScreen) && now != null) {
                ticks = 0;
                press(now, "selectWorld.create");
            } else if (step == 1 && now instanceof CreateWorldScreen) {
                ticks = 0;
                step = 2;
                SettingsScreen.grab("settings-create-0-screen");
            } else if (step == 2 && now instanceof CreateWorldScreen) {
                ticks = 0;
                step = 3;
                SettingsGui.show(mc, SettingsCore.forNewWorld(now));
            } else if (step == 3 && now instanceof CreateWorldScreen) {
                ticks = 0;
                step = 4;
                SettingsLink.log("Settings autotest: creating the world with " + SettingsLink.chosenForNewWorld());
                press(now, "selectWorld.create");
            }
        } else if (mc.level != null && mc.player != null && now == null && ++ticks == 100) {
            SettingsGui.show(mc, SettingsCore.open(null));
        }
    }

    private static boolean press(Screen screen, String key) {
        String text = I18n.get(key);
        for (GuiEventListener child : screen.children())
            if (child instanceof AbstractButton && ((AbstractButton) child).getMessage().getString().equals(text)) {
                ((AbstractButton) child).onPress();
                return true;
            }
        SettingsLink.log("Settings autotest: no button " + text + " on " + screen.getClass().getSimpleName());
        return false;
    }
}
