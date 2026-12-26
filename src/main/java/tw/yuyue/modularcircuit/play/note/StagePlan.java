package tw.yuyue.modularcircuit.play.note;

import java.util.*;

/**
 * Plans a note block stage around the spot a player stands on (2.1): where to put a note block and its base block for
 * each note that has no block yet.
 * Geometry: layers every 3 blocks, as base block, note block, air (NoteBlock.playNote needs air above). Layer 0 puts
 * the bases at the player's feet level, so on flat ground they stand on the ground and the note blocks are at head
 * height; layers below and above are used where the cells are free (a stage in the air, or floating bases placed
 * against nothing). The 3 block period means the air cell of one layer is never a block of another.
 * Rules: nothing is broken, so a slot needs its note cell free (replaceable) and its air cell empty, and its base cell
 * free or already a block that gives the wanted instrument (that block is reused). Snare bases (sand, gravel,
 * concrete powder) fall, so they only go where the block below is solid. The player's column and, when asked, a
 * one-wide corridor at the player's level stay free so the player can stand and walk out. Slots next to a redstone
 * component (other than note blocks) are skipped, as other building features do.
 * Order: the most used notes take the nearest slots; snare notes choose first among the few supported cells.
 * Boundary: pure planning over a View of the world; reach is measured from the eye to block centres, as the server
 * checks it, with a margin for standing a little off the centre of the spot.
 * Depends on: Voice.
 */
public final class StagePlan {
    private StagePlan() {}

    /** The world as the planner sees it, by absolute block position. */
    public interface View {
        /** Air (not just replaceable): what a note block needs above it. */
        boolean air(int x, int y, int z);
        /** A cell a block can be placed into without breaking anything (air, grass, snow layer); fluids excluded. */
        boolean free(int x, int y, int z);
        /** The instrument a note block above this block would play; null for free cells and blocks that give none. */
        Voice base(int x, int y, int z);
        /** A redstone component other than a note block: no stage block goes next to one. */
        boolean circuit(int x, int y, int z);
        /** A falling block resting on this one stays put (FallingBlock.canFallThrough is false). */
        boolean holds(int x, int y, int z);
    }

    /** A note still without a block: voice null means any note block (planned as harp). */
    public record Need(Voice voice, int note, int uses) {}

    /**
     * Where the player stands (the feet block), the eye height above its floor, the reach the plan must stay inside,
     * and the horizontal direction the corridor leaves by as {dx, dz} (both 0 for no corridor).
     */
    public record Spot(int x, int y, int z, double eyeHeight, double reach, int corridorX, int corridorZ) {}

    /**
     * One planned note block at (x, y, z) on its base below. placeBase: false when the base is an existing block that
     * already gives the voice. note: the note it is planned for (a creative stage places it pre-tuned).
     */
    public record Slot(int x, int y, int z, Voice voice, int note, boolean placeBase) {
        public int baseY() { return y - 1; }
    }

    public record Result(List<Slot> slots, List<Need> unplaced) {}

    /** Off-centre standing allowance subtracted from the reach. */
    static final double MARGIN = 0.25;
    /** The server's limit for a clicked block centre (ServerPlayNetworkHandler.onPlayerInteractBlock). */
    static final double SERVER_REACH = 6;
    private static final int[][] SIDES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /** True for voices whose base blocks fall (sand, gravel, concrete powder). */
    public static boolean falls(Voice v) { return v == Voice.SNARE; }

    /** A cell that could hold a slot: note block position and its squared distance from the eye. */
    private record Cell(int x, int y, int z, double d2, Voice existing, boolean supported) {}

    public static Result plan(Spot spot, List<Need> needs, View view) {
        double reach = Math.min(spot.reach(), SERVER_REACH) - MARGIN;
        double r2 = reach * reach;
        double ex = spot.x() + .5, ey = spot.y() + spot.eyeHeight(), ez = spot.z() + .5;
        int r = (int) Math.ceil(reach);
        var cells = new ArrayList<Cell>();
        for (int k = -3; k <= 3; k++) {
            int baseY = spot.y() + 3 * k, noteY = baseY + 1;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx == 0 && dz == 0) continue; // the player's own column
                    if (k == 0 && corridor(spot, dx, dz)) continue;
                    int x = spot.x() + dx, z = spot.z() + dz;
                    double dn = sq(x + .5 - ex) + sq(noteY + .5 - ey) + sq(z + .5 - ez);
                    double db = sq(x + .5 - ex) + sq(baseY + .5 - ey) + sq(z + .5 - ez);
                    if (dn > r2 || db > r2) continue;
                    if (!view.air(x, noteY + 1, z) || !view.free(x, noteY, z)) continue;
                    Voice existing = null;
                    if (!view.free(x, baseY, z)) {
                        existing = view.base(x, baseY, z);
                        if (existing == null) continue;
                    }
                    if (nearCircuit(view, x, noteY, z) || nearCircuit(view, x, baseY, z)) continue;
                    boolean supported = view.holds(x, baseY - 1, z);
                    cells.add(new Cell(x, noteY, z, dn, existing, supported));
                }
            }
        }
        cells.sort(Comparator.comparingDouble(Cell::d2).thenComparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z));

        var order = new ArrayList<>(needs);
        order.sort(Comparator.<Need>comparingInt(n -> falls(n.voice()) ? 0 : 1)
                .thenComparing(Comparator.<Need>comparingInt(Need::uses).reversed())
                .thenComparingInt(n -> n.voice() == null ? 99 : n.voice().ordinal())
                .thenComparingInt(Need::note));
        var taken = new boolean[cells.size()];
        var slots = new ArrayList<Slot>();
        var unplaced = new ArrayList<Need>();
        for (var need : order) {
            Voice v = need.voice() == null ? Voice.HARP : need.voice();
            int best = -1;
            double bestCost = Double.MAX_VALUE;
            for (int i = 0; i < cells.size(); i++) {
                var c = cells.get(i);
                if (taken[i]) continue;
                if (c.existing() != null && c.existing() != v) continue;
                if (falls(v) && c.existing() == null && !c.supported()) continue;
                // A reused base saves a block; it wins over a free cell up to a block farther out.
                double d = Math.sqrt(c.d2()) - (c.existing() != null ? 1.0 : 0);
                if (d < bestCost) { bestCost = d; best = i; }
                // Cells are sorted by distance: nothing later can be more than a block better.
                if (bestCost < Double.MAX_VALUE && Math.sqrt(c.d2()) > bestCost + 1.0) break;
            }
            if (best < 0) { unplaced.add(need); continue; }
            taken[best] = true;
            var c = cells.get(best);
            slots.add(new Slot(c.x(), c.y(), c.z(), v, need.note(), c.existing() == null));
        }
        return new Result(List.copyOf(slots), List.copyOf(unplaced));
    }

    /** Whether the corridor runs through this column: straight out from the player in the corridor direction. */
    private static boolean corridor(Spot spot, int dx, int dz) {
        int cx = spot.corridorX(), cz = spot.corridorZ();
        if (cx == 0 && cz == 0) return false;
        if (cx != 0) return dz == 0 && Integer.signum(dx) == Integer.signum(cx);
        return dx == 0 && Integer.signum(dz) == Integer.signum(cz);
    }

    private static boolean nearCircuit(View view, int x, int y, int z) {
        if (view.circuit(x, y, z)) return true;
        for (int[] s : SIDES) if (view.circuit(x + s[0], y + s[1], z + s[2])) return true;
        return false;
    }

    private static double sq(double v) { return v * v; }
}
