package tw.yuyue.modularcircuit.play;

import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.gui.theme.Theme;
import tw.yuyue.modularcircuit.gui.theme.Ui;
import tw.yuyue.modularcircuit.play.note.Assign;
import tw.yuyue.modularcircuit.play.note.Fit;
import tw.yuyue.modularcircuit.play.note.Song;
import tw.yuyue.modularcircuit.play.note.SongFormatException;
import tw.yuyue.modularcircuit.play.note.SongWriter;
import tw.yuyue.modularcircuit.play.note.Songs;
import tw.yuyue.modularcircuit.play.note.TextSong;

/**
 * Notebot's song manager (2.1): TextFileScreen with song lines. The gutter numbers the text's lines (not the
 * editor's wrapped ones) and marks lines with a problem in red; the footer shows the cursor line's problem, or what
 * the song holds: notes after Fit with the current settings, length, and the note blocks it needs. NBS and MIDI songs
 * show a summary instead of the editor and a Convert button that writes a text song next to them.
 * Boundary: the figures re-parse the whole text after each change (TextSong is linear and the editor caps the text);
 * Notebot itself reads the file again when it starts.
 * The header button opens the song's instrument setup (SongSetupScreen); the figures follow that setup.
 * Depends on: TextFileScreen, SongTexts (library), Notebot (settings, song settings), SongSetupScreen, play.note
 * (TextSong, Fit, SongWriter, Songs).
 * Opened from: the Notebot row of the settings screen. Render thread only.
 */
final class SongTextScreen extends TextFileScreen {
    private final Notebot bot;
    /** First problem per text line (1-based). */
    private final Map<Integer, Song.Issue> issues = new HashMap<>();
    /** Text line number at each wrapped editor line; 0 where a wrapped line continues the one above. */
    private int[] lineNumber = {};
    private int notes, blocks;
    private double lengthMs;

    SongTextScreen(Screen parent, Notebot bot) {
        super(parent, SongTexts.library(bot));
        this.bot = bot;
    }

    @Override void layout() {
        var song = TextSong.parse(current, text);
        issues.clear();
        for (var issue : song.issues()) if (issue.line() > 0) issues.putIfAbsent(issue.line(), issue);
        var fit = Fit.fit(bot.songSettings.arrangement(current).apply(song), bot.fitOptions());
        var keys = new HashSet<Assign.Key>();
        for (var p : fit.notes()) keys.add(new Assign.Key(p.voice(), p.note()));
        notes = fit.notes().size();
        blocks = keys.size();
        lengthMs = song.lastMs();
        lineNumber = new int[lineStarts.length];
        int n = 0;
        for (int i = 0; i < lineStarts.length; i++) {
            int start = lineStarts[i];
            if (start == 0 || text.charAt(start - 1) == '\n') lineNumber[i] = ++n;
        }
    }

    /** Text line of the cursor: the number of the nearest wrapped line at or above it that starts a text line. */
    private int cursorLine() {
        if (blocked != null || lineNumber.length == 0) return 0;
        for (int i = Math.min(lineOf(box().getCursor()), lineNumber.length - 1); i >= 0; i--) if (lineNumber[i] > 0) return lineNumber[i];
        return 0;
    }

    @Override void gutter(DrawContext ctx) {
        int top = firstLineY(), cursor = cursorLine();
        ctx.enableScissor(edX - GUTTER, edY + 1, edX, edY + edH - 1);
        for (int i = 0; i < lineNumber.length; i++) {
            if (lineNumber[i] == 0) continue;
            int y = top + i * 9;
            if (y < edY - 9 || y > edY + edH) continue;
            String label = Integer.toString(lineNumber[i]);
            int color = issues.containsKey(lineNumber[i]) ? Theme.DANGER : lineNumber[i] == cursor ? Theme.ACCENT : Theme.FAINT;
            Theme.text(ctx, label, edX - 4 - textRenderer.getWidth(label), y, color);
        }
        ctx.disableScissor();
    }

    /** The cursor line's problem, else the song's figures and how many lines have problems. */
    @Override void footerLeft(DrawContext ctx, int x, int y, int limit) {
        int line = cursorLine();
        var issue = issues.get(line);
        if (issue != null) {
            segment(ctx, t("song_issue_at", line, issueText(issue)).getString(), x, y, limit, Theme.DANGER);
            return;
        }
        x = segment(ctx, t("song_stats", notes, SongTexts.clock(lengthMs), blocks).getString(), x, y, limit, Theme.TEXT);
        if (!issues.isEmpty()) segment(ctx, "  " + t("song_issue_lines", issues.size()).getString(), x, y, limit, Theme.DANGER);
    }

    /** A red bar at the left edge of each line with a problem. */
    @Override void marks(DrawContext ctx, int left, int right, int x, int y) {
        int bar = Theme.alpha(Theme.DANGER, 0xC0);
        for (int i = 0; i < lineNumber.length; i++)
            if (lineNumber[i] > 0 && issues.containsKey(lineNumber[i])) ctx.fill(left, y + i * 9 - 1, left + 2, y + i * 9 + 8, bar);
    }

    static Text issueText(Song.Issue issue) { return Text.translatable("mc.ui.notebot_issue_" + issue.key(), issue.detail()); }

    @Override Ui.Button blockedAction() { return new Ui.Button(t("song_convert"), null, this::convert); }

    /**
     * The current song's instrument setup (SongSetupScreen), and Play: the song chosen in the list is the one
     * Notebot plays, so Play switches it on and closes the screens (removed() saves pending edits first).
     */
    @Override List<Header> headerActions() {
        var setup = (Ui.Button) new Ui.Button(t("song_setup.open"), null, () -> client.setScreen(new SongSetupScreen(this, bot, current)))
                .tip(t("song_setup.open_tip"));
        var play = (Ui.Button) new Ui.Button(() -> t(bot.playing() ? "song_stop" : "song_play"), null, bot::togglePlay)
                .style(Ui.Style.PRIMARY).tip(t("song_play_tip"));
        String widest = t("song_play").getString().length() >= t("song_stop").getString().length() ? t("song_play").getString() : t("song_stop").getString();
        return List.of(new Header(setup, t("song_setup.open").getString()), new Header(play, widest));
    }

    @Override boolean blockedActionShown() {
        var path = SongTexts.path(current);
        return !SongTexts.isText(current) && path != null && Files.isRegularFile(path);
    }

    /** Writes the binary song as a text song beside it (a free name) and switches to it. */
    private void convert() {
        var source = SongTexts.path(current);
        if (source == null) return;
        try {
            var song = Songs.read(source, bot.minVelocity());
            String base = current.substring(0, current.lastIndexOf('.'));
            String name = base + ".txt";
            for (int i = 2; SongTexts.path(name) == null || Files.exists(SongTexts.path(name)); i++) {
                // Long names that leave no room for a number fall back to a short one.
                name = SongTexts.valid(base + " (" + i + ").txt") ? base + " (" + i + ").txt" : "song (" + i + ").txt";
                if (i > 999) throw new IOException("No free name");
            }
            BookTexts.write(SongTexts.path(name), SongWriter.write(song), false, false);
            refreshNames();
            select(name);
            notice(t("song_converted", name), Theme.SUCCESS, 4000);
        } catch (SongFormatException e) {
            notice(Text.translatable("mc.ui.notebot_error_" + e.key(), e.detail()), Theme.DANGER, 5000);
        } catch (IOException e) {
            notice(t("book_file_error", e.getClass().getSimpleName()), Theme.DANGER, 5000);
        }
    }
}
