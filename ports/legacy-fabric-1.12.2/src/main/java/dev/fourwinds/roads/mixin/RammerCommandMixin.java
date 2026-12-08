package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricTools;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.CommandRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code /fourwinds rammers [on|off]}. */
@Mixin(CommandManager.class)
abstract class RammerCommandMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void fourwinds$register(MinecraftServer server, CallbackInfo ci) {
        ((CommandRegistry)(Object)this).registerCommand(new FabricTools.Rammers());
    }
}
