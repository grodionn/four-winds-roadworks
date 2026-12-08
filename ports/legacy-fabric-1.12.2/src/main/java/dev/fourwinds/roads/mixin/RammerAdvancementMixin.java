package dev.fourwinds.roads.mixin;

import com.google.gson.Gson;
import dev.fourwinds.roads.FabricTools;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import net.minecraft.achievement.class_3348;
import net.minecraft.advancement.SimpleAdvancement;
import net.minecraft.util.Identifier;
import net.minecraft.util.JsonHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The advancements that put our recipes in the recipe book, read with Minecraft's built-in ones. */
@Mixin(class_3348.class)
abstract class RammerAdvancementMixin {
    @Shadow @Final private static Gson GSON;

    @Inject(method = "method_14937", at = @At("TAIL"))
    private void fourwinds$readRecipeAdvancements(Map<Identifier, SimpleAdvancement.TaskAdvancement> map, CallbackInfo ci) {
        for (String name : FabricTools.RECIPE_ADVANCEMENTS) {
            String path = "/assets/" + FabricTools.ID + "/advancements/" + name + ".json";
            try (InputStream in = RammerAdvancementMixin.class.getResourceAsStream(path)) {
                if (in == null) throw new IllegalStateException("Missing advancement " + path);
                try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    map.put(new Identifier(FabricTools.ID, name), JsonHelper.deserialize(GSON, reader, SimpleAdvancement.TaskAdvancement.class));
                }
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read advancement " + path, e);
            }
        }
    }
}
