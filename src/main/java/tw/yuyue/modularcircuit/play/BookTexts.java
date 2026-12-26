package tw.yuyue.modularcircuit.play;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.font.TextHandler;
import net.minecraft.text.Style;

/**
 * Book Bot texts on disk and their split into book pages (2.0).
 * Storage: the text named "book" is the original config/modular_circuit/book.txt, so 1.6 setups keep working;
 * every other text is config/modular_circuit/books/<name>.txt. Files are read as strict UTF-8 and written through
 * a temporary file and an atomic replace; a byte order mark and CRLF line endings found when reading are kept
 * when writing back. valid() restricts names, so a name can never point outside these two places.
 * Pages follow the vanilla 1.20.4 book editor, so each page is one a player could type by hand: the
 * BookEditScreen page filter accepts text while length() < 1024 and TextRenderer.getWrappedLinesHeight(text, 114)
 * <= 128, that is 14 lines of 9 px; BookScreen shows the same 128 / 9 lines; BookEditScreen.appendNewPage stops at
 * 100 pages and ServerPlayNetworkHandler.onBookUpdate keeps only the first 100.
 * Depends on: FabricLoader (config folder), TextHandler (client font). Used by: BookBot, BookTextScreen, and for
 * file reads and writes by SongTexts.
 * Client thread only.
 */
final class BookTexts {
    private BookTexts() {}

    /** Name of the text kept in the original book.txt, and the default active text. */
    static final String DEFAULT = "book";
    static final int NAME_LENGTH = 32;
    /** Editor limit: a full 100-page book holds at most 100 x 1023 characters. */
    static final int MAX_CHARS = 102_400;
    /** Larger files are never read, so polling cannot pull a huge file into memory. */
    private static final long MAX_BYTES = 1 << 20;
    static final int PAGE_CHARS = 1023, PAGE_WIDTH = 114, PAGE_LINES = 128 / 9, BOOK_PAGES = 100;

    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{M}\\p{N} _()-]{1," + NAME_LENGTH + "}");
    // Device names Windows refuses as file names whatever the extension (COM1-9 and LPT1-9 include superscripts).
    private static final Pattern RESERVED = Pattern.compile("(?i)con|prn|aux|nul|com[0-9\u00b9\u00b2\u00b3]|lpt[0-9\u00b9\u00b2\u00b3]");

    /** File content as the editor sees it: LF line endings, no byte order mark. stamp is null for a missing file. */
    record Loaded(String text, boolean crlf, boolean bom, Stamp stamp) {}

    /** Change marker for polling: full-precision modification time and size. */
    record Stamp(FileTime modified, long size) {}

    /** The file is not valid UTF-8. It is never rewritten, so its bytes are not lost. */
    static final class NotText extends IOException {}

    /** The file is over 1 MiB. */
    static final class TooLarge extends IOException {}

    static Path root() { return FabricLoader.getInstance().getConfigDir().resolve("modular_circuit"); }

    static Path folder() { return root().resolve("books"); }

    /** Trimmed name; blank and any spelling of "book" mean the default text. */
    static String canonical(String name) {
        String s = name == null ? "" : name.strip();
        return s.isEmpty() || s.equalsIgnoreCase(DEFAULT) ? DEFAULT : s;
    }

    /**
     * Whether a name is a safe file name on every platform: 1 to 32 letters, marks, digits, spaces or _ - ( ),
     * no leading or trailing space and no Windows device name. Dots and path separators are excluded, so a name
     * can neither leave its folder nor choose another extension.
     */
    static boolean valid(String name) {
        return name != null && NAME.matcher(name).matches() && name.equals(name.strip()) && !RESERVED.matcher(name).matches();
    }

    /** File of a text, or null for an invalid name. */
    static Path path(String name) {
        if (!valid(name)) return null;
        return canonical(name).equals(DEFAULT) ? root().resolve("book.txt") : folder().resolve(name + ".txt");
    }

    private static Path require(String name) throws IOException {
        Path path = path(name);
        if (path == null) throw new IOException("Invalid text name");
        return path;
    }

    /**
     * Texts on disk, "book" first and the rest by name, plus the active name even before its file exists.
     * books/book.txt is skipped: the original book.txt owns that name.
     */
    static List<String> names(String active) throws IOException {
        var out = new ArrayList<String>();
        if (Files.isRegularFile(root().resolve("book.txt"))) out.add(DEFAULT);
        Path folder = folder();
        if (Files.isDirectory(folder)) {
            try (var files = Files.list(folder)) {
                for (Path file : (Iterable<Path>) files::iterator) {
                    String name = file.getFileName().toString();
                    if (!name.endsWith(".txt")) continue;
                    name = name.substring(0, name.length() - 4);
                    if (valid(name) && !canonical(name).equals(DEFAULT) && Files.isRegularFile(file)) out.add(name);
                }
            }
        }
        String current = canonical(active);
        if (valid(current) && out.stream().noneMatch(current::equalsIgnoreCase)) out.add(current);
        out.sort(Comparator.comparing((String n) -> !n.equals(DEFAULT)).thenComparing(String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** Modification time and size of a file, or null when it does not exist. */
    static Stamp stamp(Path path) throws IOException {
        try {
            var attributes = Files.readAttributes(path, BasicFileAttributes.class);
            return new Stamp(attributes.lastModifiedTime(), attributes.size());
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    /** Reads a text; a missing file reads as empty with a null stamp. */
    static Loaded read(String name) throws IOException { return read(require(name)); }

    /** Reads a text file (also SongTexts'); a missing file reads as empty with a null stamp. Over 1 MiB: TooLarge. */
    static Loaded read(Path path) throws IOException {
        // Stamp before reading: a write in between then shows up as a change on the next poll.
        Stamp stamp = stamp(path);
        if (stamp == null) return new Loaded("", false, false, null);
        if (stamp.size() > MAX_BYTES) throw new TooLarge();
        byte[] data;
        try {
            data = Files.readAllBytes(path);
        } catch (NoSuchFileException e) {
            return new Loaded("", false, false, null);
        }
        if (data.length > MAX_BYTES) throw new TooLarge();
        boolean bom = data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF;
        int skip = bom ? 3 : 0;
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data, skip, data.length - skip)).toString();
        } catch (CharacterCodingException e) {
            throw new NotText();
        }
        boolean crlf = text.contains("\r\n");
        return new Loaded(text.replace("\r\n", "\n").replace('\r', '\n'), crlf, bom, stamp);
    }

    /**
     * Writes a text and returns the new stamp. Risk: getBytes replaces a lone surrogate (left by deleting half of
     * an emoji in the editor) with '?' instead of failing the save.
     */
    static Stamp write(String name, String text, boolean crlf, boolean bom) throws IOException {
        return write(require(name), text, crlf, bom);
    }

    /** write() for a file path (also SongTexts'). */
    static Stamp write(Path path, String text, boolean crlf, boolean bom) throws IOException {
        // A linked file is replaced at its target, so the link keeps pointing at the current text.
        if (Files.isSymbolicLink(path)) path = path.toRealPath();
        Files.createDirectories(path.getParent());
        String body = (bom ? "\uFEFF" : "") + (crlf ? text.replace("\n", "\r\n") : text);
        Path temp = Files.createTempFile(path.getParent(), ".book-", ".tmp");
        try {
            Files.write(temp, body.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
        return stamp(path);
    }

    /** Creates an empty text; fails when the file exists. */
    static void create(String name) throws IOException { create(require(name)); }

    static void create(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, new byte[0], StandardOpenOption.CREATE_NEW);
    }

    /** Renames a text; fails when the target exists. A text with no file yet only changes its name. */
    static void rename(String from, String to) throws IOException { rename(require(from), require(to)); }

    /** rename() for file paths (also SongTexts'). */
    static void rename(Path source, Path target) throws IOException {
        if (source.equals(target) || !Files.exists(source, LinkOption.NOFOLLOW_LINKS)) return;
        Files.createDirectories(target.getParent());
        if (source.getFileName().toString().equalsIgnoreCase(target.getFileName().toString()) && source.getParent().equals(target.getParent())) {
            // Case-only rename: case-insensitive file systems see one file, so go through a temporary name.
            Path temp = source.resolveSibling(".rename-" + System.nanoTime() + ".tmp");
            Files.move(source, temp);
            Files.move(temp, target);
        } else {
            Files.move(source, target);
        }
    }

    static void delete(String name) throws IOException { Files.deleteIfExists(require(name)); }

    /** Book Bot's texts for TextFileScreen (2.1); the active text is Book Bot's text setting. */
    static TextLibrary library(BookBot bot) {
        return new TextLibrary() {
            public String prefix() { return "book"; }
            public String defaultName() { return DEFAULT; }
            public int nameLength() { return NAME_LENGTH; }
            public int maxChars() { return MAX_CHARS; }
            public boolean valid(String name) { return BookTexts.valid(name); }
            public String canonical(String name) { return BookTexts.canonical(name); }
            public String typed(String input, String renaming) {
                String s = input.strip();
                return BookTexts.valid(s) ? BookTexts.canonical(s) : null;
            }
            public Path path(String name) { return BookTexts.path(name); }
            public List<String> names(String active) throws IOException { return BookTexts.names(active); }
            public Loaded read(String name) throws IOException { return BookTexts.read(name); }
            public Stamp write(String name, String text, boolean crlf, boolean bom) throws IOException { return BookTexts.write(name, text, crlf, bom); }
            public void create(String name) throws IOException { BookTexts.create(name); }
            public void rename(String from, String to) throws IOException { BookTexts.rename(from, to); }
            public void delete(String name) throws IOException { BookTexts.delete(name); }
            public String active() { return bot.active(); }
            public void activate(String name) { bot.activate(name); }
        };
    }

    /**
     * Pages of a text as [start, end) offsets, at most 100 pages. cut is the offset of the first character left out
     * because maxPages was reached, or -1 when the whole text fits; more tells that text remains after 100 pages.
     */
    record Layout(List<int[]> pages, int cut, boolean more) {
        /** The page texts Book Bot writes: the first maxPages pages. */
        List<String> texts(String text, int maxPages) {
            var out = new ArrayList<String>();
            for (int i = 0; i < Math.min(maxPages, pages.size()); i++) out.add(text.substring(pages.get(i)[0], pages.get(i)[1]));
            return out;
        }
    }

    /**
     * Splits a text (LF line endings) into pages. A line starting with --- ends a page and is dropped. Otherwise a
     * page ends after min(charsPerPage, 1023) characters or 14 lines, whichever comes first, measured with the client
     * font exactly as the vanilla editor measures it. A page ended by the character limit breaks at its last space or
     * line break when that keeps at least half of the page. The break character is dropped, and so are line breaks
     * that would open an automatically started page.
     */
    static Layout paginate(String text, int charsPerPage, int maxPages, TextHandler handler) {
        int limit = Math.max(1, Math.min(charsPerPage, PAGE_CHARS));
        var pages = new ArrayList<int[]>();
        for (int[] block : blocks(text)) {
            int pos = block[0];
            while (pos < block[1]) {
                if (pages.size() == BOOK_PAGES) return new Layout(pages, pages.size() > maxPages ? pages.get(maxPages)[0] : pos, true);
                int[] page = page(text, pos, block[1], limit, handler);
                pages.add(new int[] {pos, page[0]});
                pos = page[1];
            }
        }
        return new Layout(pages, pages.size() > maxPages ? pages.get(maxPages)[0] : -1, false);
    }

    /** [start, end) ranges between separator lines; a separator on the first line yields an empty first range. */
    private static List<int[]> blocks(String text) {
        var out = new ArrayList<int[]>();
        int start = 0, line = 0;
        while (true) {
            int next = text.indexOf('\n', line);
            if (text.startsWith("---", line)) {
                out.add(new int[] {start, Math.max(start, line - 1)});
                start = next < 0 ? text.length() : next + 1;
            }
            if (next < 0) break;
            line = next + 1;
        }
        out.add(new int[] {start, text.length()});
        return out;
    }

    /**
     * End of the page that starts at pos in a block ending at end, and where the next page starts. Every page keeps
     * at least one character or line, so pagination always advances.
     */
    private static int[] page(String text, int pos, int end, int limit, TextHandler handler) {
        int stop = safeCut(text, Math.min(end, pos + limit), pos, end);
        // Same call as TextRenderer.getWrappedLinesHeight: wrapLines(text, 114, Style.EMPTY) without trailing splits.
        var lines = new ArrayList<int[]>();
        handler.wrapLines(text.substring(pos, stop), PAGE_WIDTH, Style.EMPTY, false, (style, from, to) -> lines.add(new int[] {from, to}));
        if (lines.size() > PAGE_LINES)
            return new int[] {pos + lines.get(PAGE_LINES - 1)[1], skipBreaks(text, pos + lines.get(PAGE_LINES)[0], end)};
        if (stop >= end) return new int[] {end, end};
        for (int i = stop; i > pos + (stop - pos) / 2; i--) {
            char c = text.charAt(i);
            if (c == ' ' || c == '\n') return new int[] {i, skipBreaks(text, i + 1, end)};
        }
        return new int[] {stop, stop};
    }

    /** Moves a cut back one character when it would split a surrogate pair or a section-sign format code. */
    private static int safeCut(String text, int i, int pos, int end) {
        if (i >= end || i - 1 <= pos) return i;
        char before = text.charAt(i - 1);
        return Character.isHighSurrogate(before) && Character.isLowSurrogate(text.charAt(i)) || before == '\u00a7' ? i - 1 : i;
    }

    /** Skips line breaks at the top of an automatically started page. */
    private static int skipBreaks(String text, int i, int end) {
        while (i < end && text.charAt(i) == '\n') i++;
        return i;
    }
}
