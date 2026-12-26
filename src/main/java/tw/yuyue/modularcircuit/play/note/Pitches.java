package tw.yuyue.modularcircuit.play.note;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Note names and chord symbols, shared by the text song reader, the song writer and the keyboard screen.
 * Note names use scientific pitch notation: C4 is MIDI 60 (middle C), so harp's note 0 is F#3 (54).
 * Chord symbols are a root (A-G with # or b), a quality from QUALITIES and an optional slash bass ("G7/B").
 * Depends on: nothing.
 */
public final class Pitches {
    private Pitches() {}

    private static final String[] SHARP = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
    private static final Pattern NOTE = Pattern.compile("([A-Ga-g])(##|bb|#|b)?(-?[0-9])");
    private static final Pattern CHORD = Pattern.compile("([A-Ga-g])(#|b)?([^/]*)(?:/([A-Ga-g])(#|b)?)?");

    /**
     * Semitones above the root for each chord quality; the empty quality is a major triad. Aliases share a list.
     * Boundary: tones above the root only; the bass of a slash chord is added below by chord().
     */
    public static final Map<String, List<Integer>> QUALITIES = Map.ofEntries(
            Map.entry("", List.of(0, 4, 7)), Map.entry("M", List.of(0, 4, 7)), Map.entry("maj", List.of(0, 4, 7)),
            Map.entry("m", List.of(0, 3, 7)), Map.entry("min", List.of(0, 3, 7)), Map.entry("-", List.of(0, 3, 7)),
            Map.entry("dim", List.of(0, 3, 6)), Map.entry("aug", List.of(0, 4, 8)), Map.entry("+", List.of(0, 4, 8)),
            Map.entry("sus2", List.of(0, 2, 7)), Map.entry("sus4", List.of(0, 5, 7)), Map.entry("sus", List.of(0, 5, 7)),
            Map.entry("5", List.of(0, 7)),
            Map.entry("6", List.of(0, 4, 7, 9)), Map.entry("m6", List.of(0, 3, 7, 9)),
            Map.entry("7", List.of(0, 4, 7, 10)), Map.entry("maj7", List.of(0, 4, 7, 11)), Map.entry("M7", List.of(0, 4, 7, 11)),
            Map.entry("m7", List.of(0, 3, 7, 10)), Map.entry("min7", List.of(0, 3, 7, 10)), Map.entry("-7", List.of(0, 3, 7, 10)),
            Map.entry("mM7", List.of(0, 3, 7, 11)), Map.entry("mmaj7", List.of(0, 3, 7, 11)),
            Map.entry("dim7", List.of(0, 3, 6, 9)), Map.entry("m7b5", List.of(0, 3, 6, 10)),
            Map.entry("aug7", List.of(0, 4, 8, 10)), Map.entry("7#5", List.of(0, 4, 8, 10)), Map.entry("7sus4", List.of(0, 5, 7, 10)),
            Map.entry("9", List.of(0, 4, 7, 10, 14)), Map.entry("maj9", List.of(0, 4, 7, 11, 14)),
            Map.entry("m9", List.of(0, 3, 7, 10, 14)), Map.entry("add9", List.of(0, 4, 7, 14)),
            Map.entry("madd9", List.of(0, 3, 7, 14)));

    /** Chord types the keyboard screen cycles through (Tab), as QUALITIES keys; null plays single notes. */
    public static final List<String> KEYBOARD_CHORDS = java.util.Arrays.asList(null, "", "m", "7", "maj7", "m7", "sus4", "dim", "aug", "5");

    /** MIDI key of a note name such as C4, F#3, Bb2 or c#5, or Integer.MIN_VALUE when it is not one. */
    public static int key(String name) {
        var m = NOTE.matcher(name);
        if (!m.matches()) return Integer.MIN_VALUE;
        return 12 * (Integer.parseInt(m.group(3)) + 1) + semitone(m.group(1), m.group(2));
    }

    /** The name of a MIDI key with sharps, e.g. 54 -> F#3, 60 -> C4. */
    public static String name(int midiKey) {
        return SHARP[Math.floorMod(midiKey, 12)] + (Math.floorDiv(midiKey, 12) - 1);
    }

    /**
     * MIDI keys of a chord symbol whose root sits in the given octave, lowest first; null when the symbol is not a
     * chord. A slash bass goes below the root: the highest key of that pitch class under the root.
     */
    public static int[] chord(String symbol, int octave) {
        var m = CHORD.matcher(symbol);
        if (!m.matches()) return null;
        var tones = QUALITIES.get(m.group(3));
        if (tones == null) return null;
        int root = 12 * (octave + 1) + semitone(m.group(1), m.group(2));
        boolean slash = m.group(4) != null;
        int[] keys = new int[tones.size() + (slash ? 1 : 0)];
        int i = 0;
        // root - 12 + (0..11): the bass pitch class at most an octave under the root, never on or above it.
        if (slash) keys[i++] = root - 12 + Math.floorMod(semitone(m.group(4), m.group(5)) - root, 12);
        for (int t : tones) keys[i++] = root + t;
        return keys;
    }

    /** Chord tones of a quality on a root key, for the keyboard screen; a single note when quality is null. */
    public static int[] chordOn(int rootKey, String quality) {
        if (quality == null) return new int[]{rootKey};
        var tones = QUALITIES.get(quality);
        int[] keys = new int[tones.size()];
        for (int i = 0; i < keys.length; i++) keys[i] = rootKey + tones.get(i);
        return keys;
    }

    /** A chord quality's label for the screen: "maj" for the empty quality. */
    public static String label(String quality) { return quality == null ? "-" : quality.isEmpty() ? "maj" : quality; }

    private static int semitone(String letter, String accidental) {
        int s = switch (letter.toUpperCase(Locale.ROOT)) {
            case "C" -> 0; case "D" -> 2; case "E" -> 4; case "F" -> 5; case "G" -> 7; case "A" -> 9; default -> 11;
        };
        if (accidental == null) return s;
        return switch (accidental) { case "#" -> s + 1; case "##" -> s + 2; case "b" -> s - 1; case "bb" -> s - 2; default -> s; };
    }
}
