package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.PlainServer;
import java.util.Map;
import net.minecraft.world.item.crafting.RecipeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Filter out disabled recipes before vanilla tries to resolve the missing items. */
@Mixin(RecipeManager.class)
abstract class PlainRecipesMixin {
    @ModifyVariable(method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            at = @At("HEAD"), argsOnly = true)
    private Map<?, ?> fourwinds$known(Map<?, ?> files) { return PlainServer.known(files); }
}
