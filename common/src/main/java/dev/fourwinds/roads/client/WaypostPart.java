package dev.fourwinds.roads.client;

import java.util.Locale;

/** The post is static. Arms and plaques rotate about separate pivots. */
public enum WaypostPart {
    VILLAGE_POST, CROSSROADS_POST, VILLAGE_ARM, VILLAGE_PLAQUE, CROSSROADS_ARM;

    /** The path of its model under {@code models/block}. */
    public String model() {
        String name = name().toLowerCase(Locale.ROOT);
        return name.replace("_", "_waypost_");
    }
}
