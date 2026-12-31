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

/**
 * Forge loads these standalone parts through synthetic block states, as vanilla does for item frames. Wrap
 * standing signs to select the post at mesh time.
 */
public final class WaypostModels {
    private static final IntegerProperty PART = IntegerProperty.create("part", 0, WaypostModelIds.COUNT - 1);
    private static final StateDefinition<Block, BlockState> PARTS =
            new StateDefinition.Builder<Block, BlockState>(Blocks.AIR).add(PART).create(Block::defaultBlockState, BlockState::new);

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

    private record Waypost(BlockStateModel delegate) implements BlockStateModel {
        @Override
        public void collectParts(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                List<BlockStateModelPart> output) {
            var part = WaypostRenderer.part(level, pos);
            if (part != null) output.add(part);
            else delegate.collectParts(level, pos, state, random, output);
        }

        @Override public void collectParts(RandomSource random, List<BlockStateModelPart> output) { delegate.collectParts(random, output); }
        @Override public Material.Baked particleMaterial() { return delegate.particleMaterial(); }
        @Override
        public Material.Baked particleMaterial(BlockAndTintGetter level, BlockPos pos, BlockState state) {
            return delegate.particleMaterial(level, pos, state);
        }
        @Override public int materialFlags() { return delegate.materialFlags(); }
    }
}
