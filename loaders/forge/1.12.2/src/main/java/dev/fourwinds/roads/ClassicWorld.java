package dev.fourwinds.roads;

import com.google.common.collect.ImmutableSet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLog;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.Mirror;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Rotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.structure.MapGenStructureData;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import net.minecraft.world.gen.structure.template.PlacementSettings;
import net.minecraftforge.common.BiomeDictionary;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import static dev.fourwinds.roads.RoadLayout.*;

final class ClassicWorld implements LegacyRoads.Land {
    private final World world;
    private final ClassicSurface survey;
    private final LegacyRoads network = new LegacyRoads();
    private final List<int[]> envelopes = new ArrayList<>();
    private final List<Point> nearby = new ArrayList<>();
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private int minX, minZ;

    ClassicWorld(World world, ClassicSurface survey) {
        this.world = world;
        this.survey = survey;
    }

    void generate(int cx, int cz) {
        // Vanilla's population window is shifted by half a chunk. Its four chunks must already exist.
        for (int dz = 0; dz < 2; dz++)
            for (int dx = 0; dx < 2; dx++) {
                if (world.getChunkProvider().getLoadedChunk(cx + dx, cz + dz) == null) return;
            }
        minX = cx * 16 + 8;
        minZ = cz * 16 + 8;
        structures();
        network.generate(this, minX, minZ);
    }

    private void structures() {
        nearby.clear();
        envelopes.clear();
        for (String type : new String[]{"Village", "Temple", "Mansion", "Monument", "Stronghold", "Mineshaft"}) {
            MapGenStructureData data = (MapGenStructureData) world.getPerWorldStorage()
                    .getOrLoadData(MapGenStructureData.class, type);
            if (data == null) continue;
            NBTTagCompound all = data.getTagCompound();
            for (String key : all.getKeySet()) {
                NBTTagCompound structure = all.getCompoundTag(key);
                if (!structure.hasKey("BB") || !structure.getBoolean("Valid") && type.equals("Village")) continue;
                int[] box = structure.getIntArray("BB");
                if (box.length != 6 || box[0] > minX + 128 || box[3] < minX - 128 || box[2] > minZ + 128
                        || box[5] < minZ - 128)
                    continue;
                if (type.equals("Village") && RoadConfig.villagesAllowed()) nearby.add(
                        new Point(structure.getInteger("ChunkX") * 16 + 8, structure.getInteger("ChunkZ") * 16 + 8));
                NBTTagList pieces = structure.getTagList("Children", 10);
                for (int i = 0; i < pieces.tagCount(); i++) {
                    NBTTagCompound piece = pieces.getCompoundTagAt(i);
                    int[] b = piece.getIntArray("BB");
                    if (b.length == 6 && !piece.getString("id").equals("ViSR") && b[0] < minX + 52 && b[3] >= minX - 36
                            && b[2] < minZ + 52 && b[5] >= minZ - 36)
                        envelopes.add(b);
                }
            }
        }
    }

    @Override
    public List<Point> villages(int x, int z) { return nearby; }

    @Override
    public long seed() { return world.getSeed(); }

    @Override
    public int sea() { return world.getSeaLevel(); }

    @Override
    public int bed(int x, int z) { return survey.at(x, z) >> 1; }

    @Override
    public boolean wet(int x, int z) { return (survey.at(x, z) & 1) != 0; }

    @Override
    public boolean ocean(int x, int z) {
        return BiomeDictionary.hasType(world.getBiomeProvider().getBiome(pos.setPos(x, sea(), z)),
                BiomeDictionary.Type.OCEAN);
    }

    @Override
    public boolean occupied(int x, int y, int z) {
        for (int[] box : envelopes)
            if (x >= box[0] && x <= box[3] && z >= box[2] && z <= box[5] && y + 9 >= box[1] && y - 3 <= box[4])
                return true;
        return false;
    }

    @Override
    public boolean firm(int x, int y, int z) {
        IBlockState state = world.getBlockState(pos.setPos(x, y, z));
        return natural(x, y, z) && state.getMaterial().blocksMovement() && state.getMaterial() != Material.LEAVES
                && state.getMaterial() != Material.WOOD;
    }

    @Override
    public boolean openForStop(int x, int y, int z) {
        Material m = world.getBlockState(pos.setPos(x, y, z)).getMaterial();
        return m == Material.AIR || m == Material.PLANTS || m == Material.VINE || m == Material.SNOW;
    }

    @Override
    public boolean natural(int x, int y, int z) {
        if (y < 1 || y >= 255 || x < minX || x >= minX + 16 || z < minZ || z >= minZ + 16) return false;
        IBlockState state = world.getBlockState(pos.setPos(x, y, z));
        Block b = state.getBlock();
        if (b.hasTileEntity(state)) return false;
        Material m = state.getMaterial();
        if (m == Material.AIR || m == Material.PLANTS || m == Material.VINE || m == Material.LEAVES
                || m == Material.SNOW || m == Material.WATER)
            return true;
        if (vanillaTerrain(b)) return true;
        ResourceLocation id = b.getRegistryName();
        return id != null && moddedTerrain(id, m);
    }

    private static boolean vanillaTerrain(Block b) {
        return b == Blocks.STONE || b == Blocks.GRASS || b == Blocks.DIRT || b == Blocks.GRAVEL || b == Blocks.SAND
                || b == Blocks.SANDSTONE
                || b == Blocks.RED_SANDSTONE || b == Blocks.CLAY || b == Blocks.HARDENED_CLAY
                || b == Blocks.STAINED_HARDENED_CLAY
                || b == Blocks.LOG || b == Blocks.LOG2 || b == Blocks.ICE || b == Blocks.SNOW || b == Blocks.GRASS_PATH;
    }

    // Material.ROCK also includes walls and machines. Only dig through known terrain blocks.
    private static final ImmutableSet<String> BOP_SOIL = ImmutableSet.of("grass", "dirt", "mud", "sand",
            "white_sand", "white_sandstone", "dried_sand");
    private static final ImmutableSet<String> WILD_TERRAIN = ImmutableSet.of("browndirt", "desertdirt", "drieddirt",
            "molddirt", "frozen_dirt", "mud", "dried_sand", "white_sand", "frozen_stone", "darkstone", "limestone");
    private static final ImmutableSet<String> CLIMATIC_TERRAIN = ImmutableSet.of("peat", "basalt", "volcanic_ash",
            "pine_log");
    private static final ImmutableSet<String> UNTOUCHED_SOIL = ImmutableSet.of("unblockclaysoil", "unblockswampsoil",
            "unblockmossygrass", "unstoneblacksand", "unstoneredsand", "unstonewhitesand");

    private static boolean moddedTerrain(ResourceLocation id, Material material) {
        String path = id.getPath();
        switch (id.getNamespace()) {
            case "biomesoplenty":
                return BOP_SOIL.contains(path) || path.startsWith("log_") && material == Material.WOOD;
            case "wildnature":
                return path.endsWith("_grass_block") || WILD_TERRAIN.contains(path)
                        || path.endsWith("_log") && material == Material.WOOD;
            case "climaticbiomesjbg":
                return CLIMATIC_TERRAIN.contains(path);
            case "untouched_nature":
                return path.startsWith("unlog") && material == Material.WOOD || UNTOUCHED_SOIL.contains(path);
            case "tfc":
                return tfcTerrain(path);
            default:
                return false;
        }
    }

    private static boolean tfcTerrain(String p) {
        return p.startsWith("grass/") || p.startsWith("dry_grass/") || p.startsWith("dirt/") || p.startsWith("raw/")
                || p.startsWith("gravel/") || p.startsWith("sand/") || p.startsWith("path/") || p.startsWith("plants/")
                || p.startsWith("wood/log/") || p.startsWith("wood/leaves/");
    }

    private String localRock(int x, int z) {
        int y = bed(x, z);
        for (int h = y; h >= Math.max(1, y - 7); h--) {
            ResourceLocation id = world.getBlockState(pos.setPos(x, h, z)).getBlock().getRegistryName();
            if (id == null || !id.getNamespace().equals("tfc")) continue;
            String[] parts = id.getPath().split("/");
            if (parts.length == 2 && (parts[0].equals("grass") || parts[0].equals("dirt") || parts[0].equals("raw") ||
                    parts[0].equals("path") || parts[0].equals("gravel")))
                return parts[1];
        }
        return "andesite";
    }

    private IBlockState tfcBlock(LegacyRoads.Material mat, int x, int z) {
        String name;
        switch (mat) {
            case STONE:
                name = "bricks/andesite";
                break;
            case DRESSED:
                name = "smooth/andesite";
                break;
            case COBBLE:
            case WORN:
                name = "cobble/andesite";
                break;
            case SLIM_POST:
                name = "wood/fence/spruce";
                break;
            case EARTH:
                name = "dirt/" + localRock(x, z);
                break;
            case GRAVEL:
                name = "gravel/" + localRock(x, z);
                break;
            case PATH:
                name = "path/" + localRock(x, z);
                break;
            case FILL:
                name = "raw/andesite";
                break;
            case PLANK:
                name = "wood/planks/spruce";
                break;
            case BEAM:
            case POST:
                name = "wood/log/spruce";
                break;
            case LOW_TIMBER:
                name = "slab/wood/spruce";
                break;
            case LOW_STONE:
                name = "slab/bricks/andesite";
                break;
            case TIMBER_STAIR:
                name = "stairs/wood/spruce";
                break;
            case STAIR:
                name = "stairs/bricks/andesite";
                break;
            default:
                throw new AssertionError(mat);
        }
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("tfc", name));
        if (block == null || block == Blocks.AIR)
            throw new IllegalStateException("Missing TFC road material " + name);
        return block.getDefaultState();
    }

    private IBlockState block(LegacyRoads.Material mat, int x, int z) {
        if (mat == LegacyRoads.Material.BANK_SURFACE) return world.getBlockState(new BlockPos(x, bed(x, z), z));
        if (mat == LegacyRoads.Material.AIR) return Blocks.AIR.getDefaultState();
        if (survey.tfc) return tfcBlock(mat, x, z);
        switch (mat) {
            case STONE:
                return Blocks.STONEBRICK.getDefaultState();
            case DRESSED:
                return Blocks.STONE.getStateFromMeta(6);
            case WORN:
                return Blocks.STONEBRICK.getStateFromMeta(2);
            case COBBLE:
                return Blocks.COBBLESTONE.getDefaultState();
            case SLIM_POST:
                return Blocks.SPRUCE_FENCE.getDefaultState();
            case EARTH:
                return Blocks.DIRT.getStateFromMeta(1);
            case GRAVEL:
                return Blocks.GRAVEL.getDefaultState();
            case PATH:
                return Blocks.GRASS_PATH.getDefaultState();
            case FILL:
                return Blocks.STONE.getDefaultState();
            case PLANK:
                return Blocks.PLANKS.getStateFromMeta(1);
            case POST:
            case BEAM:
                return Blocks.LOG.getStateFromMeta(1);
            case LOW_TIMBER:
                return Blocks.WOODEN_SLAB.getStateFromMeta(1);
            case LOW_STONE:
                return Blocks.STONE_SLAB.getStateFromMeta(5);
            case TIMBER_STAIR:
                return Blocks.SPRUCE_STAIRS.getDefaultState();
            case STAIR:
                return Blocks.STONE_BRICK_STAIRS.getDefaultState();
            default:
                throw new AssertionError(mat);
        }
    }

    @Override
    public void put(int x, int y, int z, LegacyRoads.Material mat, int dx, int dz) {
        IBlockState state = block(mat, x, z);
        if (state.getBlock() instanceof BlockStairs) state = state.withProperty(BlockStairs.FACING,
                dx > 0 ? EnumFacing.EAST : dx < 0 ? EnumFacing.WEST : dz > 0 ? EnumFacing.SOUTH : EnumFacing.NORTH);
        if (mat == LegacyRoads.Material.BEAM && state.getPropertyKeys().contains(BlockLog.LOG_AXIS))
            state = state.withProperty(BlockLog.LOG_AXIS, dx == 0 ? BlockLog.EnumAxis.X : BlockLog.EnumAxis.Z);
        world.setBlockState(pos.setPos(x, y, z), state, 18);
        switch (mat) {
            case STONE:
            case DRESSED:
            case WORN:
            case COBBLE:
            case GRAVEL:
            case PATH:
            case EARTH:
                ClassicChunks.floor(world, x, y, z);
                break;
            default:
                break;
        }
    }

    @Override
    public void lighthouse(PierLayout p, int tileX, int tileZ) {
        Rotation rotation = p.eastWest()
                ? (p.outward() > 0 ? Rotation.NONE : Rotation.CLOCKWISE_180)
                : (p.outward() > 0 ? Rotation.CLOCKWISE_90 : Rotation.COUNTERCLOCKWISE_90);
        EnumFacing side = p.eastWest() ? (p.side() > 0 ? EnumFacing.SOUTH : EnumFacing.NORTH)
                : (p.side() > 0 ? EnumFacing.EAST : EnumFacing.WEST);
        Mirror mirror = rotation.rotate(EnumFacing.SOUTH) == side
                ? Mirror.NONE
                : Mirror.LEFT_RIGHT;
        PlacementSettings settings = new PlacementSettings().setMirror(mirror).setRotation(rotation)
                .setIgnoreEntities(true).setBoundingBox(new StructureBoundingBox(
                        tileX, 1, tileZ, tileX + 15, 254, tileZ + 15));
        Point start = p.point(0, PierLayout.MIN_SIDE);
        String template = survey.tfc ? "tfc/coastal_lighthouse" : "coastal_lighthouse";
        WorldServer server = (WorldServer) world;
        server.getStructureTemplateManager().getTemplate(server.getMinecraftServer(),
                new ResourceLocation(ClassicRoadMod.ID, template)).addBlocksToWorld(world,
                        new BlockPos(start.x(), p.deck() + 1, start.z()), settings, 18);
    }

    @Override
    public void waypost(int x, int y, int z, Spur destination) {
        ClassicWaypost.place(world, new BlockPos(x, y, z), survey.tfc, destination);
    }
}
