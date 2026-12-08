package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.nbt.CompoundTag;

final class RoadData {
    /** What is left to tidy before the chunk is lit; see {@link RoadClearance}. */
    static final ChunkField<CompoundTag> PENDING=tag("pending_clearance");
    /** Marks a chunk whose roads are built. The name is historical and stays for existing saves. */
    static final ChunkField<CompoundTag> SURFACE=tag("surveyed_surface");
    /** The floor of every road tile laid in the chunk, for the speed bonus; see {@link RoadPace}. */
    static final ChunkField<CompoundTag> TREAD=tag("road_tread");
    /** The ground under every block of road a rammer laid; see {@link RoadBases}. */
    static final ChunkField<RoadBases> GROUND=new ChunkField<>("road_ground",RoadBases::new,RoadBases.CODEC);
    static final List<ChunkField<?>> ALL=List.of(PENDING,SURFACE,TREAD,GROUND);

    private static ChunkField<CompoundTag> tag(String name) {
        return new ChunkField<>(name,CompoundTag::new,CompoundTag.CODEC);
    }
}
