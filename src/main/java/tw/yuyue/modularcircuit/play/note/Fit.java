package tw.yuyue.modularcircuit.play.note;

import java.util.*;

/**
 * Places a song on note blocks: every note ends with a voice (or none, for "any note block") and a note 0-24.
 * Order per note: in range as written; else another voice whose range holds the same sounding key (Voice.fallbacks,
 * pitched voices only); else the same voice moved by octaves; else dropped. Percussion and voice-less notes only
 * move by octaves. Then notes of the same voice and note at the same moment merge, because the server plays one
 * note block once per tick anyway (ServerWorld queues block events in a set), and chords may be spread into an
 * arpeggio.
 * Boundary: timing stays as the song wrote it; Notebot scales it by the tempo setting.
 * Depends on: Song, Voice.
 */
public final class Fit {
    private Fit() {}

    /**
     * switchVoices / shiftOctaves: the two ways out of range, each can be turned off. anyVoice: ignore the song's
     * instruments and keep only the written notes (any note block plays them). arpeggioMs: delay between the notes
     * of a chord, 0 for none; arpeggioDown: highest note first.
     */
    public record Options(boolean switchVoices, boolean shiftOctaves, boolean anyVoice, int arpeggioMs, boolean arpeggioDown) {}

    /** A note ready to play: voice null means any note block; note is 0-24. */
    public record Play(double ms, Voice voice, int note) {
        /** Sounding MIDI key, harp's range for a voice-less note; used to order arpeggios and name notes. */
        public int key() { return (voice == null ? Voice.HARP : voice).base() + note; }
    }

    /** The placed notes, sorted by time, and how many notes each step changed or dropped. */
    public record Result(List<Play> notes, int switched, int shifted, int dropped, int merged) {}

    /** Two notes closer than this (ms) count as one moment for merging and arpeggios. */
    private static final double SAME_MOMENT = 0.5;

    public static Result fit(Song song, Options o) {
        var placed = new ArrayList<Play>(song.notes().size());
        int switched = 0, shifted = 0, dropped = 0;
        for (var n : song.notes()) {
            Voice voice = o.anyVoice() ? null : n.voice();
            int note = n.pitch();
            if (note < 0 || note >= Voice.NOTES) {
                Voice other = voice != null && voice.pitched() && o.switchVoices() ? other(voice, voice.base() + note) : null;
                if (other != null) { note = voice.base() + note - other.base(); voice = other; switched++; }
                else if (o.shiftOctaves()) { note = octaves(note); shifted++; }
                else { dropped++; continue; }
            }
            placed.add(new Play(n.ms(), voice, note));
        }
        placed.sort(Comparator.comparingDouble(Play::ms));
        int before = placed.size();
        var notes = merge(placed);
        int merged = before - notes.size();
        if (o.arpeggioMs() > 0) notes = arpeggio(notes, o.arpeggioMs(), o.arpeggioDown());
        return new Result(List.copyOf(notes), switched, shifted, dropped, merged);
    }

    /** Moves a note by whole octaves into 0-24, to the octave nearest the written one (below: 0-11, above: 13-24). */
    static int octaves(int note) {
        if (note < 0) return note + 12 * ((-note + 11) / 12);
        if (note >= Voice.NOTES) return note - 12 * ((note - 24 + 11) / 12);
        return note;
    }

    /** The first fallback voice of v whose range holds the key, or null. */
    private static Voice other(Voice v, int key) {
        for (Voice f : v.fallbacks()) if (f.covers(key)) return f;
        return null;
    }

    /** Drops a note that repeats the voice and note of another at the same moment (input sorted by time). */
    private static List<Play> merge(List<Play> sorted) {
        var out = new ArrayList<Play>(sorted.size());
        var seen = new HashSet<Long>();
        double start = Double.NEGATIVE_INFINITY;
        for (var p : sorted) {
            if (p.ms() - start >= SAME_MOMENT) { start = p.ms(); seen.clear(); }
            long id = (p.voice() == null ? 0 : p.voice().ordinal() + 1) * 64L + p.note();
            if (seen.add(id)) out.add(p);
        }
        return out;
    }

    /** Spreads each moment with two or more notes: note i (by key, low to high or the reverse) waits i * stepMs. */
    private static List<Play> arpeggio(List<Play> sorted, int stepMs, boolean down) {
        var out = new ArrayList<Play>(sorted.size());
        Comparator<Play> byKey = Comparator.comparingInt(Play::key);
        if (down) byKey = byKey.reversed();
        for (int i = 0; i < sorted.size(); ) {
            int j = i + 1;
            while (j < sorted.size() && sorted.get(j).ms() - sorted.get(i).ms() < SAME_MOMENT) j++;
            var group = new ArrayList<>(sorted.subList(i, j));
            group.sort(byKey);
            for (int k = 0; k < group.size(); k++) {
                var p = group.get(k);
                out.add(k == 0 ? p : new Play(p.ms() + (double) k * stepMs, p.voice(), p.note()));
            }
            i = j;
        }
        out.sort(Comparator.comparingDouble(Play::ms));
        return out;
    }
}
