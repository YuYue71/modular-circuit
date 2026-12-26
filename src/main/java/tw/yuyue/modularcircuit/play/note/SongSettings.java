package tw.yuyue.modularcircuit.play.note;

import com.google.gson.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Per-song settings (2.1) in config/modular_circuit/notebot/songs.json, keyed by song file name (case ignored, as
 * the song list compares names): the Arrangement and the remembered note block stage (where it stands, and which
 * blocks the stage builder placed, so a cleanup removes only those).
 * The file is read on first use and written whole after each change, through a temporary file and a move, so a crash
 * mid-write leaves the old file. An unreadable file is moved aside to songs.json.bad instead of being overwritten.
 * Boundary: the file is untrusted input; sizes are capped, values are validated, unknown fields are ignored.
 * Depends on: Arrangement; Gson (bundled with Minecraft). Client thread only.
 */
public final class SongSettings {
    /** A block the stage builder placed: position and block id, checked again before a cleanup breaks it. */
    public record Placed(int x, int y, int z, String block) {}

    /**
     * Where a song's stage stands. world: CommandKeys.here() of the world it was built in; dimension: its id;
     * x, y, z: the block the player stands in to play; facing: the horizontal direction the corridor leaves by
     * (Direction id 2-5). placed: what the builder placed, in placing order.
     */
    public record Stage(String world, String dimension, int x, int y, int z, int facing, List<Placed> placed) {
        public Stage {
            placed = List.copyOf(placed.size() > MAX_PLACED ? placed.subList(placed.size() - MAX_PLACED, placed.size()) : placed);
        }

        public Stage withPlaced(List<Placed> list) { return new Stage(world, dimension, x, y, z, facing, list); }
    }

    private record Entry(Arrangement arrangement, Stage stage) {}

    /** RISK: a hostile or broken file must not take memory or time; larger files are treated as unreadable. */
    private static final long MAX_BYTES = 4L * 1024 * 1024;
    private static final int MAX_SONGS = 4096, MAX_PLACED = 4096;

    private final Path file;
    private final Map<String, Entry> songs = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private boolean loaded;
    /** Why the last read or write failed (exception class), or null; the screens show it. */
    private String error;

    public SongSettings(Path file) { this.file = file; }

    public String error() { return error; }

    public Arrangement arrangement(String song) {
        load();
        var e = songs.get(song);
        return e == null || e.arrangement() == null ? Arrangement.NONE : e.arrangement();
    }

    public void setArrangement(String song, Arrangement a) {
        load();
        put(song, a == null || a.isDefault() ? null : a, stage(song));
    }

    public Stage stage(String song) {
        load();
        var e = songs.get(song);
        return e == null ? null : e.stage();
    }

    public void setStage(String song, Stage s) {
        load();
        var e = songs.get(song);
        put(song, e == null ? null : e.arrangement(), s);
    }

    /** Follows a song file rename; an entry already under the new name is replaced. */
    public void rename(String from, String to) {
        load();
        var e = songs.remove(from);
        if (e == null) return;
        songs.put(to, e);
        save();
    }

    public void remove(String song) {
        load();
        if (songs.remove(song) != null) save();
    }

    private void put(String song, Arrangement a, Stage s) {
        if (a == null && s == null) songs.remove(song);
        else songs.put(song, new Entry(a, s));
        save();
    }

    // ---- file ------------------------------------------------------------------------------------------------

    private void load() {
        if (loaded) return;
        loaded = true;
        if (!Files.isRegularFile(file)) return;
        try {
            if (Files.size(file) > MAX_BYTES) throw new IOException("too large");
            var root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            if (!root.isJsonObject() || !root.getAsJsonObject().has("songs") || !root.getAsJsonObject().get("songs").isJsonObject())
                throw new IOException("no songs object");
            for (var e : root.getAsJsonObject().getAsJsonObject("songs").entrySet()) {
                if (songs.size() >= MAX_SONGS) break;
                if (e.getKey().isBlank() || e.getKey().length() > 256 || !e.getValue().isJsonObject()) continue;
                var entry = entry(e.getValue().getAsJsonObject());
                if (entry != null) songs.put(e.getKey(), entry);
            }
        } catch (IOException | RuntimeException e) {
            // Unreadable: keep the player's file for inspection and start empty.
            songs.clear();
            error = e.getClass().getSimpleName();
            try { Files.move(file, file.resolveSibling(file.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException ignored) { /* left in place; the next save replaces it */ }
        }
    }

    /** One song's object; fields that do not validate are left out, null when nothing is left. */
    private static Entry entry(JsonObject o) {
        Arrangement a = null;
        int transpose = o.has("transpose") && o.get("transpose").isJsonPrimitive() ? asInt(o.get("transpose"), 0) : 0;
        var targets = new LinkedHashMap<String, String>();
        if (o.has("tracks") && o.get("tracks").isJsonObject()) {
            for (var t : o.getAsJsonObject("tracks").entrySet())
                if (t.getValue().isJsonPrimitive()) targets.put(t.getKey(), t.getValue().getAsString());
        }
        var arrangement = new Arrangement(transpose, targets);
        if (!arrangement.isDefault()) a = arrangement;
        Stage s = o.has("stage") && o.get("stage").isJsonObject() ? stage(o.getAsJsonObject("stage")) : null;
        return a == null && s == null ? null : new Entry(a, s);
    }

    private static Stage stage(JsonObject o) {
        String world = string(o, "world"), dimension = string(o, "dimension");
        if (world == null || dimension == null) return null;
        int facing = asInt(o.get("facing"), 2);
        var placed = new ArrayList<Placed>();
        if (o.has("placed") && o.get("placed").isJsonArray()) {
            for (var item : o.getAsJsonArray("placed")) {
                if (placed.size() >= MAX_PLACED || !item.isJsonArray() || item.getAsJsonArray().size() != 4) continue;
                var arr = item.getAsJsonArray();
                if (!arr.get(3).isJsonPrimitive()) continue;
                String block = arr.get(3).getAsString();
                if (block.isEmpty() || block.length() > 128) continue;
                placed.add(new Placed(asInt(arr.get(0), 0), asInt(arr.get(1), 0), asInt(arr.get(2), 0), block));
            }
        }
        return new Stage(world, dimension, asInt(o.get("x"), 0), asInt(o.get("y"), 0), asInt(o.get("z"), 0),
                facing >= 2 && facing <= 5 ? facing : 2, placed);
    }

    private static String string(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive()) return null;
        String s = o.get(key).getAsString();
        return s.length() > 256 ? null : s;
    }

    /** A JSON number as int, def when it is not one; out of int range clamps, as block positions never are. */
    private static int asInt(JsonElement e, int def) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return def;
        double d = e.getAsDouble();
        return Double.isFinite(d) ? (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, Math.round(d))) : def;
    }

    private void save() {
        var root = new JsonObject();
        root.addProperty("version", 1);
        var all = new JsonObject();
        for (var e : songs.entrySet()) {
            var o = new JsonObject();
            var a = e.getValue().arrangement();
            if (a != null) {
                if (a.transpose() != 0) o.addProperty("transpose", a.transpose());
                if (!a.targets().isEmpty()) {
                    var t = new JsonObject();
                    a.targets().forEach(t::addProperty);
                    o.add("tracks", t);
                }
            }
            var s = e.getValue().stage();
            if (s != null) {
                var so = new JsonObject();
                so.addProperty("world", s.world());
                so.addProperty("dimension", s.dimension());
                so.addProperty("x", s.x());
                so.addProperty("y", s.y());
                so.addProperty("z", s.z());
                so.addProperty("facing", s.facing());
                var list = new JsonArray();
                for (var p : s.placed()) {
                    var arr = new JsonArray();
                    arr.add(p.x()); arr.add(p.y()); arr.add(p.z()); arr.add(p.block());
                    list.add(arr);
                }
                so.add("placed", list);
                o.add("stage", so);
            }
            all.add(e.getKey(), o);
        }
        root.add("songs", all);
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, new GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
            try { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
            error = null;
        } catch (IOException e) {
            error = e.getClass().getSimpleName();
        }
    }
}
