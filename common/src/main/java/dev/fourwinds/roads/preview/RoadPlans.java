package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.config.SettingsPresets;
import dev.fourwinds.roads.config.WorldSettings;
import dev.fourwinds.roads.network.PlanEdits;
import dev.fourwinds.roads.network.RoadNetwork;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import static dev.fourwinds.roads.RoadLog.LOG;

/**
 * A {@code .roadplan} carries the seed, settings, edits and optional spawn from the preview to a new server
 * world. The edits use absolute coordinates, so importing a different seed would put them in the wrong places.
 */
final class RoadPlans {
    private RoadPlans() {}

    static final String SUFFIX = ".roadplan";

    record Plan(Path file, long seed, Point spawn, Map<String, String> settings, List<String> edits) {}

    record Export(Path file, boolean written) {}

    // Old exports carry the unmodified world name on their first line. Never replace a different
    // world's file, even when the filesystem folds case or both names lose the same punctuation.
    private static boolean belongsTo(Path file, String title) throws IOException {
        if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
        try (var in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return title.equals(in.readLine());
        }
    }

    /** Repeated exports must not promote an unchanged plan when servers look for the newest plan. */
    static Export export(String world, long seed, Point spawn, Map<String, String> settings, List<PlanEdits.Edit> edits)
            throws IOException {
        return export(world, world, seed, spawn, settings, edits);
    }

    static synchronized Export export(String world, String slot, long seed, Point spawn, Map<String, String> settings,
            List<PlanEdits.Edit> edits) throws IOException {
        String name = world.replaceAll("[^\\p{L}\\p{N}._-]+", "_");
        if (name.isEmpty()) name = "world";
        Path folder = RoadConfig.planFolder();
        Files.createDirectories(folder);
        String title = "# Four Winds Roadworks road plan of \"" + world.replace('\n', ' ').replace('\r', ' ') + "\".";
        if (name.codePointCount(0, name.length()) > 72) name = name.substring(0, name.offsetByCodePoints(0, 72));
        // Minecraft can give a second save with the same title and seed a different directory.
        if (!slot.equals(world)) name += "-"
                + java.util.UUID.nameUUIDFromBytes(slot.getBytes(StandardCharsets.UTF_8)).toString().substring(0, 12);
        String stem = name + "-" + seed;
        Path file = folder.resolve(stem + SUFFIX);
        for (int i = 2; !Files.notExists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                && !belongsTo(file, title); i++) {
            if (i > 10000) throw new IOException("No free road plan name for " + stem);
            file = folder.resolve(stem + "-" + i + SUFFIX);
        }
        String nl = System.lineSeparator();
        var out = new StringBuilder();
        out.append(title).append(nl)
                .append("# Put this file in config/fourwindsroadworks/plans/ of a dedicated server and set level-seed=")
                .append(seed).append(nl)
                .append("# in its server.properties: the next new world with that seed is made with these settings, road changes")
                .append(nl)
                .append("# and spawn. A world that exists already is not changed.").append(nl)
                .append("plan 1").append(nl)
                .append("seed ").append(seed).append(nl);
        if (spawn != null) out.append("spawn ").append(spawn.x()).append(' ').append(spawn.z()).append(nl);
        for (var e : settings.entrySet())
            out.append("set ").append(e.getKey()).append('=').append(e.getValue()).append(nl);
        for (var e : edits)
            out.append("edit ").append(e.text()).append(nl);
        byte[] bytes = out.toString().getBytes(StandardCharsets.UTF_8);
        if (Files.isRegularFile(file) && Files.size(file) == bytes.length
                && java.util.Arrays.equals(bytes, Files.readAllBytes(file)))
            return new Export(file, false);
        Path temp = Files.createTempFile(folder, "roadplan-", ".tmp");
        try {
            Files.write(temp, bytes);
            PlanEdits.replace(temp, file);
        } finally {
            Files.deleteIfExists(temp);
        }
        return new Export(file, true);
    }

    static Plan read(Path file) {
        try {
            boolean header = false;
            Long seed = null;
            Point spawn = null;
            var settings = new LinkedHashMap<String, String>();
            var edits = new ArrayList<String>();
            int number = 0;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                number++;
                String text = line.strip();
                if (text.isEmpty() || text.startsWith("#")) continue;
                int space = text.indexOf(' ');
                String word = space < 0 ? text : text.substring(0, space),
                        rest = space < 0 ? "" : text.substring(space + 1).strip();
                if (!header && !word.equals("plan")) throw new IllegalArgumentException("missing plan header");
                switch (word) {
                    case "plan" -> {
                        if (header || !rest.equals("1")) throw new IllegalArgumentException("invalid plan header");
                        header = true;
                    }
                    case "seed" -> {
                        if (seed != null) throw new IllegalArgumentException("duplicate seed");
                        seed = Long.parseLong(rest);
                    }
                    case "spawn" -> {
                        String[] w = rest.split("\\s+");
                        if (spawn != null || w.length != 2) throw new IllegalArgumentException("invalid spawn");
                        spawn = PlanEdits.point(w, 0);
                    }
                    case "set" -> {
                        int eq = rest.indexOf('=');
                        if (eq <= 0
                                || settings.put(rest.substring(0, eq).strip(), rest.substring(eq + 1).strip()) != null)
                            throw new IllegalArgumentException("invalid or duplicate setting on line " + number);
                    }
                    case "edit" -> {
                        if (PlanEdits.parse(rest) == null)
                            throw new IllegalArgumentException("invalid edit on line " + number);
                        edits.add(rest);
                    }
                    default -> throw new IllegalArgumentException("unknown entry on line " + number);
                }
            }
            if (seed == null) {
                LOG.warn("Road plan {} names no seed; it is not used", file);
                return null;
            }
            return new Plan(file, seed, spawn, settings, edits);
        } catch (IOException | RuntimeException e) {
            LOG.warn("Road plan {} could not be read; it is not used: {}", file, e.toString());
            return null;
        }
    }

    /**
     * Apply the newest matching plan before generating the spawn area. Return its spawn override for the caller
     * to use after vanilla picks its own.
     */
    static Point applyToNewWorld(ServerLevel level) {
        var world = WorldSettings.current();
        if (world == null || world.explored()) return null;
        if (!level.getServer().isDedicatedServer() && System.getProperty("fourwinds.plans") == null) return null;
        Path folder = RoadConfig.planFolder();
        if (!Files.isDirectory(folder)) return null;
        List<Path> files;
        try (Stream<Path> list = Files.list(folder)) {
            files = new ArrayList<>(list.filter(f -> f.getFileName().toString().endsWith(SUFFIX))
                    .collect(java.util.stream.Collectors.toList()));
        } catch (IOException e) {
            LOG.warn("Could not list the road plans in {}: {}", folder, e.toString());
            return null;
        }
        files.sort(Comparator.comparingLong(RoadPlans::modified).reversed());
        long seed = level.getSeed();
        for (Path file : files) {
            var plan = read(file);
            if (plan == null) continue;
            if (plan.seed() != seed) {
                LOG.info("Road plan {} is for seed {}, and this world's seed is {}: not used", file.getFileName(),
                        plan.seed(), seed);
                continue;
            }
            return apply(level, world, plan);
        }
        return null;
    }

    private static long modified(Path file) {
        try {
            return Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Point apply(ServerLevel level, WorldSettings world, Plan plan) {
        var edits = new ArrayList<PlanEdits.Edit>();
        for (String text : plan.edits())
            edits.add(PlanEdits.parse(text));
        try {
            PlanEdits.write(world.folder, edits);
        } catch (IOException | SecurityException e) {
            LOG.warn("Road plan {} not applied: could not write its road changes", plan.file().getFileName(), e);
            return null;
        }
        int set = 0;
        for (var e : plan.settings().entrySet()) {
            RoadConfig.Key key = null;
            for (var k : RoadConfig.all())
                if (k.name.equals(e.getKey())) key = k;
            if (key == null || !SettingsPresets.inPreset(key)) {
                LOG.warn("Road plan {}: {} is not a setting of the roads; left out", plan.file().getFileName(),
                        e.getKey());
                continue;
            }
            var outcome = world.set(key, e.getValue(), false);
            if (outcome == RoadConfig.Outcome.INVALID || outcome == RoadConfig.Outcome.FAILED)
                LOG.warn("Road plan {}: {}={} could not be set ({})", plan.file().getFileName(), e.getKey(),
                        e.getValue(), outcome);
            else
                set++;
        }
        RoadNetwork.forget(level);
        String spawn = plan.spawn() == null ? "as the game chooses it"
                : "at " + plan.spawn().x() + ", " + plan.spawn().z();
        LOG.info("Road plan {} used for this new world: {} settings, {} road changes, spawn {}",
                plan.file().getFileName(), set, edits.size(), spawn);
        return plan.spawn();
    }

    /** Use the actual road surface, including slabs, once the player has confirmed creation. */
    static boolean setSpawn(ServerLevel level, Point at) {
        int x = at.x(), z = at.z();
        if (!level.getWorldBorder().isWithinBounds(new BlockPos(x, level.getSeaLevel(), z))) return false;
        level.getChunk(x >> 4, z >> 4);
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (y <= RoadGame.minY(level) || y + 1 >= RoadGame.maxY(level)) return false;
        var feet = new BlockPos(x, y, z);
        var ground = level.getBlockState(feet.below());
        if (!RoadApi.solid(ground) || !ground.getFluidState().isEmpty()) return false;
        for (int dy = 0; dy < 2; dy++) {
            var state = level.getBlockState(feet.above(dy));
            if (!state.getFluidState().isEmpty() || !(state.isAir() || RoadApi.replaceable(state))) return false;
        }
        RoadGame.setSpawn(level, feet);
        return true;
    }
}
