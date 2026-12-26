package tw.yuyue.modularcircuit.play.note;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Entry point for reading a song file: picks the reader by extension (.txt, .nbs, .mid, .midi), enforces the size and
 * note limits and returns notes sorted by time. Boundary: file access and limits only; the formats live in TextSong,
 * NbsSong and MidiSong. Every file is untrusted input.
 * Depends on: Song, SongFormatException, TextSong, NbsSong, MidiSong.
 */
public final class Songs {
    private Songs() {}

    /** Largest file read, in bytes (16 MiB). */
    public static final int MAX_BYTES = 16 * 1024 * 1024;
    /** Most notes a song may hold; readers stop and report "too_many" beyond it. */
    public static final int MAX_NOTES = 500_000;

    /** True when the file name ends in a supported extension (case ignored). */
    public static boolean supported(String fileName) {
        return extension(fileName) != null;
    }

    /**
     * Reads a song file. minVelocity (0-100) only matters for MIDI, where quieter notes are skipped.
     * Throws "too_large" (detail: size in bytes) over 16 MiB, "unsupported" for other extensions, "too_many" past
     * 500000 notes, and the reader's own key when the content is malformed.
     */
    public static Song read(Path file, int minVelocity) throws IOException, SongFormatException {
        String name = String.valueOf(file.getFileName());
        long size = Files.size(file);
        if (size > MAX_BYTES) throw new SongFormatException("too_large", Long.toString(size));
        String ext = extension(name);
        if (ext == null) throw new SongFormatException("unsupported", name);
        byte[] data;
        // RISK: the file may grow after Files.size, so the read itself is capped too.
        try (InputStream in = Files.newInputStream(file)) {
            data = in.readNBytes(MAX_BYTES + 1);
        }
        if (data.length > MAX_BYTES) throw new SongFormatException("too_large", Integer.toString(data.length));
        String title = name.substring(0, name.length() - ext.length());
        Song song = switch (ext) {
            case ".txt" -> TextSong.parse(title, decode(data));
            case ".nbs" -> NbsSong.parse(title, data);
            default -> MidiSong.parse(title, data, minVelocity);
        };
        if (song.notes().size() > MAX_NOTES) {
            throw new SongFormatException("too_many", Integer.toString(song.notes().size()));
        }
        var sorted = new ArrayList<>(song.notes());
        sorted.sort((a, b) -> Double.compare(a.ms(), b.ms())); // List.sort is stable
        return new Song(song.title(), sorted, song.issues(), song.tracks());
    }

    /** UTF-8 text without a BOM; malformed bytes become U+FFFD. */
    static String decode(byte[] data) {
        int skip = data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF ? 3 : 0;
        return new String(data, skip, data.length - skip, StandardCharsets.UTF_8);
    }

    private static String extension(String fileName) {
        if (fileName == null) return null;
        String lower = fileName.toLowerCase(Locale.ROOT);
        for (String e : List.of(".txt", ".nbs", ".midi", ".mid")) if (lower.endsWith(e)) return fileName.substring(fileName.length() - e.length()).toLowerCase(Locale.ROOT);
        return null;
    }
}
