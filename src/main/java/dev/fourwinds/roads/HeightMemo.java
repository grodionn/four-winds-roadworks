package dev.fourwinds.roads;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.function.Supplier;
import net.minecraft.core.*; // 1.16.5 supplies its own Holder
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.StructureStart;

/**
 * Remembers the generator's column heights while one structure layout is worked out in advance. A jigsaw
 * structure asks for the ground under every piece it tries, and it tries many pieces at the same spot, so
 * most questions repeat. Each question costs a column of noise terrain; a repeat is answered from here with
 * the same number. Each column of noise in turn looks up the rough surface level at the corners of the
 * aquifer cells around it, which its neighbours have usually already worked out. Only an accepted
 * village can carry samples from location to assembly. Outside these calls the generator is unchanged.
 */
public final class HeightMemo {
    private static final ThreadLocal<HeightMemo> ACTIVE=new ThreadLocal<>();
    // Most candidate biomes are rejected before querying either table.
    private Long2ObjectOpenHashMap<Integer> heights,surfaces;
    private WeakReference<StructureStart> assembled;
    private Biomes<Holder<Biome>> candidates;

    // Several village types can test the same placement. Share the biome within one cell scan
    // only. Keep Y, including negative and cave samples, and still test each structure's biomes.
    static final class Biomes<T> {
        private record Quart(int x,int y,int z) {}
        private final HashMap<Quart,T> samples=new HashMap<>();
        T at(int x,int y,int z,Supplier<T> sample) {
            return samples.computeIfAbsent(new Quart(x,y,z),ignored->sample.get());
        }
    }

    static Holder<Biome> biome(ServerChunkCache source,int x,int y,int z) {
        var memo=ACTIVE.get();
        if (memo==null || memo.candidates==null) return RoadGame.biome(source,x,y,z);
        return memo.candidates.at(x,y,z,()->RoadGame.biome(source,x,y,z));
    }

    // 1.16.5 through 1.19.2 already assembled a complete start to obtain its first piece.
    // Never keep a structure or any references it might have to its world alive for this.
    static void assembled(StructureStart start) {
        var memo=ACTIVE.get();
        if (memo!=null && memo.candidates!=null) memo.assembled=new WeakReference<>(start);
    }

    StructureStart layout(Supplier<StructureStart> generate) {
        var found=assembled==null?null:assembled.get();
        if (found!=null && found.isValid() && !found.getPieces().isEmpty()) return found;
        return during(null,generate);
    }

    boolean reusable() {
        // Old starts can have queried hundreds of columns. A modern generation point
        // only needs a handful. Discard large scratch tables before the handoff.
        if (assembled!=null) {
            heights=null;
            surfaces=null;
            return true;
        }
        int size=(heights==null?0:heights.size())+(surfaces==null?0:surfaces.size());
        return size>0 && size<=256;
    }

    static <T> T during(Supplier<T> work) { return new HeightMemo().during(null,work); }

    <T> T during(Biomes<Holder<Biome>> candidates,Supplier<T> work) {
        var previous=ACTIVE.get();
        this.candidates=candidates;
        ACTIVE.set(this);
        try { return work.get(); }
        finally {
            this.candidates=null;
            if (previous==null) ACTIVE.remove(); else ACTIVE.set(previous);
        }
    }

    private static long key(int x,int z,Heightmap.Types type) {
        return ((((long)(x&0x3FFFFFF))<<26|(z&0x3FFFFFF))<<4)|type.ordinal();
    }

    public static Integer known(int x,int z,Heightmap.Types type) {
        var memo=ACTIVE.get();
        return memo==null || memo.heights==null?null:memo.heights.get(key(x,z,type));
    }

    public static void remember(int x,int z,Heightmap.Types type,int height) {
        var memo=ACTIVE.get();
        if (memo==null) return;
        if (memo.heights==null) memo.heights=new Long2ObjectOpenHashMap<>(4);
        memo.heights.put(key(x,z,type),Integer.valueOf(height));
    }

    /** The noise chunk's rough surface level for one packed column, or null outside {@link #during}. */
    public static Integer knownSurface(long column) {
        var memo=ACTIVE.get();
        return memo==null || memo.surfaces==null?null:memo.surfaces.get(column);
    }

    public static void rememberSurface(long column,int level) {
        var memo=ACTIVE.get();
        if (memo==null) return;
        if (memo.surfaces==null) memo.surfaces=new Long2ObjectOpenHashMap<>(8);
        memo.surfaces.put(column,Integer.valueOf(level));
    }
}
