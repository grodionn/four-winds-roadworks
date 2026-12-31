package dev.fourwinds.roads;

import java.util.List;
import java.util.Optional;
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
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.StructureFeature;
import net.minecraft.world.level.material.Fluid;

public final class RoadApi {
    public static final Registry<Block> BLOCKS = Registry.BLOCK;
    static final Registry<Feature<?>> FEATURES = Registry.FEATURE;
    public static final ResourceKey<Registry<Block>> BLOCK = Registry.BLOCK_REGISTRY;
    public static final ResourceKey<Registry<Fluid>> FLUID = Registry.FLUID_REGISTRY;
    public static final ResourceKey<Registry<Biome>> BIOME = Registry.BIOME_REGISTRY;
    // In 1.16.5 all biome variants of a village share one structure type.
    public static final ResourceKey<Registry<StructureFeature<?>>> STRUCTURE = Registry.STRUCTURE_FEATURE_REGISTRY;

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
    @SuppressWarnings("unchecked")
    public static <T> Registry<T> registry(RegistryAccess access, ResourceKey<Registry<T>> key) {
        // Structure types live in a static registry on 1.16.5.
        if (key == (Object) STRUCTURE) return (Registry<T>) Registry.STRUCTURE_FEATURE;
        return access.registryOrThrow(key);
    }
    public static <T> Optional<List<Holder<T>>> tag(Registry<T> registry, TagKey<T> key) { return Tags116.holders(registry, key); }
    public static <T> Holder<T> holder(Registry<T> registry, ResourceKey<T> key) { return new Holder<>(registry.get(key), key); }
    /**
     * Forge's 1.16.5 wrapper returns an empty result from getResourceKey.
     * Rebuild the key from the registered name instead.
     */
    public static <T> Optional<ResourceKey<T>> key(Registry<T> registry, T value) {
        return Optional.ofNullable(registry.getKey(value)).map(id -> ResourceKey.create(registry.key(), id));
    }
    public static boolean plant(BlockState state) { return state.getBlock() instanceof BushBlock; }
}
