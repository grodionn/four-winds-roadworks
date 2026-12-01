package dev.fourwinds.roads;

import com.mojang.serialization.Codec;
import java.util.BitSet;
import java.util.List;
import net.minecraft.core.Registry;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;

public final class RoadApi {
    static final Registry<Block> BLOCKS = BuiltInRegistries.BLOCK;
    static final ResourceKey<Registry<Block>> BLOCK = Registries.BLOCK;
    static final ResourceKey<Registry<Fluid>> FLUID = Registries.FLUID;
    static final ResourceKey<Registry<Biome>> BIOME = Registries.BIOME;
    static final ResourceKey<Registry<Structure>> STRUCTURE = Registries.STRUCTURE;
    static final ResourceKey<Registry<PlacedFeature>> PLACED_FEATURE = Registries.PLACED_FEATURE;
    static final Codec<BitSet> FOOTPRINT = net.minecraft.util.ExtraCodecs.BIT_SET;

    public static Identifier blockId(Block block) { return BLOCKS.getKey(block); }
    static boolean replaceable(BlockState state) { return state.canBeReplaced(); }
    static boolean solid(BlockState state) { return state.isSolid(); }
    static boolean liquid(BlockState state) { return state.liquid(); }
    static Direction direction(int dx, int dz) {
        // One step along an axis, as the older Direction.fromDelta gave.
        if (dx == 1 && dz == 0) return Direction.EAST;
        if (dx == -1 && dz == 0) return Direction.WEST;
        if (dx == 0 && dz == 1) return Direction.SOUTH;
        if (dx == 0 && dz == -1) return Direction.NORTH;
        return null;
    }
    static BlockState readBlock(ServerLevel level, CompoundTag tag) { return NbtUtils.readBlockState(level.holderLookup(BLOCK), tag); }
    static void writeSign(WorldGenRegion level, CompoundTag tag, List<Component> front, List<Component> back) {
        tag.put("front_text", RoadVersion.signText(level, front));
        tag.put("back_text", RoadVersion.signText(level, back));
    }
    static Block block(Identifier id) { return BLOCKS.getValue(id); }
    static <T> Registry<T> registry(net.minecraft.core.RegistryAccess access, ResourceKey<Registry<T>> key) { return access.lookupOrThrow(key); }
    static net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager templates(ServerLevel level) { return level.getStructureTemplateManager(); }
    static <T> java.util.Optional<net.minecraft.core.HolderSet.Named<T>> tag(Registry<T> registry, net.minecraft.tags.TagKey<T> key) { return registry.get(key); }
    static <T> net.minecraft.core.Holder<T> holder(Registry<T> registry, ResourceKey<T> key) { return registry.getOrThrow(key); }
    /** A small plant: a flower, sapling, grass or bush that stands on the ground. Before 1.21.5 these were all BushBlocks. */
    static boolean plant(BlockState state) { return state.getBlock() instanceof net.minecraft.world.level.block.VegetationBlock; }
}
