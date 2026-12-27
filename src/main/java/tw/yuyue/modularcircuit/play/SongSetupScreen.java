package tw.yuyue.modularcircuit.play;

import java.io.IOException;
import java.util.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.gui.theme.Theme;
import tw.yuyue.modularcircuit.gui.theme.Theme.Icon;
import tw.yuyue.modularcircuit.gui.theme.Themed;
import tw.yuyue.modularcircuit.gui.theme.Ui;
import tw.yuyue.modularcircuit.play.note.*;

/**
 * One song's instrument setup (2.1), opened from the songs screen. Left: the song's parts (text instruments, NBS
 * layers per instrument, MIDI channels per program, MIDI drums) with their note counts, each kept, moved to another
 * instrument or muted; the whole song transposes by semitones. Right: per instrument after the setup and Fit, the
 * note blocks the song needs, how many are in reach now, and the block that has to sit under them. Bottom: the note
 * block stage (NoteStage): preview, plan here, build, clean up, with what the plan adds and the materials it takes.
 * Changes are stored at once in SongSettings; Notebot starts the song over with them when the screen closes, if it
 * plays this song. Build and cleanup close all screens first, because both pause while a screen is open.
 * Boundary: the file is read once when the screen opens (and when Reload is pressed); the blocks in reach are scanned
 * twice a second.
 * Depends on: Notebot (prepare, settings, stage), NoteStage, Tuner (scan, names), play.note (Song, Arrangement, Fit,
 * Assign, Voice), gui.theme. Render thread only.
 */
final class SongSetupScreen extends Screen implements Themed {
    private static final int ROW = 13;
    /** Instruments a part may move to, in the order the cycler offers them. */
    private static final List<Voice> TARGETS = List.of(Voice.HARP, Voice.BASS, Voice.GUITAR, Voice.FLUTE, Voice.BELL,
            Voice.PLING, Voice.BIT, Voice.BANJO, Voice.DIDGERIDOO, Voice.IRON_XYLOPHONE, Voice.XYLOPHONE, Voice.CHIME,
            Voice.COW_BELL, Voice.BASEDRUM, Voice.SNARE, Voice.HAT);

    private final Screen parent;
    private final Notebot bot;
    private final String song;
    private Song read;
    private Text error;
    private Arrangement arrangement;
    private boolean changed;
    /** Parts in display order with their note counts. */
    private List<Song.Track> tracks = List.of();
    private int[] counts = {};
    /** Instrument rows: distinct notes needed per voice (null: any note block), blocks in reach per voice. */
    private final Map<Voice, Integer> need = new LinkedHashMap<>();
    private final Map<Voice, Integer> have = new HashMap<>();
    private int fitted, haveAll;
    private int px, py, pw, ph, listX, listW, listTop, rows, tableX, tableW, scroll, tickCount;
    private final List<Ui.Node> nodes = new ArrayList<>();
    private final List<Ui.Cycler> cyclers = new ArrayList<>();
    /** Build: the filled (primary) next step once the stage preview is on (render). */
    private Ui.Button buildButton;

    SongSetupScreen(Screen parent, Notebot bot, String song) {
        super(Text.translatable("mc.ui.song_setup.title"));
        this.parent = parent;
        this.bot = bot;
        this.song = song;
        arrangement = bot.songSettings.arrangement(song);
        reload();
    }

    @Override public boolean shouldPause() { return false; }

    /** Reads the song file again; the arrangement stays. */
    private void reload() {
        error = null;
        read = null;
        try {
            var prepared = bot.prepare(song);
            if (prepared == null) error = Text.translatable("mc.ui.notebot_missing", song);
            else read = prepared.read();
        } catch (SongFormatException e) {
            error = Text.translatable("mc.ui.notebot_error_" + e.key(), e.detail());
        } catch (IOException e) {
            error = Text.translatable("mc.ui.book_bot_error", e.getClass().getSimpleName());
        }
        var list = new ArrayList<Song.Track>();
        if (read != null) {
            list.addAll(read.tracks());
            counts = read.trackCounts();
        } else counts = new int[0];
        var index = new HashMap<Song.Track, Integer>();
        for (int i = 0; i < list.size(); i++) index.put(list.get(i), i);
        int[] byIndex = counts;
        list.sort(Comparator.<Song.Track>comparingInt(t -> t.kind().ordinal()).thenComparingInt(Song.Track::number)
                .thenComparingInt(Song.Track::program).thenComparingInt(t -> t.voice() == null ? -1 : t.voice().ordinal()));
        var sorted = new int[list.size()];
        for (int i = 0; i < list.size(); i++) sorted[i] = byIndex[index.get(list.get(i))];
        tracks = List.copyOf(list);
        counts = sorted;
        figures();
        rescan();
    }

    /** Applies the arrangement and Fit for the instrument table. */
    private void figures() {
        need.clear();
        fitted = 0;
        if (read == null) return;
        var fit = Fit.fit(arrangement.apply(read), bot.fitOptions());
        fitted = fit.notes().size();
        var keys = new HashSet<Assign.Key>();
        for (var p : fit.notes()) keys.add(new Assign.Key(p.voice(), p.note()));
        var byVoice = new TreeMap<Integer, Integer>();
        for (var k : keys) byVoice.merge(k.voice() == null ? 99 : k.voice().ordinal(), 1, Integer::sum);
        for (var e : byVoice.entrySet()) need.put(e.getKey() == 99 ? null : Voice.values()[e.getKey()], e.getValue());
    }

    /** Note blocks that can sound in reach of the player now, per voice. */
    private void rescan() {
        have.clear();
        haveAll = 0;
        var client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return;
        var positions = new ArrayList<BlockPos>();
        var blocks = new ArrayList<Assign.Block>();
        Tuner.scan(client, positions, blocks);
        for (var b : blocks) have.merge(b.voice(), 1, Integer::sum);
        haveAll = blocks.size();
    }

    private void change(Arrangement a) {
        arrangement = a;
        changed = true;
        bot.songSettings.setArrangement(song, a);
        figures();
        bot.stage.refresh();
    }

    // ---- layout ----------------------------------------------------------------------------------------------

    @Override protected void init() {
        pw = Math.min(width - 16, 470);
        ph = Math.min(height - 16, 310);
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        listX = px + 8;
        listW = (pw - 24) / 2;
        tableX = listX + listW + 8;
        tableW = px + pw - 8 - tableX;
        listTop = py + 60;
        rows = Math.max(1, (py + ph - 70 - listTop) / ROW);
        nodes.clear();
        int y = py + 30;
        place(new Ui.Button(Text.literal("-"), null, () -> change(arrangement.transposed(arrangement.transpose() - 1))), listX + 60, y, 14);
        place(new Ui.Button(Text.literal("+"), null, () -> change(arrangement.transposed(arrangement.transpose() + 1))), listX + 104, y, 14);
        place(new Ui.Button(t("reset"), Icon.RESET, () -> change(Arrangement.NONE)), listX + 124, y, 70);
        place(new Ui.Button(t("reload"), null, this::reload), listX + 198, y, 60);
        place(new Ui.Button(() -> Text.translatable(bot.playing() ? "mc.ui.song_stop" : "mc.ui.song_play"), null, bot::togglePlay)
                .style(Ui.Style.PRIMARY).tip(Text.translatable("mc.ui.song_play_tip")), px + pw - 86, y, 62);
        place(new Ui.Button((Text) null, Icon.CLOSE, this::close).style(Ui.Style.GHOST).tip(ScreenTexts.DONE), px + pw - 20, py + 7, 12);
        int by = py + ph - 20, bw = (pw - 16 - 12) / 4;
        place(new Ui.Button(() -> t(bot.stage.active() ? "stage_hide" : "stage_show"), null, this::togglePreview), px + 8, by, bw);
        var hereButton = place(new Ui.Button(t("stage_here"), null, () -> bot.stage.recenter()), px + 12 + bw, by, bw);
        buildButton = place(new Ui.Button(() -> t(bot.stage.mode() == NoteStage.Mode.BUILDING ? "stage_stop" : "stage_build"), null, this::build),
                px + 16 + 2 * bw, by, bw);
        buildButton.tip(t("stage_build_tip"));
        place(new Ui.Button(() -> t(bot.stage.mode() == NoteStage.Mode.CLEANING ? "stage_stop" : bot.stage.clearArmed() ? "stage_clear_sure" : "stage_clear"),
                null, this::clean).style(Ui.Style.DANGER), px + 20 + 3 * bw, by, bw);
        hereButton.tip(t("stage_here_tip"));
        cyclers.clear();
        for (int i = 0; i < rows; i++) {
            int row = i;
            cyclers.add(new Ui.Cycler(() -> targetLabel(row), step -> cycle(row, step)));
        }
    }

    private static Text t(String key, Object... args) { return Text.translatable("mc.ui.song_setup." + key, args); }

    private <T extends Ui.Node> T place(T node, int x, int y, int w) {
        node.x = x; node.y = y; node.w = w; node.h = 12;
        nodes.add(node);
        return node;
    }

    // ---- parts -----------------------------------------------------------------------------------------------

    private Song.Track trackAt(int row) {
        int i = scroll + row;
        return i < tracks.size() ? tracks.get(i) : null;
    }

    /** "Layer 3 Melody: harp", "Channel 1: piano (0)", "Drums", "harp". */
    private static Text trackLabel(Song.Track t) {
        Text voice = t.voice() == null ? Text.translatable("mc.ui.notebot_voice.any") : Tuner.voiceName(t.voice());
        return switch (t.kind()) {
            case TEXT -> voice;
            case NBS -> t("track_nbs", t.number() + 1, t.name().isBlank() ? "" : " " + t.name(), voice);
            case MIDI -> t("track_midi", t.number() + 1, Text.translatable("mc.ui.song_setup.gm." + Math.max(0, Math.min(15, t.program() / 8))), t.program());
            case DRUMS -> t("track_drums");
        };
    }

    private Text targetLabel(int row) {
        var track = trackAt(row);
        if (track == null) return Text.empty();
        String to = arrangement.target(track.id());
        if (to.isEmpty()) return t("keep");
        if (to.equals(Arrangement.MUTE)) return t("mute");
        return Tuner.voiceName(Voice.byId(to));
    }

    /** Keep, mute, then every instrument but the part's own one; left click forward, right click back. */
    private void cycle(int row, int step) {
        var track = trackAt(row);
        if (track == null) return;
        var options = new ArrayList<String>();
        options.add("");
        options.add(Arrangement.MUTE);
        for (var v : TARGETS) if (v != track.voice()) options.add(v.id());
        int i = Math.max(0, options.indexOf(arrangement.target(track.id())));
        change(arrangement.with(track.id(), options.get(Math.floorMod(i + step, options.size()))));
    }

    // ---- stage -----------------------------------------------------------------------------------------------

    private void togglePreview() { bot.registrar.setEnabled(bot.stage, !bot.stage.active()); }

    /** Building pauses while a screen is open, so the screens close first. */
    private void build() {
        boolean start = bot.stage.active() && bot.stage.mode() == NoteStage.Mode.PREVIEW;
        bot.stage.toggleBuild();
        if (start && bot.stage.mode() == NoteStage.Mode.BUILDING && client != null) client.setScreen(null);
    }

    private void clean() {
        bot.stage.toggleClear();
        if (bot.stage.mode() == NoteStage.Mode.CLEANING && client != null) client.setScreen(null);
    }

    // ---- frame -----------------------------------------------------------------------------------------------

    @Override public void tick() {
        if (++tickCount % 10 == 0) rescan();
    }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        Theme.backdrop(ctx, width, height, delta);
        Theme.glass(ctx, px, py, pw, ph);
    }

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        // Build is the next step only once the preview is on; before that the preview button leads.
        if (buildButton != null) buildButton.style(bot.stage.active() ? Ui.Style.PRIMARY : Ui.Style.NORMAL);
        super.render(ctx, mx, my, delta);
        String title = this.title.getString();
        Theme.text(ctx, title, px + 10, py + 9, Theme.TEXT);
        int nameX = px + 18 + textRenderer.getWidth(title);
        Theme.text(ctx, Theme.fit(song, px + pw - 30 - nameX), nameX, py + 9, Theme.FAINT);
        ctx.fill(px + 6, py + 24, px + pw - 6, py + 25, Theme.alpha(Theme.BORDER, 0x90));
        Theme.text(ctx, t("transpose").getString(), listX, py + 32, Theme.MUTED);
        String tr = (arrangement.transpose() > 0 ? "+" : "") + arrangement.transpose();
        Theme.centered(ctx, tr, listX + 88, py + 32, arrangement.transpose() == 0 ? Theme.TEXT : Theme.ACCENT);
        List<Text> tip = null;
        if (error != null) {
            var lines = textRenderer.wrapLines(error, pw - 24);
            for (int i = 0; i < lines.size(); i++) ctx.drawText(textRenderer, lines.get(i), listX, listTop + i * 10, Theme.DANGER, true);
        } else {
            tip = parts(ctx, mx, my);
            table(ctx);
        }
        stage(ctx);
        for (var n : nodes) {
            n.render(ctx, mx, my, delta);
            if (tip == null && n.tip != null && n.over(mx, my)) tip = n.tip.get();
        }
        if (bot.songSettings.error() != null)
            Theme.text(ctx, Theme.fit(t("save_error", bot.songSettings.error()).getString(), px + pw - 92 - listX - 264), listX + 264, py + 32, Theme.DANGER);
        if (tip != null) Theme.tooltip(ctx, tip, mx, my, width, height);
    }

    /** Part rows with their counts and target cyclers; returns the tooltip of a hovered row. */
    private List<Text> parts(DrawContext ctx, int mx, int my) {
        String head = t("parts", tracks.size()).getString();
        Theme.text(ctx, head, listX, py + 48, Theme.FAINT);
        int hintX = listX + textRenderer.getWidth(head) + 8;
        Theme.text(ctx, Theme.fit(t("parts_hint").getString(), listX + listW - hintX), hintX, py + 48, Theme.FAINT);
        List<Text> tip = null;
        int cw = Math.min(96, listW / 2);
        for (int i = 0; i < rows; i++) {
            var track = trackAt(i);
            var c = cyclers.get(i);
            if (track == null) { c.enabled = false; continue; }
            int y = listTop + i * ROW;
            String count = Integer.toString(counts[scroll + i]);
            int countW = textRenderer.getWidth(count);
            int labelW = listW - cw - countW - 10;
            Text label = trackLabel(track);
            Theme.text(ctx, Theme.fit(label.getString(), labelW), listX, y + 2, arrangement.target(track.id()).equals(Arrangement.MUTE) ? Theme.FAINT : Theme.TEXT);
            Theme.text(ctx, count, listX + listW - cw - 4 - countW, y + 2, Theme.FAINT);
            c.enabled = true;
            c.x = listX + listW - cw; c.y = y; c.w = cw; c.h = 12;
            c.render(ctx, mx, my, 0);
            if (mx >= listX && mx < listX + labelW && my >= y && my < y + 12)
                tip = List.of(label, t("part_notes", counts[scroll + i]), Text.literal(track.id()).withColor(Theme.FAINT));
        }
        if (tracks.size() > rows) {
            int track = rows * ROW, thumb = Math.max(8, track * rows / tracks.size());
            int y = listTop + (track - thumb) * scroll / Math.max(1, tracks.size() - rows);
            ctx.fill(listX + listW + 2, y, listX + listW + 3, y + thumb, Theme.alpha(Theme.MUTED, 0x90));
        }
        return tip;
    }

    /** Instrument rows: needed, in reach, base block; red where the blocks in reach run short. */
    private void table(DrawContext ctx) {
        Theme.text(ctx, t("needs", fitted).getString(), tableX, py + 48, Theme.FAINT);
        int colNeed = tableX + 70, colHave = tableX + 104, colBase = tableX + 138;
        int y = listTop;
        Theme.text(ctx, t("col_voice").getString(), tableX, y, Theme.MUTED);
        Theme.text(ctx, t("col_need").getString(), colNeed, y, Theme.MUTED);
        Theme.text(ctx, t("col_have").getString(), colHave, y, Theme.MUTED);
        Theme.text(ctx, t("col_base").getString(), colBase, y, Theme.MUTED);
        y += 12;
        for (var e : need.entrySet()) {
            if (y > listTop + rows * ROW - 4) break;
            Voice v = e.getKey();
            int n = e.getValue(), h = v == null ? haveAll : have.getOrDefault(v, 0);
            Theme.text(ctx, Theme.fit(Tuner.voiceName(v).getString(), 66), tableX, y, Theme.TEXT);
            Theme.text(ctx, Integer.toString(n), colNeed, y, Theme.TEXT);
            Theme.text(ctx, Integer.toString(h), colHave, y, h < n ? Theme.DANGER : Theme.SUCCESS);
            Theme.text(ctx, Theme.fit(Tuner.baseHint(v).getString(), tableX + tableW - colBase), colBase, y, Theme.MUTED);
            y += 11;
        }
    }

    /** The stage lines above its buttons: state and plan, then materials. */
    private void stage(DrawContext ctx) {
        var stage = bot.stage;
        int y1 = py + ph - 46, y2 = py + ph - 34, w = pw - 20;
        ctx.fill(px + 6, y1 - 6, px + pw - 6, y1 - 5, Theme.alpha(Theme.BORDER, 0x90));
        Text line;
        int color = Theme.MUTED;
        var plan = stage.plan();
        if (!stage.active()) line = t("stage_off");
        else if (stage.planError() != null) { line = stage.planError(); color = Theme.DANGER; }
        else if (plan == null) line = t("stage_planning");
        else if (!plan.song().equals(song)) line = t("stage_other", plan.song());
        else {
            String state = switch (stage.mode()) {
                case PREVIEW -> "stage_plan";
                case BUILDING -> "stage_building";
                case CLEANING -> "stage_cleaning";
            };
            line = t(state, plan.slots().size(), plan.existing(), plan.unplaced().size(), plan.anchor().getX(), plan.anchor().getY(), plan.anchor().getZ());
            color = plan.unplaced().isEmpty() ? Theme.TEXT : Theme.ACCENT;
        }
        Theme.text(ctx, Theme.fit(line.getString(), w), px + 10, y1, color);
        var m = stage.active() && plan != null && plan.song().equals(song) ? stage.materials() : null;
        if (m == null) return;
        var parts = new ArrayList<String>();
        if (m.notes() > 0) parts.add(material(Text.translatable("block.minecraft.note_block").getString(), m.notes(), m.haveNotes(), m.creative()));
        for (var e : m.bases().entrySet())
            parts.add(material(Tuner.baseHint(e.getKey()).getString(), e.getValue(), m.haveBases().getOrDefault(e.getKey(), 0), m.creative()));
        boolean short_ = m.missingNotes() > 0 || m.bases().keySet().stream().anyMatch(v -> m.missing(v) > 0);
        String text = parts.isEmpty() ? t("stage_done").getString()
                : t(m.creative() ? "stage_materials_creative" : "stage_materials", String.join("  ", parts)).getString();
        Theme.text(ctx, Theme.fit(text, w), px + 10, y2, short_ ? Theme.DANGER : Theme.FAINT);
    }

    private static String material(String name, int need, int have, boolean creative) {
        return creative ? name + " " + need : name + " " + need + " (" + have + ")";
    }

    // ---- input -----------------------------------------------------------------------------------------------

    @Override public boolean mouseClicked(double mx, double my, int button) {
        for (var n : nodes) if (n.click(mx, my, button)) return true;
        for (var c : cyclers) if (c.enabled && c.click(mx, my, button)) return true;
        return super.mouseClicked(mx, my, button);
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (mx >= listX && mx < listX + listW && my >= listTop && my < listTop + rows * ROW && tracks.size() > rows) {
            scroll = Math.max(0, Math.min(tracks.size() - rows, scroll - (int) Math.signum(vertical)));
            return true;
        }
        return super.mouseScrolled(mx, my, horizontal, vertical);
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ESCAPE) { close(); return true; }
        return super.keyPressed(key, scan, mods);
    }

    /** A changed setup restarts the song if Notebot plays it. */
    @Override public void close() {
        if (changed && bot.songName().equalsIgnoreCase(song)) bot.reload();
        if (client != null) client.setScreen(parent);
    }
}
