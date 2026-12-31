package dev.fourwinds.roads;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.material.Fluid;

public final class RoadApi {
    public static final Registry<Block> BLOCKS = BuiltInRegistries.BLOCK;
    static final Registry<Feature<?>> FEATURES = BuiltInRegistries.FEATURE;
    public static final ResourceKey<Registry<Block>> BLOCK = Registries.BLOCK;
    public static final ResourceKey<Registry<Fluid>> FLUID = Registries.FLUID;
    public static final ResourceKey<Registry<Biome>> BIOME = Registries.BIOME;
    public static final ResourceKey<Registry<Structure>> STRUCTURE = Registries.STRUCTURE;
    static final ResourceKey<Registry<PlacedFeature>> PLACED_FEATURE = Registries.PLACED_FEATURE;

    public static ResourceLocation blockId(Block block) { return BLOCKS.getKey(block); }
    public static boolean replaceable(BlockState state) { return state.canBeReplaced(); }
    public static boolean solid(BlockState state) { return state.isSolid(); }
    public static boolean liquid(BlockState state) { return state.liquid(); }
    public static BlockState readBlock(ServerLevel level, CompoundTag tag) { return NbtUtils.readBlockState(level.holderLookup(BLOCK), tag); }
    public static void writeSign(WorldGenRegion level, CompoundTag tag, List<Component> front, List<Component> back) {
        tag.put("front_text", RoadVersion.signText(level, front));
        tag.put("back_text", RoadVersion.signText(level, back));
    }
    public static <T> Registry<T> registry(RegistryAccess access, ResourceKey<Registry<T>> key) { return access.registryOrThrow(key); }
    public static <T> Optional<HolderSet.Named<T>> tag(Registry<T> registry, TagKey<T> key) { return registry.getTag(key); }
    public static <T> Holder<T> holder(Registry<T> registry, ResourceKey<T> key) { return registry.getHolderOrThrow(key); }
    public static <T> Optional<ResourceKey<T>> key(Registry<T> registry, T value) { return registry.getResourceKey(value); }
    public static boolean plant(BlockState state) { return state.getBlock() instanceof BushBlock; }
}
