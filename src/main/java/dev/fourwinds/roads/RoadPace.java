package dev.fourwinds.roads;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.slf4j.*; // on demand: 1.16.5 has its own Logger, see ports/README.md

/**
 * The speed bonus on the roads ({@code roadSpeedBonus}): walking on a road's carriageway, or riding an animal along
 * it, is a little faster. Also the advancements for the distance travelled along the roads ({@code roadAdvancements}).
 *
 * <p>The server alone decides it. When a chunk's roads are built, the floor of every tile laid is kept with the chunk
 * ({@link RoadData#TREAD}); a player standing on one of those floors gets a transient movement speed modifier, or the
 * animal the player rides does. The game sends an entity's movement speed and its modifiers to every client, a
 * client moves its own player and its mount with that speed, and the server accepts the moves it is sent. So client
 * and server always agree, a client without this mod gets the same bonus, and no new packet is needed on any loader.
 * A player built road, an old road from before 0.4 and a village street get none: only what this mod laid.
 *
 * <p>The advancements ({@code data/fourwindsroadworks/advancement/road/}) have one criterion per 100 blocks of road,
 * all {@code minecraft:impossible}: the game keeps each player's progress with its advancements, so nothing else has
 * to be saved. A stretch shorter than 100 blocks when the player leaves the game is not counted.
 *
 * <p>Cost: one hash lookup in a loaded chunk's data and a binary search over its few hundred tiles when the player
 * steps onto another block, nothing while standing still, nothing at all with both settings off.
 */
public final class RoadPace {
    private static final Logger LOG=LoggerFactory.getLogger("Four Winds Roadworks");
    /** QA: {@code -Dfourwinds.logPace=true} logs each change of pace and the distance covered every second. */
    private static final boolean LOGGING=Boolean.getBoolean("fourwinds.logPace");
    // The bonus starts after this many ticks on the road, so stepping across a road does not touch it, and stays
    // this many ticks after the last contact, so a jump, a step onto the verge or a missing tile does not switch it
    // off and on again. Every switch sends the walker's speed to the clients.
    private static final int ENTRY=8, GRACE=20;
    /** The travel advancements; each has the criteria "100", "200"... up to its distance in blocks. */
    private static final String[] TRAVEL={"road/wayfarer","road/long_road","road/four_winds"};
    private static final int STAGE=100, STAGES=100;
    private static volatile boolean broken;

    private int streak,grace;
    /** The player or the mount that carries the modifier now. */
    private LivingEntity quickened;
    private ServerLevel probedLevel;
    private long probed=Long.MIN_VALUE;
    private boolean probedTread, ownPace;
    private double loggedX,loggedZ;
    private int loggedTicks;
    private long loggedAt;
    private double travelled,lastX,lastZ;
    private boolean travelling;

    /** Called by the server once per tick for every player. */
    public void tick(ServerPlayer player) {
        if (broken) return;
        try { step(player); }
        catch (RuntimeException | LinkageError e) {
            // A speed bonus is not worth a crash. Turn it off for this session and say why.
            broken=true;
            RoadLog.failed("The road speed bonus and travel advancements",e);
        }
    }

    private void step(ServerPlayer player) {
        double bonus=RoadConfig.ROAD_SPEED.get();
        boolean stages=RoadConfig.ROAD_ADVANCEMENTS.get();
        // Keep earned distance, but never count a step across a pause in tracking.
        if (!stages) travelling=false;
        if (bonus<=0 && !stages) {
            if (quickened!=null) {
                RoadPaceApi.unboost(quickened);
                if (LOGGING) LOG.info("[road pace] {} back to normal (disabled)",player.getName().getString());
                quickened=null;
            }
            // No contact checks while disabled. Start fresh even on the same block after re-enabling.
            streak=grace=0;
            probedLevel=null;
            ownPace=false;
            return;
        }
        Entity vehicle=player.getVehicle();
        Entity carrier=vehicle!=null?vehicle:player;
        // A boat or a minecart has no pace of its own; an animal does when the player steers it.
        LivingEntity walker=vehicle==null?player
                :vehicle instanceof LivingEntity animal && vehicle.getControllingPassenger()==player?animal:null;
        boolean able=walker!=null && player.isAlive() && !player.isSpectator();
        boolean contact=false;
        if (able) {
            contact=RoadPaceApi.onGround(carrier) && onTread(RoadPaceApi.level(player),carrier);
            if (contact) {
                grace=GRACE;
                if (streak<ENTRY) streak++;
            } else if (grace>0 && --grace==0) streak=0;
        } else {
            grace=0;
            streak=0;
        }
        LivingEntity target=able && !ownPace && bonus>0 && streak>=ENTRY && grace>0?walker:null;
        // Another mod or a command may have cleared the walker's modifiers; put the bonus back.
        if (target!=quickened || target!=null && RoadPaceApi.bonus(target)!=bonus) {
            if (quickened!=null && quickened!=target) RoadPaceApi.unboost(quickened);
            if (target!=null) RoadPaceApi.boost(target,bonus);
            if (LOGGING) LOG.info("[road pace] {} {} {} at {} {} {}",player.getName().getString(),
                    target!=null?"quickened":"back to normal",target==player || quickened==player?"on foot":"on "+carrier.getType(),
                    Mth.floor(carrier.getX()),Mth.floor(carrier.getY()),Mth.floor(carrier.getZ()));
            quickened=target;
        }
        if (stages) travel(player,carrier,able && grace>0);
        if (LOGGING) log(player,carrier,walker,contact);
    }

    // The distance covered along the road, on foot or riding; a jump or a step onto the verge still counts.
    private void travel(ServerPlayer player,Entity carrier,boolean onRoad) {
        double x=carrier.getX(),z=carrier.getZ();
        if (onRoad && travelling) {
            double dx=x-lastX,dz=z-lastZ,step=Math.sqrt(dx*dx+dz*dz);
            // More than a few blocks in a tick is a teleport, not travel.
            if (step<4) travelled+=step;
            if (travelled>=STAGE) {
                travelled-=STAGE;
                nextStage(player);
            }
        }
        travelling=onRoad;
        lastX=x;
        lastZ=z;
    }

    // Awards the next 100 blocks: the first stage the player has not reached in every travel advancement.
    private static void nextStage(ServerPlayer player) {
        for (int stage=1;stage<=STAGES;stage++) {
            String criterion=Integer.toString(stage*STAGE);
            boolean reached=true;
            for (String path:TRAVEL) reached&=RoadPaceApi.awarded(player,path,criterion);
            if (reached) continue;
            for (String path:TRAVEL) RoadPaceApi.award(player,path,criterion);
            if (LOGGING) LOG.info("[road pace] {} travelled {} blocks along the roads",player.getName().getString(),criterion);
            return;
        }
    }

    // Once a second: the distance the server saw the walker cover (the client moves it, in real time), whether it
    // stood on the road, and its speed attribute.
    private void log(ServerPlayer player,Entity carrier,LivingEntity walker,boolean contact) {
        if (++loggedTicks<20) return;
        long now=System.nanoTime();
        double dx=carrier.getX()-loggedX,dz=carrier.getZ()-loggedZ,moved=Math.sqrt(dx*dx+dz*dz);
        if (moved>0.01 && moved<200) {
            LOG.info("[road pace] {} moved {} blocks in 20 ticks ({} ms) at {} {} {}, on road {}, quickened {}, speed {}",
                    player.getName().getString(),String.format(java.util.Locale.ROOT,"%.3f",moved),(now-loggedAt)/1000000,
                    Mth.floor(carrier.getX()),Mth.floor(carrier.getY()),Mth.floor(carrier.getZ()),contact?1:0,
                    quickened!=null?1:0,walker==null?"-":String.format(java.util.Locale.ROOT,"%.4f",walker.getAttributeValue(Attributes.MOVEMENT_SPEED)));
        }
        loggedTicks=0;
        loggedAt=now;
        loggedX=carrier.getX();
        loggedZ=carrier.getZ();
    }

    // True when the entity stands on the floor of a road tile. Asked again only when it reaches another block.
    private boolean onTread(ServerLevel level,Entity carrier) {
        // The floor is the block the feet rest on: a path, slab, stair or full block, with a snow layer or carpet.
        int x=Mth.floor(carrier.getX()),y=Mth.floor(carrier.getY()-0.2),z=Mth.floor(carrier.getZ());
        long key=BlockPos.asLong(x,y,z);
        if (level==probedLevel && key==probed) return probedTread;
        probedLevel=level;
        probed=key;
        probedTread=tread(level,x,y,z);
        // RnR supplies its own speed effect. The tile still counts towards travel advancements.
        ownPace=probedTread && RoadApi.blockId(level.getBlockState(new BlockPos(x,y,z)).getBlock()).getNamespace().equals("rnr");
        return probedTread;
    }

    /** True when the block at x, y, z is the floor of a road tile this mod laid. */
    static boolean tread(ServerLevel level,int x,int y,int z) {
        int bottom=RoadGame.minY(level);
        if (y<bottom) return false;
        ChunkAccess chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if (chunk==null || !RoadData.TREAD.has(chunk)) return false;
        int[] floors=RoadGame.intsOf(RoadData.TREAD.get(chunk),FLOORS);
        return Arrays.binarySearch(floors,((y-bottom)<<8) | ((z&15)<<4) | (x&15))>=0;
    }

    /**
     * The floors of the road tiles this mod laid in a loaded chunk, as block positions packed with
     * {@link BlockPos#asLong}; empty when the chunk is not loaded or holds none.
     */
    static long[] floors(ServerLevel level,int chunkX,int chunkZ) {
        ChunkAccess chunk=level.getChunkSource().getChunkNow(chunkX,chunkZ);
        if (chunk==null || !RoadData.TREAD.has(chunk)) return new long[0];
        int[] packed=RoadGame.intsOf(RoadData.TREAD.get(chunk),FLOORS);
        int bottom=RoadGame.minY(level);
        long[] out=new long[packed.length];
        for (int i=0;i<packed.length;i++) {
            int p=packed[i];
            out[i]=BlockPos.asLong(chunkX*16+(p&15),(p>>8)+bottom,chunkZ*16+((p>>4)&15));
        }
        return out;
    }

    private static final String FLOORS="floors";

    /**
     * Keeps the floors of the road tiles just laid in the chunk being decorated. Called by {@link RoadFeature} after
     * {@link RoadClearance#save}, with the floors the clearance marked as road ({@link RoadClearance#tread}), packed
     * as height above the bottom of the world, z and x. The ground cleared round a signpost is not among them. Reads
     * only; no block is touched.
     */
    static void record(WorldGenRegion level,int[] treads) {
        if (treads.length==0) return;
        var c=RoadCompat.center(level);
        ChunkAccess chunk=level.getChunk(RoadGame.chunkX(c),RoadGame.chunkZ(c));
        int[] floors=treads.clone();
        int n=floors.length;
        Arrays.sort(floors,0,n);
        int kept=1;
        for (int i=1;i<n;i++) if (floors[i]!=floors[kept-1]) floors[kept++]=floors[i];
        var tag=new CompoundTag();
        tag.putIntArray(FLOORS,Arrays.copyOf(floors,kept));
        RoadData.TREAD.set(chunk,tag);
    }

    /**
     * The factor that takes the road's bonus back out of a client's field of view. The bonus is meant to make the
     * road easier underfoot, not to widen the view like a speed potion each time a road is crossed. 1 without it.
     */
    public static float fieldOfViewFactor(Player player) {
        double bonus=RoadPaceApi.bonus(player);
        float walking=RoadCompat.walkingSpeed(player);
        if (bonus<=0 || walking==0 || RoadCompat.scoping(player)) return 1;
        // The game widens the view by (speed / walking speed + 1) / 2.
        double speed=player.getAttributeValue(Attributes.MOVEMENT_SPEED);
        double with=(speed/walking+1)/2,without=(speed/(1+bonus)/walking+1)/2;
        double factor=without/with;
        return Double.isFinite(factor) && factor>0?(float)factor:1;
    }
}
