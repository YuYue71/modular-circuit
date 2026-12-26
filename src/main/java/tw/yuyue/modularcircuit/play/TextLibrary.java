package tw.yuyue.modularcircuit.play;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.text.Text;

/**
 * One kind of text that TextFileScreen manages (2.1): where its files live, which names are allowed, which text the
 * feature uses, and the prefix of the few messages that differ per kind (mc.ui.<prefix>_title, _placeholder,
 * _active, _name_invalid). Implemented by BookTexts.library (Book Bot) and SongTexts.library (Notebot).
 * Boundary: path() must only return files inside the kind's own folders; names come from the player and from disk.
 * Depends on: BookTexts (Loaded, Stamp).
 */
interface TextLibrary {
    String prefix();
    /** The text used when the active one is not valid or was deleted. */
    String defaultName();
    int nameLength();
    /** Longest text the editor takes; longer files are blocked (BookTexts.TooLarge covers the byte size). */
    int maxChars();
    boolean valid(String name);
    /** Stored spelling of a name, such as the default for blank. */
    String canonical(String name);
    /** The name for what the player typed in the name row, or null when it is not allowed; renaming: current name or null. */
    String typed(String input, String renaming);
    /** File of a name, or null when the name is not valid. */
    Path path(String name);
    /** Names on disk in list order, plus the active name even before its file exists. */
    List<String> names(String active) throws IOException;
    /** Throws BookTexts.NotText, BookTexts.TooLarge or ReadOnly for files the editor must not replace. */
    BookTexts.Loaded read(String name) throws IOException;
    BookTexts.Stamp write(String name, String text, boolean crlf, boolean bom) throws IOException;
    void create(String name) throws IOException;
    void rename(String from, String to) throws IOException;
    void delete(String name) throws IOException;
    String active();
    void activate(String name);

    /** A file that is listed and used, but not edited as text here (a binary song); the editor shows reason instead. */
    final class ReadOnly extends IOException {
        final transient Text reason;

        ReadOnly(Text reason) { this.reason = reason; }
    }
}
