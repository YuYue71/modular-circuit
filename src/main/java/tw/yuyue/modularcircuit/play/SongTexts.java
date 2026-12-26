package tw.yuyue.modularcircuit.play;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.play.note.SongFormatException;
import tw.yuyue.modularcircuit.play.note.Songs;

/**
 * Notebot's song files (2.1): config/modular_circuit/notebot/<name>, where a name is the file name with its
 * extension (.txt, .nbs, .mid or .midi), so songs copied in from elsewhere keep their own names. Text songs are edited
 * in SongTextScreen; NBS and MIDI songs are listed and played but read only (TextLibrary.ReadOnly), with a summary.
 * Names: any file name that is safe on every platform; the name row only creates .txt songs and a rename keeps the
 * extension. A stored name without a song extension is the 1.6-2.0 setting ("song") and means <name>.txt.
 * Depends on: BookTexts (text file reads and writes), Songs (binary summaries), Notebot (folder, settings).
 * Client thread only.
 */
final class SongTexts {
    private SongTexts() {}

    static final String DEFAULT = "song.txt";
    static final int NAME_LENGTH = 96;
    /** Editor limit for a text song; larger ones still play, they are only not edited here. */
    static final int MAX_CHARS = 262_144;

    // Characters Windows refuses in file names, plus control characters; path separators are among them.
    private static final Pattern BAD = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");
    private static final Pattern RESERVED = Pattern.compile("(?i)con|prn|aux|nul|com[0-9\u00b9\u00b2\u00b3]|lpt[0-9\u00b9\u00b2\u00b3]");

    static Path folder() { return Notebot.dir(); }

    /** Lower-case extension with its dot, or "" when the name has none. */
    static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? "" : name.substring(dot).toLowerCase(Locale.ROOT);
    }

    static boolean isText(String name) { return extension(name).equals(".txt"); }

    /**
     * A file name that cannot leave the folder and that every platform accepts: no separators or reserved
     * characters, no leading or trailing space or dot, not a Windows device name, and a song extension.
     */
    static boolean valid(String name) {
        if (name == null || name.isEmpty() || name.length() > NAME_LENGTH || !name.equals(name.strip())) return false;
        if (BAD.matcher(name).find() || name.startsWith(".") || name.endsWith(".") || !Songs.supported(name)) return false;
        String base = name.substring(0, name.lastIndexOf('.'));
        return !base.isBlank() && !RESERVED.matcher(base.strip()).matches();
    }

    /** Blank means the default song; a name without a song extension is an old setting and means <name>.txt. */
    static String canonical(String name) {
        String s = name == null ? "" : name.strip();
        if (s.isEmpty()) return DEFAULT;
        return Songs.supported(s) ? s : s + ".txt";
    }

    /** The name row: a new song is always .txt; a rename keeps the song's extension unless the player typed it. */
    static String typed(String input, String renaming) {
        String s = input == null ? "" : input.strip();
        if (s.isEmpty()) return null;
        String ext = renaming == null ? ".txt" : extension(renaming);
        if (!s.toLowerCase(Locale.ROOT).endsWith(ext)) s += ext;
        return valid(s) ? s : null;
    }

    static Path path(String name) { return valid(name) ? folder().resolve(name) : null; }

    /** Song files in the folder by name (case ignored), plus the active one even before its file exists. */
    static List<String> names(String active) throws IOException {
        var out = new ArrayList<String>();
        Path folder = folder();
        if (Files.isDirectory(folder)) {
            try (var files = Files.list(folder)) {
                for (Path file : (Iterable<Path>) files::iterator) {
                    String name = file.getFileName().toString();
                    if (valid(name) && Files.isRegularFile(file)) out.add(name);
                }
            }
        }
        String current = canonical(active);
        if (valid(current) && out.stream().noneMatch(current::equalsIgnoreCase)) out.add(current);
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** Song length as m:ss. */
    static String clock(double ms) {
        long s = Math.max(0, Math.round(ms / 1000));
        return s / 60 + ":" + String.format(Locale.ROOT, "%02d", s % 60);
    }

    /** Notebot's songs for TextFileScreen; the active song is Notebot's song setting. */
    static TextLibrary library(Notebot bot) {
        return new TextLibrary() {
            public String prefix() { return "song"; }
            public String defaultName() { return DEFAULT; }
            public int nameLength() { return NAME_LENGTH; }
            public int maxChars() { return MAX_CHARS; }
            public boolean valid(String name) { return SongTexts.valid(name); }
            public String canonical(String name) { return SongTexts.canonical(name); }
            public String typed(String input, String renaming) { return SongTexts.typed(input, renaming); }
            public Path path(String name) { return SongTexts.path(name); }
            public List<String> names(String active) throws IOException { return SongTexts.names(active); }

            /** Text songs as text; NBS and MIDI files as a read-only summary of what Notebot would play. */
            public BookTexts.Loaded read(String name) throws IOException {
                Path path = require(name);
                if (isText(name)) return BookTexts.read(path);
                if (!Files.isRegularFile(path)) throw new ReadOnly(Text.translatable("mc.ui.song_binary_missing"));
                try {
                    var song = Songs.read(path, bot.minVelocity());
                    throw new ReadOnly(Text.translatable("mc.ui.song_binary", extension(name).substring(1).toUpperCase(Locale.ROOT),
                            song.notes().size(), clock(song.lastMs())));
                } catch (SongFormatException e) {
                    throw new ReadOnly(Text.translatable("mc.ui.song_binary_error", Text.translatable("mc.ui.notebot_error_" + e.key(), e.detail())));
                }
            }

            public BookTexts.Stamp write(String name, String text, boolean crlf, boolean bom) throws IOException {
                // Risk: writing text over an NBS or MIDI file would destroy it; the editor never offers it.
                if (!isText(name)) throw new IOException("Not a text song");
                return BookTexts.write(require(name), text, crlf, bom);
            }

            public void create(String name) throws IOException {
                if (!isText(name)) throw new IOException("Not a text song");
                BookTexts.create(require(name));
            }

            /** The song's setup and stage memory (SongSettings) follow the file. */
            public void rename(String from, String to) throws IOException {
                BookTexts.rename(require(from), require(to));
                bot.songSettings.rename(from, to);
            }

            public void delete(String name) throws IOException {
                Files.deleteIfExists(require(name));
                bot.songSettings.remove(name);
            }
            public String active() { return bot.songName(); }
            public void activate(String name) { bot.selectSong(name); }

            private Path require(String name) throws IOException {
                Path path = SongTexts.path(name);
                if (path == null) throw new IOException("Invalid song name");
                return path;
            }
        };
    }
}
