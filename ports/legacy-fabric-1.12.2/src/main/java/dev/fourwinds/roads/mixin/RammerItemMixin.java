package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricTools;
import java.util.Map;
import net.minecraft.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The rammers, the pack and the paving join Minecraft's items; a shovel digs the unpaved road blocks fast. */
@Mixin(Item.class)
abstract class RammerItemMixin {
    @Shadow private static void register(int id, String name, Item item) { throw new AssertionError(); }

    @Inject(method = "setup", at = @At("TAIL"))
    private static void fourwinds$registerRammers(CallbackInfo ci) {
        int id = FabricTools.FIRST_ITEM;
        for (Map.Entry<String,Item> e : FabricTools.items().entrySet()) register(id++, FabricTools.ID + ":" + e.getKey(), e.getValue());
        RammerShovelAccess.fourwinds$effective().addAll(FabricTools.shovelled());
    }
}
