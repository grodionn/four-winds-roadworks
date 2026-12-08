package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.RoadBases;
import dev.fourwinds.roads.RoadChunks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** The road data of a chunk being generated: the floor of the road built in it. */
@Mixin(ProtoChunk.class)
abstract class RoadProtoChunkMixin implements RoadChunks.Holder {
    @Unique private RoadBases<Block> fourwinds$roads;
    @Override public RoadBases<Block> fourwinds$roads() { return fourwinds$roads; }
    @Override public void fourwinds$setRoads(RoadBases<Block> roads) { fourwinds$roads = roads; }
}
