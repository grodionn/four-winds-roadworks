package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.*; // 1.16.5 defines TagKey here.
import java.util.Locale;
import net.minecraft.tags.*;
import net.minecraft.world.item.Item;

/**
 * Keep grades in ascending order.
 * {@link RoadLaying} compares ordinals to decide whether the rammer can upgrade a road.
 */
enum RoadGrade {
    TRACK(3, "trodden_earth", 1, 1, 0.5, false, "roadbed"),
    LANE(4, "packed_gravel", 2, 2, 1 / 3.0, false, "roadbed"),
    ROAD(5, "sett_road", 3, 3, 1 / 3.0, true, "setts"),
    HIGHWAY(5, "brick_road", 4, 4, 0.25, true, "paving_bricks");

    final int width;
    // Slab IDs append "_slab" to this block name.
    final String surface;
    // Maximum cut and fill in whole blocks.
    final int cut, fill;
    // Vertical blocks per horizontal block. RoadLaying converts this to half blocks.
    final double slope;
    final boolean rock;
    final String material;
    // Data packs can extend the paving tag without changing the default material.
    final TagKey<Item> paving;

    RoadGrade(int width, String surface, int cut, int fill, double slope, boolean rock, String material) {
        this.width = width;
        this.surface = surface;
        this.cut = cut;
        this.fill = fill;
        this.slope = slope;
        this.rock = rock;
        this.material = material;
        this.paving = ToolApi.itemTag("paving/" + name().toLowerCase(Locale.ROOT));
    }

    String key() { return name().toLowerCase(Locale.ROOT); }
}
