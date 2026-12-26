package tw.yuyue.modularcircuit.play.note;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reader for Note Block Studio (.nbs) files, classic and new (version 1-5) layouts, little-endian.
 * Boundary: bytes in, Song out; custom instruments are skipped (counted as an issue), loop data and the custom
 * instrument section are not needed. Input is untrusted: every read is bounds-checked, string lengths are checked
 * against the bytes left, and each loop step consumes input, so a bad file ends in a SongFormatException, not a hang.
 * Depends on: Song, SongFormatException, Voice, Songs (limits).
 */
public final class NbsSong {
    private NbsSong() {}

    /** Thrown inside the reader when the data ends; mapped to "truncated" (or tolerated for classic layer data). */
    private static final class Eof extends Exception {
        Eof() { super(null, null, false, false); }
    }

    /** Little-endian cursor over the file bytes. */
    private static final class In {
        final byte[] d;
        int p;
        In(byte[] d) { this.d = d; }
        int left() { return d.length - p; }
        void need(int n) throws Eof { if (n < 0 || n > left()) throw new Eof(); }
        int u8() throws Eof { need(1); return d[p++] & 0xFF; }
        int u16() throws Eof { need(2); int v = (d[p] & 0xFF) | (d[p + 1] & 0xFF) << 8; p += 2; return v; }
        int s16() throws Eof { return (short) u16(); }
        int s32() throws Eof {
            need(4);
            int v = (d[p] & 0xFF) | (d[p + 1] & 0xFF) << 8 | (d[p + 2] & 0xFF) << 16 | (d[p + 3] & 0xFF) << 24;
            p += 4;
            return v;
        }
        /** int32 length + UTF-8 bytes; a negative or too long length is an error, never an allocation. */
        String str() throws Eof {
            int n = s32();
            need(n);
            String s = new String(d, p, n, StandardCharsets.UTF_8);
            p += n;
            return s;
        }
    }

    /**
     * Parses an .nbs file. title is used when the file's song name is blank. Throws SongFormatException "nbs" for
     * unreadable data and "too_many" past Songs.MAX_NOTES notes.
     */
    public static Song parse(String title, byte[] data) throws SongFormatException {
        try {
            return read(title, new In(data));
        } catch (Eof e) {
            throw new SongFormatException("nbs", "truncated");
        }
    }

    private static Song read(String title, In r) throws Eof, SongFormatException {
        int first = r.u16();
        int version = 0, vanilla = 10;
        if (first == 0) {
            version = r.u8();
            if (version < 1 || version > 5) throw new SongFormatException("nbs", "version " + version);
            vanilla = r.u8();
            if (version >= 3) r.u16(); // song length: not needed, the notes end themselves
        }
        int layerCount = r.u16();
        String name = r.str();
        r.str(); // author
        r.str(); // original author
        r.str(); // description
        int tempo = r.u16();
        if (tempo == 0) tempo = 1000; // 10 ticks per second
        r.u8(); r.u8(); r.u8(); // auto-save, auto-save minutes, time signature
        for (int i = 0; i < 5; i++) r.s32(); // minutes spent, clicks, blocks added and removed
        r.str(); // import name
        if (version >= 4) { r.u8(); r.u8(); r.u16(); } // loop, max loop count, loop start

        record Raw(int tick, int layer, int instrument, int key, int velocity, int fine) {}
        List<Raw> raw = new ArrayList<>();
        int tick = -1;
        while (true) {
            int jump = r.u16();
            if (jump == 0) break;
            tick += jump;
            int layer = -1;
            while (true) {
                int lj = r.u16();
                if (lj == 0) break;
                layer += lj;
                int instrument = r.u8();
                int key = r.u8();
                int velocity = 100, fine = 0;
                if (version >= 4) { velocity = Math.min(100, r.u8()); r.u8(); fine = r.s16(); } // velocity, panning, cents
                // RISK: a hostile file can list endless notes; cap before the list grows past the limit.
                if (raw.size() >= Songs.MAX_NOTES) throw new SongFormatException("too_many", "> " + Songs.MAX_NOTES);
                raw.add(new Raw(tick, layer, instrument, key, velocity, fine));
            }
        }

        // Layers follow the notes. Classic files may stop here (or inside a layer): the rest count as volume 100.
        int[] volume = new int[layerCount];
        String[] layerNames = new String[layerCount];
        java.util.Arrays.fill(volume, 100);
        java.util.Arrays.fill(layerNames, "");
        try {
            for (int i = 0; i < layerCount; i++) {
                layerNames[i] = r.str().strip();
                if (version >= 4) r.u8(); // lock
                int v = r.u8();
                if (version >= 2) r.u8(); // stereo
                volume[i] = Math.min(100, v);
            }
        } catch (Eof e) {
            if (version != 0) throw e;
        }

        double ticksPerSecond = tempo / 100.0;
        List<Song.Note> notes = new ArrayList<>(raw.size());
        // Parts (2.1): one per layer and instrument, since a layer may mix instruments; see Song.Track.
        List<Song.Track> tracks = new ArrayList<>();
        java.util.Map<String, Integer> trackIndex = new java.util.HashMap<>();
        int custom = 0, silent = 0;
        for (Raw n : raw) {
            Voice voice = n.instrument < vanilla ? Voice.nbs(n.instrument) : null;
            if (voice == null) { custom++; continue; }
            int layerVol = n.layer >= 0 && n.layer < volume.length ? volume[n.layer] : 100;
            int velocity = n.velocity * layerVol / 100;
            if (velocity <= 0) { silent++; continue; }
            int pitch = n.key - 33 + Math.round(n.fine / 100f);
            String layerName = n.layer >= 0 && n.layer < layerNames.length ? layerNames[n.layer] : "";
            int track = trackIndex.computeIfAbsent("layer" + n.layer + ":" + voice.id(), id -> {
                tracks.add(new Song.Track(id, Song.Track.Kind.NBS, n.layer, -1, layerName, voice));
                return tracks.size() - 1;
            });
            notes.add(new Song.Note(n.tick * 1000.0 / ticksPerSecond, voice, pitch, velocity, track));
        }
        notes.sort((a, b) -> Double.compare(a.ms(), b.ms()));
        List<Song.Issue> issues = new ArrayList<>();
        if (custom > 0) issues.add(new Song.Issue("custom", 0, Integer.toString(custom)));
        if (silent > 0) issues.add(new Song.Issue("silent", 0, Integer.toString(silent)));
        return new Song(name.isBlank() ? title : name.strip(), notes, issues, tracks);
    }
}
