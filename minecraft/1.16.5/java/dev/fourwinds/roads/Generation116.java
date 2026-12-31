package dev.fourwinds.roads;

import dev.fourwinds.roads.config.WorldSettings;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.ServerLevelData;

/**
 * Persist the generator choice in {@code data/fourwindsroadworks_generator.dat}. Existing 1.16.5 saves keep the
 * four original roads so new chunks line up with old ones.
 */
public final class Generation116 {
    private static final String NAME = FourWinds.ID + "_generator";
    private static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");
    private static volatile MinecraftServer server;
    private static volatile boolean classic;

    private Generation116() {}

    private static final class Choice extends SavedData {
        boolean classic;

        Choice() { super(NAME); }

        @Override
        public void load(CompoundTag tag) { classic = tag.getBoolean("classic"); }

        @Override
        public CompoundTag save(CompoundTag tag) {
            tag.putBoolean("classic", classic);
            return tag;
        }
    }

    public static void opened(ServerLevel overworld) {
        RoadGame.attach(overworld.getServer());
        var storage = overworld.getDataStorage();
        var choice = storage.get(Choice::new, NAME);
        if (choice == null) {
            choice = new Choice();
            // This hook runs before spawn selection. Only an uninitialised Overworld is known to be new.
            choice.classic = !(overworld.getLevelData() instanceof ServerLevelData data) || data.isInitialized();
            choice.setDirty();
            storage.set(choice);
        }
        classic = choice.classic;
        var settings = WorldSettings.current();
        if (settings != null) settings.setClassicRoads(classic);
        server = overworld.getServer();
        LOG.info(classic ? "This world keeps the four roads of 0.6.1 and older" : "This world gets the road network");
    }

    public static boolean classic(ServerLevel level) { return level.getServer() != server || classic; }
}
