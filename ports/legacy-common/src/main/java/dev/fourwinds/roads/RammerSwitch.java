package dev.fourwinds.roads;

/**
 * {@code /fourwinds rammers on|off}, for operators (permission level 2): stops every rammer on the server at once, for
 * as long as it takes, and is kept with the world ({@code data/fourwindsroadworks_rammers.dat}). {@code /fourwinds
 * rammers} tells which it is. The settings file's {@code roadTools=false} stops them for good. The command itself is
 * registered by each version; what it does is here, the same on all of them.
 */
final class RammerSwitch {
    static final String NAME = "fourwindsroadworks_rammers";
    static final String KEY = "commands.fourwindsroadworks.rammers.";
    private static volatile boolean off;

    private RammerSwitch() {}

    /** Keeps the switch with the world: the version's saved data. */
    interface Store {
        boolean load();
        void save(boolean off);
    }

    /** Answers the command: a translation key, and whether everyone with the log of operators' commands sees it. */
    interface Reply {
        void send(String key, boolean broadcast);
    }

    static boolean off() { return off; }

    static void load(Store store) { off = store.load(); }
    static void unload() { off = false; }

    /** {@code /fourwinds rammers}: 1 when they work. */
    static int report(Reply reply) {
        String which = !RoadLaying.TOOLS.get() ? "settings" : off ? "off" : "on";
        reply.send(KEY + which, false);
        return off ? 0 : 1;
    }

    /** {@code /fourwinds rammers on|off}. */
    static int set(Store store, String who, boolean turnOff, Reply reply) {
        store.save(turnOff);
        off = turnOff;
        RammerLog.line(who + " turned the rammers " + (turnOff ? "off" : "on"));
        reply.send(KEY + (turnOff ? "off" : "on"), true);
        if (!RoadLaying.TOOLS.get()) reply.send(KEY + "settings", false);
        return 1;
    }
}
