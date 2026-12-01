package dev.fourwinds.roads.client;

import dev.fourwinds.roads.FourWinds;
import net.minecraft.resources.Identifier;

/** The timber models of the wayposts, under the same names as on earlier versions. */
public final class WaypostModelIds {
    private WaypostModelIds() {}

    public static Identifier get(boolean tfc, boolean crossing) {
        return FourWinds.id((tfc ? "block/tfc/" : "block/") + (crossing ? "crossroads_waypost" : "village_waypost"));
    }
}
