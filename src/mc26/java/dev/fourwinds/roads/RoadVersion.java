package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

final class RoadVersion {
    static final String DEFAULT_SOIL = "entisol";
    static final Block SHORT_GRASS = Blocks.SHORT_GRASS;
    /** Pistons leave the block where it is (renamed in 26.3). */
    static final PushReaction IMMOVABLE = PushReaction.IMMOVEABLE;

    static String tfcMaterial(String path) {
        return path;
    }

    /** Drops a stack at the player's feet, from the server. */
    static void drop(ServerPlayer player, ItemStack stack) { player.drop(stack, false, Prediction.SERVER_ONLY); }

    static boolean lit(ChunkAccess chunk) { return chunk.getPersistedStatus().isOrAfter(ChunkStatus.LIGHT); }
    static CompoundTag saveEntity(BlockEntity entity, WorldGenRegion level) { return entity.saveWithFullMetadata(level.registryAccess()); }

    static Tag signText(WorldGenRegion level, List<Component> lines) {
        var text = SignText.EMPTY.asMutable();
        for (int i = 0; i < lines.size(); i++) text.setLine(i, lines.get(i));
        return SignText.CODEC.encodeStart(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), text.asImmutable()).getOrThrow();
    }

    /**
     * The height of the generator's noise cells, or 0 when there are none to line a partial fill up with. The 26.x
     * noise engine has no fixed cells, so the survey always fills whole columns.
     */
    static int noiseCellHeight(ServerLevel level) { return 0; }

    // A sampler with caches belongs to one thread.
    private record Sampler(RandomState state, DensitySampler.Bound density) {}
    private static final ThreadLocal<Sampler> SAMPLERS = new ThreadLocal<>();

    private static DensitySampler.Bound density(RandomState state, NoiseBasedChunkGenerator noise) {
        var known = SAMPLERS.get();
        if (known == null || known.state() != state) {
            var samplers = state.samplersWithContext(SamplerContext.builder().enableCaches().build());
            known = new Sampler(state, samplers.get(noise.generatorSettings().value().noiseRouter().finalDensity()));
            SAMPLERS.set(known);
        }
        return known.density();
    }

    /**
     * The top of the terrain from the generator's final density alone: no aquifers, no decoration, and no chunk
     * to fill.
     */
    static int surfaceEstimate(ServerLevel level, int x, int z) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof NoiseBasedChunkGenerator noise)) return Integer.MIN_VALUE;
        var settings = noise.generatorSettings().value().noiseSettings();
        var density = density(source.randomState(), noise);
        int bottom = settings.minY(), top = bottom + settings.height() - 1;
        // Drop through the open air above the land 64 blocks at a time, then halve the gap to the surface.
        int hi = top;
        if (density.sampleValue(x, hi, z) > 0) return hi;
        while (hi - 64 >= bottom && !(density.sampleValue(x, hi - 64, z) > 0)) hi -= 64;
        int lo = Math.max(bottom, hi - 64);
        if (!(density.sampleValue(x, lo, z) > 0)) return Integer.MIN_VALUE;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (density.sampleValue(x, mid, z) > 0) lo = mid; else hi = mid;
        }
        return lo;
    }
}
