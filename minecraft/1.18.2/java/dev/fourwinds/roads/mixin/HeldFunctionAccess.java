package dev.fourwinds.roads.mixin;

import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Forge declares HolderHolder as a protected nested record. Use its binary name here. */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$HolderHolder")
public interface HeldFunctionAccess {
    @Invoker("function")
    Holder<DensityFunction> fourwinds$function();
}
