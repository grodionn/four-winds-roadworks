package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * Which {@link RoadStyle} a biome belongs to, through the tags {@code fourwindsroadworks:road_style/<family>}. Each tag
 * lists the vanilla biomes, then the convention tags of Fabric ({@code c:swamp}, later {@code c:is_swamp}), Forge
 * ({@code forge:is_swamp}) and NeoForge, then a few biome mods' own ids; everything but the 1.18.2 vanilla biomes is
 * optional, so a missing biome or tag never stops a tag from loading.
 */
final class StyleBiomes {
    private static final List<TagKey<Biome>> TAGS=new ArrayList<>();
    static {
        for (RoadStyle style:RoadStyle.PRIORITY) TAGS.add(TagKey.create(RoadApi.BIOME,FourWinds.id(style.tagPath())));
    }

    private StyleBiomes() {}

    static RoadStyle classify(Holder<Biome> biome) {
        for (int i=0;i<TAGS.size();i++) if (biome.is(TAGS.get(i))) return RoadStyle.PRIORITY[i];
        return RoadStyle.TEMPERATE;
    }

    /**
     * The family under each sample of a road ({@link StyleRuns#positions}): the generator's biome on the planned centre
     * line at the planned elevation, read from the biome source alone, so no chunk needs to exist.
     */
    static int[] sample(RoadNetwork network,RouteChain road) {
        int[] at=StyleRuns.positions(road.length());
        var out=new int[at.length];
        for (int j=0;j<at.length;j++) {
            int i=road.legAt(at[j]);
            Route leg=road.leg(i);
            int t=road.row(i,at[j]);
            Point p=leg.point(t,0);
            out[j]=classify(network.places.biome(p.x(),leg.elevation(t),p.z())).ordinal();
        }
        return out;
    }
}
