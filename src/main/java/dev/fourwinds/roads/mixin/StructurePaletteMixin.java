package dev.fourwinds.roads.mixin;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Every structure template keeps its jigsaw blocks in a plain map. Road planners lay out villages on their own
// threads while the game lays out others, so the map has to allow several threads at once.
@Mixin(StructureTemplate.Palette.class)
abstract class StructurePaletteMixin {
    @Shadow @Final @Mutable
    private Map<Block, List<StructureTemplate.StructureBlockInfo>> cache;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void fourwinds$shareCache(CallbackInfo callback) {
        cache = new ConcurrentHashMap<>(cache);
    }
}
