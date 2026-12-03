package dev.fourwinds.roads.client;

import dev.fourwinds.roads.FourWinds;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.client.model.data.ModelProperty;

/**
 * Loads the parts of the wayposts, the posts turned to each quarter, and lets every standing sign's model draw a post in place
 * of the board when the sign is a waypost. Forge has no way to load a model on its own, so the parts are loaded
 * through block states of a block that does not exist, the way the game loads its item frames.
 */
public final class WaypostModels {
    private static final IntegerProperty PART = IntegerProperty.create("part", 0, WaypostModelIds.COUNT - 1);
    private static final StateDefinition<Block, BlockState> PARTS =
            new StateDefinition.Builder<Block, BlockState>(Blocks.AIR).add(PART).create(Block::defaultBlockState, BlockState::new);
    private static final ModelProperty<BlockStateModelPart> TIMBER = new ModelProperty<>();

    private WaypostModels() {}

    public static void register() {
        ModelEvent.RegisterModelStateDefinitions.BUS.addListener(event -> event.register(FourWinds.id("waypost"), PARTS));
        ModelEvent.ModifyBakingResult.BUS.addListener(event -> {
            var models = event.getResults().blockStateModels();
            var parts = new BlockStateModelPart[WaypostModelIds.COUNT];
            for (int i = 0; i < parts.length; i++) {
                var model = models.get(PARTS.any().setValue(PART, i));
                if (model == null) continue;
                var found = new ArrayList<BlockStateModelPart>();
                model.collectParts(RandomSource.create(0L), found);
                if (!found.isEmpty()) parts[i] = found.get(0);
            }
            WaypostRenderer.timber = (part, quarter) -> parts[WaypostModelIds.index(part, quarter)];
            models.replaceAll((state, model) -> state.getBlock() instanceof StandingSignBlock ? new Waypost(model) : model);
        });
    }

    /** A standing sign's model that draws a waypost's timber instead of the board. */
    private record Waypost(BlockStateModel delegate) implements BlockStateModel {
        @Override public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            var part = WaypostRenderer.part(level, pos);
            return part != null ? ModelData.builder().with(TIMBER, part).build() : delegate.getModelData(level, pos, state, data);
        }

        @Override public void collectParts(RandomSource random, List<BlockStateModelPart> output, ModelData data) {
            if (data.has(TIMBER)) output.add(data.get(TIMBER));
            else delegate.collectParts(random, output, data);
        }

        @Override public void collectParts(RandomSource random, List<BlockStateModelPart> output) { delegate.collectParts(random, output); }
        @Override public Material.Baked particleMaterial() { return delegate.particleMaterial(); }
        @Override public Material.Baked particleMaterial(ModelData data) { return delegate.particleMaterial(data); }
        @Override public int materialFlags() { return delegate.materialFlags(); }
    }
}
