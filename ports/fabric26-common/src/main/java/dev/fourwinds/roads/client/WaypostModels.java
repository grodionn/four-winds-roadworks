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
import net.fabricmc.loader.api.FabricLoader;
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
 * Loads the waypost timber turned to each quarter, and lets every standing sign's model draw that timber in place
 * of the board when the sign is a waypost.
 */
public final class WaypostModels implements ClientModInitializer {
    private static final OctahedralGroup[] QUARTERS = {OctahedralGroup.IDENTITY, OctahedralGroup.BLOCK_ROT_Y_90,
            OctahedralGroup.BLOCK_ROT_Y_180, OctahedralGroup.BLOCK_ROT_Y_270};
    @SuppressWarnings("unchecked")
    private static final ExtraModelKey<BlockStateModelPart>[] KEYS = new ExtraModelKey[16];

    static {
        for (int i = 0; i < KEYS.length; i++) {
            int index = i;
            KEYS[i] = ExtraModelKey.create(() -> FourWinds.ID + " waypost " + index);
        }
    }

    private static int index(boolean tfc, boolean crossing, int quarter) { return (tfc ? 8 : 0) + (crossing ? 4 : 0) + quarter; }

    @Override
    public void onInitializeClient() {
        boolean withTfc = FabricLoader.getInstance().isModLoaded("tfc");
        ModelLoadingPlugin.register(context -> {
            for (boolean tfc : new boolean[] {false, true}) {
                if (tfc && !withTfc) continue;
                for (boolean crossing : new boolean[] {false, true}) for (int q = 0; q < 4; q++) {
                    var rotation = BlockModelRotation.get(QUARTERS[q]);
                    var id = WaypostModelIds.get(tfc, crossing);
                    context.addModel(KEYS[index(tfc, crossing, q)], new SimpleUnbakedExtraModel<>(id,
                            (model, baker) -> SimpleModelWrapper.bake(baker, id, rotation)));
                }
            }
            context.modifyBlockModelAfterBake().register((model, ctx) ->
                    ctx.state().getBlock() instanceof StandingSignBlock ? new Waypost(model) : model);
        });
        WaypostRenderer.timber = (tfc, crossing, quarter) ->
                ((FabricModelManager)Minecraft.getInstance().getModelManager()).getModel(KEYS[index(tfc, crossing, quarter)]);
    }

    /** A standing sign's model that draws a waypost's timber instead of the board. */
    private static final class Waypost extends WrapperBlockStateModel {
        Waypost(BlockStateModel wrapped) { super(wrapped); }

        @Override
        public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                Predicate<Direction> cullTest) {
            var part = WaypostRenderer.part(level, pos);
            if (part != null) part.emitQuads(emitter, cullTest);
            else super.emitQuads(emitter, level, pos, state, random, cullTest);
        }

        // A waypost's geometry depends on its sign's text, so it is never shared with another block's.
        @Override
        public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
            return null;
        }
    }
}
