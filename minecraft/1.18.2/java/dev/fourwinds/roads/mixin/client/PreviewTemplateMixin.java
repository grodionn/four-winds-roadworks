package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.PreviewSpace;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = SinglePoolElement.class, priority = 900)
abstract class PreviewTemplateMixin {
    // Keep vanilla's connector lookup as the fallback outside a preview.
    @Redirect(method = "getShuffledJigsawBlocks", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate;filterBlocks(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructurePlaceSettings;Lnet/minecraft/world/level/block/Block;Z)Ljava/util/List;"))
    private List<StructureTemplate.StructureBlockInfo> fourwinds$rotate(StructureTemplate template, BlockPos at,
            StructurePlaceSettings settings, Block block, boolean transform) {
        return PreviewSpace.connectors(template, at, settings, block, transform,
                () -> template.filterBlocks(at, settings, block, transform), ArrayList::new);
    }
}
