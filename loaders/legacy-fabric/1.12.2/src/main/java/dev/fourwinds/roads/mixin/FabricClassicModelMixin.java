package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.client.FabricClassicSigns;
import java.io.IOException;
import java.util.Set;
import net.minecraft.client.render.model.BakedModel;
import net.minecraft.client.render.model.ModelLoader;
import net.minecraft.client.render.model.ModelRotation;
import net.minecraft.client.render.model.json.BlockModel;
import net.minecraft.client.util.ModelIdentifier;
import net.minecraft.util.Identifier;
import net.minecraft.util.registry.Registry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ModelLoader.class)
abstract class FabricClassicModelMixin {
    @Invoker("getModel")
    abstract BlockModel fourwinds$load(Identifier id) throws IOException;

    @Invoker("method_10386")
    abstract BakedModel fourwinds$bake(BlockModel model, ModelRotation rotation, boolean uvLock);

    // The sign renderer loads these models after the atlas has been stitched.
    // Vanilla never sees their shared sprite while collecting block textures.
    @Inject(method = "method_10406", at = @At("RETURN"))
    private void fourwinds$registerWaypostTexture(CallbackInfoReturnable<Set<Identifier>> ci) {
        ci.getReturnValue().add(new Identifier("fourwindsroadworks", "block/waypost"));
    }

    @Inject(method = "method_10383", at = @At("RETURN"))
    private void fourwinds$bakeWayposts(CallbackInfoReturnable<Registry<ModelIdentifier, BakedModel>> ci)
            throws IOException {
        FabricClassicSigns.crossing = fourwinds$model("crossroads_waypost");
        FabricClassicSigns.village = fourwinds$model("village_waypost");
    }

    @Unique
    private BakedModel fourwinds$model(String model) throws IOException {
        BlockModel drawing = fourwinds$load(new Identifier("fourwindsroadworks", "block/" + model));
        return fourwinds$bake(drawing, ModelRotation.X0_Y0, false);
    }
}
