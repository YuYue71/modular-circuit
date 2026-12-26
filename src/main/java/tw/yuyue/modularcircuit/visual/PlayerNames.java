package tw.yuyue.modularcircuit.visual;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import tw.yuyue.modularcircuit.play.LocalServer;

/**
 * Resolves a player UUID to a name for entity labels (owners of pets, horses, projectiles; the last holder of a
 * dropped item). Order: a loaded player, the player list, the persistent cache (learned from every player list
 * entry seen), the integrated server's user cache (singleplayer or LAN host), a Mojang profile lookup, and last
 * the first 8 hex digits of the UUID. While a lookup is running the answer is an ellipsis.
 *
 * Threading: name() and tick() run on the client thread only. Lookups run on two single-thread daemon workers (one
 * for the profile service, so only one request is in flight, one for writing the cache file) and post results
 * back through MinecraftClient.execute. The integrated server's cache is read on its own thread, because UserCache
 * is not thread safe.
 * Risks: the profile service is rate limited by Mojang, so failures are cached for NameBook.RETRY_MS and at most
 * MAX_PENDING uuids wait at a time; with owner_lookup off nothing leaves the machine.
 * Depends on: NameBook (rules), LocalServer.integrated (user cache), Mojang session service through MinecraftClient.
 */
final class PlayerNames {
    private PlayerNames() {}
    private static final int MAX_PENDING = 32;
    private static final long WRITE_GAP_MS = 5_000;
    private static final String ELLIPSIS = "\u2026";
    private static final NameBook book = new NameBook();
    private static final Set<UUID> pending = new HashSet<>();
    private static boolean loaded, writing;
    private static long lastWrite;
    private static int clock;
    /** Set from the owner_lookup setting by EntityIds each tick: whether the profile service may be asked. */
    private static volatile boolean lookups = true;
    private static ExecutorService profiles, files;

    static void allowLookups(boolean on) { lookups = on; }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("modular_circuit").resolve("player_names.tsv");
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        try { book.load(Files.readAllLines(file(), StandardCharsets.UTF_8)); } catch (IOException | RuntimeException ignored) {}
    }

    /** Client thread, every tick: learns the player list and writes the cache file when it changed, at most every few seconds. */
    static void tick(MinecraftClient client) {
        load();
        var handler = client.getNetworkHandler();
        if (handler != null && clock++ % 40 == 0)
            for (var entry : handler.getPlayerList()) book.learn(entry.getProfile().getId(), entry.getProfile().getName());
        flush(false);
    }

    /** Writes the cache file off the client thread when it changed; force skips the debounce. */
    static void flush(boolean force) {
        long now = System.currentTimeMillis();
        if (!book.dirty() || writing || !force && now - lastWrite < WRITE_GAP_MS) return;
        var lines = book.snapshot();
        writing = true;
        lastWrite = now;
        if (files == null) files = worker("Modular Circuit name cache");
        files.execute(() -> {
            try {
                Path target = file(), temp = target.resolveSibling("player_names.tsv.tmp");
                Files.createDirectories(target.getParent());
                Files.write(temp, lines, StandardCharsets.UTF_8);
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
            } finally {
                MinecraftClient.getInstance().execute(() -> writing = false);
            }
        });
    }

    private static ExecutorService worker(String name) {
        return Executors.newSingleThreadExecutor(r -> {
            var thread = new Thread(r, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    /** The name for a uuid, never null: a name, an ellipsis while a lookup runs, else the uuid's first 8 hex digits. */
    static String name(UUID id) {
        load();
        var client = MinecraftClient.getInstance();
        if (client.world != null) {
            var player = client.world.getPlayerByUuid(id);
            if (player != null) { book.learn(id, player.getName().getString()); return player.getName().getString(); }
        }
        var handler = client.getNetworkHandler();
        var entry = handler == null ? null : handler.getPlayerListEntry(id);
        if (entry != null) { book.learn(id, entry.getProfile().getName()); return entry.getProfile().getName(); }
        String known = book.get(id);
        if (known != null) return known;
        if (pending.contains(id)) return ELLIPSIS;
        if (start(id)) return ELLIPSIS;
        return NameBook.fallback(id);
    }

    /** Starts the asynchronous steps for an unknown uuid; false when nothing can be asked (fallback text then). */
    private static boolean start(UUID id) {
        var server = LocalServer.integrated();
        long now = System.currentTimeMillis();
        boolean remote = lookups && book.mayLookup(id, now);
        // A recent failure covers the server step too, so an unknown uuid does not start a job every tick.
        if (book.failedRecently(id, now) || server == null && !remote || pending.size() >= MAX_PENDING) return false;
        pending.add(id);
        if (server == null) { profile(id); return true; }
        // Singleplayer or LAN host: the server knows every account that ever joined it, including offline ones.
        server.execute(() -> {
            var cached = server.getUserCache().getByUuid(id).orElse(null);
            String found = cached != null ? cached.getName() : null;
            var online = found != null ? null : server.getPlayerManager().getPlayer(id);
            String name = online != null ? online.getName().getString() : found;
            MinecraftClient.getInstance().execute(() -> {
                if (name != null) { book.learn(id, name); pending.remove(id); }
                else if (lookups && book.mayLookup(id, System.currentTimeMillis())) profile(id);
                else { book.failed(id, System.currentTimeMillis()); pending.remove(id); }
            });
        });
        return true;
    }

    /** One Mojang profile request at a time on the worker; the answer is cached either way. */
    private static void profile(UUID id) {
        if (profiles == null) profiles = worker("Modular Circuit profile lookup");
        var client = MinecraftClient.getInstance();
        profiles.execute(() -> {
            String name = null;
            try {
                var result = client.getSessionService().fetchProfile(id, false);
                if (result != null && result.profile() != null) name = result.profile().getName();
            } catch (RuntimeException ignored) {}
            String found = name;
            client.execute(() -> {
                pending.remove(id);
                if (found != null) book.learn(id, found);
                else book.failed(id, System.currentTimeMillis());
            });
        });
    }
}
