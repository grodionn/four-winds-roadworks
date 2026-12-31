package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.*; // 1.16.5 defines Holder and TagKey here.
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteChain;
import dev.fourwinds.roads.route.StyleRuns;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.*;
import net.minecraft.tags.*;
import net.minecraft.world.level.biome.Biome;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * Match road styles through biome tags. Loader conventions and modded biomes must stay optional so a missing
 * dependency can't invalidate the entire tag.
 */
public final class StyleBiomes {
    private static final List<TagKey<Biome>> TAGS = new ArrayList<>();
    static {
        for (RoadStyle style : RoadStyle.PRIORITY)
            TAGS.add(TagKey.create(RoadApi.BIOME, FourWinds.id(style.tagPath())));
    }

    private StyleBiomes() {}

    public static RoadStyle classify(Holder<Biome> biome) {
        for (int i = 0; i < TAGS.size(); i++)
            if (biome.is(TAGS.get(i))) return RoadStyle.PRIORITY[i];
        return RoadStyle.TEMPERATE;
    }

    /**
     * Sample the planned centre line at road height.
     * Use the biome source directly because the chunk may not exist.
     */
    static int[] sample(RoadNetwork network, RouteChain road) {
        int[] at = StyleRuns.positions(road.length());
        var out = new int[at.length];
        for (int j = 0; j < at.length; j++) {
            int i = road.legAt(at[j]);
            Route leg = road.leg(i);
            int t = road.row(i, at[j]);
            Point p = leg.point(t, 0);
            out[j] = classify(network.places.biome(p.x(), leg.elevation(t), p.z())).ordinal();
        }
        return out;
    }
}
