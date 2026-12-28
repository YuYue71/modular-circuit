package tw.yuyue.modularcircuit.analysis;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import net.minecraft.nbt.*;
import org.jetbrains.annotations.Nullable;

/**
 * The block data editor's plain parts, with no world and no screen: what differs between two block entity tags,
 * the vanilla commands that turn one into the other, each short enough for the chat line, and the text a value
 * shows in its row and is read back from.
 *
 * Commands are written without the leading slash, as ClientPlayNetworkHandler.sendChatCommand takes them. The
 * server reads a command packet as a string of at most LIMIT characters (CommandExecutionC2SPacket), so a value
 * too long for one command is split: a compound is set with the entries that fit and the rest set one by one under
 * it, a list is set with its leading elements and the rest appended (data modify ... append). A string or array
 * that does not fit alone cannot be split by any vanilla command; it is reported in Result.tooLong, and the caller
 * sends nothing at all, so an edit is never half sent for that reason.
 *
 * Depends on: Minecraft's NBT classes (NbtElement.toString is the compact SNBT the commands read) and Brigadier's
 * StringReader. Used by: editor.BlockDataSession, editor.BlockDataPanel, and for entities (entity()) and value
 * rows editor.EntityDataSession, editor.DataPanel. Pure and thread-agnostic.
 */
public final class BlockDataPlan {
    private BlockDataPlan() {}

    /** Longest command the server reads from a player, without the slash. */
    public static final int LIMIT = 256;

    /** One difference: the tag at path (never "") is set to value, or removed when value is null. */
    public record Change(String path, @Nullable NbtElement value) {}

    /** Commands in sending order, and the paths whose value no command of LIMIT characters can carry. */
    public record Result(List<String> commands, List<String> tooLong) {
        public boolean ok() { return tooLong.isEmpty(); }
    }

    /** "x y z", the block position as the commands take it. */
    public static String at(int x, int y, int z) { return x + " " + y + " " + z; }

    // ---- differences ------------------------------------------------------------------------------------------

    /**
     * What turns `from` into `to`, as deep as both sides keep the same shape, so a one-value edit becomes one
     * command: compounds are compared key by key, lists of the same length and element type index by index;
     * anything else that differs is set whole. Keys are visited in sorted order, so the plan is stable.
     * exact false (another block was placed, whose new block entity keeps its own defaults): keys missing from
     * `to` are left alone at every level instead of removed.
     */
    public static List<Change> diff(NbtCompound from, NbtCompound to, boolean exact) {
        var out = new ArrayList<Change>();
        compound("", from, to, exact, out);
        return out;
    }

    private static void compound(String path, NbtCompound from, NbtCompound to, boolean exact, List<Change> out) {
        var keys = new TreeSet<>(from.getKeys());
        keys.addAll(to.getKeys());
        for (String k : keys) {
            String child = child(path, k);
            NbtElement a = from.get(k), b = to.get(k);
            if (b == null) { if (exact) out.add(new Change(child, null)); continue; }
            element(child, a, b, exact, out);
        }
    }

    private static void element(String path, @Nullable NbtElement a, NbtElement b, boolean exact, List<Change> out) {
        if (Objects.equals(a, b)) return;
        if (a instanceof NbtCompound ca && b instanceof NbtCompound cb) { compound(path, ca, cb, exact, out); return; }
        if (a instanceof NbtList la && b instanceof NbtList lb && la.size() == lb.size() && la.getHeldType() == lb.getHeldType()) {
            for (int i = 0; i < la.size(); i++) element(path + "[" + i + "]", la.get(i), lb.get(i), exact, out);
            return;
        }
        out.add(new Change(path, b.copy()));
    }

    // ---- commands ---------------------------------------------------------------------------------------------

    /** The data commands for a block's changes, in order, each at most LIMIT characters. */
    public static Result data(String at, List<Change> changes) { return commands("block " + at, changes); }

    /**
     * The same for an entity, addressed by its UUID (the entity data editor). Vanilla refuses data commands on
     * players, so the caller never plans for one.
     */
    public static Result entity(String uuid, List<Change> changes) { return commands("entity " + uuid, changes); }

    /** target: "block x y z" or "entity <uuid>", as data modify and data remove take it. */
    private static Result commands(String target, List<Change> changes) {
        var out = new ArrayList<String>();
        var tooLong = new ArrayList<String>();
        for (var c : changes) {
            if (c.value() == null) {
                String command = "data remove " + target + " " + c.path();
                if (command.length() <= LIMIT) out.add(command); else tooLong.add(c.path());
            } else set(target, c.path(), c.value(), out, tooLong);
        }
        return new Result(List.copyOf(out), List.copyOf(tooLong));
    }

    /**
     * setblock with the state and as much of the tag as fits (whole keys in sorted order); null nbt places the
     * state alone. Keys left out are not lost: the session reads the block entity back afterwards and sends the
     * rest with data(). The command is longer than LIMIT only for a state string that long, which the caller checks.
     */
    public static String place(String at, String state, @Nullable NbtCompound nbt) {
        String head = "setblock " + at + " " + state;
        if (nbt == null || nbt.isEmpty()) return head;
        if (head.length() + nbt.toString().length() <= LIMIT) return head + nbt;
        var packed = new NbtCompound();
        for (String k : new TreeSet<>(nbt.getKeys())) {
            var trial = packed.copy();
            trial.put(k, nbt.get(k).copy());
            if (head.length() + trial.toString().length() <= LIMIT) packed = trial;
        }
        return packed.isEmpty() ? head : head + packed;
    }

    /** The whole block as one setblock command, as F3+I copies it, with the slash; it may exceed LIMIT. */
    public static String full(String at, String state, @Nullable NbtCompound nbt) {
        return "/setblock " + at + " " + state + (nbt == null || nbt.isEmpty() ? "" : nbt.toString());
    }

    /** data modify ... set value, split as the class note describes. */
    private static void set(String target, String path, NbtElement value, List<String> out, List<String> tooLong) {
        String head = "data modify " + target + " " + path + " set value ";
        if (head.length() + value.toString().length() <= LIMIT) { out.add(head + value); return; }
        if (value instanceof NbtCompound c) {
            var rest = new ArrayList<String>();
            var packed = pack(head, c, rest);
            if (packed == null) { tooLong.add(path); return; }
            out.add(head + packed);
            for (String k : rest) set(target, path + "." + key(k), c.get(k), out, tooLong);
        } else if (value instanceof NbtList list) {
            int first = leading(head, list);
            if (first < 0) { tooLong.add(path); return; }
            out.add(head + prefix(list, first));
            for (int i = first; i < list.size(); i++) append(target, path, list.get(i), out, tooLong);
        } else tooLong.add(path);
    }

    /** data modify ... append value for one list element, split under the new last element ([-1]) when needed. */
    private static void append(String target, String path, NbtElement element, List<String> out, List<String> tooLong) {
        String head = "data modify " + target + " " + path + " append value ";
        if (head.length() + element.toString().length() <= LIMIT) { out.add(head + element); return; }
        String last = path + "[-1]";
        if (element instanceof NbtCompound c) {
            var rest = new ArrayList<String>();
            var packed = pack(head, c, rest);
            if (packed == null) { tooLong.add(last); return; }
            out.add(head + packed);
            for (String k : rest) set(target, last + "." + key(k), c.get(k), out, tooLong);
        } else if (element instanceof NbtList list) {
            int first = leading(head, list);
            if (first < 0) { tooLong.add(last); return; }
            out.add(head + prefix(list, first));
            for (int i = first; i < list.size(); i++) append(target, last, list.get(i), out, tooLong);
        } else tooLong.add(last);
    }

    /** The compound's entries that fit after head (key order free); the others go to rest. Null if not even {} fits. */
    private static @Nullable NbtCompound pack(String head, NbtCompound c, List<String> rest) {
        if (head.length() + 2 > LIMIT) return null;
        var packed = new NbtCompound();
        for (String k : new TreeSet<>(c.getKeys())) {
            var trial = packed.copy();
            trial.put(k, c.get(k).copy());
            if (head.length() + trial.toString().length() <= LIMIT) packed = trial;
            else rest.add(k);
        }
        return packed;
    }

    /** How many leading elements fit after head (order kept); -1 if not even [] fits. */
    private static int leading(String head, NbtList list) {
        if (head.length() + 2 > LIMIT) return -1;
        int n = 0, length = head.length() + 2;
        for (; n < list.size(); n++) {
            int add = list.get(n).toString().length() + (n > 0 ? 1 : 0);
            if (length + add > LIMIT) break;
            length += add;
        }
        return n;
    }

    private static NbtList prefix(NbtList list, int n) {
        var out = new NbtList();
        for (int i = 0; i < n; i++) out.add(list.get(i).copy());
        return out;
    }

    // ---- paths ------------------------------------------------------------------------------------------------

    /** A compound key as an NBT path segment: quoted when NbtPathArgumentType would not read it bare. */
    public static String key(String name) {
        boolean bare = !name.isEmpty();
        for (int i = 0; i < name.length() && bare; i++) {
            char c = name.charAt(i);
            bare = c != ' ' && c != '"' && c != '\'' && c != '[' && c != ']' && c != '.' && c != '{' && c != '}';
        }
        return bare ? name : '"' + name.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    private static String child(String path, String name) { return path.isEmpty() ? key(name) : path + "." + key(name); }

    // ---- value text -------------------------------------------------------------------------------------------

    /** Short type name for a row: byte, short, int, long, float, double, string, list, compound, byte[], int[], long[]. */
    public static String type(NbtElement e) {
        return switch (e.getType()) {
            case NbtElement.BYTE_TYPE -> "byte";
            case NbtElement.SHORT_TYPE -> "short";
            case NbtElement.INT_TYPE -> "int";
            case NbtElement.LONG_TYPE -> "long";
            case NbtElement.FLOAT_TYPE -> "float";
            case NbtElement.DOUBLE_TYPE -> "double";
            case NbtElement.STRING_TYPE -> "string";
            case NbtElement.LIST_TYPE -> "list";
            case NbtElement.COMPOUND_TYPE -> "compound";
            case NbtElement.BYTE_ARRAY_TYPE -> "byte[]";
            case NbtElement.INT_ARRAY_TYPE -> "int[]";
            case NbtElement.LONG_ARRAY_TYPE -> "long[]";
            default -> "?";
        };
    }

    /** The text a value row shows and edits: numbers without their suffix, strings unquoted, arrays as SNBT. */
    public static String text(NbtElement e) {
        if (e instanceof NbtString s) return s.asString();
        if (e instanceof AbstractNbtNumber n) return switch (e.getType()) {
            case NbtElement.FLOAT_TYPE -> Float.toString(n.floatValue());
            case NbtElement.DOUBLE_TYPE -> Double.toString(n.doubleValue());
            default -> Long.toString(n.longValue());
        };
        return e.toString();
    }

    /**
     * Reads a row's text back as a value of the same type as `like`; null when it does not parse or is out of range.
     * Numbers take an optional suffix of their own type (5b, 5s, 5L, 0.5f, 0.5d); a byte also takes true and false,
     * as SNBT does. Arrays are read as SNBT and must keep their type.
     */
    public static @Nullable NbtElement parse(NbtElement like, String text) {
        String t = text.trim();
        try {
            switch (like.getType()) {
                case NbtElement.STRING_TYPE: return NbtString.of(text);
                case NbtElement.BYTE_TYPE:
                    if (t.equalsIgnoreCase("true")) return NbtByte.ONE;
                    if (t.equalsIgnoreCase("false")) return NbtByte.ZERO;
                    return NbtByte.of(Byte.parseByte(strip(t, 'b')));
                case NbtElement.SHORT_TYPE: return NbtShort.of(Short.parseShort(strip(t, 's')));
                case NbtElement.INT_TYPE: return NbtInt.of(Integer.parseInt(t));
                case NbtElement.LONG_TYPE: return NbtLong.of(Long.parseLong(strip(t, 'l')));
                case NbtElement.FLOAT_TYPE: { float f = Float.parseFloat(strip(t, 'f')); return Float.isFinite(f) ? NbtFloat.of(f) : null; }
                case NbtElement.DOUBLE_TYPE: { double d = Double.parseDouble(strip(t, 'd')); return Double.isFinite(d) ? NbtDouble.of(d) : null; }
                default: {
                    var reader = new StringReader(t);
                    NbtElement e = new StringNbtReader(reader).parseElement();
                    reader.skipWhitespace();
                    return !reader.canRead() && e.getType() == like.getType() ? e : null;
                }
            }
        } catch (NumberFormatException | CommandSyntaxException e) {
            return null;
        }
    }

    /** Drops one trailing type letter (either case); Java's own parsers would take d and f where they do not belong. */
    private static String strip(String t, char suffix) {
        if (!t.isEmpty() && Character.toLowerCase(t.charAt(t.length() - 1)) == suffix) t = t.substring(0, t.length() - 1);
        if (!t.isEmpty() && Character.isLetter(t.charAt(t.length() - 1))) throw new NumberFormatException(t);
        return t;
    }

    // ---- container signal -------------------------------------------------------------------------------------

    /**
     * The Items list that gives a comparator `target` from a container of `slots` slots (the whole inventory the
     * comparator reads, both halves of a double chest), with `count` items of the filler filling slots 0, 1, ... of
     * this block in full stacks of `maxCount` and one partial stack last. count comes from
     * calculator.ContainerCalculator.itemsFor, which mirrors the vanilla float sum.
     */
    public static NbtList fill(String itemId, int count, int maxCount) {
        var list = new NbtList();
        for (int slot = 0; count > 0; slot++) {
            int n = Math.min(count, maxCount);
            var stack = new NbtCompound();
            stack.putByte("Slot", (byte) slot);
            stack.putString("id", itemId);
            stack.putByte("Count", (byte) n);
            list.add(stack);
            count -= n;
        }
        return list;
    }
}
