package tw.yuyue.origo.core;

import java.io.IOException;
import java.nio.file.*;
import java.util.Comparator;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

/**
 * The mod's folder under the game's config folder, config/origo, for every file the mod keeps (settings, keys,
 * commands, songs, books, sequences, cannons, logs).
 * Depends on: Fabric Loader's config folder. Used by: Origo (settings and commands) and every feature with files.
 * The mod was called Modular Circuit and kept its files in config/modular_circuit; it was renamed to Origo (user
 * decision; 原初 in the Chinese documents, Origo untranslated inside the mod). The first get() copies that folder to
 * config/origo when config/origo does not exist yet, so settings, keys and files carry over; the old folder stays
 * untouched, so going back to an older version still finds it as it was (without changes made since).
 */
public final class ConfigDir {
    public static final String NAME = "origo";
    static final String OLD = "modular_circuit";
    private static Path dir;

    private ConfigDir() {}

    /**
     * The folder, after the one time copy from the old name. Safe from any thread; the first call does the copy, so
     * the entrypoint calls it before anything reads a file.
     */
    public static synchronized Path get() {
        if (dir == null) {
            Path base = FabricLoader.getInstance().getConfigDir();
            dir = base.resolve(NAME);
            migrate(base.resolve(OLD), dir);
        }
        return dir;
    }

    /**
     * Copies old to now when now does not exist and old is a folder; true when it copied. The copy goes to a sibling
     * folder first and is moved into place at the end, so a copy cut short never looks like a finished one and is
     * tried again at the next start.
     * Risk: a failed copy is logged and the mod starts with default settings in now; old is kept, and since now only
     * appears once something is saved there, the copy is tried again at the next start until then.
     */
    static boolean migrate(Path old, Path now) {
        if (Files.exists(now) || !Files.isDirectory(old)) return false;
        Path temp = now.resolveSibling(now.getFileName() + ".copying");
        try {
            delete(temp);
            try (Stream<Path> all = Files.walk(old)) {
                for (Path from : (Iterable<Path>) all::iterator) {
                    Path to = temp.resolve(old.relativize(from).toString());
                    if (Files.isDirectory(from, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(to);
                    else Files.copy(from, to, StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS);
                }
            }
            Files.move(temp, now, StandardCopyOption.ATOMIC_MOVE);
            LoggerFactory.getLogger("Origo").info("Copied the settings of {} to {}", old, now);
            return true;
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger("Origo").warn("Could not copy the settings of {} to {}; starting with defaults", old, now, e);
            try { delete(temp); } catch (IOException ignored) { /* a leftover temp folder is removed at the next try */ }
            return false;
        }
    }

    /** Deletes a folder and everything in it, if it exists. Links are removed, not followed. */
    private static void delete(Path folder) throws IOException {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) return;
        try (Stream<Path> all = Files.walk(folder)) {
            for (Path p : (Iterable<Path>) all.sorted(Comparator.reverseOrder())::iterator) Files.delete(p);
        }
    }
}
