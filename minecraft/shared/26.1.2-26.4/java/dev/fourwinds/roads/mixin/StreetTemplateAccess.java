package dev.fourwinds.roads.mixin;

import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Resolve the same template as the village generator, including inline pool entries. */
@Mixin(SinglePoolElement.class)
public interface StreetTemplateAccess {
    @Invoker("getTemplate")
    StructureTemplate fourwinds$streetTemplate(StructureTemplateManager manager);
}
