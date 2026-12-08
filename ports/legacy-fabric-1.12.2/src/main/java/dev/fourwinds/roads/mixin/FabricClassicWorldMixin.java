package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricClassicWorld;
import dev.fourwinds.roads.FabricRoadSwitch;
import net.minecraft.server.world.ChunkGenerator;
import net.minecraft.world.World;
import org.apache.logging.log4j.LogManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(World.class)
abstract class FabricClassicWorldMixin implements FabricClassicWorld.Owner {
    @Unique private FabricClassicWorld fourwinds$roads;
    @Unique private boolean fourwinds$checked;
    @Unique private boolean fourwinds$failed;
    @Override public void fourwinds$populate(ChunkGenerator generator,int cx,int cz) {
        // The settings file's roads and the game rule generateFourWindsRoads.
        if (!FabricRoadSwitch.generate((World)(Object)this)) return;
        if (!fourwinds$checked) {
            fourwinds$roads=FabricClassicWorld.create((World)(Object)this,generator);
            fourwinds$checked=true;
        }
        // An error here would crash the game, so a road that cannot be built is left out instead.
        try { if (fourwinds$roads!=null) fourwinds$roads.generate(cx,cz); }
        catch (RuntimeException | LinkageError e) {
            if (!fourwinds$failed) LogManager.getLogger("fourwindsroadworks")
                    .error("A road failed and was left out. The game carries on; later failures are not logged.", e);
            fourwinds$failed=true;
        }
    }
}
