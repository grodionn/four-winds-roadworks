package dev.fourwinds.roads.client;

import com.mojang.math.OctahedralGroup;
import dev.fourwinds.roads.FourWinds;
import java.util.List;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockModelRotation;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.DelegateBlockStateModel;
import net.neoforged.neoforge.client.model.standalone.SimpleUnbakedStandaloneModel;
import net.neoforged.neoforge.client.model.standalone.StandaloneModelKey;

/**
 * Loads the parts of the wayposts, the posts turned to each quarter, and lets every standing sign's model draw a post in place
 * of the board when the sign is a waypost.
 */
@EventBusSubscriber(modid = FourWinds.ID, value = Dist.CLIENT)
public final class WaypostModels {
    private static final OctahedralGroup[] QUARTERS = {OctahedralGroup.IDENTITY, OctahedralGroup.BLOCK_ROT_Y_90,
            OctahedralGroup.BLOCK_ROT_Y_180, OctahedralGroup.BLOCK_ROT_Y_270};
    @SuppressWarnings("unchecked")
    private static final StandaloneModelKey<BlockStateModelPart>[] KEYS = new StandaloneModelKey[WaypostModelIds.COUNT];

    static {
        for (int i = 0; i < KEYS.length; i++) {
            int index = i;
            KEYS[i] = new StandaloneModelKey<>(() -> FourWinds.ID + " waypost " + index);
        }
    }

    private WaypostModels() {}

    @SubscribeEvent
    public static void register(ModelEvent.RegisterStandalone event) {
        for (int i = 0; i < KEYS.length; i++)
            event.register(KEYS[i], SimpleUnbakedStandaloneModel.simpleModelWrapper(
                    WaypostModelIds.get(WaypostModelIds.part(i)), BlockModelRotation.get(QUARTERS[WaypostModelIds.quarter(i)])));
    }

    @SubscribeEvent
    public static void wrap(ModelEvent.ModifyBakingResult event) {
        var result = event.getBakingResult();
        var parts = new BlockStateModelPart[KEYS.length];
        for (int i = 0; i < KEYS.length; i++) parts[i] = result.standaloneModels().get(KEYS[i]);
        WaypostRenderer.timber = (part, quarter) -> parts[WaypostModelIds.index(part, quarter)];
        result.blockStateModels().replaceAll((state, model) ->
                state.getBlock() instanceof StandingSignBlock ? new Waypost(model) : model);
    }

    /** A standing sign's model that draws a waypost's timber instead of the board. */
    private static final class Waypost extends DelegateBlockStateModel {
        Waypost(BlockStateModel delegate) { super(delegate); }

        @Override
        public void collectParts(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random, List<BlockStateModelPart> parts) {
            if (!WaypostRenderer.collect(level, pos, parts)) super.collectParts(level, pos, state, random, parts);
        }
    }
}
