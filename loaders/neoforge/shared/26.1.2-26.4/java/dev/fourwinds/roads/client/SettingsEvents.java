package dev.fourwinds.roads.client;

import dev.fourwinds.roads.FourWinds;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@EventBusSubscriber(modid = FourWinds.ID, value = Dist.CLIENT)
public final class SettingsEvents {
    private SettingsEvents() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        ModList.get().getModContainerById(FourWinds.ID).ifPresent(container ->
                container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> SettingsCore.open(parent)));
    }

    @SubscribeEvent
    public static void keys(RegisterKeyMappingsEvent event) {
        var category = new KeyMapping.Category(SettingsKeys.CATEGORY);
        event.registerCategory(category);
        event.register(SettingsKeys.create(category));
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) { SettingsKeys.tick(); }
}
