package tw.yuyue.modularcircuit.play.note;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Reader for the text song format: one note line per moment ("time token token ..."), with directives (@title,
 * @instrument, @octave, @transpose, @tps, @bpm, @meter, @ms) and comments (# line, // rest of line). Also reads the
 * legacy "tick pitch [instrument]" lines unchanged. Boundary: text in, Song out; never throws, a bad line becomes a
 * Song.Issue and is skipped. The text is untrusted: numbers are length-limited, issues and notes are capped.
 * Depends on: Song, Voice, Pitches, Songs (limits).
 */
public final class TextSong {
    private TextSong() {}

    private static final Pattern DEC = Pattern.compile("\\d{1,12}(\\.\\d{1,9})?");
    private static final Pattern BAR = Pattern.compile("(\\d{1,6}):(\\d{1,6}(?:\\.\\d{1,9})?)");
    private static final Pattern INT = Pattern.compile("[+-]?\\d{1,6}");
    private static final Pattern ARP = Pattern.compile("~(-?)(\\d{1,4})");
    private static final Pattern CHORD = Pattern.compile("\\[([^\\]]+)\\](-?\\d{1,2})?(?:@(.+))?");
    /** Delay between arpeggio notes per step of the ~N token, in ms. */
    private static final int ARP_STEP_MS = 50;
    /** RISK: a file of garbage could report one issue per token; keep the list small. */
    private static final int MAX_ISSUES = 1000;

    private enum Unit { TICKS, BEATS, MS }

    /** A token's note before the line's voice is known. key: true when value is a MIDI key, else a note block pitch. */
    private record Pending(boolean key, int value, Voice voice) {}

    /** What the line contributes to the arpeggio sort. */
    private record LineNote(Voice voice, int pitch) {
        int sounding() { return (voice == null ? Voice.HARP : voice).base() + pitch; }
    }

    /**
     * Parses a text song. title is used unless an @title directive overrides it. Stops reading after more than
     * Songs.MAX_NOTES notes so that the caller (Songs) can report "too_many" without holding unbounded memory.
     */
    public static Song parse(String title, String text) {
        var p = new Parser(title);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String[] lines = text.split("\r\n|\r|\n", -1);
        for (int i = 0; i < lines.length && p.notes.size() <= Songs.MAX_NOTES; i++) p.line(lines[i], i + 1);
        p.notes.sort(Comparator.comparingDouble(Song.Note::ms)); // stable: equal ms keep input order
        return new Song(p.title, p.notes, p.issues, p.tracks);
    }

    /** Mutable reading state for one file; kept apart so parse() stays a pure function. */
    private static final class Parser {
        String title;
        final List<Song.Note> notes = new ArrayList<>();
        final List<Song.Issue> issues = new ArrayList<>();
        /** One part per voice as written (2.1), "any" for voice-less notes; see Song.Track. */
        final List<Song.Track> tracks = new ArrayList<>();
        final java.util.Map<String, Integer> trackIndex = new java.util.HashMap<>();
        Voice defVoice;
        int octave = 4;
        int transpose;
        Unit unit = Unit.TICKS;
        double tps = 20, bpm = 120;
        int meter = 4;
        boolean started; // a note line with a valid time was read: the unit is now fixed
        double anchorPos, anchorMs;

        Parser(String title) { this.title = title; }

        /** Index of the voice's part, created on its first note. */
        int track(Voice v) {
            String id = v == null ? "any" : v.id();
            return trackIndex.computeIfAbsent(id, k -> {
                tracks.add(new Song.Track(k, Song.Track.Kind.TEXT, -1, -1, "", v));
                return tracks.size() - 1;
            });
        }

        void issue(String key, int line, String detail) {
            if (issues.size() < MAX_ISSUES) issues.add(new Song.Issue(key, line, detail));
        }

        void line(String raw, int no) {
            int c = raw.indexOf("//");
            String s = (c >= 0 ? raw.substring(0, c) : raw).strip();
            if (s.isEmpty() || s.charAt(0) == '#') return;
            if (s.charAt(0) == '@') directive(s, no); else noteLine(s, no);
        }

        // ---- directives ----

        void directive(String s, int no) {
            int sp = 1;
            while (sp < s.length() && !Character.isWhitespace(s.charAt(sp))) sp++;
            String name = s.substring(1, sp).toLowerCase(java.util.Locale.ROOT);
            String rest = s.substring(sp).strip();
            boolean ok = switch (name) {
                case "title" -> { if (!rest.isEmpty()) title = rest; yield !rest.isEmpty(); }
                case "instrument" -> {
                    boolean any = rest.equalsIgnoreCase("any");
                    Voice v = any ? null : Voice.byId(rest);
                    if (any || v != null) defVoice = v;
                    yield any || v != null;
                }
                case "octave" -> { Integer n = intIn(rest, -1, 9); if (n != null) octave = n; yield n != null; }
                case "transpose" -> { Integer n = intIn(rest, -48, 48); if (n != null) transpose = n; yield n != null; }
                case "meter" -> { Integer n = intIn(rest, 1, 1000); if (n != null) meter = n; yield n != null; }
                case "tps" -> {
                    Double v = positive(rest, 0.01, 100_000);
                    if (v != null && setUnit(Unit.TICKS, no, s)) tps = v; // a refused unit is reported as "units"
                    yield v != null;
                }
                case "bpm" -> {
                    Double v = positive(rest, 0.01, 100_000);
                    if (v != null && setUnit(Unit.BEATS, no, s)) bpm = v;
                    yield v != null;
                }
                case "ms" -> {
                    if (rest.isEmpty()) setUnit(Unit.MS, no, s);
                    yield rest.isEmpty();
                }
                default -> false;
            };
            if (!ok) issue("directive", no, s);
        }

        /**
         * Switches the time unit. Before the first note line the last directive wins and the anchor restarts; after
         * it a different unit is refused with a "units" issue.
         */
        boolean setUnit(Unit u, int no, String text) {
            if (u == unit) return true;
            if (started) { issue("units", no, text); return false; }
            unit = u;
            anchorPos = u == Unit.BEATS ? 1 : 0;
            anchorMs = 0;
            return true;
        }

        static Integer intIn(String s, int lo, int hi) {
            if (!INT.matcher(s).matches()) return null;
            int n = Integer.parseInt(s);
            return n >= lo && n <= hi ? n : null;
        }

        static Double positive(String s, double lo, double hi) {
            if (!DEC.matcher(s).matches()) return null;
            double d = Double.parseDouble(s);
            return d >= lo && d <= hi ? d : null;
        }

        double unitMs() {
            return switch (unit) { case TICKS -> 1000.0 / tps; case BEATS -> 60000.0 / bpm; case MS -> 1; };
        }

        // ---- note lines ----

        /** Reads "time token ..."; the time column is converted with the anchor so a tempo change starts at the last note line. */
        void noteLine(String s, int no) {
            List<String> tok = split(s);
            String t = tok.get(0);
            double pos = time(t);
            if (Double.isNaN(pos)) { issue("time", no, t); return; }
            double ms = Math.max(0, anchorMs + (pos - anchorPos) * unitMs());
            started = true;
            anchorPos = pos;
            anchorMs = ms;

            List<Pending> pend = new ArrayList<>();
            Voice lineVoice = null;
            int arp = 0;
            for (int i = 1; i < tok.size(); i++) {
                String k = tok.get(i);
                var arpM = ARP.matcher(k);
                if (arpM.matches()) {
                    int n = Integer.parseInt(arpM.group(2));
                    if (n == 0) issue("token", no, k);
                    else arp = arpM.group(1).isEmpty() ? n : -n;
                } else if (k.charAt(0) == '[') {
                    if (!chord(k, pend)) issue("token", no, k);
                } else if (k.indexOf('@') >= 0) {
                    if (!voiced(k, pend)) issue("token", no, k);
                } else if (INT.matcher(k).matches()) {
                    pend.add(new Pending(false, Integer.parseInt(k), null));
                } else if (Pitches.key(k) != Integer.MIN_VALUE) {
                    pend.add(new Pending(true, Pitches.key(k), null));
                } else if (Voice.byId(k) != null) {
                    lineVoice = Voice.byId(k);
                } else {
                    issue("token", no, k);
                }
            }

            List<Song.Note> out = new ArrayList<>();
            List<LineNote> ln = new ArrayList<>();
            for (Pending q : pend) {
                // Voice resolution: explicit @voice > bare voice on the line > @instrument > null.
                Voice v = q.voice != null ? q.voice : lineVoice != null ? lineVoice : defVoice;
                int base = (v == null ? Voice.HARP : v).base();
                ln.add(new LineNote(v, (q.key ? q.value - base : q.value) + transpose));
            }
            if (arp != 0) {
                Comparator<LineNote> by = Comparator.comparingInt(LineNote::sounding);
                ln.sort(arp > 0 ? by : by.reversed());
            }
            for (int i = 0; i < ln.size(); i++) {
                LineNote n = ln.get(i);
                notes.add(new Song.Note(ms + (arp == 0 ? 0 : (double) i * Math.abs(arp) * ARP_STEP_MS), n.voice, n.pitch, 100, track(n.voice)));
            }
        }

        /** Time column in the current unit, or NaN when it is not valid (negative, malformed, beat below 1). */
        double time(String t) {
            double pos;
            var bar = BAR.matcher(t);
            if (bar.matches()) {
                if (unit != Unit.BEATS) return Double.NaN;
                double b = Double.parseDouble(bar.group(2));
                pos = (Double.parseDouble(bar.group(1)) - 1) * meter + b;
            } else if (DEC.matcher(t).matches()) {
                pos = Double.parseDouble(t);
            } else {
                return Double.NaN;
            }
            return unit == Unit.BEATS && pos < 1 ? Double.NaN : pos;
        }

        /** "[symbol]octave@voice"; false when the chord, octave or voice is not valid. */
        boolean chord(String k, List<Pending> pend) {
            var m = CHORD.matcher(k);
            if (!m.matches()) return false;
            int oct = octave;
            if (m.group(2) != null) {
                Integer o = intIn(m.group(2), -1, 9);
                if (o == null) return false;
                oct = o;
            }
            Voice v = null;
            if (m.group(3) != null && (v = Voice.byId(m.group(3))) == null) return false;
            int[] keys = Pitches.chord(m.group(1), oct);
            if (keys == null) return false;
            for (int key : keys) pend.add(new Pending(true, key, v));
            return true;
        }

        /** "N@voice" or "C4@voice". */
        boolean voiced(String k, List<Pending> pend) {
            int at = k.indexOf('@');
            Voice v = Voice.byId(k.substring(at + 1));
            String left = k.substring(0, at);
            if (v == null) return false;
            if (INT.matcher(left).matches()) { pend.add(new Pending(false, Integer.parseInt(left), v)); return true; }
            int key = Pitches.key(left);
            if (key == Integer.MIN_VALUE) return false;
            pend.add(new Pending(true, key, v));
            return true;
        }
    }

    /** Splits on whitespace, ',' and ';'. Never returns an empty list for a non-empty stripped line. */
    private static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        int start = -1;
        for (int i = 0; i <= s.length(); i++) {
            boolean sep = i == s.length() || Character.isWhitespace(s.charAt(i)) || s.charAt(i) == ',' || s.charAt(i) == ';';
            if (sep) { if (start >= 0) out.add(s.substring(start, i)); start = -1; }
            else if (start < 0) start = i;
        }
        if (out.isEmpty()) out.add(""); // a line of only separators: reported as a bad time
        return out;
    }
}
