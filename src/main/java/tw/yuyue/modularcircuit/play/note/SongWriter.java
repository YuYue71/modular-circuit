package tw.yuyue.modularcircuit.play.note;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Writes a Song as text-format source that TextSong reads back to the same (rounded ms, voice, pitch) sequence.
 * Boundary: text out only; velocity and issues are not written. Notes whose rounded ms are equal share one line.
 * Depends on: Song, Voice, Pitches.
 */
public final class SongWriter {
    private SongWriter() {}

    /** The song as "@title", "@ms" and one "<ms> token ..." line per distinct rounded time. */
    public static String write(Song song) {
        var sb = new StringBuilder();
        // A newline or "//" in the title would break the header line when it is read back.
        String title = song.title() == null ? "" : song.title().replaceAll("[\\r\\n]+", " ").replace("//", "/ /").strip();
        if (!title.isEmpty()) sb.append("@title ").append(title).append('\n');
        sb.append("@ms\n");
        Map<Long, List<Song.Note>> byMs = new TreeMap<>();
        for (Song.Note n : song.notes()) {
            long ms = Double.isFinite(n.ms()) ? Math.max(0, Math.round(n.ms())) : 0;
            byMs.computeIfAbsent(ms, k -> new ArrayList<>()).add(n);
        }
        for (var e : byMs.entrySet()) {
            sb.append(e.getKey());
            for (Song.Note n : e.getValue()) sb.append(' ').append(token(n));
            sb.append('\n');
        }
        return sb.toString();
    }

    /** A pitched voice inside MIDI 0-127 gets a note name (readable); everything else the raw pitch. */
    private static String token(Song.Note n) {
        Voice v = n.voice();
        if (v == null) return Integer.toString(n.pitch());
        int key = v.base() + n.pitch();
        if (v.pitched() && key >= 0 && key <= 127) return Pitches.name(key) + "@" + v.id();
        return n.pitch() + "@" + v.id();
    }
}
