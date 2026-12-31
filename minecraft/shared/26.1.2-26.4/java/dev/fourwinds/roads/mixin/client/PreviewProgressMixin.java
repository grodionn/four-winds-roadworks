package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.client.PreviewClient;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(LevelLoadingScreen.class)
abstract class PreviewProgressMixin implements PreviewClient.LoadProgress {
    @Shadow private LevelLoadTracker loadTracker;

    @Override public int fourwinds$creationPercent() {
        return loadTracker == null || !loadTracker.hasProgress() ? 0 : (int)(100 * loadTracker.serverProgress());
    }
}
