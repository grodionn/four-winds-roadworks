package dev.fourwinds.roads;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.ConfiguredStructureFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.material.Fluid;

public final class RoadApi {
    public static final Registry<Block> BLOCKS = Registry.BLOCK;
    static final Registry<Feature<?>> FEATURES = Registry.FEATURE;
    public static final ResourceKey<Registry<Block>> BLOCK = Registry.BLOCK_REGISTRY;
    public static final ResourceKey<Registry<Fluid>> FLUID = Registry.FLUID_REGISTRY;
    public static final ResourceKey<Registry<Biome>> BIOME = Registry.BIOME_REGISTRY;
    public static final ResourceKey<Registry<ConfiguredStructureFeature<?, ?>>> STRUCTURE = Registry.CONFIGURED_STRUCTURE_FEATURE_REGISTRY;
    static final ResourceKey<Registry<PlacedFeature>> PLACED_FEATURE = Registry.PLACED_FEATURE_REGISTRY;

    public static ResourceLocation blockId(Block block) { return BLOCKS.getKey(block); }
    public static boolean replaceable(BlockState state) { return state.getMaterial().isReplaceable(); }
    public static boolean solid(BlockState state) { return state.getMaterial().isSolid(); }
    public static boolean liquid(BlockState state) { return state.getMaterial().isLiquid(); }
    public static BlockState readBlock(ServerLevel level, CompoundTag tag) { return NbtUtils.readBlockState(tag); }
    public static void writeSign(WorldGenRegion level, CompoundTag tag, List<Component> front, List<Component> back) {
        for (int i = 0; i < 4; i++) {
            Component line = i < front.size() ? front.get(i) : TextComponent.EMPTY;
            tag.putString("Text" + (i + 1), Component.Serializer.toJson(line));
        }
    }
    public static <T> Registry<T> registry(RegistryAccess access, ResourceKey<Registry<T>> key) { return access.registryOrThrow(key); }
    public static <T> Optional<HolderSet.Named<T>> tag(Registry<T> registry, TagKey<T> key) { return registry.getTag(key); }
    public static <T> Holder<T> holder(Registry<T> registry, ResourceKey<T> key) { return registry.getHolderOrThrow(key); }
    public static <T> Optional<ResourceKey<T>> key(Registry<T> registry, T value) { return registry.getResourceKey(value); }
    public static boolean plant(BlockState state) { return state.getBlock() instanceof BushBlock; }
}
