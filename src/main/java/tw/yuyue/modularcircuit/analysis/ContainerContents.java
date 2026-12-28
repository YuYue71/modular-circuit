package tw.yuyue.modularcircuit.analysis;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;

/**
 * Pure logic of the container search (2.0): turns the NBT of a block entity (or of a list of item stacks) into
 * per-item totals, and matches those totals against the player's search text (ids, whole item names, or text).
 *
 * Item NBT in 1.20.4: a stack is {id, Count (byte), tag}. Items nested in a stack live in tag.BlockEntityTag.Items
 * (shulker boxes and any block item that kept its block entity data) and tag.Items (bundles); both are counted,
 * multiplied by the outer stack's count, down to MAX_DEPTH levels. The block entity itself stores its stacks under
 * "Items" (Inventories.writeNbt: chests, barrels, shulker boxes, hoppers, droppers, dispensers, furnaces, brewing
 * stands, crafters, chiseled bookshelves, campfires), "Book" (lectern), "RecordItem" (jukebox) or "item" (decorated
 * pot). A container whose loot table was never rolled writes "LootTable" instead of its items
 * (LootableContainerBlockEntity.writeLootTable), so it has no contents to report yet.
 *
 * Depends on: net.minecraft.nbt only (no registry, no game state), so it runs in plain unit tests.
 * Immutable; safe to hand between threads.
 */
public final class ContainerContents {
    /** Shulker box inside a bundle inside a shulker box and so on; vanilla only allows a few levels. */
    static final int MAX_DEPTH = 4;
    /** Contents with nothing in them. */
    public static final ContainerContents EMPTY = new ContainerContents(Map.of(), false);
    /** A container that still holds an unrolled loot table: its items do not exist yet. */
    public static final ContainerContents LOOT = new ContainerContents(Map.of(), true);

    private final Map<String, Integer> items;
    private final boolean loot;

    private ContainerContents(Map<String, Integer> items, boolean loot) {
        this.items = items;
        this.loot = loot;
    }

    /** Item id to total count, nested stacks included. Unmodifiable. */
    public Map<String, Integer> items() { return items; }

    /** True when the loot has not been generated, so the contents are unknown rather than empty. */
    public boolean lootPending() { return loot; }

    public boolean isEmpty() { return items.isEmpty() && !loot; }

    /** Reads a block entity's NBT as returned by BlockEntity.createNbt (also the answer to a block NBT query). */
    public static ContainerContents read(NbtCompound nbt) {
        if (nbt == null) return EMPTY;
        var totals = new LinkedHashMap<String, Integer>();
        if (nbt.contains("Items", NbtElement.LIST_TYPE)) addList(totals, nbt.getList("Items", NbtElement.COMPOUND_TYPE), 1, 0);
        for (String key : new String[] {"Book", "RecordItem", "item"}) {
            if (nbt.contains(key, NbtElement.COMPOUND_TYPE)) addStack(totals, nbt.getCompound(key), 1, 0);
        }
        // A container that wrote its loot table has no Items entry of its own.
        boolean loot = totals.isEmpty() && nbt.contains("LootTable", NbtElement.STRING_TYPE);
        return loot ? LOOT : of(totals);
    }

    /** Totals of stacks given as item NBT compounds (id, Count, tag), such as a screen's slots written with ItemStack.writeNbt. */
    public static ContainerContents ofStacks(Iterable<NbtCompound> stacks) {
        var totals = new LinkedHashMap<String, Integer>();
        for (var stack : stacks) addStack(totals, stack, 1, 0);
        return of(totals);
    }

    /** Sum of two contents, for the halves of a double chest; a pending loot table on either side is kept. */
    public static ContainerContents merge(ContainerContents a, ContainerContents b) {
        var totals = new LinkedHashMap<>(a.items);
        b.items.forEach((id, n) -> totals.merge(id, n, ContainerContents::sum));
        var out = of(totals);
        return (a.loot || b.loot) && out.items.isEmpty() ? LOOT : out;
    }

    private static ContainerContents of(Map<String, Integer> totals) {
        return totals.isEmpty() ? EMPTY : new ContainerContents(Collections.unmodifiableMap(totals), false);
    }

    private static int sum(int a, int b) { return (int) Math.min(Integer.MAX_VALUE, (long) a + b); }

    private static void addList(Map<String, Integer> totals, NbtList list, int factor, int depth) {
        for (int i = 0; i < list.size(); i++) addStack(totals, list.getCompound(i), factor, depth);
    }

    /** Counts one stack and, recursively, what it carries. A count of zero or below is an empty stack. */
    private static void addStack(Map<String, Integer> totals, NbtCompound stack, int factor, int depth) {
        String id = stack.getString("id");
        int count = stack.contains("Count", NbtElement.BYTE_TYPE) ? stack.getByte("Count") : 1;
        if (id.isEmpty() || id.equals("minecraft:air") || count <= 0) return;
        int own = (int) Math.min(Integer.MAX_VALUE, (long) count * factor);
        totals.merge(id, own, ContainerContents::sum);
        if (depth >= MAX_DEPTH || !stack.contains("tag", NbtElement.COMPOUND_TYPE)) return;
        var tag = stack.getCompound("tag");
        if (tag.contains("Items", NbtElement.LIST_TYPE)) addList(totals, tag.getList("Items", NbtElement.COMPOUND_TYPE), own, depth + 1);
        if (tag.contains("BlockEntityTag", NbtElement.COMPOUND_TYPE)) {
            var entity = tag.getCompound("BlockEntityTag");
            if (entity.contains("Items", NbtElement.LIST_TYPE)) addList(totals, entity.getList("Items", NbtElement.COMPOUND_TYPE), own, depth + 1);
        }
    }

    /** Total count of the stacks the query matches. nameOf gives the display name of an item id. */
    public int count(Query query, java.util.function.Function<String, String> nameOf) {
        int total = 0;
        for (var e : items.entrySet()) {
            String id = e.getKey();
            if (query.matches(id, () -> nameOf.apply(id))) total = sum(total, e.getValue());
        }
        return total;
    }

    @Override public boolean equals(Object o) {
        return o instanceof ContainerContents c && c.loot == loot && c.items.equals(items);
    }

    @Override public int hashCode() { return items.hashCode() * 31 + (loot ? 1 : 0); }

    /**
     * What the player is looking for: comma separated tokens. A token with a namespace ("minecraft:diamond")
     * is an exact item id. A bare token that is an item id once "minecraft:" is added ("diamond",
     * "iron ingot") also means exactly that item, and so does a token that is an item's whole display name in the
     * game's language ("鑽石", "Nether Quartz"; every item of that name when several share it). Anything else, or a
     * token starting with "~", is text: it matches items whose display name or id contains it, ignoring case.
     */
    public record Query(Set<String> ids, List<String> words) {
        public static final Query NONE = new Query(Set.of(), List.of());

        /** Parses without display names: only ids are exact, as before item names were known here. */
        public static Query parse(String text, Predicate<String> knownId) {
            return parse(text, knownId, name -> Set.of());
        }

        /**
         * itemsNamed gives the ids of the items whose display name, trimmed and in lower case (Locale.ROOT), is
         * exactly the given token, or an empty set. It is asked only for tokens that are not ids.
         */
        public static Query parse(String text, Predicate<String> knownId, Function<String, Set<String>> itemsNamed) {
            var ids = new LinkedHashSet<String>();
            var words = new ArrayList<String>();
            for (String raw : text.split(",")) {
                String token = raw.trim().toLowerCase(Locale.ROOT);
                if (token.isEmpty()) continue;
                boolean forceText = token.startsWith("~");
                if (forceText) token = token.substring(1).trim();
                if (token.isEmpty()) continue;
                String underscored = token.replace(' ', '_');
                if (!forceText && token.indexOf(':') >= 0) { ids.add(underscored); continue; }
                if (!forceText && knownId.test("minecraft:" + underscored)) { ids.add("minecraft:" + underscored); continue; }
                Set<String> named = forceText ? Set.of() : itemsNamed.apply(token);
                if (!named.isEmpty()) ids.addAll(named);
                else words.add(token.replace('_', ' '));
            }
            return ids.isEmpty() && words.isEmpty() ? NONE : new Query(Set.copyOf(ids), List.copyOf(words));
        }

        public boolean isEmpty() { return ids.isEmpty() && words.isEmpty(); }

        /** Whether an item matches; the display name is only asked for when a text token needs it. */
        public boolean matches(String id, Supplier<String> displayName) {
            if (ids.contains(id)) return true;
            if (words.isEmpty()) return false;
            String path = id.substring(id.indexOf(':') + 1).replace('_', ' ');
            String name = null;
            for (String word : words) {
                if (path.contains(word)) return true;
                if (name == null) name = displayName.get().toLowerCase(Locale.ROOT);
                if (name.contains(word)) return true;
            }
            return false;
        }
    }
}
