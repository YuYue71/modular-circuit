package tw.yuyue.modularcircuit.play;

import java.util.*;
import java.util.function.IntSupplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.gui.theme.Theme;
import tw.yuyue.modularcircuit.gui.theme.Themed;
import tw.yuyue.modularcircuit.play.note.Assign;
import tw.yuyue.modularcircuit.play.note.KeyLayout;
import tw.yuyue.modularcircuit.play.note.Pitches;
import tw.yuyue.modularcircuit.play.note.Voice;

/**
 * Manual play (2.1): a 25-key piano for the note blocks in reach. A key strikes the nearest block of each chosen
 * voice that sits on that note; with a chord type chosen, it strikes the chord built on that note. Three layouts
 * (KeyLayout): one instrument; several layered on every key (each voice's range starts at F#, so they sound in
 * octaves); or split, a low instrument below the split key and a high one from it up. "Tune as keyboard" tunes the
 * blocks of every instrument the layout uses to its keys, middle notes first when there are fewer.
 * Keys follow tracker layout by physical position (GLFW key codes are US-layout positions): the bottom letter row
 * holds the low white keys with the home row as black keys, the top row continues upward with the digit row as
 * black keys. Up/Down switch the layout; Left/Right switch the instrument (layered: move the focus, Space adds or
 * removes it; split: the low one, with Shift the high one); [ and ] move the split key; Tab (Shift+Tab back) switches
 * the chord type. The mouse plays keys and picks instruments from the row above the keys (split: left click low,
 * right click high; a right click on a key puts the split there). The layout is kept until the game closes.
 * While the screen is open the player does not move (vanilla screens hold movement) and Notebot pauses.
 * Boundary: plays only blocks already on the right note; the scan runs every tick, so blocks tuned or broken
 * meanwhile show up at once. Survival only, as Tuner explains.
 * Depends on: Tuner (scan, tuning, strikes), KeyLayout, Pitches (names, chords), gui.theme. Render and client thread.
 */
final class NoteKeyboardScreen extends Screen implements Themed {
    /** Note index 0-24 per GLFW key, in tracker layout; see the class comment. */
    private static final Map<Integer, Integer> KEYS = Map.ofEntries(
            Map.entry(GLFW.GLFW_KEY_A, 0), Map.entry(GLFW.GLFW_KEY_Z, 1), Map.entry(GLFW.GLFW_KEY_S, 2),
            Map.entry(GLFW.GLFW_KEY_X, 3), Map.entry(GLFW.GLFW_KEY_D, 4), Map.entry(GLFW.GLFW_KEY_C, 5),
            Map.entry(GLFW.GLFW_KEY_V, 6), Map.entry(GLFW.GLFW_KEY_G, 7), Map.entry(GLFW.GLFW_KEY_B, 8),
            Map.entry(GLFW.GLFW_KEY_H, 9), Map.entry(GLFW.GLFW_KEY_N, 10), Map.entry(GLFW.GLFW_KEY_M, 11),
            Map.entry(GLFW.GLFW_KEY_K, 12), Map.entry(GLFW.GLFW_KEY_COMMA, 13), Map.entry(GLFW.GLFW_KEY_L, 14),
            Map.entry(GLFW.GLFW_KEY_PERIOD, 15), Map.entry(GLFW.GLFW_KEY_SEMICOLON, 16), Map.entry(GLFW.GLFW_KEY_SLASH, 17),
            Map.entry(GLFW.GLFW_KEY_Q, 18), Map.entry(GLFW.GLFW_KEY_2, 19), Map.entry(GLFW.GLFW_KEY_W, 20),
            Map.entry(GLFW.GLFW_KEY_3, 21), Map.entry(GLFW.GLFW_KEY_E, 22), Map.entry(GLFW.GLFW_KEY_R, 23),
            Map.entry(GLFW.GLFW_KEY_5, 24));
    private static final String[] KEY_LABELS = {"A", "Z", "S", "X", "D", "C", "V", "G", "B", "H", "N", "M", "K", ",",
            "L", ".", ";", "/", "Q", "2", "W", "3", "E", "R", "5"};
    /** Note 0 of every pitched voice is an F#, so notes 0, 2, 4, 7, 9, 12, ... are black keys. */
    private static final boolean[] BLACK = new boolean[Voice.NOTES];
    static { for (int n = 0; n < Voice.NOTES; n++) BLACK[n] = switch (n % 12) { case 0, 2, 4, 7, 9 -> true; default -> false; }; }
    private static final int WHITE_W = 22, WHITE_H = 72, BLACK_W = 14, BLACK_H = 44, FLASH_MS = 180, CHIP_H = 12;

    // The layout outlives the screen (until the game closes), so reopening the keyboard keeps it.
    private static KeyLayout.Mode mode = KeyLayout.Mode.SINGLE;
    private static Voice voice, low, high;
    private static final LinkedHashSet<Voice> layer = new LinkedHashSet<>();
    private static int split = 12;

    private final Screen parent;
    private final IntSupplier tuneDelay;
    private final Tuner tuner = new Tuner();
    /** Nearest block per (voice, note) that sits on that note; rebuilt every tick. */
    private final Map<Assign.Key, BlockPos> ready = new HashMap<>();
    /** Voices with blocks in reach, most blocks first. */
    private List<Voice> voices = List.of();
    /** Layered layout: the chip Left/Right move to and Space toggles. */
    private int focus;
    private int chord;
    private final long[] flash = new long[Voice.NOTES];
    private final Set<Integer> held = new HashSet<>();
    private int px, py, pw, ph, kx, ky, chipY;
    private Text status = Text.empty();
    private int statusColor = Theme.MUTED;

    NoteKeyboardScreen(Screen parent, IntSupplier tuneDelay) {
        super(Text.translatable("mc.ui.note_keyboard.title"));
        this.parent = parent;
        this.tuneDelay = tuneDelay;
    }

    @Override public boolean shouldPause() { return false; }

    @Override protected void init() {
        pw = 14 * WHITE_W + 40;
        ph = WHITE_H + 112;
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        chipY = py + 34;
        kx = px + 20;
        ky = chipY + CHIP_H + 6;
        addDrawableChild(ButtonWidget.builder(Text.translatable("mc.ui.note_keyboard.tune"), b -> tune())
                .dimensions(px + 12, py + ph - 26, 110, 18).build());
        addDrawableChild(ButtonWidget.builder(Text.translatable("gui.done"), b -> close())
                .dimensions(px + pw - 72, py + ph - 26, 60, 18).build());
        rescan();
    }

    @Override public void close() {
        tuner.reset();
        if (client != null) client.setScreen(parent);
    }

    @Override public void tick() {
        var client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null || client.interactionManager == null) { close(); return; }
        rescan();
        if (tuner.state() == Tuner.State.TUNING) {
            String why = Tuner.blocked(client);
            if (why != null) { tuner.reset(); say(Text.translatable(why), Theme.DANGER); return; }
            if (Tuner.busy(client)) return;
            var s = tuner.tick(client, tuneDelay.getAsInt());
            if (s == Tuner.State.READY) { say(Text.translatable("mc.ui.note_keyboard.tuned"), Theme.SUCCESS); tuner.reset(); }
            else if (s == Tuner.State.FAILED) { say(Text.translatable("mc.ui.note_keyboard.failed"), Theme.DANGER); tuner.reset(); }
            else say(Text.translatable("mc.ui.note_keyboard.tuning"), Theme.ACCENT);
        }
    }

    /** Rebuilds the playable notes from the blocks in reach and keeps the chosen voices that are still there. */
    private void rescan() {
        var client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return;
        var positions = new ArrayList<BlockPos>();
        var blocks = new ArrayList<Assign.Block>();
        Tuner.scan(client, positions, blocks);
        ready.clear();
        var count = new EnumMap<Voice, Integer>(Voice.class);
        for (int i = 0; i < blocks.size(); i++) {
            var b = blocks.get(i);
            ready.putIfAbsent(new Assign.Key(b.voice(), b.note()), positions.get(i));
            count.merge(b.voice(), 1, Integer::sum);
        }
        var list = new ArrayList<>(count.keySet());
        list.sort(Comparator.<Voice>comparingInt(count::get).reversed().thenComparingInt(Enum::ordinal));
        voices = List.copyOf(list);
        if (!voices.isEmpty()) {
            if (voice == null || !count.containsKey(voice)) voice = voices.get(0);
            layer.removeIf(v -> !count.containsKey(v));
            if (layer.isEmpty()) layer.add(voices.get(0));
            if (high == null || !count.containsKey(high)) high = voices.get(0);
            if (low == null || !count.containsKey(low)) low = count.containsKey(Voice.BASS) ? Voice.BASS : voices.get(voices.size() > 1 ? 1 : 0);
            focus = Math.min(focus, voices.size() - 1);
        }
        // Only the plain readiness line follows the scan; a result (tuned, failed, refused) stays until the layout changes.
        if (tuner.state() == Tuner.State.IDLE && statusColor == Theme.MUTED)
            say(voices.isEmpty() ? Text.translatable("mc.ui.note_keyboard.none") : Text.translatable("mc.ui.note_keyboard.ready", playable(), keys()), Theme.MUTED);
    }

    private KeyLayout layout() { return new KeyLayout(mode, new ArrayList<>(layer), voice, low, high, split); }

    /** Notes the layout plays, counted per voice and key. */
    private int keys() {
        int n = 0;
        var l = layout();
        for (int i = 0; i < Voice.NOTES; i++) n += l.voicesAt(i).size();
        return n;
    }

    private int playable() {
        int n = 0;
        var l = layout();
        for (int i = 0; i < Voice.NOTES; i++) for (var v : l.voicesAt(i)) if (ready.containsKey(new Assign.Key(v, i))) n++;
        return n;
    }

    /** Tunes the blocks of every voice in the layout to its keys, the middle of the range first when they run short. */
    private void tune() {
        var uses = layout().tuning();
        if (voices.isEmpty() || uses.isEmpty()) { say(Text.translatable("mc.ui.note_keyboard.none"), Theme.DANGER); return; }
        tuner.begin(uses);
        say(Text.translatable("mc.ui.note_keyboard.tuning"), Theme.ACCENT);
    }

    /** Strikes a note, or the chord on it, on every voice the key plays; chord tones above the range fold down an octave. */
    private void play(int note) {
        var client = MinecraftClient.getInstance();
        if (voices.isEmpty() || client.player == null || client.interactionManager == null) return;
        String why = Tuner.blocked(client);
        if (why == null) why = Tuner.silent(client);
        if (why != null) { say(Text.translatable(why), Theme.DANGER); return; }
        if (Tuner.busy(client)) return;
        var tones = new LinkedHashSet<Integer>();
        for (int k : Pitches.chordOn(note, Pitches.KEYBOARD_CHORDS.get(chord))) {
            int n = k >= Voice.NOTES ? k - 12 : k;
            if (n >= 0 && n < Voice.NOTES) tones.add(n);
        }
        var l = layout();
        for (int n : tones) {
            // Split: each tone sounds on the instrument of its own key, so a chord may cross the split.
            for (var v : l.voicesAt(n)) {
                var pos = ready.get(new Assign.Key(v, n));
                if (pos == null) continue;
                if (Tuner.strike(client, pos) == Tuner.Strike.TOOL) { say(Text.translatable("mc.ui.note_keyboard.tool"), Theme.DANGER); return; }
                flash[n] = System.currentTimeMillis();
            }
        }
    }

    private void say(Text text, int color) { status = text; statusColor = color; }

    /** A layout or instrument change drops a result line, so the readiness line shows again. */
    private void changed() { statusColor = Theme.MUTED; }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        boolean shift = (mods & GLFW.GLFW_MOD_SHIFT) != 0;
        if (key == GLFW.GLFW_KEY_ESCAPE) { close(); return true; }
        if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
            var modes = KeyLayout.Mode.values();
            mode = modes[Math.floorMod(mode.ordinal() + (key == GLFW.GLFW_KEY_DOWN ? 1 : -1), modes.length)];
            changed();
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT) { arrow(key == GLFW.GLFW_KEY_RIGHT ? 1 : -1, shift); return true; }
        if (key == GLFW.GLFW_KEY_SPACE && mode == KeyLayout.Mode.LAYER && !voices.isEmpty()) { toggleLayer(voices.get(focus)); return true; }
        if (key == GLFW.GLFW_KEY_LEFT_BRACKET || key == GLFW.GLFW_KEY_RIGHT_BRACKET) {
            split = Math.max(1, Math.min(Voice.NOTES - 1, split + (key == GLFW.GLFW_KEY_RIGHT_BRACKET ? 1 : -1)));
            changed();
            return true;
        }
        if (key == GLFW.GLFW_KEY_TAB) {
            int n = Pitches.KEYBOARD_CHORDS.size();
            chord = Math.floorMod(chord + (shift ? -1 : 1), n);
            return true;
        }
        Integer note = KEYS.get(key);
        if (note != null) {
            // keyPressed repeats while a key is held; a note block note has no length, so only the press plays.
            if (held.add(key)) play(note);
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override public boolean keyReleased(int key, int scan, int mods) {
        held.remove(key);
        return super.keyReleased(key, scan, mods);
    }

    /** Left/Right: the instrument (single), the focus (layered), the low or, with Shift, the high instrument (split). */
    private void arrow(int step, boolean shift) {
        if (voices.isEmpty()) return;
        switch (mode) {
            case SINGLE -> voice = next(voice, step);
            case LAYER -> focus = Math.floorMod(focus + step, voices.size());
            case SPLIT -> { if (shift) high = next(high, step); else low = next(low, step); }
        }
        changed();
    }

    private Voice next(Voice from, int step) {
        int i = Math.max(0, voices.indexOf(from));
        return voices.get(Math.floorMod(i + step, voices.size()));
    }

    /** Adds or removes a layered voice; the last one stays. */
    private void toggleLayer(Voice v) {
        if (layer.contains(v)) { if (layer.size() > 1) layer.remove(v); }
        else layer.add(v);
        changed();
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        Voice chip = chipAt(mx, my);
        if (chip != null && button <= 1) {
            switch (mode) {
                case SINGLE -> voice = chip;
                case LAYER -> { toggleLayer(chip); focus = voices.indexOf(chip); }
                case SPLIT -> { if (button == 0) low = chip; else high = chip; }
            }
            changed();
            return true;
        }
        int note = keyAt(mx, my);
        if (note >= 0 && button == 1 && mode == KeyLayout.Mode.SPLIT) { split = Math.max(1, note); changed(); return true; }
        if (button == 0 && note >= 0) { play(note); return true; }
        return super.mouseClicked(mx, my, button);
    }

    // ---- geometry --------------------------------------------------------------------------------------------

    /** Chip left edges for the voices in reach, plus one past the last; the row stops at the panel edge. */
    private int[] chipXs() {
        int[] xs = new int[voices.size() + 1];
        int x = px + 12;
        for (int i = 0; i < voices.size(); i++) {
            xs[i] = x;
            x += textRenderer.getWidth(Tuner.voiceName(voices.get(i))) + 22;
        }
        xs[voices.size()] = x;
        return xs;
    }

    private Voice chipAt(double mx, double my) {
        if (my < chipY || my >= chipY + CHIP_H) return null;
        int[] xs = chipXs();
        for (int i = 0; i < voices.size(); i++) if (mx >= xs[i] && mx < xs[i + 1] - 2 && xs[i + 1] - 2 <= px + pw - 8) return voices.get(i);
        return null;
    }

    /** White keys before a note: the left edge of a white key, or the boundary a black key sits on. */
    private static int whitesBefore(int note) {
        int n = 0;
        for (int i = 0; i < note; i++) if (!BLACK[i]) n++;
        return n;
    }

    private int keyX(int note) {
        int edge = kx + whitesBefore(note) * WHITE_W;
        return BLACK[note] ? edge - BLACK_W / 2 : edge;
    }

    /** The note under the mouse, black keys first because they lie on top; -1 for none. */
    private int keyAt(double mx, double my) {
        for (int n = 0; n < Voice.NOTES; n++)
            if (BLACK[n] && mx >= keyX(n) && mx < keyX(n) + BLACK_W && my >= ky && my < ky + BLACK_H) return n;
        for (int n = 0; n < Voice.NOTES; n++)
            if (!BLACK[n] && mx >= keyX(n) && mx < keyX(n) + WHITE_W && my >= ky && my < ky + WHITE_H) return n;
        return -1;
    }

    // ---- rendering -------------------------------------------------------------------------------------------

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        Theme.backdrop(ctx, width, height, delta);
        Theme.glass(ctx, px, py, pw, ph);
    }

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        super.render(ctx, mx, my, delta);
        Theme.text(ctx, title, px + 12, py + 10, Theme.TEXT);
        String key = mode.name().toLowerCase(Locale.ROOT);
        String head = Text.translatable("mc.ui.note_keyboard.mode", Text.translatable("mc.ui.note_keyboard.mode." + key)).getString()
                + "    " + Text.translatable("mc.ui.note_keyboard.chord", Pitches.label(Pitches.KEYBOARD_CHORDS.get(chord))).getString();
        Theme.text(ctx, Theme.fit(head, pw - 24), px + 12, py + 22, Theme.MUTED);
        chips(ctx, mx, my);
        long now = System.currentTimeMillis();
        int hover = keyAt(mx, my);
        var l = layout();
        for (int n = 0; n < Voice.NOTES; n++) if (!BLACK[n]) drawKey(ctx, l, n, now, hover);
        for (int n = 0; n < Voice.NOTES; n++) if (BLACK[n]) drawKey(ctx, l, n, now, hover);
        if (mode == KeyLayout.Mode.SPLIT) {
            // The split line sits on the left edge of the split key's white key, or on the boundary a black key covers.
            int x = kx + whitesBefore(split) * WHITE_W;
            ctx.fill(x - 1, ky - 3, x + 1, ky + WHITE_H + 3, Theme.ACCENT);
        }
        Theme.text(ctx, Theme.fit(status.getString(), pw - 24), px + 12, ky + WHITE_H + 6, statusColor);
        Theme.text(ctx, Theme.fit(Text.translatable("mc.ui.note_keyboard.hint." + key).getString(), pw - 24), px + 12, ky + WHITE_H + 17, Theme.FAINT);
    }

    /** The instrument row: chosen ones are lighter; split marks the low and high one; layered shows the focus. */
    private void chips(DrawContext ctx, int mx, int my) {
        if (voices.isEmpty()) return;
        int[] xs = chipXs();
        for (int i = 0; i < voices.size(); i++) {
            int x = xs[i], w = xs[i + 1] - 2 - x;
            if (x + w > px + pw - 8) break;
            var v = voices.get(i);
            boolean on = switch (mode) {
                case SINGLE -> v == voice;
                case LAYER -> layer.contains(v);
                case SPLIT -> v == low || v == high;
            };
            boolean hover = mx >= x && mx < x + w && my >= chipY && my < chipY + CHIP_H;
            // Chosen instruments: a chip tinted with the mark colour and white text; the lit keys keep the yellow highlight.
            Theme.box(ctx, x, chipY, w, CHIP_H, on ? Theme.alpha(Theme.markAt(x, chipY), 0x30) : hover ? Theme.HOVER : Theme.alpha(Theme.RAISED, 0xC0));
            if (mode == KeyLayout.Mode.LAYER && i == focus) Theme.frame(ctx, x, chipY, w, CHIP_H, Theme.MARK);
            String name = Tuner.voiceName(v).getString();
            // Split: which side each chosen instrument plays, as an arrow before its name.
            if (mode == KeyLayout.Mode.SPLIT && on) name = (v == low && v == high ? "\u2195" : v == low ? "\u2193" : "\u2191") + name;
            Theme.text(ctx, Theme.fit(name, w - 6), x + 5, chipY + 2, on ? Theme.TEXT : Theme.MUTED);
        }
    }

    /**
     * One key: lit while it sounds; bright when every voice it plays has a block on its note, half-dim when some do,
     * dim when none does; the note name of its first voice and the key below.
     */
    private void drawKey(DrawContext ctx, KeyLayout l, int n, long now, int hover) {
        var vs = l.voicesAt(n);
        int found = 0;
        for (var v : vs) if (ready.containsKey(new Assign.Key(v, n))) found++;
        boolean black = BLACK[n], has = !vs.isEmpty() && found == vs.size(), some = found > 0;
        boolean lit = now - flash[n] < FLASH_MS;
        int x = keyX(n), w = black ? BLACK_W : WHITE_W - 1, h = black ? BLACK_H : WHITE_H;
        int fill = lit ? Theme.ACCENT : black ? (has ? 0xFF1A1D25 : some ? 0xFF23262F : 0xFF2C303A) : (has ? 0xFFD9DDE5 : some ? 0xFF9EA3AE : 0xFF5A5F6B);
        if (hover == n && !lit) fill = black ? 0xFF353A48 : (has ? 0xFFF0F2F6 : 0xFF6A707C);
        ctx.fill(x, ky, x + w, ky + h, fill);
        Theme.outline(ctx, x, ky, w, h, Theme.BORDER);
        // A lit key is yellow whatever its colour, so its label turns dark like a white key's.
        int text = lit ? Theme.ON_LIGHT : black ? (some ? Theme.TEXT : Theme.FAINT) : (some ? 0xFF17212B : 0xFF2A2E38);
        // Dark labels on light keys go without the shadow, which would only smear them.
        Theme.centered(ctx, KEY_LABELS[n], x + w / 2, ky + h - 11, text, black && !lit);
        if (!black && !vs.isEmpty()) {
            var v = vs.get(0);
            String name = v.pitched() ? Pitches.name(v.base() + n) : Integer.toString(n);
            Theme.centered(ctx, name, x + w / 2, ky + h - 22, some ? 0xFF4A505E : 0xFF3A3E48, false);
        }
    }
}
