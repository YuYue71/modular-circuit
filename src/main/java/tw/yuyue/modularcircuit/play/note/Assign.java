package tw.yuyue.modularcircuit.play.note;

import java.util.*;

/**
 * Chooses which note block plays which note. Each distinct (voice, note) needs its own block, because a block
 * sounds one note. Order: notes by how often the song plays them, so the most used keep a block when there are too
 * few; notes with a voice before voice-less ones, which can use any block. A block already on the right note is
 * taken first (no tuning), then the free block that needs the fewest tuning clicks (each click raises the note by
 * one, wrapping 24 -> 0).
 * Boundary: blocks come from the caller, nearest first, already filtered to ones that can sound (air above, not a
 * mob head); ties go to the nearer block.
 * Depends on: Voice.
 */
public final class Assign {
    private Assign() {}

    /** A note block in reach: its voice (from the block below) and current note. */
    public record Block(Voice voice, int note) {}

    /** A note the song needs; voice null means any block. */
    public record Key(Voice voice, int note) {}

    /** For a voice (null: any) that ran short: blocks of it in reach against distinct notes needed. */
    public record Shortage(Voice voice, int have, int need) {}

    /** key -> index into the caller's block list; missing: keys left without a block, most used first. */
    public record Result(Map<Key, Integer> blocks, List<Key> missing, List<Shortage> shortages) {}

    /** Tuning clicks that take a block from one note to another. */
    public static int clicks(int from, int to) { return Math.floorMod(to - from, Voice.NOTES); }

    public static Result assign(Map<Key, Integer> uses, List<Block> blocks) {
        var order = new ArrayList<>(uses.keySet());
        order.sort(Comparator.<Key>comparingInt(k -> k.voice() == null ? 1 : 0)
                .thenComparing(Comparator.<Key>comparingInt(uses::get).reversed())
                .thenComparingInt(k -> k.voice() == null ? -1 : k.voice().ordinal())
                .thenComparingInt(Key::note));
        var taken = new boolean[blocks.size()];
        var chosen = new LinkedHashMap<Key, Integer>();
        // Voiced keys get both passes before voice-less keys may take what is left.
        for (boolean voiced : new boolean[]{true, false}) {
            for (var k : order) {
                if ((k.voice() != null) != voiced) continue;
                for (int i = 0; i < blocks.size(); i++)
                    if (!taken[i] && fits(k, blocks.get(i)) && blocks.get(i).note() == k.note()) { take(chosen, taken, k, i); break; }
            }
            for (var k : order) {
                if ((k.voice() != null) != voiced || chosen.containsKey(k)) continue;
                int best = -1, bestClicks = Integer.MAX_VALUE;
                for (int i = 0; i < blocks.size(); i++) {
                    if (taken[i] || !fits(k, blocks.get(i))) continue;
                    int c = clicks(blocks.get(i).note(), k.note());
                    if (c < bestClicks) { best = i; bestClicks = c; }
                }
                if (best >= 0) take(chosen, taken, k, best);
            }
        }
        var missing = new ArrayList<Key>();
        for (var k : order) if (!chosen.containsKey(k)) missing.add(k);
        return new Result(chosen, missing, shortages(order, missing, blocks));
    }

    private static boolean fits(Key k, Block b) { return k.voice() == null || k.voice() == b.voice(); }

    private static void take(Map<Key, Integer> chosen, boolean[] taken, Key k, int i) { chosen.put(k, i); taken[i] = true; }

    /** One entry per voice with a missing key, in voice order, voice-less last. */
    private static List<Shortage> shortages(List<Key> order, List<Key> missing, List<Block> blocks) {
        var voices = new TreeSet<Integer>();
        for (var k : missing) voices.add(k.voice() == null ? Integer.MAX_VALUE : k.voice().ordinal());
        var out = new ArrayList<Shortage>();
        for (int v : voices) {
            Voice voice = v == Integer.MAX_VALUE ? null : Voice.values()[v];
            int have = 0, need = 0;
            for (var b : blocks) if (voice == null || b.voice() == voice) have++;
            for (var k : order) if (k.voice() == voice) need++;
            out.add(new Shortage(voice, have, need));
        }
        return out;
    }
}
