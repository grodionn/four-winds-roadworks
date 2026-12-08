package dev.fourwinds.roads.mixin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fourwinds.roads.FabricTools;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import net.minecraft.recipe.RecipeDispatcher;
import net.minecraft.recipe.RecipeType;
import org.apache.logging.log4j.LogManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Minecraft 1.12.2 reads only its own recipes: ours are read after them, from this mod's recipes folder. */
@Mixin(RecipeDispatcher.class)
abstract class RammerRecipeMixin {
    @Shadow private static RecipeType load(JsonObject json) { throw new AssertionError(); }

    @Inject(method = "method_14261", at = @At("RETURN"))
    private static void fourwinds$readRammerRecipes(CallbackInfoReturnable<Boolean> ci) {
        for (String name : FabricTools.RECIPES) {
            String path = "/assets/" + FabricTools.ID + "/recipes/" + name + ".json";
            try (InputStream in = RammerRecipeMixin.class.getResourceAsStream(path)) {
                if (in == null) throw new IllegalStateException("Missing recipe " + path);
                try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    JsonObject json = new JsonParser().parse(reader).getAsJsonObject();
                    RecipeDispatcher.register(FabricTools.ID + ":" + name, load(json));
                }
            } catch (IOException | RuntimeException e) {
                // Thrown on, it would end the reading of recipes: a recipe that cannot be read is left out alone.
                LogManager.getLogger(FabricTools.ID).error("Cannot read the recipe {}", path, e);
            }
        }
    }
}
