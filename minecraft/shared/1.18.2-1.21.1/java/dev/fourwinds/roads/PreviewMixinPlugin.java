package dev.fourwinds.roads;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Check for optional mods without loading their classes during bootstrap. */
public final class PreviewMixinPlugin implements IMixinConfigPlugin {
    @Override
    public boolean shouldApplyMixin(String target, String mixin) {
        if (mixin.equals("dev.fourwinds.roads.mixin.StationFoundationMixin"))
            return getClass().getClassLoader().getResource(target.replace('.', '/') + ".class") != null;
        if (!mixin.equals("dev.fourwinds.roads.mixin.client.PreviewSamplerMixin")) return true;
        // Check class resources without loading client code during bootstrap. Older Sodium ports use different
        // mixin names, so detect those by their entry points.
        for (String path : new String[]{
                "net/caffeinemc/mods/sodium/mixin/features/shader/uniform/ShaderInstanceMixin.class",
                "me/jellysquid/mods/sodium/client/SodiumClientMod.class",
                "org/embeddedt/embeddium/impl/Embeddium.class"})
            if (getClass().getClassLoader().getResource(path) != null) return false;
        return true;
    }

    @Override
    public void onLoad(String pkg) {}

    @Override
    public String getRefMapperConfig() { return null; }

    @Override
    public void acceptTargets(Set<String> ours, Set<String> others) {}

    @Override
    public List<String> getMixins() { return null; }

    @Override
    public void preApply(String name, ClassNode node, String mixin, IMixinInfo info) {}

    @Override
    public void postApply(String name, ClassNode node, String mixin, IMixinInfo info) {}
}
