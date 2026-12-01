package dev.fourwinds.roads;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import static dev.fourwinds.roads.RoadLayout.*;

/** The tide line and bed as carved, before bridges, tide pools or trees can change a neighbouring column. */
public final class ShoreTerrain {
    private static final int BED_OFFSET=21, WET_AT_SEA=32, WET_BELOW_SEA=64;

    // Roads now read the undecorated ground from the generator, so nothing is stored while the chunk is built.
    public static void capture(ServerLevel level,ChunkAccess chunk) {}

    // The undecorated ground comes from the generator, so it never depends on which neighbours exist yet.
    static int surface(WorldGenRegion region,Point p) {
        return GroundSurvey.of(region.getLevel()).surface(p.x(),p.z());
    }

    static String quarry(WorldGenRegion region,Point p) {
        return GroundSurvey.of(region.getLevel()).quarry(p.x(),p.z());
    }

    private static boolean wet(ChunkAccess chunk,BlockPos pos) {
        var state=chunk.getBlockState(pos);
        return state.getFluidState().is(RoadTerrain.WATER) || state.is(RoadTerrain.ICE);
    }

    static int column(RoadTerrain terrain,Point p) {
        var chunk=terrain.level.getChunk(p.x()>>4,p.z()>>4);
        if (RoadData.COLUMNS.has(chunk)) {
            byte[] columns=RoadGame.bytesOf(RoadData.COLUMNS.get(chunk),"columns");
            if (columns.length==256) return columns[(p.x()&15)|((p.z()&15)<<4)];
        }
        // Older partial chunks can already be past CARVERS when the mod is installed.
        int sea=terrain.level.getSeaLevel(),bed=terrain.seabed(p);
        return RoadLayout.clamp(bed-sea+BED_OFFSET,0,31) | (bed<sea ? WET_AT_SEA : 0) | (bed<sea-1 ? WET_BELOW_SEA : 0);
    }

    static int bed(int column,int sea) { return sea+(column&31)-BED_OFFSET; }
    static boolean wet(int column,int sea,int water) {
        return (column & (water==sea ? WET_AT_SEA : WET_BELOW_SEA))!=0;
    }
}
