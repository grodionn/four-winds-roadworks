package dev.fourwinds.roads;

import java.util.Map;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;

/** Both ProtoChunk and LevelChunk get this storage through mixins on 1.16.5. */
public interface RoadChunkStorage {
    Map<String, Object> fourwinds$fields();

    static Map<String, Object> fields(ChunkAccess chunk) {
        if (chunk instanceof ImposterProtoChunk view) chunk = view.getWrapped();
        return ((RoadChunkStorage)chunk).fourwinds$fields();
    }
}
