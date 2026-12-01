package dev.fourwinds.roads;

import java.util.HashMap;
import java.util.function.Supplier;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Remembers the generator's column heights while one structure layout is worked out in advance. A jigsaw
 * structure asks for the ground under every piece it tries, and it tries many pieces at the same spot, so
 * most questions repeat. Each question costs a column of noise terrain; a repeat is answered from here with
 * the same number. Each column of noise in turn looks up the rough surface level at the corners of the
 * aquifer cells around it, which its neighbours have usually already worked out. Outside {@link #during}
 * nothing is remembered and the generator behaves as usual.
 */
public final class HeightMemo {
    private static final ThreadLocal<Memo> ACTIVE=new ThreadLocal<>();

    private record Memo(HashMap<Long,Integer> heights,HashMap<Long,Integer> surfaces) {}

    private HeightMemo() {}

    static <T> T during(Supplier<T> work) {
        if (ACTIVE.get()!=null) return work.get();
        ACTIVE.set(new Memo(new HashMap<>(),new HashMap<>()));
        try { return work.get(); }
        finally { ACTIVE.remove(); }
    }

    private static long key(int x,int z,Heightmap.Types type) {
        return ((((long)(x&0x3FFFFFF))<<26|(z&0x3FFFFFF))<<4)|type.ordinal();
    }

    public static Integer known(int x,int z,Heightmap.Types type) {
        var memo=ACTIVE.get();
        return memo==null?null:memo.heights().get(key(x,z,type));
    }

    public static void remember(int x,int z,Heightmap.Types type,int height) {
        var memo=ACTIVE.get();
        if (memo!=null) memo.heights().put(key(x,z,type),height);
    }

    /** The noise chunk's rough surface level for one packed column, or null outside {@link #during}. */
    public static Integer knownSurface(long column) {
        var memo=ACTIVE.get();
        return memo==null?null:memo.surfaces().get(column);
    }

    public static void rememberSurface(long column,int level) {
        var memo=ACTIVE.get();
        if (memo!=null) memo.surfaces().put(column,level);
    }
}
