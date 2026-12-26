package tw.yuyue.modularcircuit.visual;

import java.util.*;

/**
 * Pure rules of the player name cache behind owner and holder labels (PlayerNames): a bounded uuid to name map that
 * keeps the most recently used entries, a record of failed profile lookups that may be retried after a pause, the
 * file format and the fallback text. No Minecraft types and no I/O, so every rule can be tested alone.
 * Depends on: nothing. Used by: PlayerNames.
 */
final class NameBook {
    /** Most names kept, in memory and in the file. */
    static final int LIMIT = 4096;
    /** A failed profile lookup is not repeated before this long has passed. */
    static final long RETRY_MS = 10 * 60_000L;
    private static final int NAME_MAX = 32;

    private final int limit;
    private final LinkedHashMap<UUID, String> names;
    private final Map<UUID, Long> failures = new HashMap<>();
    private boolean dirty;

    NameBook() { this(LIMIT); }

    NameBook(int limit) {
        this.limit = limit;
        // Access order: a read refreshes an entry, so the eldest one is the one used least recently.
        this.names = new LinkedHashMap<>(256, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<UUID, String> eldest) { return size() > NameBook.this.limit; }
        };
    }

    String get(UUID id) { return names.get(id); }

    /** Remembers a name (a successful lookup also forgets an earlier failure). Returns whether the book changed. */
    boolean learn(UUID id, String name) {
        if (id == null || !valid(name)) return false;
        failures.remove(id);
        String old = names.put(id, name);
        if (name.equals(old)) return false;
        dirty = true;
        return true;
    }

    /** Whether the Mojang profile service may be asked about this uuid at the given time (milliseconds). */
    boolean mayLookup(UUID id, long now) {
        if (!lookupable(id) || names.containsKey(id)) return false;
        Long at = failures.get(id);
        return at == null || now - at >= RETRY_MS;
    }

    void failed(UUID id, long now) {
        if (failures.size() >= limit) failures.clear();
        failures.put(id, now);
    }

    boolean failedRecently(UUID id, long now) {
        Long at = failures.get(id);
        return at != null && now - at < RETRY_MS;
    }

    /** Only version 4 uuids are real accounts; offline-mode uuids (version 3) never exist at Mojang. */
    static boolean lookupable(UUID id) { return id != null && id.version() == 4; }

    /** What to show when no name is known: the first 8 hex digits of the uuid. */
    static String fallback(UUID id) { return id.toString().substring(0, 8); }

    static boolean valid(String name) {
        if (name == null || name.isBlank() || name.length() > NAME_MAX) return false;
        for (int i = 0; i < name.length(); i++) if (Character.isISOControl(name.charAt(i))) return false;
        return true;
    }

    boolean dirty() { return dirty; }

    /** The file content, least recently used first, and clears the dirty flag. */
    List<String> snapshot() {
        var lines = new ArrayList<String>(names.size());
        for (var e : names.entrySet()) lines.add(e.getKey() + "\t" + e.getValue());
        dirty = false;
        return lines;
    }

    /** Reads lines written by snapshot; a bad line is skipped. Only the newest LIMIT entries are kept. */
    void load(List<String> lines) {
        for (var line : lines) {
            int tab = line.indexOf('\t');
            if (tab != 36) continue;
            try { learn(UUID.fromString(line.substring(0, tab)), line.substring(tab + 1)); } catch (IllegalArgumentException ignored) {}
        }
        dirty = false;
    }

    int size() { return names.size(); }
}
