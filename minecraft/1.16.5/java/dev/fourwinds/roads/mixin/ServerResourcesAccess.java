package dev.fourwinds.roads.mixin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerResources;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// Read biome and structure tags from the active packs. Minecraft 1.16.5 doesn't load them itself.
@Mixin(MinecraftServer.class)
public interface ServerResourcesAccess {
    @Accessor("resources")
    ServerResources fourwinds$resources();
}
