package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.client.PreviewClient;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.server.level.progress.StoringChunkProgressListener;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(LevelLoadingScreen.class)
abstract class PreviewProgressMixin implements PreviewClient.LoadProgress {
    @Shadow @Final private StoringChunkProgressListener progressListener;

    @Override public int fourwinds$creationPercent() {
        return progressListener.getProgress();
    }
}
