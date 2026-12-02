package dev.fourwinds.roads.client;

import dev.fourwinds.roads.FourWinds;
import java.util.function.Consumer;
import net.minecraft.resources.ResourceLocation;

final class WaypostModelIds {
    static ResourceLocation get(WaypostPart part) { return FourWinds.id("block/" + part.model()); }

    static void register(Consumer<ResourceLocation> add) {
        for (WaypostPart part : WaypostPart.values()) add.accept(get(part));
    }
}
