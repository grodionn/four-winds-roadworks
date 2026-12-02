package dev.fourwinds.roads.client;

import dev.fourwinds.roads.FourWinds;
import net.minecraft.resources.Identifier;

/** The models of the wayposts, under the same names as on earlier versions. */
public final class WaypostModelIds {
    private WaypostModelIds() {}

    /** How many baked models there are: each post turned to every quarter, and each moving part once. */
    public static final int COUNT = 11;

    public static int index(WaypostPart part, int quarter) {
        int i = part.ordinal();
        return i < 2 ? i * 4 + quarter : i + 6;
    }

    public static WaypostPart part(int index) { return WaypostPart.values()[index < 8 ? index / 4 : index - 6]; }

    public static int quarter(int index) { return index < 8 ? index % 4 : 0; }

    public static Identifier get(WaypostPart part) { return FourWinds.id("block/" + part.model()); }
}
