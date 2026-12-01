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
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.DelegateBlockStateModel;
import net.neoforged.neoforge.client.model.standalone.SimpleUnbakedStandaloneModel;
import net.neoforged.neoforge.client.model.standalone.StandaloneModelKey;

/**
 * Loads the waypost timber turned to each quarter, and lets every standing sign's model draw that timber in place
 * of the board when the sign is a waypost.
 */
@EventBusSubscriber(modid = FourWinds.ID, value = Dist.CLIENT)
public final class WaypostModels {
    private static final OctahedralGroup[] QUARTERS = {OctahedralGroup.IDENTITY, OctahedralGroup.BLOCK_ROT_Y_90,
            OctahedralGroup.BLOCK_ROT_Y_180, OctahedralGroup.BLOCK_ROT_Y_270};
    @SuppressWarnings("unchecked")
    private static final StandaloneModelKey<BlockStateModelPart>[] KEYS = new StandaloneModelKey[16];

    static {
        for (int i = 0; i < KEYS.length; i++) {
            int index = i;
            KEYS[i] = new StandaloneModelKey<>(() -> FourWinds.ID + " waypost " + index);
        }
    }

    private static int index(boolean tfc, boolean crossing, int quarter) { return (tfc ? 8 : 0) + (crossing ? 4 : 0) + quarter; }

    private WaypostModels() {}

    @SubscribeEvent
    public static void register(ModelEvent.RegisterStandalone event) {
        boolean tfc = ModList.get().isLoaded("tfc");
        for (boolean t : new boolean[] {false, true}) {
            if (t && !tfc) continue;
            for (boolean crossing : new boolean[] {false, true}) for (int q = 0; q < 4; q++)
                event.register(KEYS[index(t, crossing, q)], SimpleUnbakedStandaloneModel.simpleModelWrapper(
                        WaypostModelIds.get(t, crossing), BlockModelRotation.get(QUARTERS[q])));
        }
    }

    @SubscribeEvent
    public static void wrap(ModelEvent.ModifyBakingResult event) {
        var result = event.getBakingResult();
        var parts = new BlockStateModelPart[KEYS.length];
        for (int i = 0; i < KEYS.length; i++) parts[i] = result.standaloneModels().get(KEYS[i]);
        WaypostRenderer.timber = (tfc, crossing, quarter) -> parts[index(tfc, crossing, quarter)];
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
