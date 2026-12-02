package dev.fourwinds.roads.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.model.loading.v1.FabricBakedModelManager;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.BakedModel;

public final class WaypostModels implements ClientModInitializer {
    @Override public void onInitializeClient() {
        ModelLoadingPlugin.register(ctx -> WaypostModelIds.register(id -> ctx.addModels(id)));
    }

    static BakedModel get(WaypostPart part) {
        return ((FabricBakedModelManager)Minecraft.getInstance().getModelManager()).getModel(WaypostModelIds.get(part));
    }
}
