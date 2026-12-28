package tw.yuyue.modularcircuit.editor;

import java.util.*;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.entity.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.nbt.*;
import net.minecraft.network.packet.c2s.play.QueryBlockNbtC2SPacket;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Property;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import org.jetbrains.annotations.Nullable;
import tw.yuyue.modularcircuit.analysis.BlockDataPlan;
import tw.yuyue.modularcircuit.calculator.ContainerCalculator;
import tw.yuyue.modularcircuit.play.LocalServer;

/**
 * The block data editor's state, apart from any screen: the block it shows, what the client world and the server
 * say about it, the player's unsent edits, and an apply in progress.
 *
 * Reading (anyone, user decision; only applying needs permission): the state comes from the client world, every
 * tick; the block entity tag from the best source there is (Source). With permission level 2 it is the server's,
 * through QueryBlockNbtC2SPacket as F3+I does, with this class's own transaction ids (answers are taken in
 * ContainerNetMixin, so vanilla's single-callback DataQueryHandler never sees them). The server answers only a
 * player with permission level 2 and has no distance check; it reads the block entity with chunk loading allowed,
 * so a block is only asked for while the client has its chunk, which the server keeps loaded for this player.
 * Without it: the integrated server's tag in singleplayer and on the LAN host (read on the server thread, no
 * packets), or else the part every player is sent, which is all a vanilla server shows (containers stay empty).
 *
 * Edits need permission level 2: without it every edit method does nothing, so the panel is read only. They are
 * kept as what the player touched (the block, single properties, whole top-level tag keys); everything
 * untouched keeps following the live block, so a repeater's powered or a hopper's contents never get written back
 * by accident. Applying sends only vanilla commands a player with that permission could type (setblock, data),
 * paced one per tick, then reads the block again: once to send what setblock could not carry, and once to tell
 * the player what the game kept, recomputed or refused. Commands are not atomic; the first data this session read
 * for a block is kept, so "Restore" can put it back.
 *
 * Risk: an op is exempt from the server's command spam kick (ServerPlayNetworkHandler.checkForSpam), which a
 * player needs to be for permission level 2 on a vanilla server; one command per tick would exceed it otherwise.
 * Depends on: BlockDataPlan, ContainerCalculator.itemsFor, BlockArgumentParser (state strings), play.LocalServer
 * (the integrated server). Used by:
 * BlockDataEditor (ticks it), BlockDataPanel (reads and edits), ContainerNetMixin (answers). Client thread only.
 */
public final class BlockDataSession {
    /** Where the shown block comes from. */
    public enum Mode { CROSSHAIR, COORDINATES }

    /**
     * Where the block entity tag comes from. SERVER: permission level 2, the server's whole tag, and the only one
     * that can apply. LOCAL: singleplayer or the LAN host without it, the integrated server's whole tag, read only.
     * CLIENT: another server without it, only what the server sends every player who sees the block (vanilla's
     * toInitialChunkDataNbt: signs, banners, heads, spawners, beacons, campfires, decorated pots, end gateways and a
     * few more), read only; containers and most other blocks send nothing.
     */
    enum Source { SERVER, LOCAL, CLIENT }

    /** What became of the last block entity query for the shown block. */
    enum Load { NONE, WAITING, READY, NO_ANSWER }

    private enum Phase { SEND, CONVERGE, VERIFY, SETTLE }

    /** The block before the first apply of this session, for Restore. */
    private record Original(BlockState state, @Nullable NbtCompound nbt) {}

    /** A container the signal helper can fill: the slots the comparator reads, and the ones this block holds. */
    record Container(int slots, int room) {}

    private static final int ID_FIRST = 0x40000000, ID_LAST = 0x4FFFFFFF;
    private static final long TIMEOUT_MS = 4000, REFRESH_MS = 1000, RETRY_MS = 2000, SETTLE_MIN_MS = 100, SETTLE_MAX_MS = 1000;

    static final BlockDataSession INSTANCE = new BlockDataSession();

    private BlockDataSession() {}

    // ---- target ---------------------------------------------------------------------------------------------
    Mode mode = Mode.CROSSHAIR;
    /** Typed coordinates in COORDINATES mode; null while they do not parse. */
    @Nullable BlockPos coords;
    /** Set while the cursor screen is open: the crosshair target stays put while the player walks. */
    boolean screenOpen;
    private @Nullable ClientWorld world;
    @Nullable BlockPos pos;
    /** The live state; null while the client does not have the chunk. */
    @Nullable BlockState state;
    /** The last block entity tag the server sent; null when there is none or it is not known yet. */
    @Nullable NbtCompound nbt;
    Load load = Load.NONE;
    boolean permitted;
    /** Chosen every tick from the permission and the integrated server; a change reads the tag again. */
    Source source = Source.CLIENT;
    private int settle, nextId = ID_FIRST, loadId;
    private long loadAt, nbtAt, retryAt;
    private final Map<BlockPos, Original> originals = new HashMap<>();

    // ---- edits ------------------------------------------------------------------------------------------------
    /** Another block chosen by the player, or null. */
    private @Nullable Block block;
    private final Map<String, String> props = new LinkedHashMap<>();
    private final Map<String, NbtElement> set = new LinkedHashMap<>();
    private final Set<String> removed = new LinkedHashSet<>();

    // ---- apply ------------------------------------------------------------------------------------------------
    private final class Apply {
        final BlockPos at;
        final BlockState state;
        final @Nullable NbtCompound nbt;
        final boolean exact, restoring;
        boolean converge;
        final ArrayDeque<String> queue = new ArrayDeque<>();
        Phase phase = Phase.SEND;
        int queryId, sent;
        long queryAt, answeredAt;
        @Nullable NbtCompound actual;

        Apply(BlockPos at, BlockState state, @Nullable NbtCompound nbt, boolean exact, boolean converge, boolean restoring, List<String> first) {
            this.at = at; this.state = state; this.nbt = nbt; this.exact = exact; this.converge = converge; this.restoring = restoring;
            queue.addAll(first);
        }
    }
    private @Nullable Apply apply;

    /** Bumped on every change a view shows: target, state, tag, edits, apply progress, the note. */
    int version;
    /** The last result or problem, for the panel's status line; null when there is nothing to say. */
    @Nullable Text note;
    boolean noteBad;

    // ---- lifecycle --------------------------------------------------------------------------------------------

    /** Switched off, paused or another world: forgets the target, the edits, an apply in flight and the originals. */
    void reset() {
        world = null;
        retarget(null);
        originals.clear();
        coords = null;
        version++;
    }

    /** Every client tick while the editor is on. */
    void tick(MinecraftClient client, int reach) {
        var player = client.player;
        var w = client.world;
        if (player == null || w == null) return;
        if (w != world) { reset(); world = w; }
        boolean allowed = player.hasPermissionLevel(2);
        if (allowed != permitted) { permitted = allowed; version++; }
        Source from = allowed ? Source.SERVER : LocalServer.integrated() != null ? Source.LOCAL : Source.CLIENT;
        if (from != source) {
            // Another source knows more (or less) of the tag: it is read again from there.
            source = from;
            nbt = null;
            load = Load.NONE;
            loadId = 0;
            retryAt = 0;
            version++;
        }
        long now = Util.getMeasuringTimeMs();
        BlockPos want = apply != null ? pos : mode == Mode.COORDINATES ? coords : pinned() ? pos : pick(client, reach);
        if (!Objects.equals(want, pos)) retarget(want);
        if (pos == null) return;
        // Only chunks the client holds: their state is known, and the server keeps them loaded for this player.
        BlockState live = w.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4) && !w.isOutOfHeightLimit(pos) ? w.getBlockState(pos) : null;
        if (live != state) {
            state = live;
            if (live == null || !live.hasBlockEntity()) { nbt = null; load = Load.NONE; }
            version++;
        }
        settle++;
        if (apply != null) { step(apply, player, now); return; }
        if (state == null || !state.hasBlockEntity()) return;
        if (loadId != 0 && now - loadAt > TIMEOUT_MS) {
            loadId = 0;
            load = Load.NO_ANSWER;
            retryAt = now + RETRY_MS;
            version++;
        }
        // Two ticks on one block before asking, so sweeping the view over blocks sends no burst of queries.
        if (loadId == 0 && settle >= 2 && now >= retryAt && (nbt == null || now - nbtAt >= REFRESH_MS)) {
            if (source == Source.CLIENT) { got(sent(w, pos), now); return; }
            loadId = source == Source.SERVER ? query(player, pos) : local(w, pos);
            loadAt = now;
            if (nbt == null) { load = Load.WAITING; version++; }
        }
    }

    /**
     * The crosshair target keeps still while the cursor screen is open on a block, edits wait or an apply runs.
     * An editor switched on with the screen already open has no block yet, so it still picks one.
     */
    boolean pinned() { return screenOpen && pos != null || dirty() || apply != null; }

    /** The block under the crosshair within reach, from the camera (so a free camera picks what it looks at). */
    private static @Nullable BlockPos pick(MinecraftClient client, int reach) {
        var camera = client.getCameraEntity();
        if (camera == null) return null;
        HitResult hit = camera.raycast(reach, 1f, false);
        return hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK ? b.getBlockPos().toImmutable() : null;
    }

    private void retarget(@Nullable BlockPos to) {
        pos = to;
        state = null;
        nbt = null;
        load = Load.NONE;
        loadId = 0;
        settle = 0;
        retryAt = 0;
        apply = null;
        discardEdits();
        note = null;
        version++;
    }

    private int nextId() {
        int id = nextId++;
        if (nextId > ID_LAST) nextId = ID_FIRST;
        return id;
    }

    private int query(ClientPlayerEntity player, BlockPos at) {
        int id = nextId();
        player.networkHandler.sendPacket(new QueryBlockNbtC2SPacket(id, at));
        return id;
    }

    /**
     * Source.LOCAL: the integrated server's block entity, read on the server thread from a chunk it already holds
     * (none is loaded for this), and handed back on the client thread as a query answer would be. A failed read
     * answers "no tag" and is tried again on the next refresh.
     */
    private int local(ClientWorld w, BlockPos at) {
        int id = nextId();
        var server = LocalServer.integrated();
        if (server == null) return id;
        var dimension = w.getRegistryKey();
        var client = MinecraftClient.getInstance();
        server.execute(() -> {
            NbtCompound read = null;
            try {
                var world = server.getWorld(dimension);
                var chunk = world == null ? null : world.getChunkManager().getWorldChunk(at.getX() >> 4, at.getZ() >> 4);
                var be = chunk == null ? null : chunk.getBlockEntity(at);
                if (be != null) read = be.createNbt();
            } catch (RuntimeException e) {
                read = null;
            }
            var done = read;
            client.execute(() -> answered(id, done));
        });
        return id;
    }

    /**
     * Source.CLIENT: the part of the tag the server sent with the chunk or in a block entity update, written again
     * from the client's copy. An empty tag means the server sends nothing for this block.
     */
    private static @Nullable NbtCompound sent(ClientWorld w, BlockPos at) {
        try {
            var be = w.getBlockEntity(at);
            return be == null ? null : be.toInitialChunkDataNbt();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** ContainerNetMixin, client thread: takes the answer to one of this session's queries; false for other ids. */
    public static boolean answer(int transactionId, @Nullable NbtCompound tag) {
        return INSTANCE.answered(transactionId, tag);
    }

    private boolean answered(int id, @Nullable NbtCompound tag) {
        if (id < ID_FIRST || id > ID_LAST) return false;
        long now = Util.getMeasuringTimeMs();
        if (id == loadId) {
            loadId = 0;
            got(tag, now);
            return true;
        }
        var a = apply;
        if (a != null && id == a.queryId && (a.phase == Phase.CONVERGE || a.phase == Phase.VERIFY)) {
            NbtCompound read = tag == null ? null : strip(tag);
            if (a.phase == Phase.CONVERGE && read != null && a.nbt != null) {
                // What setblock could not carry, or the new block entity did not take from it.
                var plan = BlockDataPlan.data(BlockDataPlan.at(a.at.getX(), a.at.getY(), a.at.getZ()), BlockDataPlan.diff(read, a.nbt, a.exact));
                a.converge = false;
                if (plan.ok() && !plan.commands().isEmpty()) {
                    a.queue.addAll(plan.commands());
                    a.phase = Phase.SEND;
                    version++;
                    return true;
                }
            }
            a.actual = read;
            a.answeredAt = now;
            a.phase = Phase.SETTLE;
            version++;
            return true;
        }
        return true; // an old id of ours: an answer for a target already left
    }

    /** The server's tag without the identifying keys, as F3+I copies it (vanilla createNbt has none of them). */
    /** A read of the shown block's tag from any source: shown as the live tag, edits that now match it dropped. */
    private void got(@Nullable NbtCompound tag, long now) {
        NbtCompound read = tag == null ? null : strip(tag);
        if (!Objects.equals(read, nbt) || load != Load.READY) version++;
        nbt = read;
        nbtAt = now;
        load = read == null ? Load.NONE : Load.READY;
        dropUnchanged();
    }

    private static NbtCompound strip(NbtCompound tag) {
        var out = tag.copy();
        for (String k : new String[] {"x", "y", "z", "id"}) out.remove(k);
        return out;
    }

    // ---- edits ------------------------------------------------------------------------------------------------

    boolean dirty() { return block != null || !props.isEmpty() || !set.isEmpty() || !removed.isEmpty(); }

    int changes() { return (block != null ? 1 : 0) + props.size() + set.size() + removed.size(); }

    boolean applying() { return apply != null; }

    /** "sent / total" while commands go out, for the status line; null when idle. */
    @Nullable String progress() {
        var a = apply;
        return a == null ? null : a.sent + " / " + (a.sent + a.queue.size());
    }

    boolean touchedBlock() { return block != null; }
    boolean touchedProp(String name) { return props.containsKey(name); }
    boolean touchedKey(String key) { return set.containsKey(key) || removed.contains(key); }

    void discardEdits() {
        block = null;
        props.clear();
        set.clear();
        removed.clear();
        version++;
    }

    /** The state as it would be with the edits; null without a target. */
    @Nullable BlockState effectiveState() {
        if (state == null) return null;
        BlockState s = state;
        if (block != null && block != s.getBlock()) s = carry(s, block.getDefaultState());
        for (var e : props.entrySet()) {
            var p = s.getBlock().getStateManager().getProperty(e.getKey());
            if (p != null) s = with(s, p, e.getValue());
        }
        return s;
    }

    private int effectiveVersion = -1;
    private @Nullable NbtCompound effective;

    /**
     * The tag as it would be with the edits; null when the edited block has no block entity. Read only: the copy
     * is kept until the next change (every row of the panel reads it every frame).
     */
    @Nullable NbtCompound effectiveNbt() {
        if (effectiveVersion == version) return effective;
        var s = effectiveState();
        NbtCompound out = null;
        if (s != null && s.hasBlockEntity()) {
            out = nbt == null ? new NbtCompound() : nbt.copy();
            for (String k : removed) out.remove(k);
            for (var e : set.entrySet()) out.put(e.getKey(), e.getValue().copy());
        }
        effective = out;
        effectiveVersion = version;
        return out;
    }

    /** Whether the tag can be edited: the edited block has a block entity and the server's tag is known. */
    boolean tagReady() {
        var s = effectiveState();
        return s != null && s.hasBlockEntity() && state.hasBlockEntity() && nbt != null;
    }

    void setBlock(Block b) {
        if (!permitted || state == null) return;
        block = b == state.getBlock() ? null : b;
        // Touched values the new block does not have, or takes another way, are dropped rather than kept hidden.
        var s = effectiveState();
        props.keySet().removeIf(name -> s == null || s.getBlock().getStateManager().getProperty(name) == null);
        version++;
    }

    void setProp(String name, String value) {
        if (!permitted || state == null) return;
        props.remove(name);
        var base = effectiveState();
        var p = base == null ? null : base.getBlock().getStateManager().getProperty(name);
        if (p == null) return;
        // Back at what the untouched block shows: no longer an edit.
        if (!name(base, p).equals(value)) props.put(name, value);
        version++;
    }

    /** Sets the tag value at path (keys and list indices from the top-level key down). */
    void setValue(List<Object> path, NbtElement value) {
        if (!permitted || path.isEmpty() || !(path.get(0) instanceof String top)) return;
        if (path.size() == 1) {
            set.put(top, value.copy());
            removed.remove(top);
        } else {
            var parent = container(path);
            Object last = path.get(path.size() - 1);
            if (parent instanceof NbtCompound c && last instanceof String k) c.put(k, value.copy());
            else if (parent instanceof NbtList l && last instanceof Integer i && i >= 0 && i < l.size()) {
                if (!l.setElement(i, value.copy())) return;
            } else return;
        }
        untouch(top);
        version++;
    }

    void remove(List<Object> path) {
        if (!permitted || path.isEmpty() || !(path.get(0) instanceof String top)) return;
        if (path.size() == 1) {
            set.remove(top);
            if (nbt != null && nbt.contains(top)) removed.add(top);
        } else {
            var parent = container(path);
            Object last = path.get(path.size() - 1);
            if (parent instanceof NbtCompound c && last instanceof String k) c.remove(k);
            else if (parent instanceof NbtList l && last instanceof Integer i && i >= 0 && i < l.size()) l.remove((int) i);
            else return;
        }
        untouch(top);
        version++;
    }

    /** Appends a copy of a list's last element, the only kind of element the list is sure to take. */
    void grow(List<Object> path) {
        if (!permitted || path.isEmpty() || !(path.get(0) instanceof String top)) return;
        NbtElement list = path.size() == 1 ? editable(top) : child(container(path), path.get(path.size() - 1));
        if (!(list instanceof NbtList l) || l.isEmpty()) return;
        l.add(l.get(l.size() - 1).copy());
        untouch(top);
        version++;
    }

    /** Replaces every edit with what turns the live block into `to` (the raw text, Restore). */
    void replace(BlockState to, @Nullable NbtCompound toNbt) {
        if (!permitted || state == null) return;
        block = null;
        props.clear();
        set.clear();
        removed.clear();
        if (to.getBlock() != state.getBlock()) block = to.getBlock();
        var base = effectiveState();
        for (Property<?> p : to.getProperties()) if (base != null && base.contains(p) && !name(base, p).equals(name(to, p))) props.put(p.getName(), name(to, p));
        if (toNbt != null && to.hasBlockEntity()) {
            var from = nbt == null ? new NbtCompound() : nbt;
            for (String k : from.getKeys()) if (!toNbt.contains(k)) removed.add(k);
            for (String k : toNbt.getKeys()) if (!Objects.equals(from.get(k), toNbt.get(k))) set.put(k, toNbt.get(k).copy());
        }
        version++;
    }

    /** The tag value at path in the edited tag, or null. */
    @Nullable NbtElement value(List<Object> path) {
        NbtElement e = effectiveNbt();
        for (Object step : path) e = child(e, step);
        return e;
    }

    /** The top-level key copied into the edits on its first change, so nested edits change the copy. */
    private @Nullable NbtElement editable(String top) {
        if (!set.containsKey(top)) {
            NbtElement live = nbt == null ? null : nbt.get(top);
            if (live == null) return null;
            set.put(top, live.copy());
            removed.remove(top);
        }
        return set.get(top);
    }

    /** The compound or list holding the last step of path, inside the edits. */
    private @Nullable NbtElement container(List<Object> path) {
        NbtElement e = editable((String) path.get(0));
        for (int i = 1; i < path.size() - 1 && e != null; i++) e = child(e, path.get(i));
        return e;
    }

    private static @Nullable NbtElement child(@Nullable NbtElement e, Object step) {
        if (e instanceof NbtCompound c && step instanceof String k) return c.get(k);
        if (e instanceof NbtList l && step instanceof Integer i && i >= 0 && i < l.size()) return l.get(i);
        return null;
    }

    /** A top-level key whose edited value equals the live one is no longer an edit. */
    private void untouch(String top) {
        if (nbt != null && set.containsKey(top) && Objects.equals(nbt.get(top), set.get(top))) set.remove(top);
    }

    /** After a fresh read: edits that now equal the live block (the player or the game made the same change) go. */
    private void dropUnchanged() {
        if (nbt == null) return;
        set.keySet().removeIf(k -> Objects.equals(nbt.get(k), set.get(k)));
        removed.removeIf(k -> !nbt.contains(k));
    }

    // ---- apply ------------------------------------------------------------------------------------------------

    /** Whether Apply can start now; the panel greys its button otherwise. */
    boolean canApply() {
        return apply == null && permitted && state != null && dirty() && (!state.hasBlockEntity() || nbt != null);
    }

    /** Sends the edits; see the class note. Nothing is sent when any value is too long for the chat line. */
    void applyEdits() { start(false); }

    private void start(boolean restoring) {
        if (!canApply() || pos == null) return;
        BlockState want = effectiveState();
        NbtCompound wantNbt = effectiveNbt();
        boolean changedBlock = want.getBlock() != state.getBlock(), changedState = want != state;
        String at = BlockDataPlan.at(pos.getX(), pos.getY(), pos.getZ());
        var first = new ArrayList<String>();
        if (changedState) {
            String place = BlockDataPlan.place(at, BlockArgumentParser.stringifyBlockState(want), wantNbt);
            if (place.length() > BlockDataPlan.LIMIT) { say(true, "too_long", "state"); return; }
            first.add(place);
            // Everything setblock leaves out goes by data commands afterwards: they must all fit too.
            if (wantNbt != null) {
                var check = BlockDataPlan.data(at, BlockDataPlan.diff(new NbtCompound(), wantNbt, false));
                if (!check.ok()) { say(true, "too_long", String.join(", ", check.tooLong())); return; }
            }
        } else if (wantNbt != null && nbt != null) {
            var plan = BlockDataPlan.data(at, BlockDataPlan.diff(nbt, wantNbt, true));
            if (!plan.ok()) { say(true, "too_long", String.join(", ", plan.tooLong())); return; }
            first.addAll(plan.commands());
        }
        if (first.isEmpty()) { discardEdits(); say(false, "nothing"); return; }
        if (!restoring) originals.putIfAbsent(pos, new Original(state, nbt == null ? null : nbt.copy()));
        apply = new Apply(pos, want, wantNbt, !changedBlock, changedState && wantNbt != null, restoring, first);
        note = null;
        version++;
    }

    /** One command per tick, then a query as a fence: the server answers it after running every command before it. */
    private void step(Apply a, ClientPlayerEntity player, long now) {
        switch (a.phase) {
            case SEND -> {
                String command = a.queue.poll();
                if (command != null) {
                    player.networkHandler.sendChatCommand(command);
                    a.sent++;
                    version++;
                    return;
                }
                a.queryId = query(player, a.at);
                a.queryAt = now;
                a.phase = a.converge ? Phase.CONVERGE : Phase.VERIFY;
            }
            case CONVERGE, VERIFY -> {
                if (now - a.queryAt > TIMEOUT_MS) finish(a, true);
            }
            // The answer comes before the block update packets of the same server tick: wait for the state a little.
            case SETTLE -> {
                long waited = now - a.answeredAt;
                if (waited >= SETTLE_MAX_MS || waited >= SETTLE_MIN_MS && a.state.equals(state)) finish(a, false);
            }
        }
    }

    /** Ends an apply: the edits go, the live data takes the answer, and the note says what did not stick. */
    private void finish(Apply a, boolean timedOut) {
        apply = null;
        discardEdits();
        if (a.actual != null) { nbt = a.actual; nbtAt = Util.getMeasuringTimeMs(); load = Load.READY; }
        if (timedOut) { say(true, "timeout", a.sent); return; }
        var left = new ArrayList<String>();
        if (state == null || state.getBlock() != a.state.getBlock()) left.add(state == null ? "?" : Registries.BLOCK.getId(state.getBlock()).toString());
        else for (Property<?> p : a.state.getProperties()) if (!name(state, p).equals(name(a.state, p))) left.add(p.getName() + "=" + name(state, p));
        if (a.nbt != null && a.actual != null) for (var c : BlockDataPlan.diff(a.actual, a.nbt, a.exact)) left.add(c.path());
        if (left.isEmpty()) {
            if (a.restoring) originals.remove(a.at);
            say(false, "applied", a.sent);
        } else say(true, "kept", a.sent, String.join(", ", left.subList(0, Math.min(6, left.size()))) + (left.size() > 6 ? ", ..." : ""));
    }

    /** Whether Restore has something to put back for the shown block. */
    boolean canRestore() { return pos != null && originals.containsKey(pos) && apply == null && !dirty() && permitted && state != null; }

    /** Puts back the block as this session first read it, before its first apply. */
    void restore() {
        if (!canRestore()) return;
        var o = originals.get(pos);
        replace(o.state(), o.nbt());
        if (!dirty()) { originals.remove(pos); say(false, "nothing"); return; }
        start(true);
    }

    /** The whole edited block as one setblock command with a slash, as F3+I copies it; null without a target. */
    @Nullable String command() {
        var s = effectiveState();
        if (s == null || pos == null) return null;
        return BlockDataPlan.full(BlockDataPlan.at(pos.getX(), pos.getY(), pos.getZ()), BlockArgumentParser.stringifyBlockState(s), effectiveNbt());
    }

    void say(boolean bad, String key, Object... args) {
        note = Text.translatable("mc.ui.block_data." + key, args);
        noteBad = bad;
        version++;
    }

    // ---- container signal -------------------------------------------------------------------------------------

    /**
     * The shown block as a container the comparator reads by the vanilla fill formula: chests, barrels, shulker
     * boxes, hoppers, dispensers, droppers, furnaces and brewing stands. Not the crafter (it counts filled slots),
     * pots, jukeboxes, lecterns or chiseled bookshelves. A double chest reads both halves; only this half is filled.
     */
    @Nullable Container container() {
        if (world == null || pos == null || state == null || block != null || !tagReady()) return null;
        BlockEntity be = world.getBlockEntity(pos);
        if (be instanceof CrafterBlockEntity || !(be instanceof LootableContainerBlockEntity
                || be instanceof AbstractFurnaceBlockEntity || be instanceof BrewingStandBlockEntity)) return null;
        int room = ((Inventory) be).size(), slots = room;
        if (state.getBlock() instanceof ChestBlock chest) {
            Inventory whole = ChestBlock.getInventory(chest, state, world, pos, true);
            if (whole != null) slots = whole.size();
        }
        return new Container(slots, room);
    }

    /** The comparator level of the edited Items of this block alone (the other half of a double chest counts as empty). */
    int level(Container c) {
        var tag = effectiveNbt();
        if (tag == null) return 0;
        int units = 0;
        for (NbtElement e : tag.getList("Items", NbtElement.COMPOUND_TYPE)) {
            var stack = (NbtCompound) e;
            int max = item(stack.getString("id")).getMaxCount();
            units += stack.getByte("Count") * (64 / Math.max(1, max));
        }
        return ContainerCalculator.levelOf(c.slots(), units);
    }

    /** Replaces the Items with the fewest filler items that give `target`; false (and a note) when impossible. */
    boolean fill(int target, String itemId) {
        var c = container();
        if (!permitted || c == null) return false;
        Item item = item(itemId);
        if (item == Items.AIR) { say(true, "signal_bad_item", itemId); return false; }
        int max = item.getMaxCount(), n = ContainerCalculator.itemsFor(c.slots(), target, max, c.room());
        if (n < 0) { say(true, "signal_unreachable", target, item.getName()); return false; }
        setValue(List.of("Items"), BlockDataPlan.fill(Registries.ITEM.getId(item).toString(), n, max));
        say(false, "signal_filled", n, item.getName(), target);
        return true;
    }

    private static Item item(String id) {
        var ident = Identifier.tryParse(id.trim());
        return ident == null ? Items.AIR : Registries.ITEM.get(ident);
    }

    // ---- state helpers ----------------------------------------------------------------------------------------

    static <T extends Comparable<T>> String name(BlockState s, Property<T> p) { return p.name(s.get(p)); }

    static <T extends Comparable<T>> BlockState with(BlockState s, Property<T> p, String value) {
        return p.parse(value).map(v -> s.with(p, v)).orElse(s);
    }

    /** The new block's default state with every property the old state shares by name and value carried over. */
    private static BlockState carry(BlockState from, BlockState to) {
        for (Property<?> p : to.getProperties()) {
            var old = from.getBlock().getStateManager().getProperty(p.getName());
            if (old != null) to = with(to, p, name(from, old));
        }
        return to;
    }
}
