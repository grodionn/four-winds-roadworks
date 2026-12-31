package dev.fourwinds.roads;

import dev.fourwinds.roads.terrain.Column;
import dev.fourwinds.roads.terrain.NoiseLattice;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.Prediction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityBufferPool;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.material.PushReaction;

public final class RoadVersion {
    public static final String DEFAULT_SOIL = "entisol";
    public static final Block SHORT_GRASS = Blocks.SHORT_GRASS;
    public static final PushReaction IMMOVABLE = PushReaction.IMMOVEABLE;

    public static String tfcMaterial(String path) {
        return path;
    }

    public static void drop(ServerPlayer player, ItemStack stack) { player.drop(stack, false, Prediction.SERVER_ONLY); }

    public static boolean lit(ChunkAccess chunk) { return chunk.getPersistedStatus().isOrAfter(ChunkStatus.LIGHT); }

    public static CompoundTag saveEntity(BlockEntity entity, WorldGenRegion level) {
        return entity.saveWithFullMetadata(level.registryAccess());
    }

    static Tag signText(WorldGenRegion level, List<Component> lines) {
        var text = SignText.EMPTY.asMutable();
        for (int i = 0; i < lines.size(); i++)
            text.setLine(i, lines.get(i));
        return SignText.CODEC
                .encodeStart(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), text.asImmutable())
                .getOrThrow();
    }

    /**
     * Return zero to request whole columns. This generator has no fixed cell height for aligning partial fills.
     */
    public static int noiseCellHeight(ServerLevel level) { return 0; }

    // A sampler with caches belongs to one thread.
    private record Sampler(RandomState state, DensitySampler.Bound density) {}

    private static final ThreadLocal<Sampler> SAMPLERS = new ThreadLocal<>();

    private static DensitySampler.Bound density(RandomState state, NoiseBasedChunkGenerator noise) {
        var known = SAMPLERS.get();
        if (known == null || known.state() != state) {
            // The default arena allocates a buffer for every intermediate value, even at a single
            // point. The game's pool can reuse them within this sampler, private to this thread.
            var context = SamplerContext.builder().useBufferArena(new DensityBufferPool(1)).enableCaches().build();
            var samplers = state.samplersWithContext(context);
            var router = noise.generatorSettings().value().noiseRouter().finalDensity();
            // Only replace the overworld survey. Custom dimensions may supply their own sampler types.
            if (noise.generatorSettings().is(NoiseGeneratorSettings.OVERWORLD))
                router = SurveyDensity.columns(router);
            known = new Sampler(state, samplers.get(router));
            SAMPLERS.set(known);
        }
        return known.density();
    }

    /** Quick surface estimate from final density. Use a full survey when aquifers matter. */
    public static int surfaceEstimate(ServerLevel level, int x, int z, int sea, boolean waterOnly) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof NoiseBasedChunkGenerator noise)) return Integer.MIN_VALUE;
        var settings = noise.generatorSettings().value().noiseSettings();
        NoiseLattice.survey(level, x, z);
        var density = density(source.randomState(), noise);
        int bottom = settings.minY(), top = bottom + settings.height() - 1;
        return Column.surface(bottom, top, sea, waterOnly, y -> density.sampleValue(x, y, z) > 0);
    }
}
