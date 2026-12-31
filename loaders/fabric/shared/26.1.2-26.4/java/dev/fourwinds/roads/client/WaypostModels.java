package dev.fourwinds.roads.client;

import com.mojang.math.OctahedralGroup;
import dev.fourwinds.roads.FourWinds;
import java.util.function.Predicate;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.model.loading.v1.ExtraModelKey;
import net.fabricmc.fabric.api.client.model.loading.v1.FabricModelManager;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.model.loading.v1.SimpleUnbakedExtraModel;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockModelRotation;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.SimpleModelWrapper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Bake each static post in four orientations. Wrap standing signs so the text can select a post at mesh time.
 */
public final class WaypostModels implements ClientModInitializer {
    private static final OctahedralGroup[] QUARTERS = {OctahedralGroup.IDENTITY, OctahedralGroup.BLOCK_ROT_Y_90,
            OctahedralGroup.BLOCK_ROT_Y_180, OctahedralGroup.BLOCK_ROT_Y_270};
    @SuppressWarnings("unchecked")
    private static final ExtraModelKey<BlockStateModelPart>[] KEYS = new ExtraModelKey[WaypostModelIds.COUNT];

    static {
        for (int i = 0; i < KEYS.length; i++) {
            int index = i;
            KEYS[i] = ExtraModelKey.create(() -> FourWinds.ID + " waypost " + index);
        }
    }

    @Override
    public void onInitializeClient() {
        ModelLoadingPlugin.register(context -> {
            for (int i = 0; i < KEYS.length; i++) {
                var rotation = BlockModelRotation.get(QUARTERS[WaypostModelIds.quarter(i)]);
                var id = WaypostModelIds.get(WaypostModelIds.part(i));
                context.addModel(KEYS[i], new SimpleUnbakedExtraModel<>(id, (model, baker) -> SimpleModelWrapper.bake(baker, id, rotation)));
            }
            context.modifyBlockModelAfterBake().register((model, ctx) ->
                    ctx.state().getBlock() instanceof StandingSignBlock ? new Waypost(model) : model);
        });
        WaypostRenderer.timber = (part, quarter) ->
                ((FabricModelManager)Minecraft.getInstance().getModelManager()).getModel(KEYS[WaypostModelIds.index(part, quarter)]);
    }

    private static final class Waypost extends WrapperBlockStateModel {
        Waypost(BlockStateModel wrapped) { super(wrapped); }

        @Override
        public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                Predicate<Direction> cullTest) {
            var part = WaypostRenderer.part(level, pos);
            if (part != null) part.emitQuads(emitter, cullTest);
            else super.emitQuads(emitter, level, pos, state, random, cullTest);
        }

        // Two signs with identical block states can have different text. Don't share their geometry.
        @Override
        public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
            return null;
        }
    }
}
