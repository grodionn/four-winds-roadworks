package dev.fourwinds.roads.mixin.client;

import com.mojang.blaze3d.shaders.Uniform;
import dev.fourwinds.roads.client.PreviewSamplers;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

// Reuse vanilla's linked uniform locations while drawing the map.
// Leave shader subclasses and other mods' redirects alone.
@Mixin(value = ShaderInstance.class, priority = 900)
abstract class PreviewSamplerMixin {
    @Shadow
    @Final
    private List<String> samplerNames;
    @Shadow
    @Final
    private List<Integer> samplerLocations;
    @Shadow
    @Final
    private int programId;

    @Redirect(method = "apply", require = 0, at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/shaders/Uniform;glGetUniformLocation(ILjava/lang/CharSequence;)I"))
    private int fourwinds$sampler(int program, CharSequence name) {
        if (PreviewSamplers.active() && program == programId && getClass().equals(ShaderInstance.class)
                && samplerNames.size() == samplerLocations.size()) {
            int i = samplerNames.indexOf(name);
            if (i >= 0) return samplerLocations.get(i);
        }
        return Uniform.glGetUniformLocation(program, name);
    }
}
