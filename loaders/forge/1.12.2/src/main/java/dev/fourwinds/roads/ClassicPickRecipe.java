package dev.fourwinds.roads;

import com.google.gson.JsonObject;
import net.minecraft.item.crafting.IRecipe;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.IRecipeFactory;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.fml.common.Loader;

/** The recipe book needs a stable recipe ID even when TFC replaces the ingredients. */
public final class ClassicPickRecipe implements IRecipeFactory {
    @Override
    public IRecipe parse(JsonContext context, JsonObject json) {
        return CraftingHelper.getRecipe(json.getAsJsonObject(Loader.isModLoaded("tfc") ? "tfc" : "plain"), context);
    }
}
