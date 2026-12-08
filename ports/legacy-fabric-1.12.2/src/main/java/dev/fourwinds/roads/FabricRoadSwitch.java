package dev.fourwinds.roads;

import net.minecraft.world.GameRuleManager;
import net.minecraft.world.World;

/**
 * The switches for the roads on Legacy Fabric 1.12.2: the settings file's {@code roads} and the game rule
 * {@code generateFourWindsRoads}, set with {@code /gamerule}. This build has no rammers: Legacy Fabric has no block-break
 * event, so a claim mod could not stop one.
 */
public final class FabricRoadSwitch {
    static final String GENERATE = "generateFourWindsRoads";

    private FabricRoadSwitch() {}

    public static void addRule(GameRuleManager rules) {
        if (!rules.contains(GENERATE)) rules.addGameRule(GENERATE, "true", GameRuleManager.VariableType.BOOLEAN);
    }

    /** Roads are built in the chunks generated now: the settings file and the game rule both allow it. */
    public static boolean generate(World world) {
        GameRuleManager rules = world.getGameRules();
        return RoadConfig.ROADS.get() && (!rules.contains(GENERATE) || rules.getBoolean(GENERATE));
    }

    /** Before the worlds load: the settings file. */
    public static void serverAboutToStart() { RoadConfig.load(); }
}
