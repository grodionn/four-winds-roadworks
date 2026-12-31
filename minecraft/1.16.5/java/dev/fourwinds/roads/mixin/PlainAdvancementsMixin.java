package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.PlainServer;
import java.util.Map;
import net.minecraft.server.ServerAdvancementManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Remove recipe unlocks for unavailable tools before vanilla validates the advancements. */
@Mixin(ServerAdvancementManager.class)
abstract class PlainAdvancementsMixin {
    @ModifyVariable(method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            at = @At("HEAD"), argsOnly = true)
    private Map<?, ?> fourwinds$known(Map<?, ?> files) { return PlainServer.known(files); }
}
