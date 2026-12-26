package tw.yuyue.modularcircuit.play;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.NoteBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.mixin.InteractionAccessor;
import tw.yuyue.modularcircuit.sequence.ActionReceipt;
import static tw.yuyue.modularcircuit.api.Setting.*;

// 1.6.2 notebot; its own file since 2.0, still registered by Routine.register.

/**
 * Plays config/modular_circuit/notebot/<song>.txt on note blocks in reach. Each line is "tick pitch" or
 * "tick pitch instrument" (pitch 0-24, tick in game ticks of the song). It first tunes one note block per needed
 * note, then plays them. Survival only: a hit in creative destroys the block, adventure and spectator ignore it.
 *
 * Both steps send packets directly instead of clicking through the interaction manager, so the camera, the hand
 * and the player's own break progress stay untouched and the same block can sound again and again, or in a chord:
 *  - Tune: PlayerInteractBlockC2SPacket on a block face. The server cycles the pitch once per accepted packet
 *    (ServerPlayNetworkHandler.onPlayerInteractBlock -> ServerPlayerInteractionManager.interactBlock ->
 *    NoteBlock.onUse). The clicks are sent in bursts and the result is checked once the server acknowledged them.
 *  - Play: PlayerActionC2SPacket START_DESTROY_BLOCK, then ABORT_DESTROY_BLOCK in the same tick. A survival start
 *    that does not finish the block calls NoteBlock.onBlockBreakStart, which plays the note, and the abort
 *    clears the mining state again (ServerPlayerInteractionManager.processBlockBreakingAction).
 * The server checks reach (eye to block centre, 6 blocks) in both handlers; the feature stays inside the client's
 * own reach, which is shorter.
 *
 * Timing is in milliseconds (2.0): the song runs on the system clock at its own tempo, scaled by the tempo
 * setting, and notes due within half a client tick are sent on the current tick, like Pace does.
 * Depends on: Act, Pace (tuning bursts), ActionReceipt (acknowledged tune clicks), mixin InteractionAccessor.
 */
final class Notebot implements ToggleFeature {
    private record Note(int tick, int pitch, String instrument) {}
    /** Length of a game tick in the song file, in milliseconds. */
    private static final int TICK_MS = 50;
    /** Pitches a note block cycles through. */
    private static final int PITCHES = 25;
    /** Most tune clicks sent in one client tick. */
    private static final int BURST = 25;
    /** Half a client tick in milliseconds: a note this close to due is played now (see Pace). */
    private static final long SLACK_MS = 25;
    /** Longest wait for the server to acknowledge tune clicks before the pitches are read again, in milliseconds. */
    private static final long ACK_TIMEOUT_MS = 5000;

    private final Setting<String> song = string("song", "song", 64);
    private final Setting<Boolean> loop = bool("loop", false);
    private final Setting<Integer> tempo = integer("tempo", 100, 25, 400);
    private final Setting<Integer> tuneDelay = millis("tune_delay_ms", 50, 0, 1000);
    private final Setting<Integer> startDelay = millis("start_delay_ms", 1000, 0, 10000);
    private final List<Note> notes = new ArrayList<>();
    private final Map<String, BlockPos> assigned = new HashMap<>();
    /** Tune clicks still to send per block; empty once all are sent (or before pitches are read). */
    private final Map<BlockPos, Integer> todo = new LinkedHashMap<>();
    private final Pace tunePace = new Pace();
    /** The world the tuning belongs to; a new world (dimension change) starts over. */
    private ClientWorld world;
    /** Last sequence of the tune clicks sent, and when; -1 when none is waiting for an acknowledgement. */
    private int awaitedSequence = -1;
    private long awaitedAt;
    private int index;
    /** Song time in milliseconds at the song's own tempo; the start delay is counted separately. */
    private double songMs;
    /** Real milliseconds left before the first note. */
    private double delayLeft;
    private long lastNanos;
    private boolean playing;

    public String id() { return "notebot"; }
    public String category() { return "other"; }
    public String subcategory() { return "building"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(song, loop, tempo, tuneDelay, startDelay); }

    static Path dir() { return FabricLoader.getInstance().getConfigDir().resolve("modular_circuit").resolve("notebot"); }

    public void onEnable() {
        notes.clear();
        reset();
        String name = song.get().replaceAll("[^A-Za-z0-9_\\-]", "");
        try {
            Files.createDirectories(dir());
            Path file = dir().resolve(name + ".txt");
            if (!Files.exists(file)) { Act.tell("mc.ui.notebot_missing", file.toString()); return; }
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                var parts = line.trim().split("[\\s,;]+");
                if (parts.length < 2 || parts[0].startsWith("#")) continue;
                try {
                    int t = Integer.parseInt(parts[0]), p = Integer.parseInt(parts[1]);
                    if (t >= 0 && p >= 0 && p < PITCHES) notes.add(new Note(t, p, parts.length > 2 ? parts[2].toLowerCase(Locale.ROOT) : ""));
                } catch (NumberFormatException ignored) {}
            }
            notes.sort(Comparator.comparingInt(Note::tick));
            if (notes.isEmpty()) Act.tell("mc.ui.notebot_empty");
        } catch (Exception e) {
            Act.tell("mc.ui.book_bot_error", e.getClass().getSimpleName());
        }
    }

    /** Forgets the tuning and the playback position, not the loaded song. */
    private void reset() {
        assigned.clear(); todo.clear(); tunePace.reset();
        awaitedSequence = -1; index = 0; songMs = 0; delayLeft = 0; playing = false; world = null;
        lastNanos = System.nanoTime();
    }

    private static String key(Note n) { return n.instrument + ":" + n.pitch; }

    public void tick() {
        var client = MinecraftClient.getInstance();
        var player = client.player;
        if (player == null || client.world == null || client.interactionManager == null || notes.isEmpty()) return;
        long now = System.nanoTime();
        double dtMs = (now - lastNanos) / 1_000_000.0;
        lastNanos = now;
        if (client.currentScreen != null) return;
        // The feature never breaks anything on purpose: creative destroys the block on START, adventure and
        // spectator ignore it (ServerPlayerInteractionManager.processBlockBreakingAction).
        var mode = client.interactionManager.getCurrentGameMode();
        if (mode.isCreative()) { Act.tell("mc.ui.notebot_creative"); notes.clear(); return; }
        if (mode.isBlockBreakingRestricted()) { Act.tell("mc.ui.notebot_restricted"); notes.clear(); return; }
        // A START or ABORT for another block would cancel the mining the player is doing by hand.
        if (((InteractionAccessor) client.interactionManager).modularCircuit$breaking()) return;
        if (client.world != world) { reset(); world = client.world; }
        if (!playing) { tune(client); return; }
        if (delayLeft > 0) { delayLeft -= dtMs; return; }
        songMs += dtMs * tempo.get() / 100.0;
        while (index < notes.size() && notes.get(index).tick * (double) TICK_MS <= songMs + SLACK_MS * tempo.get() / 100.0) {
            var pos = assigned.get(key(notes.get(index++)));
            if (pos == null) continue;
            if (!strike(client, pos)) return;
        }
        if (index >= notes.size()) {
            double length = (notes.get(notes.size() - 1).tick + 1) * (double) TICK_MS;
            if (loop.get()) { if (songMs >= length) { songMs -= length; index = 0; } }
            else { Act.tell("mc.ui.notebot_done"); notes.clear(); }
        }
    }

    /**
     * Plays one note: START then ABORT on the block, each with its own sequence number as the vanilla client sends
     * them (ClientPlayerInteractionManager.sendSequencedPacket). False stops the song.
     * Boundaries: a block that is gone, out of reach or silent is skipped; a tool that would break the block in
     * one hit (the server decides "insta mine" with ServerPlayerInteractionManager's own calcBlockBreakingDelta,
     * and deletes the block) stops the song. The held slot is synced first, because the server judges the
     * tool by the slot it knows.
     */
    private boolean strike(MinecraftClient client, BlockPos pos) {
        var player = client.player;
        var state = client.world.getBlockState(pos);
        if (!(state.getBlock() instanceof NoteBlock) || !Act.inReach(Vec3d.ofCenter(pos))) return true;
        // NoteBlock.playNote stays silent for a base-block instrument with a block on top.
        if (!state.get(NoteBlock.INSTRUMENT).isNotBaseBlock() && !client.world.getBlockState(pos.up()).isAir()) return true;
        // calcBlockBreakingDelta divides by 5 in the air; the server may still see the player on the ground.
        float delta = state.calcBlockBreakingDelta(player, client.world, pos) * (player.isOnGround() ? 1 : 5);
        if (delta >= 1) { Act.tell("mc.ui.notebot_tool"); notes.clear(); return false; }
        var im = (InteractionAccessor) client.interactionManager;
        im.modularCircuit$syncSlot();
        Direction face = Act.face(pos);
        im.modularCircuit$sendSequenced(client.world, seq -> new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.START_DESTROY_BLOCK, pos, face, seq));
        im.modularCircuit$sendSequenced(client.world, seq -> new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.ABORT_DESTROY_BLOCK, pos, face, seq));
        return true;
    }

    /**
     * Assigns a note block to each needed note, reads how many clicks each one needs, sends them as interact
     * packets at the tune delay (several per tick when it is under 50 ms), and reads the pitches again once the
     * server acknowledged the last click, so a click the server refused is sent again.
     */
    private void tune(MinecraftClient client) {
        if (assigned.isEmpty() && !assign(client)) return;
        var receipt = (ActionReceipt) client.world;
        if (awaitedSequence >= 0) {
            // The server sends the block updates of a click before it acknowledges its sequence in the same tick.
            if (receipt.modularCircuit$acknowledged() < awaitedSequence && System.currentTimeMillis() - awaitedAt < ACK_TIMEOUT_MS) return;
            awaitedSequence = -1;
        }
        if (todo.isEmpty()) {
            for (var e : assigned.entrySet()) {
                int want = Integer.parseInt(e.getKey().substring(e.getKey().indexOf(':') + 1));
                var pos = e.getValue();
                var state = client.world.getBlockState(pos);
                if (!(state.getBlock() instanceof NoteBlock)) { assigned.clear(); return; }
                int clicks = Math.floorMod(want - state.get(NoteBlock.NOTE), PITCHES);
                if (clicks > 0) todo.merge(pos, clicks, Integer::sum);
            }
            if (todo.isEmpty()) {
                playing = true; delayLeft = startDelay.get(); songMs = 0; index = 0;
                Act.tell("mc.ui.notebot_play", notes.size());
                return;
            }
        }
        var player = client.player;
        // ServerPlayerInteractionManager.interactBlock skips the block's own use while sneaking with anything in hand.
        if (player.isSneaking() && (!player.getMainHandStack().isEmpty() || !player.getOffHandStack().isEmpty())) return;
        var im = (InteractionAccessor) client.interactionManager;
        im.modularCircuit$syncSlot();
        int burst = tunePace.due(tuneDelay.get(), BURST);
        for (int sent = 0; sent < burst; ) {
            BlockPos next = null;
            for (var pos : todo.keySet()) if (Act.inReach(Vec3d.ofCenter(pos))) { next = pos; break; }
            if (next == null) break;
            click(client, next);
            sent++;
            if (todo.merge(next, -1, Integer::sum) <= 0) todo.remove(next);
            if (todo.isEmpty()) break;
        }
        if (todo.isEmpty()) { awaitedSequence = receipt.modularCircuit$sent(); awaitedAt = System.currentTimeMillis(); }
    }

    /**
     * One right click on a block face. The hit point lies on the face, well inside the server's 1.0000001 limit
     * around the block centre. A skull-like item on the top face would be placed instead of tuning
     * (NoteBlock.onUse passes), so a side face is used for it.
     */
    private void click(MinecraftClient client, BlockPos pos) {
        var player = client.player;
        Direction face = Act.face(pos);
        if (face == Direction.UP && player.getMainHandStack().isIn(ItemTags.NOTEBLOCK_TOP_INSTRUMENTS)) {
            Vec3d d = player.getEyePos().subtract(Vec3d.ofCenter(pos));
            face = MathHelper.abs((float) d.x) < 1e-4 && MathHelper.abs((float) d.z) < 1e-4 ? Direction.NORTH : Direction.getFacing(d.x, 0, d.z);
        }
        Direction side = face;
        Vec3d hit = Vec3d.ofCenter(pos).add(side.getOffsetX() * 0.5, side.getOffsetY() * 0.5, side.getOffsetZ() * 0.5);
        ((InteractionAccessor) client.interactionManager).modularCircuit$sendSequenced(client.world,
                seq -> new PlayerInteractBlockC2SPacket(Hand.MAIN_HAND, new BlockHitResult(hit, side, pos, false), seq));
    }

    /** Picks a free note block in reach for each needed note; false (and the song is dropped) when there are too few. */
    private boolean assign(MinecraftClient client) {
        var needed = new LinkedHashSet<String>();
        for (var n : notes) needed.add(key(n));
        var free = new ArrayList<BlockPos>();
        int r = (int) Math.ceil(Act.reach());
        for (var pos : BlockPos.iterateOutwards(client.player.getBlockPos(), r, r, r)) {
            var s = client.world.getBlockState(pos);
            if (s.getBlock() instanceof NoteBlock && client.world.getBlockState(pos.up()).isAir() && Act.inReach(Vec3d.ofCenter(pos)))
                free.add(pos.toImmutable());
        }
        for (String k : needed) {
            String inst = k.substring(0, k.indexOf(':'));
            var match = free.stream().filter(p -> inst.isEmpty()
                    || client.world.getBlockState(p).get(NoteBlock.INSTRUMENT).asString().equals(inst)).findFirst();
            if (match.isEmpty()) { Act.tell("mc.ui.notebot_blocks", needed.size(), free.size()); notes.clear(); assigned.clear(); return false; }
            assigned.put(k, match.get());
            free.remove(match.get());
        }
        return true;
    }

    public void onDisable() { notes.clear(); reset(); }
}
