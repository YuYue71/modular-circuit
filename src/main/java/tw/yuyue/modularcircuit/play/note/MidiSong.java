package tw.yuyue.modularcircuit.play.note;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Reader for Standard MIDI Files (format 0, 1, 2; format 2 is read like 1) with its own parser, no javax.sound.
 * Notes become note block notes: GM programs map to voices (PROGRAM_VOICES), channel 10 (index 9) to percussion
 * (DRUM_VOICE and DRUM_PITCH). Tempo changes from all tracks form one tempo map applied to every track.
 * Boundary: bytes in, Song out; note lengths, pedals, bends and controllers are ignored (note blocks have no length).
 * Input is untrusted: every read is bounds-checked, every loop consumes input, counts are capped.
 * Depends on: Song, SongFormatException, Voice, Songs (limits).
 */
public final class MidiSong {
    private MidiSong() {}

    private static final int DEFAULT_TEMPO = 500_000; // microseconds per quarter note
    private static final int MAX_TEMPOS = 100_000;

    /**
     * GM program (0-127) to voice. Null marks sound effects (120-127), which are skipped and reported as "effects".
     * 0-3 pianos HARP, 4-5 electric piano PLING, 6-7 harpsichord/clavinet HARP; 8-10 celesta, glockenspiel, music box
     * BELL; 11-12 vibraphone, marimba IRON_XYLOPHONE; 13 xylophone; 14 tubular bells CHIME; 15 dulcimer BANJO;
     * 16-20 organs BIT; 21-23 accordion, harmonica FLUTE; 24-31 guitars; 32-39 basses; 40-44 bowed strings FLUTE;
     * 45-46 pizzicato, harp HARP; 47 timpani BASS; 48-54 ensembles, choir FLUTE; 55 orchestra hit HARP; 56-63 brass BIT;
     * 64-70 reeds FLUTE; 71 clarinet BIT; 72-79 pipes FLUTE; 80-87 synth leads BIT; 88-103 pads and FX PLING;
     * 104-106 sitar, banjo, shamisen BANJO; 107 koto HARP; 108 kalimba IRON_XYLOPHONE; 109 bagpipe DIDGERIDOO;
     * 110-111 fiddle, shanai FLUTE; 112 tinkle bell BELL; 113 agogo COW_BELL; 114 steel drums IRON_XYLOPHONE;
     * 115 woodblock HAT; 116-118 taiko, melodic tom, synth drum BASEDRUM; 119 reverse cymbal SNARE.
     */
    private static final Voice[] PROGRAM_VOICES = new Voice[128];
    /** GM percussion key (0-127) to voice; null for keys that are not mapped (reported as "drums"). */
    private static final Voice[] DRUM_VOICE = new Voice[128];
    /** Note block pitch (0-24) of the voice's note for each mapped GM percussion key. */
    private static final int[] DRUM_PITCH = new int[128];

    private static void programs(int from, int to, Voice v) { Arrays.fill(PROGRAM_VOICES, from, to + 1, v); }
    private static void drum(int key, Voice v, int pitch) { DRUM_VOICE[key] = v; DRUM_PITCH[key] = pitch; }

    static {
        programs(0, 3, Voice.HARP); programs(4, 5, Voice.PLING); programs(6, 7, Voice.HARP);
        programs(8, 10, Voice.BELL); programs(11, 12, Voice.IRON_XYLOPHONE); programs(13, 13, Voice.XYLOPHONE);
        programs(14, 14, Voice.CHIME); programs(15, 15, Voice.BANJO); programs(16, 20, Voice.BIT);
        programs(21, 23, Voice.FLUTE); programs(24, 31, Voice.GUITAR); programs(32, 39, Voice.BASS);
        programs(40, 44, Voice.FLUTE); programs(45, 46, Voice.HARP); programs(47, 47, Voice.BASS);
        programs(48, 54, Voice.FLUTE); programs(55, 55, Voice.HARP); programs(56, 63, Voice.BIT);
        programs(64, 70, Voice.FLUTE); programs(71, 71, Voice.BIT); programs(72, 79, Voice.FLUTE);
        programs(80, 87, Voice.BIT); programs(88, 103, Voice.PLING); programs(104, 106, Voice.BANJO);
        programs(107, 107, Voice.HARP); programs(108, 108, Voice.IRON_XYLOPHONE); programs(109, 109, Voice.DIDGERIDOO);
        programs(110, 111, Voice.FLUTE); programs(112, 112, Voice.BELL); programs(113, 113, Voice.COW_BELL);
        programs(114, 114, Voice.IRON_XYLOPHONE); programs(115, 115, Voice.HAT); programs(116, 118, Voice.BASEDRUM);
        programs(119, 119, Voice.SNARE); // 120-127 stay null: sound effects

        // Percussion table (GM keys 35-81). Kicks are low BASEDRUM, toms climb in BASEDRUM, snares and clap are SNARE,
        // side stick, hi-hats, tambourine, claves and wood blocks are HAT, cymbals are high SNARE/HAT, cowbell and
        // agogo COW_BELL, triangles BELL, congas and bongos split between BASEDRUM (low) and HAT (high).
        drum(35, Voice.BASEDRUM, 1); drum(36, Voice.BASEDRUM, 3);                         // kicks
        drum(37, Voice.HAT, 6);                                                           // side stick
        drum(38, Voice.SNARE, 10); drum(39, Voice.SNARE, 16); drum(40, Voice.SNARE, 12);  // snare, clap, electric snare
        drum(41, Voice.BASEDRUM, 6); drum(43, Voice.BASEDRUM, 9); drum(45, Voice.BASEDRUM, 12);
        drum(47, Voice.BASEDRUM, 15); drum(48, Voice.BASEDRUM, 18); drum(50, Voice.BASEDRUM, 21); // toms, rising
        drum(42, Voice.HAT, 12); drum(44, Voice.HAT, 8); drum(46, Voice.HAT, 18);         // closed, pedal, open hi-hat
        drum(49, Voice.SNARE, 22); drum(51, Voice.HAT, 22); drum(52, Voice.SNARE, 24);    // crash, ride, china
        drum(53, Voice.HAT, 24); drum(55, Voice.HAT, 20); drum(57, Voice.SNARE, 20); drum(59, Voice.HAT, 21); // ride bell, splash, crash 2, ride 2
        drum(54, Voice.HAT, 16);                                                          // tambourine
        drum(56, Voice.COW_BELL, 6); drum(67, Voice.COW_BELL, 12); drum(68, Voice.COW_BELL, 6); // cowbell, agogos
        drum(60, Voice.HAT, 14); drum(61, Voice.BASEDRUM, 14);                            // bongos
        drum(62, Voice.HAT, 10); drum(63, Voice.BASEDRUM, 16); drum(64, Voice.BASEDRUM, 12); // congas
        drum(75, Voice.HAT, 20); drum(76, Voice.HAT, 16); drum(77, Voice.HAT, 12);        // claves, wood blocks
        drum(80, Voice.BELL, 12); drum(81, Voice.BELL, 18);                               // triangles
    }

    /** A note-on before the program, voice and tempo are applied. */
    private record Raw(long tick, int channel, int key, int velocity) {}

    /** Cursor with bounds-checked reads over one chunk. */
    private static final class In {
        final byte[] d;
        int p;
        final int end;
        In(byte[] d, int p, int end) { this.d = d; this.p = p; this.end = end; }
        int u8() throws SongFormatException { if (p >= end) throw bad("truncated"); return d[p++] & 0xFF; }
        int u16() throws SongFormatException { int a = u8(); return a << 8 | u8(); }
        long u32() throws SongFormatException { long a = u16(); return a << 16 | u16(); }
        void skip(long n) throws SongFormatException { if (n < 0 || n > end - p) throw bad("truncated"); p += (int) n; }
        /** Variable-length quantity of at most 4 bytes. */
        int vlq() throws SongFormatException {
            int v = 0;
            for (int i = 0; i < 4; i++) {
                int b = u8();
                v = v << 7 | (b & 0x7F);
                if ((b & 0x80) == 0) return v;
            }
            throw bad("bad variable-length value");
        }
    }

    private static SongFormatException bad(String reason) { return new SongFormatException("midi", reason); }

    /**
     * Parses a .mid file. minVelocity (0-100) drops quieter notes ("quiet" issue). Throws SongFormatException "midi"
     * for unreadable data and "too_many" when the file has more than Songs.MAX_NOTES note-ons.
     */
    public static Song parse(String title, byte[] data, int minVelocity) throws SongFormatException {
        if (data.length < 14 || data[0] != 'M' || data[1] != 'T' || data[2] != 'h' || data[3] != 'd') throw bad("not a MIDI file");
        var head = new In(data, 4, data.length);
        long hlen = head.u32();
        if (hlen < 6 || hlen > data.length - 8) throw bad("bad header");
        int format = head.u16();
        head.u16(); // declared track count: the chunks themselves are authoritative
        int division = head.u16();
        if (format > 2) throw bad("format " + format);
        boolean smpte = (division & 0x8000) != 0;
        double tpq = division, msPerTick = 0;
        if (smpte) {
            int fps = 256 - (division >> 8);
            double realFps = fps == 29 ? 29.97 : fps;
            int perFrame = division & 0xFF;
            if (fps < 1 || perFrame == 0) throw bad("bad SMPTE division");
            msPerTick = 1000.0 / (realFps * perFrame);
        } else if (division == 0) {
            throw bad("zero division");
        }

        List<Raw> raws = new ArrayList<>();
        List<long[]> tempos = new ArrayList<>();     // {tick, microseconds per quarter}
        List<long[]>[] programs = newProgramLists(); // per channel: {tick, program}
        int pos = 8 + (int) hlen;
        int tracks = 0;
        // Each chunk consumes at least 8 bytes, so this loop is bounded by the file size.
        while (pos + 8 <= data.length) {
            var hdr = new In(data, pos, data.length);
            boolean mtrk = data[pos] == 'M' && data[pos + 1] == 'T' && data[pos + 2] == 'r' && data[pos + 3] == 'k';
            hdr.p = pos + 4;
            long len = hdr.u32();
            if (len > data.length - pos - 8) throw bad("truncated track");
            if (mtrk) { track(new In(data, pos + 8, pos + 8 + (int) len), raws, tempos, programs); tracks++; }
            pos += 8 + (int) len; // unknown chunks are skipped
        }
        if (tracks == 0) throw bad("no tracks");

        for (var list : programs) list.sort((x, y) -> Long.compare(x[0], y[0])); // tracks may interleave
        // Tempo map: segments {tick, us, ms at tick}; later events at the same tick replace earlier ones.
        tempos.sort((a, b) -> Long.compare(a[0], b[0]));
        int n = 1;
        long[] segTick = new long[tempos.size() + 1], segUs = new long[tempos.size() + 1];
        double[] segMs = new double[tempos.size() + 1];
        segUs[0] = DEFAULT_TEMPO;
        for (long[] t : tempos) {
            if (t[0] == segTick[n - 1]) { segUs[n - 1] = t[1]; continue; }
            // ms is accumulated per segment in double precision, never through integer division
            segMs[n] = segMs[n - 1] + (t[0] - segTick[n - 1]) * (segUs[n - 1] / 1000.0) / tpq;
            segTick[n] = t[0];
            segUs[n] = t[1];
            n++;
        }

        int quiet = 0, drums = 0, effects = 0;
        List<Song.Note> notes = new ArrayList<>(raws.size());
        // Parts (2.1): one per channel and program, drums as one; see Song.Track.
        List<Song.Track> parts = new ArrayList<>();
        java.util.Map<String, Integer> trackIndex = new java.util.HashMap<>();
        for (Raw r : raws) {
            int v100 = (r.velocity * 100 + 63) / 127; // round(v * 100 / 127)
            if (v100 < minVelocity) { quiet++; continue; }
            Voice voice;
            int pitch, track;
            if (r.channel == 9) {
                voice = DRUM_VOICE[r.key];
                if (voice == null) { drums++; continue; }
                pitch = DRUM_PITCH[r.key];
                track = trackIndex.computeIfAbsent("drums", id -> {
                    parts.add(new Song.Track(id, Song.Track.Kind.DRUMS, 9, -1, "", null));
                    return parts.size() - 1;
                });
            } else {
                int program = programAt(programs[r.channel], r.tick);
                Voice mapped = voice = PROGRAM_VOICES[program];
                if (voice == null) { effects++; continue; }
                pitch = r.key - voice.base();
                track = trackIndex.computeIfAbsent("ch" + (r.channel + 1) + ":p" + program, id -> {
                    parts.add(new Song.Track(id, Song.Track.Kind.MIDI, r.channel, program, "", mapped));
                    return parts.size() - 1;
                });
            }
            double ms;
            if (smpte) {
                ms = r.tick * msPerTick;
            } else {
                int s = segmentAt(segTick, n, r.tick);
                ms = segMs[s] + (r.tick - segTick[s]) * (segUs[s] / 1000.0) / tpq;
            }
            notes.add(new Song.Note(ms, voice, pitch, v100, track));
        }
        notes.sort((a, b) -> Double.compare(a.ms(), b.ms()));
        List<Song.Issue> issues = new ArrayList<>();
        if (quiet > 0) issues.add(new Song.Issue("quiet", 0, Integer.toString(quiet)));
        if (drums > 0) issues.add(new Song.Issue("drums", 0, Integer.toString(drums)));
        if (effects > 0) issues.add(new Song.Issue("effects", 0, Integer.toString(effects)));
        return new Song(title, notes, issues, parts);
    }

    @SuppressWarnings("unchecked")
    private static List<long[]>[] newProgramLists() {
        List<long[]>[] l = new List[16];
        for (int i = 0; i < 16; i++) l[i] = new ArrayList<>();
        return l;
    }

    /** Last segment starting at or before tick (binary search); segment 0 starts at tick 0. */
    private static int segmentAt(long[] segTick, int n, long tick) {
        int lo = 0, hi = n - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (segTick[mid] <= tick) lo = mid; else hi = mid - 1;
        }
        return lo;
    }

    /** Program of a channel at a tick: the last change at or before it (list sorted by tick), else 0. */
    private static int programAt(List<long[]> changes, long tick) {
        int lo = 0, hi = changes.size() - 1, best = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (changes.get(mid)[0] <= tick) { best = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return best < 0 ? 0 : (int) changes.get(best)[1];
    }

    /** Reads one MTrk chunk: collects note-ons, tempo changes and program changes. */
    private static void track(In r, List<Raw> raws, List<long[]> tempos, List<long[]>[] programs) throws SongFormatException {
        long tick = 0;
        int running = 0;
        // Every pass reads at least one byte (the delta time), so the loop ends with the chunk.
        while (r.p < r.end) {
            tick += r.vlq();
            int b = r.u8();
            int status;
            if (b >= 0x80) {
                status = b;
                running = b < 0xF0 ? b : 0; // meta and sysex events cancel running status
            } else {
                if (running == 0) throw bad("data byte without status");
                status = running;
                r.p--; // the byte is the first data byte
            }
            if (status == 0xFF) {
                int type = r.u8();
                int len = r.vlq();
                if (len > r.end - r.p) throw bad("truncated meta event");
                if (type == 0x2F) return;
                if (type == 0x51 && len == 3) {
                    long us = (r.d[r.p] & 0xFFL) << 16 | (r.d[r.p + 1] & 0xFFL) << 8 | (r.d[r.p + 2] & 0xFFL);
                    if (us == 0) throw bad("zero tempo");
                    if (tempos.size() >= MAX_TEMPOS) throw new SongFormatException("too_many", "tempo changes");
                    tempos.add(new long[]{tick, us});
                }
                r.skip(len);
            } else if (status == 0xF0 || status == 0xF7) {
                r.skip(r.vlq());
            } else if (status >= 0xF1) {
                throw bad("bad status " + status);
            } else {
                int kind = status & 0xF0, ch = status & 0x0F;
                int d1 = r.u8();
                int d2 = kind == 0xC0 || kind == 0xD0 ? 0 : r.u8();
                if (d1 >= 0x80 || d2 >= 0x80) throw bad("bad data byte");
                if (kind == 0x90 && d2 > 0) {
                    // RISK: cap before the list grows; a file this dense is not a song for note blocks.
                    if (raws.size() >= Songs.MAX_NOTES) throw new SongFormatException("too_many", "> " + Songs.MAX_NOTES);
                    raws.add(new Raw(tick, ch, d1, d2));
                } else if (kind == 0xC0) {
                    programs[ch].add(new long[]{tick, d1});
                }
            }
        }
    }
}
