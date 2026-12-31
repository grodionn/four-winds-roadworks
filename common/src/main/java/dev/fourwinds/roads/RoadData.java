package dev.fourwinds.roads;

import dev.fourwinds.roads.rammer.RoadBases;
import dev.fourwinds.roads.travel.RoadPace;
import java.util.List;
import net.minecraft.nbt.CompoundTag;

public final class RoadData {
    /** Temporary clearance data consumed before lighting. */
    public static final ChunkField<CompoundTag> PENDING = tag("pending_clearance");
    /** Marks a chunk whose roads are built. The name is historical and stays for existing saves. */
    public static final ChunkField<CompoundTag> SURFACE = tag("surveyed_surface");
    /** Road floors that count towards the speed bonus in {@link RoadPace}. */
    public static final ChunkField<CompoundTag> TREAD = tag("road_tread");
    /** Original blocks for rammer drops. See {@link RoadBases}. */
    public static final ChunkField<RoadBases> GROUND = new ChunkField<>("road_ground", RoadBases::new, RoadBases.CODEC);
    static final List<ChunkField<?>> ALL = List.of(PENDING, SURFACE, TREAD, GROUND);

    private static ChunkField<CompoundTag> tag(String name) {
        return new ChunkField<>(name, CompoundTag::new, CompoundTag.CODEC);
    }
}
