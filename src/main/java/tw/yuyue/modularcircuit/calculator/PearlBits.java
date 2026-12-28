package tw.yuyue.modularcircuit.calculator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Bit calculation of the pearl cannon calculator, after the bit template of Pearl Calculator RS (PCRS): a cannon
 * feeds each colour from a row of TNT dispenser groups whose sizes are the template's values (both colours share the
 * values), each group switched on or off by one bit, and picks its firing side with two more bits, one code per
 * side (the direction masks). A result's counts become the bits to set.
 * Written from what PCRS shows and checks; its own code is not published, so which groups make up a count is chosen
 * here: largest first. That gives every count up to the sum exactly when the template has no gap (each value at most
 * one more than the sum of the smaller ones, with a 1), which is the condition PCRS checks before calculating.
 * Depends on: PearlFtl (direction flags). Pure math.
 */
final class PearlBits {
    private PearlBits() {}

    /** The four two-bit codes, in the order the masks are kept. */
    static final String[] CODES = {"00", "01", "10", "11"};

    /** Why a template cannot be used: a lang key under mc.ui and its arguments. */
    record Problem(String key, Object[] args) {}

    /**
     * The first problem with a template, in PCRS's order: empty, no 1, not a positive value, a gap the smaller
     * values cannot cover, a value above the TNT limit (max 0 or less: no limit). Null when it can be used.
     */
    static Problem problem(List<Integer> values, int max) {
        if (values.isEmpty()) return new Problem("pearl_bits_empty", new Object[0]);
        for (int v : values) if (v <= 0) return new Problem("pearl_bits_invalid", new Object[] {v});
        if (!values.contains(1)) return new Problem("pearl_bits_no_unit", new Object[0]);
        var sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        long sum = 0;
        for (int v : sorted) {
            if (v > sum + 1) return new Problem("pearl_bits_gap", new Object[] {sum, v});
            sum += v;
        }
        if (max > 0) for (int v : values) if (v > max) return new Problem("pearl_bits_exceeds", new Object[] {v, max});
        return null;
    }

    /** Which groups make up a count: used[i] for values.get(i), and what is left when the groups cannot make it. */
    record Split(boolean[] used, int left) {
        /** The bits in template order, "1" for a group that fires. */
        String bits() {
            var out = new StringBuilder(used.length);
            for (boolean b : used) out.append(b ? '1' : '0');
            return out.toString();
        }
    }

    /** Takes the groups largest first (the earlier of equal values first) while they fit. */
    static Split split(List<Integer> values, int amount) {
        var order = new ArrayList<Integer>();
        for (int i = 0; i < values.size(); i++) order.add(i);
        order.sort((a, b) -> values.get(a).equals(values.get(b)) ? Integer.compare(a, b) : Integer.compare(values.get(b), values.get(a)));
        boolean[] used = new boolean[values.size()];
        int left = Math.max(0, amount);
        for (int i : order) {
            if (values.get(i) <= left) {
                used[i] = true;
                left -= values.get(i);
            }
        }
        return new Split(used, left);
    }

    /** The code of a firing side: the one mask pointing to it; null when no mask or more than one does. */
    static String code(int[] masks, int direction) {
        String found = null;
        for (int i = 0; i < masks.length && i < CODES.length; i++) {
            if (masks[i] != direction) continue;
            if (found != null) return null;
            found = CODES[i];
        }
        return found;
    }
}
