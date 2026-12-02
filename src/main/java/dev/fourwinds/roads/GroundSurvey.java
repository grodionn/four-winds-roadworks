package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The undecorated ground, read from the chunk generator alone. Every chunk sees the same answer whatever
 * has been generated around it, so a road can plan a crossing or a cutting without waiting for its
 * neighbours. A column is packed as {@code top*2+wet}, where top is the highest block and wet means
 * that block is water.
 *
 * <p>A noise generator is asked for a whole chunk of terrain at a time, the way it builds a real chunk, which
 * costs about as much as a handful of single columns. Route planning only needs the broad lie of the land,
 * so it uses the generator's own cheap estimate of the surface instead.
 */
final class GroundSurvey {
    private static final Map<ServerLevel,GroundSurvey> WORLDS=new WeakHashMap<>();
    // Held weakly, so that a closed world can leave memory; see RoadNetwork.
    private final WeakReference<ServerLevel> world;
    private final int sea;
    private final boolean tfc;
    private final Cache<Long,short[]> tiles=CacheBuilder.newBuilder().maximumSize(12288).build();
    private final Map<Long,Short> coarse=new ConcurrentHashMap<>();
    private final Map<Long,String> quarries=new ConcurrentHashMap<>();
    private volatile Boolean noise;
    private volatile Method chunkData, surfaceRock, rawBlock;
    private volatile boolean noRockLayers;

    private GroundSurvey(ServerLevel level) {
        world=new WeakReference<>(level);
        sea=level.getSeaLevel();
        tfc=RoadMaterials.isTfc(level);
    }

    static GroundSurvey of(ServerLevel level) {
        synchronized (WORLDS) { return WORLDS.computeIfAbsent(level,GroundSurvey::new); }
    }

    private ServerLevel world() {
        var level=world.get();
        if (level==null) throw new java.util.concurrent.CancellationException("The world was closed");
        return level;
    }

    int surface(int x,int z) {
        short[] tile=RoadNetwork.once(tiles,RoadGame.chunkKey(x>>4,z>>4),()->tile(x>>4,z>>4));
        return tile[(x&15)|((z&15)<<4)];
    }

    int top(int x,int z) { return surface(x,z)>>1; }
    boolean wet(int x,int z) { return (surface(x,z)&1)!=0; }

    /**
     * The lie of the land, packed like {@link #surface}: the top of the generator's final density at one column,
     * with anything below sea level counted as water. It misses only lakes held up by aquifers.
     */
    int estimate(int x,int z) {
        long key=((long)x<<32)|Integer.toUnsignedLong(z);
        Short known=coarse.get(key);
        if (known!=null) return known;
        int y=Boolean.FALSE.equals(noise)?Integer.MIN_VALUE:RoadVersion.surfaceEstimate(world(),x,z);
        // A heightmap generator answers for a single column directly.
        int value=y==Integer.MIN_VALUE?sample(x,z):y<sea-1?(sea-1)*2+1:y*2;
        if (coarse.size()>262144) coarse.clear();
        coarse.put(key,(short)value);
        return value;
    }

    private short[] tile(int cx,int cz) {
        var made=new short[256];
        var level=world();
        if (!Boolean.FALSE.equals(noise)) {
            // Most of a noise fill's work lies deep underground, in caves, aquifers and ore veins, well below the
            // ground the survey reads. The fill starts a little below sea level, on a boundary of the generator's
            // noise cells so every block comes out as in a full fill, and goes deeper only where the ground does.
            int bottom=RoadGame.minY(level),window=bottom,cell=RoadVersion.noiseCellHeight(level);
            if (cell>0) window=Math.max(bottom,Math.floorDiv(sea-WINDOW_BELOW_SEA,cell)*cell);
            if (window>bottom && fill(cx,cz,window,made)) return made;
            if (fill(cx,cz,bottom,made)) return made;
        }
        if (heights(cx,cz,made)) return made;
        for (int i=0;i<256;i++) made[i]=(short)sample((cx<<4)+(i&15),(cz<<4)+(i>>4));
        return made;
    }

    private static final int WINDOW_BELOW_SEA=32;

    // Fills a scratch chunk from the given height up. False when the generator is not noise based, or when some
    // column's ground lies below the bottom of the fill, so that a deeper fill is needed.
    private boolean fill(int cx,int cz,int from,short[] made) {
        var level=world();
        int bottom=RoadGame.minY(level);
        var top=new int[256];
        var bed=new int[256];
        if (!ScratchChunk.heights(level,cx,cz,from,top,bed)) { noise=false; return false; }
        noise=true;
        for (int i=0;i<256;i++) {
            if (from>bottom && bed[i]<=from) return false;
            made[i]=(short)(top[i]*2+(bed[i]<top[i]?1:0));
        }
        return true;
    }

    private volatile Method filler, sampleHeight;
    private volatile boolean noFiller;

    // TerraFirmaCraft builds one height filler per chunk; asking it once for all 256 columns is far cheaper
    // than asking the generator column by column.
    private boolean heights(int cx,int cz,short[] made) {
        if (noFiller) return false;
        try {
            var generator=world().getChunkSource().getGenerator();
            if (filler==null) {
                Method make=generator.getClass().getMethod("createHeightFillerForChunk",ChunkPos.class);
                sampleHeight=make.getReturnType().getMethod("sampleHeight",int.class,int.class);
                filler=make;
            }
            Object heights=filler.invoke(generator,new ChunkPos(cx,cz));
            for (int i=0;i<256;i++) {
                int top=(int)(double)(Double)sampleHeight.invoke(heights,(cx<<4)+(i&15),(cz<<4)+(i>>4))-1;
                made[i]=(short)(top<sea-1?(sea-1)*2+1:top*2);
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            noFiller=true;
            return false;
        }
    }

    // A heightmap-only generator (TerraFirmaCraft) fills its rivers and seas up to sea level. TerraFirmaCraft
    // gives the same height for every heightmap, so one question is enough there.
    private int sample(int x,int z) {
        var level=world();
        int top=RoadGame.baseHeight(level,x,z,Heightmap.Types.WORLD_SURFACE_WG)-1;
        int bed=tfc?top:RoadGame.baseHeight(level,x,z,Heightmap.Types.OCEAN_FLOOR_WG)-1;
        if (bed<top) return top*2+1;
        if (top<sea-1) return (sea-1)*2+1;
        return top*2;
    }

    /** The surface rock under this chunk on TerraFirmaCraft, from its rock layers rather than placed blocks. */
    String quarry(int x,int z) {
        long key=RoadGame.chunkKey(x>>4,z>>4);
        String known=quarries.get(key);
        if (known!=null) return known;
        if (quarries.size()>=65536) quarries.clear();
        String rock=rock((x&~15)+8,(z&~15)+8);
        quarries.put(key,rock);
        return rock;
    }

    private String rock(int x,int z) {
        if (!tfc || noRockLayers) return "andesite";
        try {
            var generator=world().getChunkSource().getGenerator();
            if (surfaceRock==null) {
                Method source=generator.getClass().getMethod("chunkDataGenerator");
                Method rock=source.invoke(generator).getClass().getMethod("generateSurfaceRock",int.class,int.class);
                chunkData=source;
                rawBlock=rock.getReturnType().getMethod("raw");
                surfaceRock=rock;
            }
            Object settings=surfaceRock.invoke(chunkData.invoke(generator),x,z);
            String name=RoadMaterials.quarry(((Block)rawBlock.invoke(settings)).defaultBlockState());
            return name!=null?name:"andesite";
        } catch (NoSuchMethodException e) {
            // TerraFirmaCraft for 1.18.2 and 1.20.1 cannot say what rock lies at a spot without its chunk.
            noRockLayers=true;
            return "andesite";
        } catch (ReflectiveOperationException | RuntimeException e) {
            RoadLog.failed("Reading TerraFirmaCraft's rock layers",e);
            return "andesite";
        }
    }
}
