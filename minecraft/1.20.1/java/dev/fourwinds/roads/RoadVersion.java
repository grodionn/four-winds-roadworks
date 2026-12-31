package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;

public final class RoadVersion {
    public static final String DEFAULT_SOIL = "loam";
    public static final Block SHORT_GRASS = Blocks.GRASS;

    // Translate the shared TerraFirmaCraft ids to the older plank and soil paths.
    public static String tfcMaterial(String path) {
        if (path.startsWith("wood/fence/")) return "wood/planks/" + path.substring(11) + "_fence";
        if (path.startsWith("wood/sign/")) return "wood/planks/" + path.substring(10) + "_sign";
        if (path.startsWith("coarse_dirt/")) return "rooted_dirt/" + path.substring(12);
        return path;
    }

    public static boolean lit(ChunkAccess chunk) { return chunk.getStatus().isOrAfter(ChunkStatus.LIGHT); }
    public static CompoundTag saveEntity(BlockEntity entity, WorldGenRegion level) { return entity.saveWithFullMetadata(); }

    static Tag signText(WorldGenRegion level, List<Component> lines) {
        var text = new SignText();
        for (int i = 0; i < lines.size(); i++) text = text.setMessage(i, lines.get(i));
        return SignText.DIRECT_CODEC.encodeStart(NbtOps.INSTANCE, text).result().orElseThrow();
    }

    public static int noiseCellHeight(ServerLevel level) { return NoiseTerrain.cellHeight(level); }
    static boolean fillNoise(ServerLevel level, ChunkAccess chunk) { return NoiseTerrain.fill(level, chunk); }
    public static int surfaceEstimate(ServerLevel level, int x, int z, int sea, boolean waterOnly) { return NoiseTerrain.surfaceEstimate(level, x, z, sea, waterOnly); }
}
