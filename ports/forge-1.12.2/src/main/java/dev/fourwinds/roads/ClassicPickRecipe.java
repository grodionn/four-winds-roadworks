package dev.fourwinds.roads;

import com.google.gson.JsonObject;
import net.minecraft.item.crafting.IRecipe;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.IRecipeFactory;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.fml.common.Loader;

/**
 * The recipe type {@code fourwindsroadworks:pick}: one recipe of two, {@code tfc} when TerraFirmaCraft is loaded and
 * {@code plain} when not. The newer versions have two recipes with load conditions; 1.12.2 cannot leave out a
 * recipe-unlocking advancement whose recipe is not loaded, so a rammer has one recipe here, under its own name.
 */
public final class ClassicPickRecipe implements IRecipeFactory {
    @Override public IRecipe parse(JsonContext context, JsonObject json) {
        return CraftingHelper.getRecipe(json.getAsJsonObject(Loader.isModLoaded("tfc") ? "tfc" : "plain"), context);
    }
}
