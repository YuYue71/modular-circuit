package tw.yuyue.origo.analysis;

import java.math.BigDecimal;
import java.util.*;
import net.minecraft.nbt.*;
import org.jetbrains.annotations.Nullable;

/**
 * The entity data editor's plain parts for a player: which keys of a player's tag can be changed and how, and the
 * vanilla commands that turn an edit into the change. Vanilla refuses /data on players, so each key goes through the
 * command made for it (/item, /tp, /gamemode, /xp, /effect, /attribute, /tag, /spawnpoint). Keys without one
 * (health, hunger, air, abilities and the like) can only be set by the integrated server (editor.LocalEntities).
 *
 * Edits come as two compounds of the touched top-level keys: `before`, the value when the player first touched the
 * key, and `after`, the value wanted. Only what differs between the two is sent. Risk this avoids: a player keeps
 * using their things while someone edits, and comparing with the newest tag instead would write every slot they
 * changed meanwhile back to its old stack, which duplicates or deletes items.
 *
 * Commands take the player by UUID, or run as them with @s where the command takes only players: a selector made of
 * a UUID counts as "may be a non-player" (EntitySelectorReader), and names may hold characters a command cannot.
 * Depends on: Minecraft's NBT classes, BlockDataPlan.LIMIT. Used by: editor.EntityDataSession, editor.LocalEntities.
 * Pure and thread-agnostic.
 */
public final class PlayerDataPlan {
    private PlayerDataPlan() {}

    /** COMMAND: a vanilla command changes it; DIRECT: only the integrated server can; NEVER: the game keeps it itself. */
    public enum Access { COMMAND, DIRECT, NEVER }

    /**
     * Commands in sending order; refused: the keys nothing here can change as asked; tooLong: the slots whose stack
     * no chat command can carry. The caller sends nothing unless ok().
     */
    public record Result(List<String> commands, List<String> refused, List<String> tooLong) {
        public boolean ok() { return refused.isEmpty() && tooLong.isEmpty(); }
    }

    /** Slot numbers as a player's tag writes them: the armor from the feet up, and the off hand (-106 as a byte). */
    public static final int FEET = 100, HEAD = 103, OFFHAND = 150;

    private static final Set<String> COMMAND = Set.of("Pos", "Rotation", "playerGameType", "XpLevel", "XpP", "Tags", "SpawnX", "SpawnY",
            "SpawnZ", "SpawnAngle", "SpawnDimension", "Inventory", "EnderItems", "Attributes", "active_effects", "Passengers");
    private static final Set<String> DIRECT = Set.of("Health", "AbsorptionAmount", "Air", "Fire", "TicksFrozen", "FallDistance",
            "PortalCooldown", "Motion", "Invulnerable", "Silent", "NoGravity", "Glowing", "foodLevel", "foodSaturationLevel",
            "foodExhaustionLevel", "abilities", "SelectedItemSlot", "XpTotal", "Score", "SpawnForced");
    private static final List<String> MODES = List.of("survival", "creative", "adventure", "spectator");

    // ---- what can be changed ----------------------------------------------------------------------------------

    /** How the value at path is changed. */
    public static Access access(List<Object> path) {
        if (path.isEmpty() || !(path.get(0) instanceof String top)) return Access.NEVER;
        if (path.size() >= 3 && top.equals("Attributes")) return "Base".equals(path.get(2)) ? Access.COMMAND : Access.NEVER;
        if (path.size() >= 3 && top.equals("active_effects")) {
            Object k = path.get(2);
            // /effect give sets one switch for particles and icon, and never the ambient look.
            if ("ambient".equals(k) || "show_icon".equals(k)) return Access.DIRECT;
            return "id".equals(k) || "amplifier".equals(k) || "duration".equals(k) || "show_particles".equals(k) ? Access.COMMAND : Access.NEVER;
        }
        return COMMAND.contains(top) ? Access.COMMAND : DIRECT.contains(top) ? Access.DIRECT : Access.NEVER;
    }

    /** Whether the value at path can be taken away: a stack and what is inside it, an effect, a tag. */
    public static boolean removable(List<Object> path) {
        if (path.size() < 2) return false;
        Object top = path.get(0);
        return "Inventory".equals(top) || "EnderItems".equals(top) || path.size() == 2 && ("active_effects".equals(top) || "Tags".equals(top));
    }

    /** The touched keys that cannot be changed as asked (the raw text can hold any); direct: on the integrated server. */
    public static List<String> refused(NbtCompound before, NbtCompound after, boolean direct) {
        var out = new ArrayList<String>();
        for (String k : keys(before, after)) {
            var to = after.get(k);
            var access = access(List.of(k));
            if (k.equals("Passengers") || access == Access.NEVER || access == Access.DIRECT && !direct) { out.add(k); continue; }
            switch (k) {
                case "Inventory", "EnderItems" -> {
                    for (var e : slots(after, k).entrySet())
                        if (name(k, e.getKey()) == null || !id(e.getValue().getString("id")) || e.getValue().getByte("Count") > 64)
                            out.add(k + " " + e.getKey());
                }
                case "Tags" -> { for (String t : tags(after)) if (!word(t)) out.add(k + " " + t); }
                case "Attributes" -> attributes(before, after, out);
                case "active_effects" -> {
                    if (!direct) for (var e : byId(after, k, "id").entrySet()) {
                        var old = byId(before, k, "id").get(e.getKey());
                        var now = e.getValue();
                        if (old != null && (old.getBoolean("ambient") != now.getBoolean("ambient")
                                || old.getBoolean("show_icon") != now.getBoolean("show_icon") && old.getBoolean("show_particles") == now.getBoolean("show_particles")))
                            out.add(k + " " + e.getKey());
                    }
                }
                case "Pos" -> { if (numbers(to) != 3) out.add(k); }
                case "Motion" -> { if (numbers(to) != 3) out.add(k); }
                case "Rotation" -> { if (numbers(to) != 2) out.add(k); }
                case "playerGameType" -> { if (!(to instanceof AbstractNbtNumber n) || n.intValue() < 0 || n.intValue() > 3) out.add(k); }
                case "SelectedItemSlot" -> { if (!(to instanceof AbstractNbtNumber n) || n.intValue() < 0 || n.intValue() > 8) out.add(k); }
                case "SpawnDimension" -> { if (!(to instanceof NbtString s) || !id(s.asString())) out.add(k); }
                case "abilities" -> { if (!(to instanceof NbtCompound)) out.add(k); }
                default -> { if (!(to instanceof AbstractNbtNumber)) out.add(k); }
            }
        }
        return out;
    }

    /** Only base values can change: an attribute cannot be taken away, nor its modifiers edited. */
    private static void attributes(NbtCompound before, NbtCompound after, List<String> out) {
        var from = byId(before, "Attributes", "Name");
        var to = byId(after, "Attributes", "Name");
        for (var e : from.entrySet()) {
            var now = to.get(e.getKey());
            if (now == null || !Objects.equals(e.getValue().get("Modifiers"), now.get("Modifiers"))) out.add("Attributes " + e.getKey());
        }
        for (var e : to.entrySet()) if (!from.containsKey(e.getKey()) && e.getValue().contains("Modifiers")) out.add("Attributes " + e.getKey());
    }

    // ---- commands ---------------------------------------------------------------------------------------------

    /**
     * The commands that change the player from before to after, in order; the position last, so everything else has
     * run while the player is still in place. live: the newest tag, for what a command needs besides the edit (the
     * level a progress belongs to, the rest of a spawn point, the effects there are to clear).
     */
    public static Result commands(String uuid, NbtCompound live, NbtCompound before, NbtCompound after) {
        var refused = refused(before, after, false);
        var out = new ArrayList<String>();
        var tooLong = new ArrayList<String>();
        if (!refused.isEmpty()) return new Result(List.of(), List.copyOf(refused), List.of());
        String as = "execute as " + uuid;
        if (changed(before, after, "playerGameType")) out.add(as + " run gamemode " + MODES.get(after.getInt("playerGameType")) + " @s");
        for (String k : List.of("Inventory", "EnderItems")) {
            var to = slots(after, k);
            for (int slot : changedSlots(before, after, k)) {
                var stack = to.get(slot);
                String command = "item replace entity " + uuid + " " + name(k, slot) + " with " + item(stack);
                if (command.length() <= BlockDataPlan.LIMIT) out.add(command); else tooLong.add(k + " " + slot);
            }
        }
        for (var e : bases(before, after).entrySet()) out.add("attribute " + uuid + " " + e.getKey() + " base set " + number(e.getValue()));
        effects(uuid, live, before, after, out);
        var had = tags(before);
        var want = tags(after);
        for (String t : had) if (!want.contains(t)) out.add("tag " + uuid + " remove " + t);
        for (String t : want) if (!had.contains(t)) out.add("tag " + uuid + " add " + t);
        if (changed(before, after, "XpLevel")) out.add(as + " run xp set @s " + Math.max(0, after.getInt("XpLevel")) + " levels");
        if (changed(before, after, "XpP")) {
            int next = nextLevel(Math.max(0, (after.contains("XpLevel") ? after : live).getInt("XpLevel")));
            out.add(as + " run xp set @s " + Math.max(0, Math.min(next - 1, Math.round(after.getFloat("XpP") * next))) + " points");
        }
        spawn(uuid, live, before, after, out);
        move(as, before, after, out);
        for (String c : out) if (c.length() > BlockDataPlan.LIMIT) tooLong.add(c.substring(0, 40));
        return new Result(List.copyOf(out), List.of(), List.copyOf(tooLong));
    }

    /**
     * The effects that changed: taken off first when the player has them, since /effect give leaves a stronger or
     * longer one alone. Seconds are all the command knows, so the ticks round up.
     */
    private static void effects(String uuid, NbtCompound live, NbtCompound before, NbtCompound after, List<String> out) {
        var now = byId(live, "active_effects", "id");
        var to = byId(after, "active_effects", "id");
        for (String id : changedEffects(before, after)) {
            if (now.containsKey(id)) out.add("effect clear " + uuid + " " + id);
            var e = to.get(id);
            if (e == null) continue;
            int ticks = e.getInt("duration");
            String time = ticks < 0 ? "infinite" : Integer.toString(Math.max(1, Math.min(1000000, (ticks + 19) / 20)));
            out.add("effect give " + uuid + " " + id + " " + time + " " + (e.getByte("amplifier") & 255) + " " + !shows(e));
        }
    }

    /** Whether an effect shows particles; a missing key means it does, as the game reads it. */
    private static boolean shows(NbtCompound effect) { return !effect.contains("show_particles") || effect.getBoolean("show_particles"); }

    /** /spawnpoint sets the whole point at once: what the edit leaves out comes from the live tag, then the player. */
    private static void spawn(String uuid, NbtCompound live, NbtCompound before, NbtCompound after, List<String> out) {
        if (!spawnChanged(before, after)) return;
        var p = spawnPoint(live, after);
        out.add("execute in " + spawnDimension(live, after) + " as " + uuid + " run spawnpoint @s " + p[0] + " " + p[1] + " " + p[2]
                + " " + number(spawnAngle(live, after)));
    }

    /** One /tp for position and look; the axes the edit left alone stay relative, so a moving player keeps them. */
    private static void move(String as, NbtCompound before, NbtCompound after, List<String> out) {
        boolean pos = changed(before, after, "Pos"), look = changed(before, after, "Rotation");
        if (!pos && !look) return;
        var c = new StringBuilder(as).append(" at @s run tp @s");
        for (int i = 0; i < 3; i++) c.append(' ').append(pos && axis(before, after, "Pos", i) ? number(at(after, "Pos", i)) : "~");
        if (look) for (int i = 0; i < 2; i++) c.append(' ').append(axis(before, after, "Rotation", i) ? number(at(after, "Rotation", i)) : "~");
        out.add(c.toString());
    }

    /** "minecraft:stone{...} 5" as /item takes a stack, "minecraft:air" for none. */
    private static String item(@Nullable NbtCompound stack) {
        if (stack == null || stack.getByte("Count") <= 0 || stack.getString("id").isEmpty()) return "minecraft:air";
        var tag = stack.getCompound("tag");
        int count = stack.getByte("Count");
        return stack.getString("id") + (tag.isEmpty() ? "" : tag.toString()) + (count == 1 ? "" : " " + count);
    }

    /**
     * A number as the commands read one: no exponent (their reader stops at the E), and always with a decimal point,
     * since /tp moves a whole number to the middle of the block.
     */
    static String number(double v) {
        String s = BigDecimal.valueOf(v).toPlainString();
        return s.indexOf('.') < 0 ? s + ".0" : s;
    }

    /** Points from this level to the next (PlayerEntity.getNextLevelExperience). */
    static int nextLevel(int level) { return level >= 30 ? 112 + (level - 30) * 9 : level >= 15 ? 37 + (level - 15) * 5 : 7 + level * 2; }

    /** The /item name of a slot number of Inventory or EnderItems; null for a number that is no slot. */
    public static @Nullable String name(String key, int slot) {
        if (key.equals("EnderItems")) return slot >= 0 && slot < 27 ? "enderchest." + slot : null;
        if (slot >= 0 && slot < 9) return "hotbar." + slot;
        if (slot >= 9 && slot < 36) return "inventory." + (slot - 9);
        return switch (slot) {
            case FEET -> "armor.feet";
            case FEET + 1 -> "armor.legs";
            case FEET + 2 -> "armor.chest";
            case HEAD -> "armor.head";
            case OFFHAND -> "weapon.offhand";
            default -> null;
        };
    }

    // ---- differences, shared with the integrated server's side -------------------------------------------------

    /** The stacks of an item list by slot number, without their Slot key; the last one wins, as when the game reads it. */
    public static SortedMap<Integer, NbtCompound> slots(NbtCompound tag, String key) {
        var out = new TreeMap<Integer, NbtCompound>();
        for (var e : tag.getList(key, NbtElement.COMPOUND_TYPE)) {
            var stack = ((NbtCompound) e).copy();
            int slot = stack.getByte("Slot") & 255;
            stack.remove("Slot");
            if (stack.getByte("Count") > 0) out.put(slot, stack);
        }
        return out;
    }

    /** The slots whose stack the edit changes. */
    public static SortedSet<Integer> changedSlots(NbtCompound before, NbtCompound after, String key) {
        var from = slots(before, key);
        var to = slots(after, key);
        var out = new TreeSet<>(from.keySet());
        out.addAll(to.keySet());
        out.removeIf(s -> Objects.equals(from.get(s), to.get(s)));
        return out;
    }

    /** The effects the edit adds, changes or takes away. */
    public static SortedSet<String> changedEffects(NbtCompound before, NbtCompound after) {
        var from = byId(before, "active_effects", "id");
        var to = byId(after, "active_effects", "id");
        var out = new TreeSet<>(from.keySet());
        out.addAll(to.keySet());
        out.removeIf(id -> Objects.equals(from.get(id), to.get(id)));
        return out;
    }

    /** The attributes whose base value the edit changes, with the new value. */
    public static SortedMap<String, Double> bases(NbtCompound before, NbtCompound after) {
        var from = byId(before, "Attributes", "Name");
        var out = new TreeMap<String, Double>();
        for (var e : byId(after, "Attributes", "Name").entrySet()) {
            var old = from.get(e.getKey());
            double base = e.getValue().getDouble("Base");
            if (old == null || old.getDouble("Base") != base) out.put(e.getKey(), base);
        }
        return out;
    }

    /** The scoreboard tags of a tag, in order. */
    public static Set<String> tags(NbtCompound tag) {
        var out = new LinkedHashSet<String>();
        for (var e : tag.getList("Tags", NbtElement.STRING_TYPE)) out.add(e.asString());
        return out;
    }

    /** Whether the edit changes a top-level key to another value. */
    public static boolean changed(NbtCompound before, NbtCompound after, String key) {
        return after.contains(key) && !Objects.equals(before.get(key), after.get(key));
    }

    /** Whether the edit changes one number of a list (an axis of Pos, Motion or Rotation). */
    public static boolean axis(NbtCompound before, NbtCompound after, String key, int i) {
        return numbers(before.get(key)) <= i || at(before, key, i) != at(after, key, i);
    }

    /** Number i of a list of doubles or floats; 0 when it has none. */
    public static double at(NbtCompound tag, String key, int i) {
        return tag.get(key) instanceof NbtList l && i < l.size() && l.get(i) instanceof AbstractNbtNumber n ? n.doubleValue() : 0;
    }

    public static boolean spawnChanged(NbtCompound before, NbtCompound after) {
        for (String k : List.of("SpawnX", "SpawnY", "SpawnZ", "SpawnAngle", "SpawnDimension", "SpawnForced")) if (changed(before, after, k)) return true;
        return false;
    }

    /** The spawn point after the edit: its own coordinates, then the live ones, then where the player stands. */
    public static int[] spawnPoint(NbtCompound live, NbtCompound after) {
        var out = new int[3];
        for (int i = 0; i < 3; i++) {
            String k = List.of("SpawnX", "SpawnY", "SpawnZ").get(i);
            out[i] = after.contains(k) ? after.getInt(k) : live.contains(k) ? live.getInt(k) : (int) Math.floor(at(live, "Pos", i));
        }
        return out;
    }

    public static String spawnDimension(NbtCompound live, NbtCompound after) {
        String d = after.contains("SpawnDimension") ? after.getString("SpawnDimension") : live.contains("SpawnDimension")
                ? live.getString("SpawnDimension") : live.getString("Dimension");
        return d.isEmpty() ? "minecraft:overworld" : d;
    }

    public static float spawnAngle(NbtCompound live, NbtCompound after) { return (after.contains("SpawnAngle") ? after : live).getFloat("SpawnAngle"); }

    /**
     * The touched keys the game did not keep as asked, from the tag read back. Values that move by themselves are
     * given room for the moment between the change and the read (regeneration, effect and fire timers); where the
     * player is and looks is not checked, since they may walk on at once.
     */
    public static List<String> kept(NbtCompound before, NbtCompound after, NbtCompound got) {
        var out = new ArrayList<String>();
        for (String k : keys(before, after)) {
            switch (k) {
                case "Pos", "Rotation", "Motion", "Passengers" -> {}
                case "Inventory", "EnderItems" -> {
                    var want = slots(after, k);
                    var is = slots(got, k);
                    for (int s : changedSlots(before, after, k)) if (!Objects.equals(want.get(s), is.get(s))) out.add(k + " " + s);
                }
                case "active_effects" -> {
                    var want = byId(after, k, "id");
                    var is = byId(got, k, "id");
                    for (String id : changedEffects(before, after)) {
                        var w = want.get(id);
                        var g = is.get(id);
                        if (w == null ? g != null : g == null || w.getByte("amplifier") != g.getByte("amplifier")
                                || Math.abs((long) w.getInt("duration") - g.getInt("duration")) > 80) out.add(k + " " + id);
                    }
                }
                case "Attributes" -> {
                    var is = byId(got, k, "Name");
                    for (var e : bases(before, after).entrySet()) {
                        var g = is.get(e.getKey());
                        if (g == null || Math.abs(g.getDouble("Base") - e.getValue()) > 1e-6) out.add(k + " " + e.getKey());
                    }
                }
                case "Tags" -> { if (!tags(after).equals(tags(got)) && !new HashSet<>(tags(after)).equals(new HashSet<>(tags(got)))) out.add(k); }
                default -> { if (!near(k, after.get(k), got.get(k))) out.add(k); }
            }
        }
        return out;
    }

    private static boolean near(String key, @Nullable NbtElement want, @Nullable NbtElement got) {
        if (want instanceof NbtCompound w && got instanceof NbtCompound g) {
            for (String k : w.getKeys()) if (!near(k, w.get(k), g.get(k))) return false;
            return true;
        }
        if (want instanceof AbstractNbtNumber w && (got == null || got instanceof AbstractNbtNumber)) {
            double g = got instanceof AbstractNbtNumber n ? n.doubleValue() : 0;
            double room = switch (key) {
                case "Health", "foodLevel", "foodSaturationLevel", "foodExhaustionLevel" -> 1.01;
                case "Air", "Fire", "TicksFrozen", "PortalCooldown" -> 80;
                // One point of the level: /xp set takes whole points.
                case "XpP" -> 0.15;
                case "FallDistance" -> Double.MAX_VALUE;
                default -> 1e-4;
            };
            return Math.abs(w.doubleValue() - g) <= room;
        }
        return Objects.equals(want, got);
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private static SortedSet<String> keys(NbtCompound before, NbtCompound after) {
        var out = new TreeSet<>(before.getKeys());
        out.addAll(after.getKeys());
        out.removeIf(k -> Objects.equals(before.get(k), after.get(k)));
        return out;
    }

    /** The compounds of a list by an id key, with the namespace written out. */
    private static SortedMap<String, NbtCompound> byId(NbtCompound tag, String key, String id) {
        var out = new TreeMap<String, NbtCompound>();
        for (var e : tag.getList(key, NbtElement.COMPOUND_TYPE)) {
            String name = ((NbtCompound) e).getString(id);
            if (id(name)) out.put(name.indexOf(':') < 0 ? "minecraft:" + name : name, (NbtCompound) e);
        }
        return out;
    }

    /** How many numbers a list holds; -1 when it is no list of numbers. */
    private static int numbers(@Nullable NbtElement e) {
        if (!(e instanceof NbtList l)) return -1;
        for (var n : l) if (!(n instanceof AbstractNbtNumber)) return -1;
        return l.size();
    }

    /** Whether a text is a plain id; nothing else may reach a command unquoted. */
    private static boolean id(String s) { return s.matches("([a-z0-9_.-]+:)?[a-z0-9_./-]+"); }

    /** Whether /tag reads the text as one word. */
    private static boolean word(String s) { return s.matches("[0-9A-Za-z_\\-.+]+"); }
}
