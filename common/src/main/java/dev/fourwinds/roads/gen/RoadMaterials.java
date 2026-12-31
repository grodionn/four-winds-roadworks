package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.RoadVersion;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

public final class RoadMaterials {
    private static final RoadMaterials VANILLA = new RoadMaterials();
    private static final Map<String, RoadMaterials> TFC = new ConcurrentHashMap<>();
    private final Map<Block, Block> blocks = new IdentityHashMap<>();

    public static boolean isTfc(ServerLevel level) {
        return "tfc".equals(RoadGame.generatorNamespace(level.getChunkSource().getGenerator()));
    }

    public static String quarry(BlockState state) {
        if (!RoadBlocks.tfc(state, "rock/raw/", "rock/hardened/", "rock/gravel/")) return null;
        String path = RoadApi.blockId(state.getBlock()).getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    public RoadMaterials construction(String rock) {
        return construction(this != VANILLA, rock);
    }

    public static RoadMaterials construction(boolean tfc, String rock) {
        if (!tfc) return VANILLA;
        return TFC.computeIfAbsent(rock + "/" + RoadVersion.DEFAULT_SOIL + "/yellow",
                k -> new RoadMaterials(rock, RoadVersion.DEFAULT_SOIL, "yellow"));
    }

    static RoadMaterials forChunk(WorldGenRegion region) {
        if (!isTfc(region.getLevel())) return VANILLA;
        var c = RoadCompat.center(region);
        int x = RoadCompat.midX(c), z = RoadCompat.midZ(c);
        int top = region.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z);
        String rock = "granite", soil = RoadVersion.DEFAULT_SOIL, sand = "yellow";
        var p = new BlockPos.MutableBlockPos(x, top, z);
        for (int y = top; y >= Math.max(RoadGame.minY(region), top - 95); y--) {
            var id = RoadApi.blockId(region.getBlockState(RoadCompat.atY(p, y)).getBlock());
            if (!id.getNamespace().equals("tfc")) continue;
            String path = id.getPath(), last = path.substring(path.lastIndexOf('/') + 1);
            if (path.startsWith("grass/") || path.startsWith("dirt/"))
                soil = last;
            else if (path.startsWith("sand/"))
                sand = last;
            else if (path.startsWith("rock/raw/") || path.startsWith("rock/hardened/")
                    || path.startsWith("rock/gravel/")) {
                rock = last;
                break;
            }
        }
        String key = rock + "/" + soil + "/" + sand;
        final String r = rock, s = soil, color = sand;
        return TFC.computeIfAbsent(key, k -> new RoadMaterials(r, s, color));
    }

    // Separate from the structural palette. A cobble foundation or a bridge pier is never a road block.
    private final Map<Block, Block> roadBlocks = new IdentityHashMap<>();

    public BlockState roadBlock(Block block, BlockState usual) {
        Block road = roadBlocks.get(block);
        return road == null ? usual : RoadCompat.withPropertiesOf(road, usual);
    }

    /** Use hoggin for bare earth when the Roads and Roofs palette supplies it. */
    static final Block HOGGIN = Blocks.DIRT;

    boolean hasRoadBlocks() { return roadBlocks.containsKey(Blocks.GRAVEL); }

    BlockState laid(Block block, String soil) {
        if (this == VANILLA) return block.defaultBlockState();
        var template = supports(block) ? block : Blocks.COARSE_DIRT;
        return roadBlock(template, withSoil(state(template.defaultBlockState()), soil));
    }

    private void road(Block from, String path) {
        Block block = BlockIds.block("rnr:" + path);
        if (block != null && block != Blocks.AIR && !(block instanceof EntityBlock)) roadBlocks.put(from, block);
    }

    private RoadMaterials() {}

    private RoadMaterials(String rock, String soil, String sand) {
        // A road block of stone lies a little lower than the kerb beside it, as a dirt path does.
        road(Blocks.GRAVEL, "rock/gravel_road/" + rock);
        road(Blocks.COBBLESTONE, "rock/cobbled_road/" + rock);
        road(Blocks.STONE_BRICKS, "rock/sett_road/" + rock);
        road(Blocks.POLISHED_ANDESITE, "rock/flagstones/" + rock);
        road(RoadCompat.TUFF, "rock/macadam_road/" + rock);
        road(Blocks.CUT_SANDSTONE, sand + "_sandstone_flagstones");
        road(HOGGIN, "hoggin");
        road(RoadGame.EARTH_STAIRS, "hoggin_stairs");
        road(RoadGame.EARTH_SLAB, "hoggin_slab");
        road(Blocks.MOSSY_COBBLESTONE_STAIRS, "rock/gravel_road/" + rock + "_stairs");
        road(Blocks.MOSSY_COBBLESTONE_SLAB, "rock/gravel_road/" + rock + "_slab");
        road(Blocks.COBBLESTONE_STAIRS, "rock/cobbled_road/" + rock + "_stairs");
        road(Blocks.COBBLESTONE_SLAB, "rock/cobbled_road/" + rock + "_slab");
        road(Blocks.STONE_BRICK_STAIRS, "rock/sett_road/" + rock + "_stairs");
        road(Blocks.STONE_BRICK_SLAB, "rock/sett_road/" + rock + "_slab");
        road(Blocks.SANDSTONE_STAIRS, sand + "_sandstone_flagstones_stairs");
        road(Blocks.SANDSTONE_SLAB, sand + "_sandstone_flagstones_slab");
        bind(HOGGIN, "dirt/" + soil);
        bind(Blocks.COBBLESTONE, "rock/cobble/" + rock);
        bind(Blocks.MOSSY_COBBLESTONE, "rock/mossy_cobble/" + rock);
        bind(Blocks.COBBLESTONE_WALL, "rock/cobble/" + rock + "_wall");
        bind(Blocks.COBBLESTONE_SLAB, "rock/cobble/" + rock + "_slab");
        bind(Blocks.MOSSY_COBBLESTONE_SLAB, "rock/mossy_cobble/" + rock + "_slab");
        bind(Blocks.MOSSY_COBBLESTONE_WALL, "rock/mossy_cobble/" + rock + "_wall");
        bind(Blocks.ANDESITE, "rock/smooth/" + rock);
        bind(Blocks.POLISHED_ANDESITE, "rock/smooth/" + rock);
        bind(RoadCompat.TUFF, "rock/cracked_bricks/" + rock);
        bind(Blocks.STONE_BRICKS, "rock/bricks/" + rock);
        bind(Blocks.MOSSY_STONE_BRICKS, "rock/mossy_bricks/" + rock);
        bind(Blocks.CRACKED_STONE_BRICKS, "rock/cracked_bricks/" + rock);
        bind(Blocks.CHISELED_STONE_BRICKS, "rock/chiseled/" + rock);
        bind(Blocks.STONE_BRICK_WALL, "rock/bricks/" + rock + "_wall");
        bind(Blocks.STONE_BRICK_SLAB, "rock/bricks/" + rock + "_slab");
        bind(Blocks.STONE_BRICK_STAIRS, "rock/bricks/" + rock + "_stairs");
        bind(Blocks.COBBLESTONE_STAIRS, "rock/cobble/" + rock + "_stairs");
        bind(Blocks.MOSSY_COBBLESTONE_STAIRS, "rock/mossy_cobble/" + rock + "_stairs");
        bind(Blocks.GRAVEL, "rock/gravel/" + rock);
        bind(RoadCompat.DIRT_PATH, "grass_path/" + soil);
        bind(Blocks.COARSE_DIRT, "coarse_dirt/" + soil);
        bind(RoadGame.EARTH_SLAB, "mud_bricks/" + soil + "_slab");
        bind(RoadGame.EARTH_STAIRS, "mud_bricks/" + soil + "_stairs");
        bind(Blocks.SAND, "sand/" + sand);
        bind(Blocks.RED_SAND, "sand/" + sand);
        for (Block b : new Block[]{Blocks.SANDSTONE, Blocks.RED_SANDSTONE})
            bind(b, "raw_sandstone/" + sand);
        for (Block b : new Block[]{Blocks.CUT_SANDSTONE, Blocks.CUT_RED_SANDSTONE})
            bind(b, "cut_sandstone/" + sand);
        bind(Blocks.SANDSTONE_SLAB, "raw_sandstone/" + sand + "_slab");
        bind(Blocks.SANDSTONE_STAIRS, "raw_sandstone/" + sand + "_stairs");
        bind(Blocks.OAK_PLANKS, "wood/planks/oak");
        bind(Blocks.SPRUCE_PLANKS, "wood/planks/spruce");
        bind(Blocks.DARK_OAK_PLANKS, "wood/planks/chestnut");
        bind(Blocks.SPRUCE_STAIRS, "wood/planks/spruce_stairs");
        bind(Blocks.SPRUCE_SLAB, "wood/planks/spruce_slab");
        bind(Blocks.DARK_OAK_STAIRS, "wood/planks/chestnut_stairs");
        bind(Blocks.DARK_OAK_SLAB, "wood/planks/chestnut_slab");
        bind(Blocks.OAK_LOG, "wood/log/oak");
        bind(Blocks.CAMPFIRE, "firepit");
        bind(Blocks.STRIPPED_SPRUCE_LOG, "wood/stripped_log/spruce");
        bind(Blocks.SPRUCE_FENCE, "wood/fence/spruce");
        bind(Blocks.OAK_FENCE, "wood/fence/oak");
        bind(Blocks.OAK_SIGN, "wood/sign/oak");
    }

    public boolean usesLanterns() { return this == VANILLA; }

    /**
     * Check optional blocks before calling {@link #state}. A TerraFirmaCraft palette can place only blocks with
     * a registered substitution.
     */
    public boolean supports(Block block) { return this == VANILLA || blocks.containsKey(block); }

    String localSoil(BlockState ground) { return this == VANILLA ? null : soil(ground); }

    public static String soil(BlockState ground) {
        var id = RoadApi.blockId(ground.getBlock());
        if (!id.getNamespace().equals("tfc")) return null;
        String path = id.getPath();
        int split = path.indexOf('/');
        if (split < 0) return null;
        return switch (path.substring(0, split)) {
            case "grass", "duff", "dirt", "coarse_dirt", "grass_path", "rooted_dirt", "mud" ->
                path.substring(split + 1);
            default -> null;
        };
    }

    public static BlockState withSoil(BlockState state, String soil) {
        if (soil == null) return state;
        var id = RoadApi.blockId(state.getBlock());
        String path = id.getPath();
        if (!id.getNamespace().equals("tfc") || soil(state) == null && !path.startsWith("mud_bricks/")) return state;
        String suffix = path.endsWith("_slab") ? "_slab" : path.endsWith("_stairs") ? "_stairs" : "";
        return RoadApi.BLOCKS.getOptional(RoadGame.id("tfc",
                path.substring(0, path.indexOf('/') + 1) + soil + suffix))
                .map(b -> RoadCompat.withPropertiesOf(b, state)).orElse(state);
    }

    private void bind(Block template, String path) {
        blocks.put(template,
                RoadApi.BLOCKS.getOptional(RoadGame.id("tfc", RoadVersion.tfcMaterial(path))).orElseThrow());
    }

    public BlockState state(BlockState template) {
        if (this == VANILLA) return template;
        var block = blocks.get(template.getBlock());
        if (block == null) throw new IllegalArgumentException("Missing road material for " + template);
        return RoadCompat.withPropertiesOf(block, template);
    }

    public static CompoundTag barrelTag(BlockPos pos, long seed) {
        var tag = new CompoundTag();
        tag.putString("id", "minecraft:barrel");
        tag.putInt("x", pos.getX());
        tag.putInt("y", pos.getY());
        tag.putInt("z", pos.getZ());
        tag.putString("LootTable", "fourwindsroadworks:chests/roadside");
        // A zero seed tells Minecraft to roll at random when the barrel opens.
        tag.putLong("LootTableSeed", 1L + RoadLayout.roll(seed ^ pos.getY(), pos.getX(), pos.getZ(), Integer.MAX_VALUE));
        return tag;
    }

    public static CompoundTag entityTag(BlockPos pos, BlockState state, WorldGenRegion level) {
        return RoadVersion.saveEntity(RoadCompat.newBlockEntity(state, pos), level);
    }

}
