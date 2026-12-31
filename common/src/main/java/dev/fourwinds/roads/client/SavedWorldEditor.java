package dev.fourwinds.roads.client;

import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.preview.WorldPreview;
import java.io.IOException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import org.slf4j.*; // 1.16.5 supplies its own LoggerFactory.

/** Singleplayer → Edit. Only the disposable level ID goes to Minecraft's world loader. */
public final class SavedWorldEditor {
    private static final String T = "fourwindsroadworks.preview.saved.";
    private static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");

    private SavedWorldEditor() {}

    public static Component label() { return RoadGame.translated(T + "button"); }

    public static void open(Screen edit, LevelStorageAccess world, BiConsumer<Screen, String> load,
            Consumer<Screen> disconnect) {
        var mc = Minecraft.getInstance();
        if (mc.level != null || mc.getSingleplayerServer() != null || SettingsGui.current(mc) != edit) return;
        var list = new SelectWorldScreen(new TitleScreen());
        String id;
        try {
            id = WorldPreview.prepareSavedWorld(mc.getLevelSource().getBaseDir(),
                    world.getLevelPath(LevelResource.ROOT), error -> {
                        disconnect.accept(list);
                        if (error != null && mc.isRunning()) problem(mc, list, error);
                    });
        } catch (IOException | RuntimeException e) {
            LOG.warn("Could not prepare a copy of the generator for the road editor", e);
            problem(mc, edit, "failed");
            return;
        }
        // The Edit screen's close callback releases the player's world lock without renaming the save.
        edit.onClose();
        try {
            load.accept(list, id);
        } catch (RuntimeException e) {
            WorldPreview.cancelPendingWorld();
            LOG.warn("Could not load the road preview", e);
            problem(mc, list, "failed");
        }
    }

    static void checkCancelled(Minecraft mc) {
        if (!WorldPreview.waitingForWorld()) return;
        var screen = SettingsGui.current(mc);
        if (screen instanceof SelectWorldScreen || screen instanceof TitleScreen) WorldPreview.cancelPendingWorld();
    }

    private static void problem(Minecraft mc, Screen back, String key) {
        SettingsGui.show(mc, new AlertScreen(() -> SettingsGui.show(mc, back),
                RoadGame.translated(T + "title"), RoadGame.translated(T + key)));
    }
}
