package dev.fourwinds.roads;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.block.material.Material;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorFlat;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.IChunkGenerator;
import org.apache.logging.log4j.LogManager;

/** Survey a private terrain generator. Loading a live chunk here would start another population pass. */
final class ClassicSurface {
    private final IChunkGenerator probe;
    private final Method fill;
    final boolean tfc;
    private final Map<Long, short[]> columns = new LinkedHashMap<Long, short[]>(128, .75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, short[]> eldest) {
            return size() > 2048;
        }
    };

    static ClassicSurface forWorld(World world, IChunkGenerator actual) throws ReflectiveOperationException {
        String options = world.getWorldInfo().getGeneratorOptions();
        Class<? extends IChunkGenerator> type = actual.getClass();
        if (type == ChunkGeneratorOverworld.class)
            return new ClassicSurface(new ChunkGeneratorOverworld(world, world.getSeed(), false, options), null, false);
        if (type == ChunkGeneratorFlat.class)
            return new ClassicSurface(new ChunkGeneratorFlat(world, world.getSeed(), false, options), null, false);

        // Only call the terrain pass. Generating a full BOP or WildNature chunk here would also run
        // structure generators, which share their saved starts with the actual world.
        String method;
        switch (type.getName()) {
            case "biomesoplenty.common.world.ChunkGeneratorOverworldBOP":
                method = "setChunkAirStoneWater";
                break;
            case "com.matez.wildnature.worldgen.generators.Chunk.ChunkGeneratorWildNature":
            case "com.matez.wildnature.worldgen.generators.Chunk.ChunkGeneratorWildNature2":
                method = "setBlocksInChunk";
                break;
            case "jaredbgreat.climaticbiome.generation.chunk.ChunkGenClimaticRealistic":
                // Climatic overrides the vanilla method. Use virtual dispatch so Forge remaps its name.
                if (!(actual instanceof ChunkGeneratorOverworld))
                    throw new IllegalArgumentException("Unexpected Climatic terrain generator " + type.getName());
                method = null;
                break;
            case "net.dries007.tfc.world.classic.ChunkGenTFC":
                return new ClassicSurface(world.getWorldType().getChunkGenerator(world, options), null, true);
            default:
                LogManager.getLogger(ClassicRoadMod.ID).warn(
                        "Skipping roads in {}. No terrain sampler for {}.", world.getWorldType().getName(),
                        type.getName());
                return null;
        }
        Method fill = method == null ? null : type.getMethod(method, int.class, int.class, ChunkPrimer.class);
        IChunkGenerator sampler = type.getConstructor(World.class, long.class, boolean.class, String.class)
                .newInstance(world, world.getSeed(), false, options);
        return new ClassicSurface(sampler, fill, false);
    }

    private ClassicSurface(IChunkGenerator probe, Method fill, boolean tfc) {
        this.probe = probe;
        this.fill = fill;
        this.tfc = tfc;
    }

    int at(int x, int z) {
        int cx = x >> 4, cz = z >> 4;
        long key = ((long) cx << 32) | (cz & 0xffffffffL);
        return columns.computeIfAbsent(key, ignored -> survey(cx, cz))[(z & 15) * 16 + (x & 15)];
    }

    private short[] survey(int cx, int cz) {
        short[] bed = new short[256];
        ChunkPrimer primer = null;
        Chunk chunk = null;
        if (fill != null) {
            primer = new ChunkPrimer();
            try {
                fill.invoke(probe, cx, cz, primer);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot sample " + fill.getDeclaringClass().getName(), e);
            }
        } else if (probe instanceof ChunkGeneratorOverworld) {
            primer = new ChunkPrimer();
            ((ChunkGeneratorOverworld) probe).setBlocksInChunk(cx, cz, primer);
        } else {
            chunk = probe.generateChunk(cx, cz);
        }
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int y = 255;
                boolean water = false;
                for (; y > 0; y--) {
                    Material mat = (primer == null ? chunk.getBlockState(x, y, z) : primer.getBlockState(x, y, z))
                            .getMaterial();
                    if (mat.isLiquid() || mat == Material.ICE)
                        water = true;
                    else if (mat.blocksMovement() && mat != Material.LEAVES) break;
                }
                bed[z * 16 + x] = (short) (y * 2 + (water ? 1 : 0));
            }
        }
        return bed;
    }
}
