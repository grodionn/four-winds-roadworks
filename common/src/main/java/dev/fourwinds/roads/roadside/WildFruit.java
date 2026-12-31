package dev.fourwinds.roads.roadside;

import dev.fourwinds.roads.RoadGame;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;

/** Only the wild TFC fruit that interrupted roads in 1.18.2 and 1.21.1. */
public final class WildFruit {
    private WildFruit() {}

    public static boolean fruit(String id) {
        return "tfc:pumpkin".equals(id) || "tfc:melon".equals(id);
    }

    public static boolean matches(String id, CompoundTag entity) {
        if (!fruit(id) || !"tfc:decaying".equals(RoadGame.stringOf(entity, "id"))) return false;
        var item = RoadGame.compoundOf(entity, "item");
        if (!id.equals(RoadGame.stringOf(item, "id"))) return false;
        // Forge stores the food on a capability, newer NeoForge stores it as an item component.
        var data = RoadGame.compoundOf(item, item.contains("components") ? "components" : "ForgeCaps");
        var food = RoadGame.compoundOf(data, "tfc:food");
        return food.get("traits") instanceof ListTag traits && traits.size() == 1
                && StringTag.valueOf("tfc:wild").equals(traits.get(0));
    }
}
