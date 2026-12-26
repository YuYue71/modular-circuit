package tw.yuyue.modularcircuit.play.note;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A player's per-song arrangement (2.1): each source part (Song.Track) keeps its instrument, plays on another one or
 * is muted, and the whole song may be transposed by semitones. Applied after reading and before Fit, so range
 * fitting still moves or drops what the new instrument cannot reach.
 * Rules: a part moved between two pitched voices keeps its sounding key (a bass line on harp sounds the same notes);
 * a drum part moved to a pitched voice, or a pitched part moved to a drum, keeps the note block note, because a drum
 * note has no musical key. Transposing moves pitched and voice-less notes only. A moved part stays on the instrument
 * the player chose: its notes outside that range move by octaves here, so Fit never hands them to a third one.
 * targets maps a track id to MUTE or a voice id; a missing id keeps the part as written. Unknown values are dropped
 * when the record is built, so a hand-edited settings file cannot inject anything else.
 * Depends on: Song, Voice.
 */
public record Arrangement(int transpose, Map<String, String> targets) {
    public static final String MUTE = "mute";
    public static final int MAX_TRANSPOSE = 24;
    public static final Arrangement NONE = new Arrangement(0, Map.of());
    /** RISK: the settings file is untrusted; a song has at most a few hundred parts, so more are ignored. */
    private static final int MAX_TARGETS = 1024;

    public Arrangement {
        transpose = Math.max(-MAX_TRANSPOSE, Math.min(MAX_TRANSPOSE, transpose));
        var clean = new LinkedHashMap<String, String>();
        if (targets != null) {
            for (var e : targets.entrySet()) {
                if (clean.size() >= MAX_TARGETS) break;
                String id = e.getKey(), to = e.getValue();
                if (id == null || id.isBlank() || id.length() > 64 || to == null) continue;
                if (to.equals(MUTE) || Voice.byId(to) != null) clean.put(id, to.equals(MUTE) ? MUTE : Voice.byId(to).id());
            }
        }
        targets = Map.copyOf(clean);
    }

    /** The target of a part: "" keeps it, MUTE silences it, otherwise a voice id. */
    public String target(String trackId) { return targets.getOrDefault(trackId, ""); }

    /** A copy with one part's target changed; "" (or null) keeps the part as written. */
    public Arrangement with(String trackId, String target) {
        var map = new LinkedHashMap<>(targets);
        if (target == null || target.isEmpty()) map.remove(trackId);
        else map.put(trackId, target);
        return new Arrangement(transpose, map);
    }

    public Arrangement transposed(int semitones) { return new Arrangement(semitones, targets); }

    public boolean isDefault() { return transpose == 0 && targets.isEmpty(); }

    /** The voice a part sounds on after the arrangement; null when muted or when it mixes voices (MIDI drums). */
    public Voice voiceOf(Song.Track track) {
        String to = target(track.id());
        if (to.equals(MUTE)) return null;
        return to.isEmpty() ? track.voice() : Voice.byId(to);
    }

    /** The song with the arrangement applied (see the class comment); the same song when nothing is changed. */
    public Song apply(Song song) {
        if (isDefault()) return song;
        var tracks = song.tracks();
        var out = new ArrayList<Song.Note>(song.notes().size());
        for (var n : song.notes()) {
            String to = n.track() >= 0 && n.track() < tracks.size() ? target(tracks.get(n.track()).id()) : "";
            if (to.equals(MUTE)) continue;
            Voice voice = n.voice();
            int pitch = n.pitch();
            Voice target = to.isEmpty() ? null : Voice.byId(to);
            if (target != null && target != voice) {
                boolean fromPitched = voice == null || voice.pitched();
                if (fromPitched && target.pitched()) pitch = (voice == null ? Voice.HARP : voice).base() + pitch - target.base();
                voice = target;
            }
            if (transpose != 0 && (voice == null || voice.pitched())) pitch += transpose;
            if (target != null) pitch = Fit.octaves(pitch);
            out.add(new Song.Note(n.ms(), voice, pitch, n.velocity(), n.track()));
        }
        return new Song(song.title(), out, song.issues(), tracks);
    }
}
