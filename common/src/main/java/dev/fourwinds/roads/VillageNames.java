package dev.fourwinds.roads;

import dev.fourwinds.roads.RoadLayout.Point;

/** A village has several gates. Name the centre so every approach agrees, even across a chunk boundary. */
public final class VillageNames {
    private static final String[] ROOTS = {
        "Ash", "Alder", "Apple", "Barrow", "Beech", "Birch", "Black", "Blue", "Briar", "Brook",
        "Clover", "Crow", "Deer", "Dove", "Elm", "Fern", "Fox", "Glen", "Gold", "Green",
        "Grey", "Hare", "Hawk", "Hazel", "Holly", "Ivy", "Juniper", "Lark", "Linden", "Maple",
        "Moss", "Oak", "Otter", "Pine", "Raven", "Red", "Reed", "Rose", "Rowan", "Rush",
        "Silver", "Sparrow", "Stone", "Swan", "Thorn", "White", "Willow", "Wolf"
    };
    private static final String[] ENDINGS = {
        "bank", "borough", "bourne", "bridge", "bury", "by", "cross", "dale", "den", "fall",
        "field", "ford", "gate", "grove", "hall", "ham", "haven", "hill", "holt", "hurst",
        "keep", "ley", "mere", "mill", "moor", "port", "stead", "ton", "vale", "wick", "wood", "worth"
    };

    private VillageNames() {}

    public static String at(long seed, Point centre) {
        int name = RoadLayout.roll(seed ^ 0x56494c4c414745L, centre.x(), centre.z(), ROOTS.length * ENDINGS.length);
        return ROOTS[name / ENDINGS.length] + ENDINGS[name % ENDINGS.length];
    }
}
