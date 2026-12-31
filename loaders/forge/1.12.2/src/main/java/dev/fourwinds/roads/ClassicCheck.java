package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Run with {@code -Dfourwinds.rammerCheck=true} on a disposable Forge server. The test player paves near spawn.
 */
abstract class ClassicCheck<W, P, S, G, I, K> {
    static final boolean ENABLED = Boolean.getBoolean("fourwinds.rammerCheck");
    static final Logger LOG = LogManager.getLogger("Four Winds Roadworks");
    private static final int HALF = 150, Y0 = 30, Y1 = 160;
    private volatile int claimFrom = Integer.MAX_VALUE, claimTo = Integer.MIN_VALUE;
    private int failures;
    private long breaks, places;
    final RammerPlatform<W, P, S, G, I, K> mc;
    final RoadLaying<W, P, S, G, I, K> laying;

    ClassicCheck(RammerPlatform<W, P, S, G, I, K> mc, RoadLaying<W, P, S, G, I, K> laying) {
        this.mc = mc;
        this.laying = laying;
    }

    abstract W overworld();

    abstract int[] spawn();

    abstract int top(W world);

    abstract P walker(W world);

    abstract void loadChunk(W world, int cx, int cz);

    /** The first free height above the ground, or above the leaves too. */
    abstract int height(W world, int x, int z, boolean leaves);

    abstract void setPos(P walker, double x, double y, double z, float yaw);

    abstract void setFlying(P walker, boolean flying);

    abstract void clearInventory(P walker);

    abstract void add(P walker, I stack);

    abstract I slot(P walker, int index);

    abstract int count(P walker, K kind);

    abstract I dirt(int count);

    /** Earth in a stack that is not a block: a flint is the gravel it came from, a clay ball a quarter of a block. */
    abstract double otherEarth(I stack);

    abstract I rammer(RoadGrade grade);

    abstract K material(RoadGrade grade);

    abstract I pack();

    abstract boolean edge(S state);

    abstract String groundName(G ground);

    /** Counts the walker's breaks and placings, and refuses a placing where {@code claimed} says so. */
    abstract void watch(P walker, Runnable onBreak, Runnable onPlace, java.util.function.IntPredicate claimedX);

    /** Every recipe of ours loads with something in each slot: id to report; fails through {@link #expect}. */
    abstract void recipes();

    /** The pack is filled and emptied by clicks; a burnt pack drops what it held. */
    abstract void pack(W world, P walker, int x, int y, int z);

    /** Road blocks drop what their ground drops. */
    abstract void drops(W world, int x, int y, int z);

    /** A real explosion: the items it dropped. */
    abstract Map<String, Integer> explode(W world, int x, int y, int z);

    abstract void command(String command);

    abstract boolean gameRuleOn(W world);

    abstract Object server();

    abstract void halt();

    final void run() {
        RoadLaying.hardName = state -> String.valueOf(state);
        try {
            check();
        } catch (RuntimeException e) {
            failures++;
            LOG.error("Rammer check: failed", e);
        }
        LOG.info("Rammer check: {}", failures == 0 ? "PASSED" : "FAILED " + failures);
        if (Boolean.getBoolean("fourwinds.rammerCheck.exit")) halt();
    }

    void expect(boolean ok, String what) {
        if (!ok) {
            failures++;
            LOG.error("Rammer check: NOT TRUE: {}", what);
        }
    }

    private void check() {
        W level = overworld();
        int[] spawn = spawn();
        P walker = walker(level);
        int x0 = spawn[0] - HALF, x1 = spawn[0] + HALF, z0 = spawn[1];
        watch(walker, () -> breaks++, () -> places++, x -> x >= claimFrom && x <= claimTo);
        recipes();
        pack(level, walker, spawn[0], top(level) - 3, spawn[1]);
        if ("items".equals(System.getProperty("fourwinds.rammerCheck.only"))) return;

        checkLane(level, walker, x0, x1, z0);
        checkHighway(level, walker, x0, x1, z0);
        checkMaterials(level, walker, x0, x1, z0);
        checkFlight(level, walker, x0, x1, z0);
        drops(level, spawn[0], top(level) - 3, spawn[1]);
        checkExplosion(level, spawn[0], z0);
        checkClaim(level, walker, x0, x1, z0, spawn[0]);
        checkSwitch(level);
    }

    private void checkLane(W level, P walker, int x0, int x1, int z0) {
        preload(level, x0, x1, z0);
        clearInventory(walker);
        for (int i = 0; i < 4; i++)
            add(walker, dirt(64));
        double before = earthInWorld(level, x0, x1, z0) + earthInInventory(walker);
        long laid = RoadLaying.laid, dug = RoadLaying.dug, breaks0 = breaks, places0 = places;
        long nanos = walk(level, walker, RoadGrade.TRACK, x0, x1, z0, true, 0);
        long trackLaid = RoadLaying.laid - laid;
        List<int[]> track = scan(level, x0, x1, z0);
        LOG.info(
                "Rammer check: track laid {} columns over {} m; laying took {} ms, {} us a column; dug {}, banked {}, half "
                        + "blocks {}, tried again {}; columns left: {} no ground, {} in the way {}, {} too deep or high, {} water, "
                        + "{} no earth, {} generated road; found {}",
                trackLaid, x1 - x0, nanos / 1_000_000,
                trackLaid == 0 ? 0 : nanos / 1000.0 / trackLaid, RoadLaying.dug, RoadLaying.banked, RoadLaying.halves,
                RoadLaying.retried, RoadLaying.noGround, RoadLaying.notSoft, RoadLaying.HARD, RoadLaying.tooFar,
                RoadLaying.wet, RoadLaying.noEarth, RoadLaying.existing, count(level, track));
        expect(trackLaid > 100, "a track of more than 100 columns was laid");
        LOG.info("Rammer check: events for the track: {} break, {} place", breaks - breaks0, places - places0);
        expect(breaks - breaks0 >= RoadLaying.dug - dug, "every block dug was asked with a break event");
        expect(places - places0 >= trackLaid, "every column laid posted a place event");
        expect(edges(level, track) > 0 && edges(level, track) < track.size(), "the track has edges and a middle");
        if (!RoadLaying.EARTHWORKS.get())
            expect(RoadLaying.dug == 0 && RoadLaying.banked == 0 && RoadLaying.halves == 0,
                    "without earthworks nothing is dug, banked or laid as a half block");
        double after = earthInWorld(level, x0, x1, z0) + earthInInventory(walker);
        LOG.info("Rammer check: earth before {} and after {} (world and inventory)", before, after);
        expect(Math.abs(before - after) < 0.01, "no earth made or lost by the track");
        laid = RoadLaying.laid;
        dug = RoadLaying.dug;
        long banked = RoadLaying.banked;
        RoadLaying.HARD.clear();
        nanos = walk(level, walker, RoadGrade.LANE, x0, x1, z0, true, 0);
        LOG.info("Rammer check: lane laid {} columns, {} us a column; dug {}, banked {}; in the way {}",
                RoadLaying.laid - laid,
                nanos / 1000.0 / Math.max(1, RoadLaying.laid - laid), RoadLaying.dug - dug, RoadLaying.banked - banked,
                RoadLaying.HARD);
        double afterLane = earthInWorld(level, x0, x1, z0) + earthInInventory(walker);
        LOG.info("Rammer check: earth after the lane {}", afterLane);
        expect(Math.abs(before - afterLane) < 0.01, "no earth made or lost by the lane");
        List<int[]> lane = scan(level, x0, x1, z0);
        long tracksLeft = 0;
        for (int[] p : lane)
            if (grade(level, p) == RoadGrade.TRACK) tracksLeft++;
        LOG.info("Rammer check: lane over the track: {} road blocks, {} still track", lane.size(), tracksLeft);
        expect(lane.size() >= track.size(), "the lane covers at least the track");
        checkUpgrade(level, track, RoadGrade.LANE);
    }

    private void checkHighway(W level, P walker, int x0, int x1, int z0) {
        int rz = z0 - 60;
        clearInventory(walker);
        for (int i = 0; i < 4; i++)
            add(walker, dirt(64));
        long laid = RoadLaying.laid;
        long dug = RoadLaying.dug;
        long nanos = walk(level, walker, RoadGrade.ROAD, x0, x1, rz, true, 0);
        List<int[]> road = scan(level, x0, x1, rz);
        LOG.info("Rammer check: road laid {} columns, {} us a column, dug {}; found {}, {} of them edge",
                RoadLaying.laid - laid,
                nanos / 1000.0 / Math.max(1, RoadLaying.laid - laid), RoadLaying.dug - dug, count(level, road),
                edges(level, road));
        expect(RoadLaying.laid - laid > 100, "a road of more than 100 columns was laid");
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.HIGHWAY, x0, x1, rz, true, 0);
        List<int[]> highway = scan(level, x0, x1, rz);
        long notHighway = 0;
        for (int[] p : highway)
            if (grade(level, p) != RoadGrade.HIGHWAY) notHighway++;
        LOG.info("Rammer check: highway laid {} columns over the road; {} road blocks, {} not highway",
                RoadLaying.laid - laid,
                highway.size(), notHighway);
        expect(highway.size() >= road.size(), "the highway covers at least the road");
        checkUpgrade(level, road, RoadGrade.HIGHWAY);
    }

    private void checkUpgrade(W level, List<int[]> original, RoadGrade expected) {
        // Counting the new shoulder alone would pass even if every old block kept its original grade.
        int upgraded = 0;
        for (int[] pos : original)
            if (grade(level, pos) == expected) upgraded++;
        LOG.info("Rammer check: {} of {} original blocks now have grade {}", upgraded, original.size(), expected);
        expect(upgraded > 0, "the second pass upgraded existing blocks to " + expected);
    }

    private void checkMaterials(W level, P walker, int x0, int x1, int z0) {
        int ez = z0 - 120;
        clearInventory(walker);
        long followed = RoadLaying.followed, noEarth = RoadLaying.noEarth;
        long laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, ez, true, 0);
        LOG.info("Rammer check: track without earth laid {} columns, {} short of earth, {} on the ground",
                RoadLaying.laid - laid, RoadLaying.noEarth - noEarth, RoadLaying.followed - followed);
        expect(RoadLaying.followed - followed >= RoadLaying.noEarth - noEarth,
                "a column short of earth still gets road");

        int pz = z0 + 120;
        clearInventory(walker);
        laid = RoadLaying.laid;
        long noPaving = RoadLaying.noPaving;
        walk(level, walker, RoadGrade.TRACK, x0, x1, pz, false, 0);
        LOG.info("Rammer check: track without roadbed laid {} columns, {} short of paving", RoadLaying.laid - laid,
                RoadLaying.noPaving - noPaving);
        expect(RoadLaying.laid == laid && RoadLaying.noPaving > noPaving, "no road without paving");

        clearInventory(walker);
        I pack = pack();
        mc.setContents(pack, Paving.Contents.<K>empty().add(material(RoadGrade.TRACK), 64));
        add(walker, pack);
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, z0 - 180, false, 0);
        int left = mc.contents(slot(walker, 0)).total();
        LOG.info("Rammer check: track from a pack of 64 roadbed laid {} columns, {} left in the pack",
                RoadLaying.laid - laid, left);
        expect(RoadLaying.laid - laid > 0 && RoadLaying.laid - laid + left == 64,
                "a pack's paving is used one for each block of road");
    }

    private void checkFlight(W level, P walker, int x0, int x1, int z0) {
        clearInventory(walker);
        setFlying(walker, true);
        long laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, z0 - 240, true, 0);
        long low = RoadLaying.laid - laid;
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, z0 - 300, true, 1);
        long high = RoadLaying.laid - laid;
        setFlying(walker, false);
        LOG.info("Rammer check: flying at ground level laid {} columns, a block above the ground {}", low, high);
        expect(low > 0 && high == 0, "flying lays road at ground level and none above it");
    }

    private void checkExplosion(W level, int x, int z0) {
        List<int[]> middle = scan(level, x - 2, x + 2, z0);
        expect(!middle.isEmpty(), "a paved section is available for the explosion");
        if (!middle.isEmpty()) {
            int[] m = middle.get(0);
            Map<String, Integer> items = explode(level, m[0], m[1], m[2]);
            LOG.info("Rammer check: explosion at {} {} {} dropped {}", m[0], m[1], m[2], items);
            boolean ours = false;
            for (String k : items.keySet())
                ours |= k.startsWith("fourwindsroadworks");
            expect(!ours, "no road item or paving from an explosion");
        }
    }

    private void checkClaim(W level, P walker, int x0, int x1, int z0, int x) {
        int cz = z0 + 60;
        claimFrom = x - 20;
        claimTo = x + 20;
        clearInventory(walker);
        walk(level, walker, RoadGrade.TRACK, x0, x1, cz, true, 0);
        int inside = 0, outside = 0;
        for (int[] s : scan(level, x0, x1, cz)) {
            if (s[0] >= claimFrom && s[0] <= claimTo)
                inside++;
            else
                outside++;
        }
        claimFrom = Integer.MAX_VALUE;
        claimTo = Integer.MIN_VALUE;
        LOG.info("Rammer check: claim from x {} to {}: {} road blocks inside, {} outside", x - 20, x + 20,
                inside, outside);
        expect(inside == 0, "nothing is laid inside a claim");
        expect(outside > 100, "the road goes on outside the claim");
    }

    private void checkSwitch(W level) {
        command("fourwinds rammers off");
        boolean offWorks = !RoadLaying.enabled();
        command("fourwinds rammers on");
        LOG.info("Rammer check: /fourwinds rammers off stops them: {}, on starts them again: {}", offWorks,
                RoadLaying.enabled());
        expect(offWorks && RoadLaying.enabled(), "the operator's switch works");
        LOG.info("Rammer check: roads in the world {}, game rule generateFourWindsRoads {}", RoadConfig.ROADS.get(),
                gameRuleOn(level));

        LOG.info("Rammer check: budget {} us a tick at the current tick time of {} ms",
                laying.budgetNanos(server()) / 1000,
                mc.tickMillis(server()));
    }

    private void preload(W level, int x0, int x1, int z0) {
        for (int x = x0 - 48; x <= x1 + 48; x += 16)
            for (int z = z0 - 64; z <= z0 + 64; z += 16)
                loadChunk(level, x >> 4, z >> 4);
    }

    // Soft ground and laid road in the area round the line, each one block.
    private double earthInWorld(W level, int x0, int x1, int z0) {
        double n = 0;
        for (int x = x0 - 8; x <= x1 + 8; x++)
            for (int z = z0 - 24; z <= z0 + 24; z++)
                for (int y = Y0; y <= Y1; y++) {
                    S s = mc.state(level, x, y, z);
                    if (mc.roadGrade(s) != null || mc.workable(s, RoadGrade.LANE)) n++;
                }
        return n;
    }

    private double earthInInventory(P walker) {
        double n = 0;
        for (I s : mc.mainItems(walker)) {
            if (laying.earth(s, RoadGrade.LANE) != null)
                n += mc.count(s);
            else
                n += otherEarth(s);
        }
        return n;
    }

    // Walks the stand-in east along the line z = z0 + 12 sin(x / 25), a quarter of a block a tick, keeping the paving
    // topped up; with the feet {@code above} blocks over the ground (and then over the leaves). Returns the nanoseconds
    // spent following and laying, without loading chunks.
    private long walk(W level, P walker, RoadGrade grade, int x0, int x1, int z0, boolean paving, double above) {
        RoadLaying<W, P, S, G, I, K>.Crew crew = laying.crew(walker, grade, rammer(grade));
        preload(level, x0, x1, z0);
        long nanos = 0;
        for (double x = x0; x <= x1; x += 0.25) {
            double z = z0 + 12 * Math.sin(x / 25);
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
            loadChunk(level, bx >> 4, bz >> 4);
            int y = height(level, bx, bz, false);
            // Above the ground: above every column the walker's feet cover, and above the leaves, as a flying player
            // who brushes the slope beside them or a leaf is held to be on the ground.
            if (above > 0) for (double cx : new double[]{x - 0.3, x + 0.3})
                for (double cz : new double[]{z - 0.3, z + 0.3})
                    y = Math.max(y, height(level, (int) Math.floor(cx), (int) Math.floor(cz), true));
            setPos(walker, x, y + above, z, -90);
            if (paving && count(walker, material(grade)) < 64) add(walker, mc.stack(material(grade), 64));
            long t = System.nanoTime();
            crew.follow(walker);
            while (!crew.queue.isEmpty())
                crew.layNext();
            nanos += System.nanoTime() - t;
        }
        long t = System.nanoTime();
        crew.queue.addAll(crew.retry);
        crew.retry.clear();
        while (!crew.queue.isEmpty())
            crew.layNext();
        crew.endStretch();
        return nanos + System.nanoTime() - t;
    }

    // The top road block of every column round the line: x, y, z.
    private List<int[]> scan(W level, int x0, int x1, int z0) {
        List<int[]> out = new ArrayList<>();
        for (int x = x0 - 4; x <= x1 + 4; x++) {
            for (int z = z0 - 18; z <= z0 + 18; z++) {
                int top = height(level, x, z, false);
                for (int y = top; y >= top - 3; y--) {
                    if (mc.roadGrade(mc.state(level, x, y, z)) != null) {
                        out.add(new int[]{x, y, z});
                        break;
                    }
                }
            }
        }
        return out;
    }

    private RoadGrade grade(W level, int[] p) { return mc.roadGrade(mc.state(level, p[0], p[1], p[2])); }

    private long edges(W level, List<int[]> road) {
        long n = 0;
        for (int[] p : road)
            if (edge(mc.state(level, p[0], p[1], p[2]))) n++;
        return n;
    }

    private Map<String, Long> count(W level, List<int[]> road) {
        Map<String, Long> out = new TreeMap<>();
        for (int[] p : road) {
            G ground = mc.keptGround(level, p[0], p[1], p[2]);
            out.merge(mc.noGround(ground) ? "none" : groundName(ground), 1L, Long::sum);
        }
        return out;
    }
}
