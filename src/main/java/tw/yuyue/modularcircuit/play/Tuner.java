package tw.yuyue.modularcircuit.play;

import java.util.*;
import net.minecraft.block.NoteBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import tw.yuyue.modularcircuit.mixin.InteractionAccessor;
import tw.yuyue.modularcircuit.play.note.Assign;
import tw.yuyue.modularcircuit.play.note.Voice;
import tw.yuyue.modularcircuit.sequence.ActionReceipt;

/**
 * Note block work shared by Notebot and the keyboard screen (2.1, moved out of Notebot): finds the note blocks in
 * reach, assigns them to the notes needed (Assign), tunes them, and strikes them.
 * Both steps send packets directly instead of clicking through the interaction manager, so the camera, the hand
 * and the player's own break progress stay untouched and the same block can sound again and again, or in a chord:
 *  - Tune: PlayerInteractBlockC2SPacket on a block face. The server cycles the note once per accepted packet
 *    (ServerPlayNetworkHandler.onPlayerInteractBlock -> ServerPlayerInteractionManager.interactBlock ->
 *    NoteBlock.onUse). The clicks are sent in bursts and the result is checked once the server acknowledged them,
 *    so a click the server refused is sent again.
 *  - Play: PlayerActionC2SPacket START_DESTROY_BLOCK, then ABORT_DESTROY_BLOCK in the same tick. A survival start
 *    that does not finish the block calls NoteBlock.onBlockBreakStart, which plays the note, and the abort
 *    clears the mining state again (ServerPlayerInteractionManager.processBlockBreakingAction).
 * The server checks reach (eye to block centre, 6 blocks) in both handlers; the work stays inside the client's own
 * reach (Act.reach, which the Reach feature may raise to 6).
 * Tuning works in survival and creative; strikes only sound in survival (see silent()), adventure and spectator
 * ignore both (see blocked()).
 * Depends on: Act, Pace (tuning bursts), ActionReceipt (acknowledged clicks), mixin InteractionAccessor, Assign.
 * Client thread only.
 */
final class Tuner {
    enum State { IDLE, TUNING, READY, FAILED }
    enum Strike { PLAYED, SKIPPED, TOOL }

    /** Most tune clicks sent in one client tick. */
    private static final int BURST = 25;
    /** Longest wait for the server to acknowledge tune clicks before the notes are read again, in milliseconds. */
    private static final long ACK_TIMEOUT_MS = 5000;

    private Map<Assign.Key, Integer> uses = Map.of();
    private final Map<Assign.Key, BlockPos> assigned = new LinkedHashMap<>();
    /** Tune clicks still to send per block; empty once all are sent (or before the notes are read). */
    private final Map<BlockPos, Integer> todo = new LinkedHashMap<>();
    private final Pace pace = new Pace();
    /** The world the assignment belongs to; another world (dimension change, relog) assigns again. */
    private ClientWorld world;
    /** Last sequence of the tune clicks sent, and when; -1 when none is waiting for an acknowledgement. */
    private int awaitedSequence = -1;
    private long awaitedAt;
    private State state = State.IDLE;
    private Assign.Result result;

    /** Starts over for these notes (how often each is used decides who keeps a block when they run short). */
    void begin(Map<Assign.Key, Integer> uses) {
        this.uses = Map.copyOf(uses);
        clear();
        state = uses.isEmpty() ? State.FAILED : State.TUNING;
    }

    void reset() { uses = Map.of(); clear(); state = State.IDLE; }

    private void clear() {
        assigned.clear(); todo.clear(); pace.reset();
        awaitedSequence = -1; world = null; result = null;
    }

    State state() { return state; }
    Map<Assign.Key, BlockPos> assigned() { return assigned; }

    /**
     * One client tick: assigns on the first call, then sends due tune clicks, and reads the notes again after the
     * server acknowledged the last burst. READY when every assigned block is on its note; FAILED when no block
     * could be assigned. A world change or a vanished block assigns again.
     */
    State tick(MinecraftClient client, int delayMs) {
        if (state != State.TUNING && state != State.READY) return state;
        if (client.world != world) {
            assigned.clear(); todo.clear(); awaitedSequence = -1;
            world = client.world;
            state = State.TUNING;
        }
        if (state == State.READY) return state;
        if (assigned.isEmpty() && !assign(client)) return state = State.FAILED;
        var receipt = (ActionReceipt) client.world;
        if (awaitedSequence >= 0) {
            // The server sends the block updates of a click before it acknowledges its sequence in the same tick.
            if (receipt.modularCircuit$acknowledged() < awaitedSequence && System.currentTimeMillis() - awaitedAt < ACK_TIMEOUT_MS) return state;
            awaitedSequence = -1;
        }
        if (todo.isEmpty()) {
            for (var e : assigned.entrySet()) {
                var pos = e.getValue();
                var s = client.world.getBlockState(pos);
                if (!(s.getBlock() instanceof NoteBlock)) { assigned.clear(); return state; }
                int clicks = Assign.clicks(s.get(NoteBlock.NOTE), e.getKey().note());
                if (clicks > 0) todo.merge(pos, clicks, Integer::sum);
            }
            if (todo.isEmpty()) return state = State.READY;
        }
        var player = client.player;
        // ServerPlayerInteractionManager.interactBlock skips the block's own use while sneaking with anything in hand.
        if (player.isSneaking() && (!player.getMainHandStack().isEmpty() || !player.getOffHandStack().isEmpty())) return state;
        ((InteractionAccessor) client.interactionManager).modularCircuit$syncSlot();
        int burst = pace.due(delayMs, BURST);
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
        return state;
    }

    /** Assigns blocks with Assign and reports in chat which voices ran short; false when nothing could be assigned. */
    private boolean assign(MinecraftClient client) {
        var positions = new ArrayList<BlockPos>();
        var blocks = new ArrayList<Assign.Block>();
        scan(client, positions, blocks);
        result = Assign.assign(uses, blocks);
        for (var e : result.blocks().entrySet()) assigned.put(e.getKey(), positions.get(e.getValue()));
        if (!result.missing().isEmpty()) {
            for (var s : result.shortages()) chat("mc.ui.notebot_short", voiceName(s.voice()), s.have(), s.need(), baseHint(s.voice()));
            chat("mc.ui.notebot_short_total", result.missing().size(), uses.size());
            chat("mc.ui.notebot_short_hint");
        }
        return !assigned.isEmpty();
    }

    /**
     * Note blocks that can sound, nearest to the eye first: a base-block instrument (mob heads are not tunable)
     * with air above (NoteBlock.playNote stays silent otherwise), within the client's reach.
     */
    static void scan(MinecraftClient client, List<BlockPos> positions, List<Assign.Block> blocks) {
        scan(client.world, client.player.getEyePos(), Act.reach(), positions, blocks);
    }

    /**
     * The same around any eye position (2.1, for a stage planned where the player will stand): blocks whose centre
     * lies within reach of eye. The box around the eye is one block taller below, so blocks at the feet count too.
     */
    static void scan(ClientWorld world, Vec3d eye, double reach, List<BlockPos> positions, List<Assign.Block> blocks) {
        int r = (int) Math.ceil(reach);
        double r2 = reach * reach;
        var found = new ArrayList<BlockPos>();
        for (var pos : BlockPos.iterateOutwards(BlockPos.ofFloored(eye), r, r + 1, r)) {
            var s = world.getBlockState(pos);
            if (!(s.getBlock() instanceof NoteBlock) || Voice.byId(s.get(NoteBlock.INSTRUMENT).asString()) == null) continue;
            if (!world.getBlockState(pos.up()).isAir() || eye.squaredDistanceTo(Vec3d.ofCenter(pos)) > r2) continue;
            found.add(pos.toImmutable());
        }
        found.sort(Comparator.comparingDouble(p -> eye.squaredDistanceTo(Vec3d.ofCenter(p))));
        for (var pos : found) {
            var s = world.getBlockState(pos);
            positions.add(pos);
            blocks.add(new Assign.Block(Voice.byId(s.get(NoteBlock.INSTRUMENT).asString()), s.get(NoteBlock.NOTE)));
        }
    }

    /**
     * The message key that says why note blocks can be neither tuned nor played now, or null: adventure and spectator
     * ignore both clicks (ServerPlayerInteractionManager.processBlockBreakingAction and interactBlock).
     */
    static String blocked(MinecraftClient client) {
        return client.interactionManager.getCurrentGameMode().isBlockBreakingRestricted() ? "mc.ui.notebot_restricted" : null;
    }

    /**
     * The message key that says why tuned blocks cannot sound now, or null. Creative tunes like survival, but its
     * START skips onBlockBreakStart, where a note block plays (processBlockBreakingAction goes straight to
     * finishMining): with a sword canMine refuses the break, so nothing happens at all, and with anything else the
     * block is destroyed. Strikes are therefore never sent in creative.
     */
    static String silent(MinecraftClient client) {
        return client.interactionManager.getCurrentGameMode().isCreative() ? "mc.ui.notebot_creative" : null;
    }

    /** True while the player mines by hand: a START or ABORT for another block would cancel it. */
    static boolean busy(MinecraftClient client) {
        return ((InteractionAccessor) client.interactionManager).modularCircuit$breaking();
    }

    /**
     * Plays one note: START then ABORT on the block, each with its own sequence number as the vanilla client sends
     * them (ClientPlayerInteractionManager.sendSequencedPacket).
     * Boundaries: a block that is gone, out of reach or silent is SKIPPED; a tool that would break the block in one
     * hit (the server decides "insta mine" with ServerPlayerInteractionManager's own calcBlockBreakingDelta, and
     * deletes the block) gives TOOL and sends nothing. The held slot is synced first, because the server judges
     * the tool by the slot it knows.
     */
    static Strike strike(MinecraftClient client, BlockPos pos) {
        var player = client.player;
        var state = client.world.getBlockState(pos);
        if (!(state.getBlock() instanceof NoteBlock) || !Act.inReach(Vec3d.ofCenter(pos))) return Strike.SKIPPED;
        // NoteBlock.playNote stays silent for a base-block instrument with a block on top.
        if (!state.get(NoteBlock.INSTRUMENT).isNotBaseBlock() && !client.world.getBlockState(pos.up()).isAir()) return Strike.SKIPPED;
        // calcBlockBreakingDelta divides by 5 in the air; the server may still see the player on the ground.
        float delta = state.calcBlockBreakingDelta(player, client.world, pos) * (player.isOnGround() ? 1 : 5);
        if (delta >= 1) return Strike.TOOL;
        var im = (InteractionAccessor) client.interactionManager;
        im.modularCircuit$syncSlot();
        Direction face = Act.face(pos);
        im.modularCircuit$sendSequenced(client.world, seq -> new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.START_DESTROY_BLOCK, pos, face, seq));
        im.modularCircuit$sendSequenced(client.world, seq -> new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.ABORT_DESTROY_BLOCK, pos, face, seq));
        return Strike.PLAYED;
    }

    /**
     * One right click on a block face. The hit point lies on the face, well inside the server's 1.0000001 limit
     * around the block centre. A skull-like item on the top face would be placed instead of tuning
     * (NoteBlock.onUse passes), so a side face is used for it.
     */
    private static void click(MinecraftClient client, BlockPos pos) {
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

    /** A voice's translated name; "any note block" for null. */
    static Text voiceName(Voice voice) {
        return Text.translatable("mc.ui.notebot_voice." + (voice == null ? "any" : voice.id()));
    }

    /** Which blocks under a note block give the voice (2.1), such as "wood" for bass; "any block" for null. */
    static Text baseHint(Voice voice) {
        return Text.translatable("mc.ui.notebot_base." + (voice == null ? "any" : voice.id()));
    }

    /** A line in chat (not the action bar), for reports with several lines. */
    static void chat(String key, Object... args) {
        var player = MinecraftClient.getInstance().player;
        if (player != null) player.sendMessage(Text.translatable(key, args), false);
    }
}
