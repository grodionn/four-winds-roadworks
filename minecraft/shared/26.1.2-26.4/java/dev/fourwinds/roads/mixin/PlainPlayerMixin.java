package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.PlainServer;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Convert the player's inventory before loading it on a server without rammer items. */
@Mixin(PlayerDataStorage.class)
abstract class PlainPlayerMixin {
    @Inject(method = "load(Lnet/minecraft/server/players/NameAndId;)Ljava/util/Optional;", at = @At("RETURN"))
    private void fourwinds$plain(NameAndId player, CallbackInfoReturnable<Optional<CompoundTag>> ci) { ci.getReturnValue().ifPresent(PlainServer::plain); }
}
