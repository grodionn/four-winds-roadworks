package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.config.WorldSettings;
import dev.fourwinds.roads.network.PlanEdits;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static dev.fourwinds.roads.RoadLog.LOG;

/**
 * Minecraft needs a level to query the generator. Give it a private copy of the generator inputs,
 * never the player's level. The only way back to the save is {@link #save}.
 */
final class SavedPlan implements AutoCloseable {
    private static final LinkOption NO_LINKS = LinkOption.NOFOLLOW_LINKS;
    private static final String SETTINGS = "data/" + WorldSettings.FOLDER + "/";
    private static final List<String> INPUTS = List.of("level.dat", "data/minecraft/world_gen_settings.dat",
            "data/fourwindsroadworks_generator.dat", "data/fabricDynamicRegistry.dat",
            SETTINGS + WorldSettings.FILE, SETTINGS + WorldSettings.EXPLORED, SETTINGS + WorldSettings.CHANGES,
            SETTINGS + PlanEdits.FILE);

    final Path source;
    final Path root;
    private final Object sourceKey, temporaryKey;
    private final Map<String, byte[]> snapshot = new HashMap<>();
    private boolean closed;

    private SavedPlan(Path source) throws IOException {
        this.source = source;
        sourceKey = directoryKey(source);
        // The world list only scans immediate children of saves. Keep level.dat one level further down.
        var parent = Files.createTempDirectory(source.getParent(), ".fourwinds-");
        temporaryKey = directoryKey(parent);
        root = parent.resolve("preview");
    }

    /** The vanilla Edit screen still holds the original world's lock while we take the snapshot. */
    static SavedPlan open(Path saves, Path world) throws IOException {
        Path source = world.toAbsolutePath().normalize();
        if (!saves.toAbsolutePath().normalize().equals(source.getParent()))
            throw new IOException("Expected a world in " + saves);
        var plan = new SavedPlan(source);
        try {
            for (String file : INPUTS) {
                byte[] bytes = plan.read(file);
                if (bytes == null) continue;
                Path target = plan.root.resolve(file);
                Files.createDirectories(target.getParent());
                Files.write(target, bytes, StandardOpenOption.CREATE_NEW);
                plan.snapshot.put(file, bytes);
            }
            if (!plan.snapshot.containsKey("level.dat")) throw new IOException("Missing level.dat in " + source);
            plan.copyFolder("datapacks");
            plan.copyFolder("serverconfig");
            return plan;
        } catch (IOException | RuntimeException e) {
            plan.close();
            throw e;
        }
    }

    String levelId() { return root.getParent().getFileName() + "/preview"; }

    private byte[] read(String name) throws IOException {
        Path file = source.resolve(name);
        for (Path dir = file.getParent(); !dir.equals(source); dir = dir.getParent())
            if (!Files.notExists(dir, NO_LINKS)) directoryKey(dir);
        if (Files.notExists(file, NO_LINKS)) return null;
        if (!Files.isRegularFile(file, NO_LINKS)) throw new IOException("Not a regular file: " + file);
        return Files.readAllBytes(file);
    }

    private void copyFolder(String name) throws IOException {
        Path folder = source.resolve(name);
        if (Files.notExists(folder, NO_LINKS)) return;
        directoryKey(folder);
        try (var files = Files.walk(folder)) {
            var it = files.iterator();
            while (it.hasNext()) {
                Path file = it.next();
                Path target = root.resolve(source.relativize(file));
                if (Files.isDirectory(file, NO_LINKS)) {
                    directoryKey(file);
                    Files.createDirectory(target);
                } else if (Files.isRegularFile(file, NO_LINKS))
                    Files.copy(file, target, NO_LINKS);
                else
                    throw new IOException("Cannot preview linked content: " + file);
            }
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    // A player can open the real save elsewhere or replace it with a backup while the map is open.
    synchronized void save(List<PlanEdits.Edit> original, List<PlanEdits.Edit> edits) throws IOException {
        if (closed || !sourceKey.equals(directoryKey(source))) throw new IOException("World replaced: " + source);
        try (var file = FileChannel.open(source.resolve("session.lock"), StandardOpenOption.WRITE, NO_LINKS);
                var lock = file.tryLock()) {
            if (lock == null || !sourceKey.equals(directoryKey(source))) throw new IOException("World in use: " + source);
            for (String input : INPUTS)
                if (!Arrays.equals(snapshot.get(input), read(input)))
                    throw new IOException("World changed during preview: " + input);
            PlanEdits.apply(source.resolve(SETTINGS), original, edits);
        } catch (OverlappingFileLockException e) {
            throw new IOException("World in use: " + source, e);
        }
    }

    private static Object directoryKey(Path dir) throws IOException {
        var attrs = Files.readAttributes(dir, BasicFileAttributes.class, NO_LINKS);
        if (!attrs.isDirectory() || attrs.isSymbolicLink() || attrs.isOther())
            throw new IOException("Expected a local directory: " + dir);
        return attrs.fileKey() != null ? attrs.fileKey() : attrs.creationTime();
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        Path parent = root.getParent();
        try {
            if (!temporaryKey.equals(directoryKey(parent))) return;
            List<Path> paths;
            try (var files = Files.walk(parent)) {
                paths = files.sorted(Comparator.reverseOrder()).toList();
            }
            for (Path p : paths) {
                if (!p.equals(parent) && !p.startsWith(root)) throw new IOException("Unexpected sibling: " + p);
                if (Files.isDirectory(p, NO_LINKS)) directoryKey(p);
            }
            for (Path p : paths) Files.deleteIfExists(p);
            closed = true;
        } catch (IOException | UncheckedIOException | SecurityException e) {
            LOG.warn("Could not remove the temporary road preview {}", parent, e);
        }
    }
}
