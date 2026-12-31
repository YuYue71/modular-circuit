package tw.yuyue.origo.editor;

import java.util.*;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import org.jetbrains.annotations.Nullable;
import tw.yuyue.origo.analysis.BlockDataPlan;

/**
 * Unsent edits of a tag, kept as the top-level keys the player touched (a whole copy of each) and the keys removed;
 * every untouched key keeps following the live tag, so a value the game changes meanwhile (an entity's position,
 * its health) is never written back by accident.
 * Paths are keys and list indices from the top-level key down. A key edited back to the live value is no longer an
 * edit. The value a key had when it was first touched is kept too (before), for a player's data, where only what the
 * edit itself changed may be sent (PlayerDataPlan). Depends on: BlockDataPlan.diff. Used by: EntityDataSession, ItemDataSession, BlockDataSession. Client thread
 * only.
 */
final class TagEdits {
    private final Map<String, NbtElement> set = new LinkedHashMap<>();
    private final Set<String> removed = new LinkedHashSet<>();
    /** The live value of each touched key when it was first touched, null for a key the tag lacked. */
    private final Map<String, NbtElement> base = new HashMap<>();

    boolean dirty() { return !set.isEmpty() || !removed.isEmpty(); }

    int count() { return set.size() + removed.size(); }

    boolean touched(String top) { return set.containsKey(top) || removed.contains(top); }

    void clear() { set.clear(); removed.clear(); }

    void revert(String top) { set.remove(top); removed.remove(top); }

    /** The top-level keys edited or removed. */
    Set<String> keys() {
        var out = new LinkedHashSet<>(set.keySet());
        out.addAll(removed);
        return out;
    }

    /** The touched keys as they were when first touched; a key the tag lacked is missing. */
    NbtCompound before() {
        var out = new NbtCompound();
        for (String k : keys()) if (base.get(k) != null) out.put(k, base.get(k).copy());
        return out;
    }

    /** The touched keys as the edits want them; a removed key is missing. */
    NbtCompound after() {
        var out = new NbtCompound();
        for (var e : set.entrySet()) out.put(e.getKey(), e.getValue().copy());
        return out;
    }

    /** Keeps a key's live value at its first touch; called before each edit. */
    private void touch(NbtCompound live, String top) {
        if (touched(top)) return;
        var now = live.get(top);
        base.put(top, now == null ? null : now.copy());
    }

    /** The live tag with the edits on top (a copy). */
    NbtCompound on(NbtCompound live) {
        var out = live.copy();
        for (String k : removed) out.remove(k);
        for (var e : set.entrySet()) out.put(e.getKey(), e.getValue().copy());
        return out;
    }

    /** What the edits change in the live tag now, as deep as both sides keep their shape. */
    List<BlockDataPlan.Change> changes(NbtCompound live) { return BlockDataPlan.diff(live, on(live), true); }

    /**
     * Sets the value at path, making the compounds above it that are missing (a key the tag lacks, shown from the
     * schema); false when the path does not lead anywhere, such as a list index past the end.
     */
    boolean set(NbtCompound live, List<Object> path, NbtElement value) {
        if (path.isEmpty() || !(path.get(0) instanceof String top)) return false;
        touch(live, top);
        if (path.size() == 1) {
            set.put(top, value.copy());
            removed.remove(top);
        } else {
            var parent = make(live, path);
            Object last = path.get(path.size() - 1);
            if (parent instanceof NbtCompound c && last instanceof String k) c.put(k, value.copy());
            else if (!(parent instanceof NbtList l && last instanceof Integer i && i >= 0 && i < l.size() && l.setElement(i, value.copy()))) {
                untouch(live, top);
                return false;
            }
        }
        untouch(live, top);
        return true;
    }

    boolean remove(NbtCompound live, List<Object> path) {
        if (path.isEmpty() || !(path.get(0) instanceof String top)) return false;
        touch(live, top);
        if (path.size() == 1) {
            set.remove(top);
            if (live.contains(top)) removed.add(top);
            return true;
        }
        var parent = container(live, path);
        Object last = path.get(path.size() - 1);
        boolean done = false;
        if (parent instanceof NbtCompound c && last instanceof String k) { c.remove(k); done = true; }
        else if (parent instanceof NbtList l && last instanceof Integer i && i >= 0 && i < l.size()) { l.remove((int) i); done = true; }
        untouch(live, top);
        return done;
    }

    /** Appends an element to the list at path, making the list (and the compounds above it) when it is missing. */
    boolean add(NbtCompound live, List<Object> path, NbtElement element) {
        if (path.isEmpty() || !(path.get(0) instanceof String top)) return false;
        touch(live, top);
        NbtElement list;
        if (path.size() == 1) {
            list = editable(live, top);
            if (list == null) {
                removed.remove(top);
                set.put(top, list = new NbtList());
            }
        } else {
            var parent = make(live, path);
            Object last = path.get(path.size() - 1);
            list = child(parent, last);
            if (list == null && parent instanceof NbtCompound c && last instanceof String k) c.put(k, list = new NbtList());
        }
        // NbtList.add refuses an element of another type than the list holds.
        boolean added = list instanceof NbtList l && l.add(element.copy());
        untouch(live, top);
        return added;
    }

    /** Appends a copy of a list's last element, the only kind of element the list is sure to take. */
    boolean grow(NbtCompound live, List<Object> path) {
        if (path.isEmpty() || !(path.get(0) instanceof String top)) return false;
        touch(live, top);
        NbtElement list = path.size() == 1 ? editable(live, top) : child(container(live, path), path.get(path.size() - 1));
        boolean added = list instanceof NbtList l && !l.isEmpty() && l.add(l.get(l.size() - 1).copy());
        untouch(live, top);
        return added;
    }

    /** After a fresh read: edits that now equal the live tag (the player or the game made the same change) go. */
    void settle(NbtCompound live) {
        set.keySet().removeIf(k -> Objects.equals(live.get(k), set.get(k)));
        removed.removeIf(k -> !live.contains(k));
    }

    /** Replaces every edit with what turns the live tag into `to` (the raw text). */
    void replace(NbtCompound live, NbtCompound to) {
        clear();
        var keys = new TreeSet<>(live.getKeys());
        keys.addAll(to.getKeys());
        for (String k : keys) {
            NbtElement a = live.get(k), b = to.get(k);
            touch(live, k);
            if (b == null) removed.add(k);
            else if (!b.equals(a)) set.put(k, b.copy());
        }
    }

    /** The edited copy of a top-level key, made on first touch; null when the key is neither edited nor live. */
    private @Nullable NbtElement editable(NbtCompound live, String top) {
        if (removed.contains(top)) return null;
        var mine = set.get(top);
        if (mine == null && live.get(top) != null) set.put(top, mine = live.get(top).copy());
        return mine;
    }

    /** As container, making the missing compounds on the way (key steps only; a list index must exist). */
    private @Nullable NbtElement make(NbtCompound live, List<Object> path) {
        String top = (String) path.get(0);
        NbtElement at = editable(live, top);
        if (at == null) {
            removed.remove(top);
            set.put(top, at = new NbtCompound());
        }
        for (int i = 1; i < path.size() - 1 && at != null; i++) {
            NbtElement next = child(at, path.get(i));
            if (next == null && at instanceof NbtCompound c && path.get(i) instanceof String k) c.put(k, next = new NbtCompound());
            at = next;
        }
        return at;
    }

    /** The compound or list holding the last step of path, inside the edited copy. */
    private @Nullable NbtElement container(NbtCompound live, List<Object> path) {
        NbtElement at = editable(live, (String) path.get(0));
        for (int i = 1; i < path.size() - 1 && at != null; i++) at = child(at, path.get(i));
        return at;
    }

    private static @Nullable NbtElement child(@Nullable NbtElement at, Object step) {
        if (at instanceof NbtCompound c && step instanceof String k) return c.get(k);
        if (at instanceof NbtList l && step instanceof Integer i && i >= 0 && i < l.size()) return l.get(i);
        return null;
    }

    /** The value at path inside tag; null where the path leads nowhere. */
    static @Nullable NbtElement at(@Nullable NbtElement tag, List<Object> path) {
        NbtElement at = tag;
        for (int i = 0; i < path.size() && at != null; i++) at = child(at, path.get(i));
        return at;
    }

    /**
     * A stack put where old was: it keeps old's slot number, or has none. Risk: a stack copied from the player's
     * inventory names the player's slot, and in a container's Items that would move it onto another stack's slot.
     */
    static NbtCompound keepSlot(NbtCompound stack, @Nullable NbtElement old) {
        var out = stack.copy();
        if (old instanceof NbtCompound c && c.contains("Slot", NbtElement.NUMBER_TYPE)) out.putByte("Slot", c.getByte("Slot"));
        else out.remove("Slot");
        return out;
    }

    /** A touched key equal to the live one again is no longer an edit. */
    private void untouch(NbtCompound live, String top) {
        var mine = set.get(top);
        if (mine != null && mine.equals(live.get(top))) set.remove(top);
    }
}
