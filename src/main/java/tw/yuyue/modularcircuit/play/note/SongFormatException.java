package tw.yuyue.modularcircuit.play.note;

/**
 * A song file that cannot be read at all (wrong format, cut short, too large). key names the chat message
 * (mc.ui.notebot_error_<key>); detail is shown with it. Problems the reader can skip become Song.Issue instead.
 * Depends on: nothing.
 */
public final class SongFormatException extends Exception {
    private final String key;
    private final String detail;

    public SongFormatException(String key, String detail) {
        super(key + (detail.isEmpty() ? "" : ": " + detail));
        this.key = key;
        this.detail = detail;
    }

    public String key() { return key; }
    public String detail() { return detail; }
}
