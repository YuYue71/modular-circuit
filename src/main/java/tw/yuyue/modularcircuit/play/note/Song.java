package tw.yuyue.modularcircuit.play.note;

import java.util.List;

/**
 * A song as read from a file, before Arrangement and Fit place it on note blocks.
 * notes: sorted by time; a note's pitch is the note block note of its voice and may lie outside 0-24 (Fit moves or
 * drops it). issues: what the reader skipped or could not read, for the chat report and the editor's gutter.
 * tracks (2.1): the parts of the source a player may remap or mute per song (Arrangement); a note names its part by
 * index, -1 when the reader made no parts (songs built in code).
 * Depends on: Voice.
 */
public record Song(String title, List<Note> notes, List<Issue> issues, List<Track> tracks) {
    /**
     * One note. ms: from the song start, at the song's own tempo. voice: null when the file names no instrument,
     * which means "any note block" (the pre-2.1 text format). pitch: note block note of the voice (harp's when the
     * voice is null). velocity: 0-100, as loud as written; 100 when the format has none. track: index into tracks.
     */
    public record Note(double ms, Voice voice, int pitch, int velocity, int track) {
        public Note(double ms, Voice voice, int pitch, int velocity) { this(ms, voice, pitch, velocity, -1); }
    }

    /**
     * Something skipped while reading. key: names the message (mc.ui.notebot_issue_<key>); line: 1-based line of a
     * text song, 0 otherwise; detail: the offending text or a count, shown with the message.
     */
    public record Issue(String key, int line, String detail) {}

    /**
     * One part of the source. id: stable across reads of the same file, the key the per-song settings store
     * (text "harp" or "any", NBS "layer3:harp", MIDI "ch1:p0" or "drums"). number: NBS layer (0-based) or MIDI channel
     * (0-based), -1 for text. program: MIDI program, -1 otherwise. name: NBS layer name, may be blank. voice: what
     * the part plays as written; null for voice-less text notes and for MIDI drums, which use several voices.
     */
    public record Track(String id, Kind kind, int number, int program, String name, Voice voice) {
        public enum Kind { TEXT, NBS, MIDI, DRUMS }
    }

    public Song {
        notes = List.copyOf(notes);
        issues = List.copyOf(issues);
        tracks = List.copyOf(tracks);
    }

    public Song(String title, List<Note> notes, List<Issue> issues) { this(title, notes, issues, List.of()); }

    /** Time of the last note, in milliseconds; 0 for an empty song. */
    public double lastMs() { return notes.isEmpty() ? 0 : notes.get(notes.size() - 1).ms(); }

    /** Notes per track index, for the setup screen. */
    public int[] trackCounts() {
        int[] out = new int[tracks.size()];
        for (var n : notes) if (n.track() >= 0 && n.track() < out.length) out[n.track()]++;
        return out;
    }
}
