package tw.yuyue.modularcircuit.play.note;

import java.util.*;

/**
 * Which instruments a key of the note block keyboard plays (2.1). Every pitched voice's 25 notes start at an F#, so
 * the same key index is the same note name on every voice, octaves apart:
 *  - SINGLE: one voice.
 *  - LAYER: several voices at once; a key plays its note on each (harp with bass doubles two octaves lower).
 *  - SPLIT: keys below split play the low voice, the split key and above play the high voice.
 * Boundary: pure layout; which blocks exist is the screen's business.
 * Depends on: Voice, Assign (tuning keys).
 */
public record KeyLayout(Mode mode, List<Voice> layer, Voice single, Voice low, Voice high, int split) {
    public enum Mode { SINGLE, LAYER, SPLIT }

    public KeyLayout {
        layer = List.copyOf(new LinkedHashSet<>(layer));
        split = Math.max(1, Math.min(Voice.NOTES - 1, split));
    }

    /** Voices a key strikes, in the order they sound; empty when nothing is chosen. */
    public List<Voice> voicesAt(int note) {
        return switch (mode) {
            case SINGLE -> single == null ? List.of() : List.of(single);
            case LAYER -> layer;
            case SPLIT -> {
                Voice v = note < split ? low : high;
                yield v == null ? List.of() : List.of(v);
            }
        };
    }

    /** Every voice the layout uses, for status lines. */
    public List<Voice> voices() {
        return switch (mode) {
            case SINGLE -> single == null ? List.of() : List.of(single);
            case LAYER -> layer;
            case SPLIT -> {
                var out = new ArrayList<Voice>();
                if (low != null) out.add(low);
                if (high != null && high != low) out.add(high);
                yield out;
            }
        };
    }

    /**
     * Notes to tune for "tune as keyboard": each key's note on each voice it plays, weighted so the middle of the
     * keyboard keeps a block first when there are too few (Assign gives the most used keys a block first).
     */
    public Map<Assign.Key, Integer> tuning() {
        var uses = new LinkedHashMap<Assign.Key, Integer>();
        for (int n = 0; n < Voice.NOTES; n++)
            for (Voice v : voicesAt(n)) uses.merge(new Assign.Key(v, n), Voice.NOTES - Math.abs(n - 12), Integer::sum);
        return uses;
    }
}
