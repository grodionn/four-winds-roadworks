package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.PushReaction;

public final class RoadVersion {
    public static final String DEFAULT_SOIL = "entisol";
    public static final Block SHORT_GRASS = Blocks.SHORT_GRASS;
    public static final PushReaction IMMOVABLE = PushReaction.BLOCK;

    public static String tfcMaterial(String path) {
        return path;
    }

    public static void drop(ServerPlayer player, ItemStack stack) { player.drop(stack, false); }

    public static boolean lit(ChunkAccess chunk) { return chunk.getPersistedStatus().isOrAfter(ChunkStatus.LIGHT); }

    public static CompoundTag saveEntity(BlockEntity entity, WorldGenRegion level) {
        return entity.saveWithFullMetadata(level.registryAccess());
    }

    static Tag signText(WorldGenRegion level, List<Component> lines) {
        var text = new SignText();
        for (int i = 0; i < lines.size(); i++)
            text = text.setMessage(i, lines.get(i));
        return SignText.DIRECT_CODEC
                .encodeStart(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), text).getOrThrow();
    }

    public static int noiseCellHeight(ServerLevel level) { return NoiseTerrain.cellHeight(level); }

    static boolean fillNoise(ServerLevel level, ChunkAccess chunk) { return NoiseTerrain.fill(level, chunk); }

    public static int surfaceEstimate(ServerLevel level, int x, int z, int sea, boolean waterOnly) {
        return NoiseTerrain.surfaceEstimate(level, x, z, sea, waterOnly);
    }
}
