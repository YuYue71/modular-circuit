package tw.yuyue.modularcircuit.play;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.NoteBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.play.note.*;
import tw.yuyue.modularcircuit.visual.Draw;
import static tw.yuyue.modularcircuit.api.Setting.*;

// 1.6.2 notebot; its own file since 2.0, still registered by Routine.register.

/**
 * Plays a song from config/modular_circuit/notebot/ on the note blocks in reach (2.1: text songs with note names,
 * chords and arpeggios, NBS and MIDI files; see play.note). Steps: read the file (Songs), apply the song's own
 * arrangement (Arrangement from SongSettings: parts moved to other instruments or muted, transposed; edited in
 * SongSetupScreen), place it on note blocks
 * (Fit: other instruments or octaves for notes out of range, the "any instrument" mode, arpeggios), assign and tune
 * blocks (Tuner, Assign: the most used notes keep a block when there are too few, blocks already on the right note
 * first), then play on the system clock at the song's tempo scaled by the tempo setting; notes due within half a
 * client tick are sent on the current tick, like Pace does. Marks show each assigned block: red until tuned, green
 * when tuned, orange while it sounds, with its note above.
 * Packets, reach and the survival-only rule are Tuner's. The song manager (SongTextScreen) opens from the feature row,
 * and the keyboard (NoteKeyboardScreen, child feature note_keyboard) plays the blocks by hand. The stage builder
 * (NoteStage, child feature notebot_stage) places missing note blocks; playback waits while it works and starts
 * over with the new blocks when it is done.
 * Depends on: Tuner, SongTexts, SongTextScreen, NoteKeyboardScreen, NoteStage, play.note (SongSettings), Act,
 * visual.Draw.
 */
final class Notebot implements ToggleFeature, WorldRenderer, SettingsScreenProvider {
    /** Half a client tick in milliseconds: a note this close to due is played now (see Pace). */
    private static final long SLACK_MS = 25;
    /** How long a struck block stays orange, in milliseconds. */
    private static final long STRUCK_MS = 150;
    private static final int RED = 0xFF6B6B, GREEN = 0x7FC9B3, ORANGE = 0xFFB347;

    private final Setting<String> song = string("song", SongTexts.DEFAULT, SongTexts.NAME_LENGTH);
    private final Setting<Boolean> loop = bool("loop", false);
    private final Setting<Integer> tempo = integer("tempo", 100, 25, 400);
    private final Setting<String> mode = choice("instrument_mode", "exact", "exact", "any");
    private final Setting<Boolean> switchVoices = bool("switch_instruments", true);
    private final Setting<Boolean> shiftOctaves = bool("shift_octaves", true);
    private final Setting<Integer> arpeggio = millis("arpeggio_ms", 0, 0, 1000);
    private final Setting<Boolean> arpeggioDown = bool("arpeggio_down", false);
    private final Setting<Integer> minVelocity = integer("midi_min_velocity", 0, 0, 100);
    private final Setting<Integer> tuneDelay = millis("tune_delay_ms", 50, 0, 1000);
    private final Setting<Integer> startDelay = millis("start_delay_ms", 1000, 0, 10000);
    private final Setting<Boolean> marks = bool("marks", true);
    private final Setting<Boolean> labels = bool("note_labels", true);

    /** Manual play; its hotkey opens the keyboard screen. Registered next to Notebot by Routine.register. */
    final ScreenProvider keyboard = new ScreenProvider() {
        public String id() { return "note_keyboard"; }
        public String category() { return "other"; }
        public String subcategory() { return "building"; }
        public String parentId() { return "notebot"; }
        public boolean requiresWorld() { return true; }
        public Screen createScreen(Screen parent) { return new NoteKeyboardScreen(parent, tuneDelay::get); }
    };

    /** Per-song arrangements and stages (2.1); shared with the screens and the stage builder. */
    final SongSettings songSettings = new SongSettings(dir().resolve("songs.json"));
    /** Turns features on from the screens (the stage preview, playing after a build); set by Routine.register. */
    FeatureRegistrar registrar = f -> {};
    final NoteStage stage = new NoteStage(this);

    private List<Fit.Play> notes = List.of();
    private final Tuner tuner = new Tuner();
    /** Whether the feature runs; the stage builder restarts playback only then. */
    private boolean running;
    /** The stage builder was working on the last tick: when it stops, the song is loaded again with the new blocks. */
    private boolean stageBusy;
    /** When each block last sounded, for the orange mark. */
    private final Map<BlockPos, Long> struck = new HashMap<>();
    /** Blocks struck in the current client tick: the server plays a block once per tick anyway. */
    private final Set<BlockPos> thisTick = new HashSet<>();
    private int index;
    /** Song time in milliseconds at the song's own tempo; the start delay is counted separately. */
    private double songMs;
    /** Real milliseconds left before the first note. */
    private double delayLeft;
    private long lastNanos;
    private boolean playing;
    /** Ticks spent tuned but silent in creative; the notice repeats every 2 seconds while it lasts. */
    private int mutedTicks;

    public String id() { return "notebot"; }
    public String category() { return "other"; }
    public String subcategory() { return "building"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() {
        return List.of(song, loop, tempo, mode, switchVoices, shiftOctaves, arpeggio, arpeggioDown, minVelocity, tuneDelay, startDelay, marks, labels);
    }
    public Screen settingsScreen(Screen parent) { return new SongTextScreen(parent, this); }

    @Override public Text settingsScreenLabel() { return Text.translatable("mc.ui.notebot_open_label"); }

    /** Whether Notebot is switched on (it may still be waiting for blocks or survival). */
    boolean playing() { return registrar.enabled(this); }

    /**
     * The Play button of the songs and setup screens: switches Notebot on and closes the screens, so the song is
     * heard right away and the marks are in view; or switches it off.
     */
    void togglePlay() {
        boolean on = !playing();
        registrar.setEnabled(this, on);
        if (on) MinecraftClient.getInstance().setScreen(null);
    }

    static Path dir() { return FabricLoader.getInstance().getConfigDir().resolve("modular_circuit").resolve("notebot"); }

    String songName() { return SongTexts.canonical(song.get()); }
    /** Makes a song the one to play; saved with the other settings when the settings screen closes. */
    void selectSong(String name) { song.parse(name); }
    int minVelocity() { return minVelocity.get(); }
    Fit.Options fitOptions() {
        return new Fit.Options(switchVoices.get(), shiftOctaves.get(), mode.get().equals("any"), arpeggio.get(), arpeggioDown.get());
    }

    /** A song read, arranged and fitted with the current settings (2.1). */
    record Prepared(Song read, Song arranged, Fit.Result fit) {
        /** How often each (voice, note) sounds: who keeps a block when there are too few. */
        Map<Assign.Key, Integer> uses() {
            var uses = new HashMap<Assign.Key, Integer>();
            for (var p : fit.notes()) uses.merge(new Assign.Key(p.voice(), p.note()), 1, Integer::sum);
            return uses;
        }
    }

    /** Reads a song file and applies its arrangement and Fit; null when the file is missing. */
    Prepared prepare(String name) throws IOException, SongFormatException {
        Path file = SongTexts.path(name);
        if (file == null || !Files.isRegularFile(file)) return null;
        var read = Songs.read(file, minVelocity.get());
        var arranged = songSettings.arrangement(name).apply(read);
        return new Prepared(read, arranged, Fit.fit(arranged, fitOptions()));
    }

    public void onEnable() {
        running = true;
        stop();
        lastNanos = System.nanoTime();
        if (stage.busy()) stageBusy = true;
        else load();
    }

    /**
     * 2.1.1: switching Notebot off also switches its stage off (a build or cleanup stops, the preview goes), as the
     * player expects of the main switch. Only when Notebot itself was switched off: the global pause and leaving the
     * world stop both features without changing what is switched on, and the stage may still run while Notebot is off
     * (the build comes before the song, and play_when_built switches Notebot on afterwards).
     */
    public void onDisable() {
        running = false;
        stop();
        if (!registrar.enabled(this) && registrar.enabled(stage)) registrar.setEnabled(stage, false);
    }

    /** Starts the song over from the file (after the arrangement changed or a stage was built); only while running. */
    void reload() {
        if (!running) return;
        stop();
        load();
    }

    boolean running() { return running; }

    /** Forgets the song, the tuning and the playback position; the feature stays on but idle. */
    private void stop() {
        notes = List.of();
        tuner.reset();
        struck.clear();
        mutedTicks = 0;
        playing = false;
        index = 0; songMs = 0; delayLeft = 0;
    }

    /** Reads and places the song, reports what was skipped or moved, and starts the tuning. */
    private void load() {
        String name = songName();
        try {
            Files.createDirectories(dir());
            var prepared = prepare(name);
            if (prepared == null) { Act.tell("mc.ui.notebot_missing", name); return; }
            var fit = prepared.fit();
            report(prepared.read(), fit);
            if (fit.notes().isEmpty()) { Act.tell("mc.ui.notebot_empty"); return; }
            notes = fit.notes();
            tuner.begin(prepared.uses());
        } catch (SongFormatException e) {
            Act.tell("mc.ui.notebot_error_" + e.key(), e.detail());
        } catch (IOException e) {
            Act.tell("mc.ui.book_bot_error", e.getClass().getSimpleName());
        }
    }

    /** Chat lines for what the reader skipped and what Fit moved or dropped; nothing when the song read cleanly. */
    private static void report(Song read, Fit.Result fit) {
        int lines = 0;
        Song.Issue first = null;
        for (var issue : read.issues()) {
            if (issue.line() > 0) { lines++; if (first == null) first = issue; }
            else Tuner.chat("mc.ui.notebot_issue_" + issue.key(), issue.detail());
        }
        if (first != null) Tuner.chat("mc.ui.notebot_issue_lines", lines, first.line(), SongTextScreen.issueText(first));
        if (fit.switched() + fit.shifted() + fit.dropped() > 0) Tuner.chat("mc.ui.notebot_fit", fit.switched(), fit.shifted(), fit.dropped());
    }

    public void tick() {
        var client = MinecraftClient.getInstance();
        var player = client.player;
        // The stage builder places blocks and swaps items: no tuning or strikes meanwhile, then start over.
        if (stage.busy()) {
            if (!stageBusy) { stageBusy = true; stop(); }
            return;
        }
        if (stageBusy) { stageBusy = false; stop(); lastNanos = System.nanoTime(); load(); }
        if (player == null || client.world == null || client.interactionManager == null || notes.isEmpty()) return;
        long now = System.nanoTime();
        double dtMs = (now - lastNanos) / 1_000_000.0;
        lastNanos = now;
        thisTick.clear();
        if (client.currentScreen != null) return;
        String why = Tuner.blocked(client);
        if (why != null) { Act.tell(why); stop(); return; }
        // A START or ABORT for another block would cancel the mining the player is doing by hand.
        if (Tuner.busy(client)) return;
        // Tuning, and tuning again after a world change: the song then starts over.
        var state = tuner.tick(client, tuneDelay.get());
        if (state == Tuner.State.FAILED) { Act.tell("mc.ui.notebot_no_blocks"); stop(); return; }
        if (state != Tuner.State.READY) { playing = false; return; }
        // Creative: tuned and waiting; the song starts once the player is in survival (Tuner.silent).
        String mute = Tuner.silent(client);
        if (mute != null) {
            if (playing || mutedTicks++ % 40 == 0) Act.tell(mute);
            playing = false;
            return;
        }
        mutedTicks = 0;
        if (!playing) {
            playing = true; delayLeft = startDelay.get(); songMs = 0; index = 0;
            Act.tell("mc.ui.notebot_play", playable());
            return;
        }
        if (delayLeft > 0) { delayLeft -= dtMs; return; }
        double rate = tempo.get() / 100.0;
        songMs += dtMs * rate;
        var assigned = tuner.assigned();
        while (index < notes.size() && notes.get(index).ms() <= songMs + SLACK_MS * rate) {
            var p = notes.get(index++);
            var pos = assigned.get(new Assign.Key(p.voice(), p.note()));
            if (pos == null || !thisTick.add(pos)) continue;
            var result = Tuner.strike(client, pos);
            if (result == Tuner.Strike.TOOL) { Act.tell("mc.ui.notebot_tool"); stop(); return; }
            if (result == Tuner.Strike.PLAYED) struck.put(pos, System.currentTimeMillis());
        }
        if (index >= notes.size()) {
            // The song ends a game tick after its last note, so a loop does not play the last and first note at once.
            double length = notes.get(notes.size() - 1).ms() + 50;
            if (loop.get()) { if (songMs >= length) { songMs -= length; index = 0; } }
            else { Act.tell("mc.ui.notebot_done"); stop(); }
        }
    }

    /** Notes of the song that have a block. */
    private int playable() {
        var assigned = tuner.assigned();
        int n = 0;
        for (var p : notes) if (assigned.containsKey(new Assign.Key(p.voice(), p.note()))) n++;
        return n;
    }

    /** Outlines and notes of the assigned blocks (see the class comment). */
    public void renderWorld(WorldRenderContext ctx) {
        if (!marks.get() || notes.isEmpty() || tuner.assigned().isEmpty()) return;
        var world = MinecraftClient.getInstance().world;
        if (world == null) return;
        long now = System.currentTimeMillis();
        var red = new ArrayList<Box>();
        var green = new ArrayList<Box>();
        var orange = new ArrayList<Box>();
        var text = new ArrayList<Draw.Label>();
        // With several instruments each label names its instrument too (2.1).
        var voices = new HashSet<Voice>();
        for (var k : tuner.assigned().keySet()) voices.add(k.voice());
        boolean mixed = voices.size() > 1;
        var voiceNames = new EnumMap<Voice, String>(Voice.class);
        for (var e : tuner.assigned().entrySet()) {
            var pos = e.getValue();
            var s = world.getBlockState(pos);
            if (!(s.getBlock() instanceof NoteBlock)) continue;
            boolean tuned = s.get(NoteBlock.NOTE) == e.getKey().note();
            boolean sounding = now - struck.getOrDefault(pos, 0L) < STRUCK_MS;
            int color = sounding ? ORANGE : tuned ? GREEN : RED;
            (sounding ? orange : tuned ? green : red).add(new Box(pos).expand(.004));
            if (labels.get()) {
                String label = name(e.getKey());
                var v = e.getKey().voice();
                if (mixed && v != null) label = voiceNames.computeIfAbsent(v, x -> Tuner.voiceName(x).getString()) + " " + label;
                text.add(new Draw.Label(Vec3d.ofCenter(pos).add(0, .75, 0), label, color));
            }
        }
        Draw.outlines(ctx, red, RED, false, id());
        Draw.outlines(ctx, green, GREEN, false, id());
        Draw.outlines(ctx, orange, ORANGE, false, id());
        Draw.labels(ctx, text);
    }

    /** Note name for a pitched voice (F#4), the note number for drums and voice-less notes. */
    private static String name(Assign.Key key) {
        var v = key.voice();
        return v != null && v.pitched() ? Pitches.name(v.base() + key.note()) : Integer.toString(key.note());
    }
}
