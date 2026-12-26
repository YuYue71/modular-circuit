package tw.yuyue.modularcircuit.visual;

import java.util.*;

/**
 * Combines entity labels that are alike and close together into one (entity info, "combine" option). Pure logic so
 * it can be tested without a renderer. Items are visited from the closest to the camera outward; an item joins
 * the first group whose representative has the same key and lies within the radius, otherwise it starts a new
 * group and becomes its representative. A uniform grid of cells as wide as the radius keeps each lookup to the
 * 27 neighbouring cells, so a farm with thousands of entities costs O(n log n) for the sort plus O(n).
 * Depends on: nothing. Used by: EntityIds.
 */
final class LabelGroups {
    private LabelGroups() {}

    /** One label: the key that must match, the entity position and its distance to the camera. A null key never combines. */
    record Item(String key, double x, double y, double z, double distance) {}

    /** rep[i] is the index of item i's representative (i itself for a representative), size[r] the members of group r (0 for non-representatives). */
    record Result(int[] rep, int[] size) {}

    private record Cell(String key, long x, long y, long z) {}

    static Result group(List<Item> items, double radius) {
        int n = items.size();
        int[] rep = new int[n], size = new int[n];
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, Comparator.comparingDouble(i -> items.get(i).distance));
        double cell = Math.max(radius, 1e-3), limit = radius * radius;
        var grid = new HashMap<Cell, List<Integer>>();
        for (int rank = 0; rank < n; rank++) {
            int i = order[rank];
            var item = items.get(i);
            if (item.key == null) { rep[i] = i; size[i] = 1; continue; }
            long cx = (long) Math.floor(item.x / cell), cy = (long) Math.floor(item.y / cell), cz = (long) Math.floor(item.z / cell);
            int best = -1;
            for (long dx = -1; dx <= 1; dx++) for (long dy = -1; dy <= 1; dy++) for (long dz = -1; dz <= 1; dz++) {
                var reps = grid.get(new Cell(item.key, cx + dx, cy + dy, cz + dz));
                if (reps == null) continue;
                for (int r : reps) {
                    var other = items.get(r);
                    double ex = other.x - item.x, ey = other.y - item.y, ez = other.z - item.z;
                    // Earlier in camera order wins, so the closest representative takes the item.
                    if (ex * ex + ey * ey + ez * ez <= limit && (best < 0 || items.get(r).distance < items.get(best).distance)) best = r;
                }
            }
            if (best >= 0) { rep[i] = best; size[best]++; continue; }
            rep[i] = i;
            size[i] = 1;
            grid.computeIfAbsent(new Cell(item.key, cx, cy, cz), c -> new ArrayList<>(2)).add(i);
        }
        return new Result(rep, size);
    }

    /** The label text of a group of the given size: the representative's text and " \u00d7N" when it stands for several. */
    static String text(String text, int size) {
        return size > 1 ? text + " \u00d7" + size : text;
    }
}
