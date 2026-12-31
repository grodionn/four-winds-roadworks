package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.network.PlanEdits;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Exercise the same preconditions used on exit, using only disposable directories. */
public final class PreviewSaveCheck {
    public static void check() throws IOException {
        Path tmp = Files.createTempDirectory(Files.createDirectories(Path.of("build", "tmp")), "road-preview-");
        String previous = System.getProperty("fourwinds.plans");
        try {
            System.setProperty("fourwinds.plans", tmp.resolve("plans").toString());
            cancellation(Files.createDirectory(tmp.resolve("new")));
            plans(tmp);
            legacyEdits(Files.createDirectory(tmp.resolve("legacy")));
            savedWorld(tmp.toAbsolutePath().normalize());
        } finally {
            if (previous == null)
                System.clearProperty("fourwinds.plans");
            else
                System.setProperty("fourwinds.plans", previous);
            try (var files = Files.walk(tmp)) {
                for (Path p : files.sorted(Comparator.reverseOrder()).toList())
                    Files.delete(p);
            }
        }
    }

    private static boolean disposable(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            return WorldPreview.emptyPreview(paths.sorted(Comparator.reverseOrder()).toList(), root);
        }
    }

    private static void cancellation(Path root) throws IOException {
        assert WorldPreview.freshFolder(root);
        for (String name : List.of("session.lock", "level.dat", "fourwinds-preview.png", "fourwinds-preview.txt"))
            Files.createFile(root.resolve(name));
        assert disposable(root);
        // A world can predate the initialization flag. Check both region layouts before any new work.
        Path old = Files.createFile(root.resolve("level.dat_old"));
        assert !WorldPreview.freshFolder(root);
        Files.delete(old);
        for (String layout : List.of("region", "dimensions/minecraft/overworld/region")) {
            Path region = Files.createDirectories(root.resolve(layout));
            assert !WorldPreview.freshFolder(root) : layout;
            for (String entry : List.of("r.-1.2.mca", "c.1.2.mcc", "r.0.1.mcr")) {
                Path data = Files.createFile(region.resolve(entry));
                assert !disposable(root) : data;
                Files.delete(data);
            }
            Files.delete(region);
            assert WorldPreview.freshFolder(root);
        }
        for (String entry : List.of("playerdata/player.dat", "advancements/player.json", "stats/player.json",
                "other-mod.dat")) {
            Path file = root.resolve(entry);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "keep");
            assert !disposable(root) : entry;
            assert Files.readString(file).equals("keep");
            Files.delete(file);
        }
        assert disposable(root);
    }

    private static void savedWorld(Path saves) throws IOException {
        Path world = Files.createDirectory(saves.resolve("Home"));
        Path data = Files.createDirectories(world.resolve("data/fourwindsroadworks"));
        Path level = Files.writeString(world.resolve("level.dat"), "seed one");
        Path lock = Files.writeString(world.resolve("session.lock"), "lock");
        Path pack = Files.createDirectories(world.resolve("datapacks/villages"));
        Files.writeString(pack.resolve("pack.mcmeta"), "villages");
        Files.writeString(data.resolve("settings.properties"), "naturalRoutes=true");
        Path region = Files.createDirectories(world.resolve("region")).resolve("r.0.0.mca");
        Files.writeString(region, "house and road");
        Files.writeString(Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"))
                .resolve("r.0.0.mca"), "another house");
        Files.createDirectory(world.resolve("playerdata"));
        var original = List.of(PlanEdits.parse("pave -10 5 to 82 5 via 44 12 as trunk"));
        var draft = List.of(original.get(0), PlanEdits.parse("path 2000 0 to 2200 0"));
        PlanEdits.write(data, original);
        Path file = data.resolve(PlanEdits.FILE);
        String before = Files.readString(file);
        Path scratch;
        try (var copy = SavedPlan.open(saves, world)) {
            scratch = copy.root.getParent();
            assert !scratch.equals(world) && copy.root.equals(saves.resolve(copy.levelId()).toAbsolutePath());
            assert Files.readString(copy.root.resolve("level.dat")).equals("seed one");
            assert Files.readString(copy.root.resolve("datapacks/villages/pack.mcmeta")).equals("villages");
            for (String name : List.of("region", "dimensions", "playerdata", "session.lock"))
                assert Files.notExists(copy.root.resolve(name)) : name;
            PlanEdits.write(copy.root.resolve("data/fourwindsroadworks"), draft);
        }
        assert Files.notExists(scratch) && Files.readString(file).equals(before);

        try (var copy = SavedPlan.open(saves, world)) {
            Files.writeString(level, "seed two");
            expectRefusal(copy, original, draft);
            Files.writeString(level, "seed one");
            Files.writeString(file, before + "# edited elsewhere");
            expectRefusal(copy, original, draft);
            assert Files.readString(file).endsWith("# edited elsewhere");
            Files.writeString(file, before);
            try (var channel = java.nio.channels.FileChannel.open(lock, java.nio.file.StandardOpenOption.WRITE);
                    var held = channel.lock()) {
                assert held.isValid();
                expectRefusal(copy, original, draft);
            }
            assert Files.readString(file).equals(before);
            copy.save(original, draft);
            assert PlanEdits.read(data).list.equals(draft);
        }
        assert Files.readString(region).equals("house and road");
        assert Files.readString(level).equals("seed one");
        assert Files.readString(lock).equals("lock");
        assert Files.readString(data.resolve("settings.properties")).equals("naturalRoutes=true");
        try (var copy = SavedPlan.open(saves, world)) {
            assert PlanEdits.read(copy.root.resolve("data/fourwindsroadworks")).list.equals(draft);
        }
        try (var copy = SavedPlan.open(saves, world)) {
            Path backup = Files.move(world, saves.resolve("old"));
            Files.createDirectory(world);
            Files.writeString(world.resolve("session.lock"), "other");
            expectRefusal(copy, draft, original);
            assert Files.notExists(world.resolve("data"));
            Files.delete(world.resolve("session.lock"));
            Files.delete(world);
            Files.move(backup, world);
        }
        try {
            SavedPlan.open(saves, data).close();
            throw new AssertionError("accepted a nested folder as a world");
        } catch (IOException expected) {
            assert Files.readString(region).equals("house and road");
        }
    }

    private static void expectRefusal(SavedPlan plan, List<PlanEdits.Edit> old, List<PlanEdits.Edit> edits) {
        try {
            plan.save(old, edits);
            throw new AssertionError("Replaced an occupied or changed save");
        } catch (IOException expected) {
            assert expected.getMessage() != null;
        }
    }

    private static void legacyEdits(Path folder) throws IOException {
        Path file = folder.resolve(PlanEdits.FILE);
        // The second stroke can start on the new road and run back to the first click.
        var lane = PlanEdits.parse("pave 2946 56 to 2974 56");
        assert lane.samePath(PlanEdits.parse("pave 2974 56 to 2946 56")) : "duplicate paving record";
        assert lane.samePath(PlanEdits.parse("pave road 2974 56 to road 2946 56 as lane"));
        assert !lane.samePath(PlanEdits.parse("path 2946 56 to 2974 56"));
        assert !lane.samePath(PlanEdits.parse("pave 2946 56 to 2974 56 as trunk"));
        var bend = PlanEdits.parse("pave 2946 56 to 2974 56 via 2952 62 via 2966 62 as trunk");
        assert bend.samePath(PlanEdits.parse("pave 2974 56 to 2946 56 via 2966 62 via 2952 62 as trunk"));
        assert !bend.samePath(PlanEdits.parse("pave 2974 56 to 2946 56 via 2952 62 via 2966 62 as trunk"));
        var a = List.of(PlanEdits.parse("path 0 0 to 80 0 as lane"), lane);
        var b = List.of(PlanEdits.parse("path 0 0 to 80 0 via 32 24 as trunk"), bend);
        PlanEdits.apply(folder, List.of(), a);
        assert PlanEdits.read(folder).list.equals(a);
        PlanEdits.apply(folder, a, b);
        assert PlanEdits.read(folder).list.equals(b);
        try {
            PlanEdits.apply(folder, a, List.of());
            throw new AssertionError("stale plan");
        } catch (IOException expected) {
            assert PlanEdits.read(folder).list.equals(b);
        }
        Files.writeString(file, "invalid edit");
        try {
            PlanEdits.apply(folder, List.of(), a);
            throw new AssertionError("unreadable plan");
        } catch (IOException expected) {
            assert Files.readString(file).equals("invalid edit");
        }
        PlanEdits.write(folder, b);
        PlanEdits.apply(folder, b, List.of());
        assert Files.notExists(file);
    }

    private static void plans(Path tmp) throws IOException {
        long seed = Long.MIN_VALUE;
        Point spawn = new Point(-29999984, 29999984);
        var settings = Map.of("roadSignposts", "false", "placesAllowed", "minecraft:village_plains,minecraft:igloo");
        var text = List.of("node -1 2", "road -1 2 to 300 -700", "cut onward 300 -700",
                "path road 12 0 to 300 -700 via 40 -20 as lane replaces link -1 2 300 -700");
        var edits = text.stream().map(PlanEdits::parse).toList();
        String title = "West / East";
        var export = RoadPlans.export(title, seed, spawn, settings, edits);
        assert export.written() && export.file().getParent().equals(tmp.resolve("plans"));
        var read = RoadPlans.read(export.file());
        assert read != null && read.seed() == seed && spawn.equals(read.spawn());
        assert settings.equals(read.settings()) && text.equals(read.edits());

        // A no-op export must preserve the timestamp used to select the newest plan.
        Path file = export.file();
        Files.setLastModifiedTime(file, FileTime.fromMillis(1_600_000_000_000L));
        FileTime stamp = Files.getLastModifiedTime(file);
        var repeat = RoadPlans.export(title, seed, spawn, settings, edits);
        assert !repeat.written() && file.equals(repeat.file()) && stamp.equals(Files.getLastModifiedTime(file));
        // These exports have a colliding sanitized name, another save slot or another seed.
        var collision = RoadPlans.export("West : East", seed, null, settings, List.of());
        var otherSlot = RoadPlans.export(title, "second", seed, null, settings, List.of());
        var otherSeed = RoadPlans.export(title, 42, null, settings, List.of());
        assert java.util.Set.of(file, collision.file(), otherSlot.file(), otherSeed.file()).size() == 4;
        assert RoadPlans.read(otherSeed.file()).seed() == 42 && read.equals(RoadPlans.read(file));
        var update = RoadPlans.export(title, seed, null, settings, List.of());
        assert update.written() && update.file().equals(file);
        read = RoadPlans.read(file);
        assert read.spawn() == null && read.edits().isEmpty() && read.settings().equals(settings);

        var folder = tmp.resolve("world");
        PlanEdits.write(folder, edits);
        var saved = PlanEdits.read(folder);
        assert saved.list.equals(edits) && saved.nodes().equals(List.of(new Point(-1, 2)));
        assert saved.suppressed().equals(List.of(edits.get(2).road(), edits.get(3).road()));
        assert saved.besidesPathsAndCuts().equals(edits.subList(0, 2));
        PlanEdits.write(folder, List.of());
        assert PlanEdits.read(folder).isEmpty() && Files.notExists(folder.resolve(PlanEdits.FILE));

        Path bad = tmp.resolve("broken.roadplan");
        for (String broken : List.of("seed 1", "plan 2\nseed 1", "plan 1", "plan 1\nseed 2\nseed 2",
                "plan 1\nseed 0\nspawn -29999985 0", "plan 1\nseed 2\nset roads=true\nset roads=false",
                "plan 1\nseed 1\nedit node 0 0\nedit path 0 0 to 0 0", "plan 1\nseed 1\nextra 2")) {
            Files.writeString(bad, broken);
            assert RoadPlans.read(bad) == null : broken;
        }
    }
}
