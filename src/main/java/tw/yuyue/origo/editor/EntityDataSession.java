package tw.yuyue.origo.editor;

import java.util.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.entity.passive.LlamaEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.network.packet.c2s.play.QueryEntityNbtC2SPacket;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.hit.HitResult;
import org.jetbrains.annotations.Nullable;
import tw.yuyue.origo.analysis.BlockDataPlan;
import tw.yuyue.origo.play.LocalServer;

/**
 * The entity data editor's state, apart from any screen: the entity it shows, its data (NBT) from the best source
 * there is, and the player's unsent edits.
 *
 * Reading (anyone, as with the block data editor; only editing needs permission):
 * - SERVER: permission level 2, the server's whole tag through QueryEntityNbtC2SPacket, the packet vanilla's
 *   entity F3+I uses, with this class's own transaction ids (ContainerNetMixin hands the answers here). The server
 *   answers only a player with permission level 2, writes the entity with Entity.writeNbt, and has no distance check.
 * - LOCAL: singleplayer or the LAN host without it: the integrated server's entity, written on the server thread.
 * - CLIENT: another server without it: the client's own copy written out (Entity.writeNbt on the client), which
 *   holds what the server sends every player who sees the entity (position, motion, health, name, equipment and
 *   the tracked flags); the rest are the client's defaults (AI memories, inventories, timers), so the panel says so.
 * The tag is read again every REFRESH_MS while shown (entities change all the time), and on a source change.
 * Target: the entity under the crosshair within reach, from the camera, through nothing but air; it stays when the
 * crosshair leaves it (entities move), until another entity is aimed at, it is gone or the world changes. It stays
 * put while the cursor screen is open, edits wait or an apply runs.
 *
 * Editing (permission level 2 and the server's tag; vanilla refuses data commands on players, so a player is read
 * only): edits are kept per top-level key (TagEdits), so values the game keeps changing, such as the position of a
 * walking mob, follow the live tag unless touched. Apply turns what the edits change in the latest tag into
 * "data modify entity <uuid> ..." and "data remove entity <uuid> ..." commands (BlockDataPlan.entity, each within
 * the 256 character chat limit), sends one per tick, then reads the entity again and names the touched keys the
 * game did not keep as asked (clamped health, a fixed UUID). Commands are not atomic.
 * "From hand" and clear on a stack, with Send at once on: a slot vanilla's /item names (equipment, a horse's saddle
 * and armor, an item frame) takes "item replace entity <uuid> <slot> from entity @s weapon.mainhand" or "... with
 * minecraft:air", which copies the stack on the server whatever its size; any other stack takes "data modify ... set
 * from entity @s Inventory[{Slot:<n>b}]" (the held slot) and a fix of the copied slot number, or an empty compound
 * (the panel offers clear only on slots and single stack keys; a list's stack is removed instead). Both go after the
 * waiting edits, in one apply. With it off they wait as plain edits (the held stack's tag), which Apply sends as
 * data commands, so a stack too long for the chat line is refused then.
 * Passengers (user decision: added from a list of mobs, edited by aiming at them): + runs "execute at <uuid> summon
 * <type> run ride @s mount <uuid>" and the remove mark "ride <passenger> dismount", at once and alone, leaving the
 * waiting edits; data commands cannot change Passengers (vanilla reads them only when an entity is made).
 * Risk: as with the block data editor, an operator is exempt from the server's command spam kick; one command per
 * tick would exceed it otherwise.
 * Depends on: LocalServer (the integrated server), ProjectileUtil.raycast, TagEdits, BlockDataPlan (commands).
 * Used by: EntityDataEditor
 * (ticks it), DataPanel (through Subject), ContainerNetMixin (answers). Client thread only.
 */
public final class EntityDataSession implements DataPanel.Subject {
    enum Source { SERVER, LOCAL, CLIENT }

    private static final int ID_FIRST = 0x50000000, ID_LAST = 0x5FFFFFFF;
    private static final long TIMEOUT_MS = 4000, REFRESH_MS = 500, RETRY_MS = 2000;

    static final EntityDataSession INSTANCE = new EntityDataSession();

    private EntityDataSession() {}

    int version;
    boolean screenOpen;
    private @Nullable ClientWorld world;
    @Nullable Entity entity;
    /** The last tag read for the entity; null when none has come yet. */
    @Nullable NbtCompound nbt;
    boolean permitted, noAnswer;
    private Object view = new Object();
    Source source = Source.CLIENT;
    private int nextId = ID_FIRST, loadId, settle;
    private long loadAt, nbtAt, retryAt;
    final TagEdits edits = new TagEdits();
    private @Nullable Text note;
    private boolean noteBad;
    private int reach = 32;

    /** An apply in flight: its commands, the next to send, and the read that tells what the game kept. */
    private static final class Apply {
        final Entity target;
        final List<String> commands;
        /** The touched keys and the tag they were meant to give. */
        final Set<String> keys;
        final NbtCompound wanted;
        /** A passenger's commands alone: the waiting edits were not sent and stay. */
        final boolean alone;
        int next, wait, queryId;
        long askedAt;

        Apply(Entity target, List<String> commands, Set<String> keys, NbtCompound wanted, boolean alone) {
            this.target = target;
            this.commands = commands;
            this.keys = keys;
            this.wanted = wanted;
            this.alone = alone;
        }
    }

    private @Nullable Apply apply;

    // ---- lifecycle --------------------------------------------------------------------------------------------

    void reset() {
        world = null;
        retarget(null);
        version++;
    }

    void tick(MinecraftClient client, int reach) {
        this.reach = reach;
        var player = client.player;
        var w = client.world;
        if (player == null || w == null) return;
        if (w != world) { reset(); world = w; }
        boolean allowed = player.hasPermissionLevel(2);
        if (allowed != permitted) { permitted = allowed; version++; }
        Source from = allowed ? Source.SERVER : LocalServer.integrated() != null ? Source.LOCAL : Source.CLIENT;
        if (from != source) {
            // A privileged draft must not survive a source change or resume sending after permission loss.
            if (edits.dirty() || apply != null) say(true, DataPanel.t("entity.source_changed"));
            apply = null;
            edits.clear();
            view = new Object();
            source = from;
            nbt = null;
            loadId = 0;
            retryAt = 0;
            noAnswer = false;
            version++;
        }
        if (entity != null && (entity.isRemoved() || entity.getWorld() != w)) retarget(null);
        if (!pinned()) {
            var aimed = pick(client, reach);
            if (aimed != null && aimed != entity) retarget(aimed);
        }
        var e = entity;
        if (e == null) return;
        settle++;
        long now = Util.getMeasuringTimeMs();
        if (apply != null) { step(apply, player, now); return; }
        if (loadId != 0 && now - loadAt > TIMEOUT_MS) {
            unavailable(now);
        }
        // Two ticks on one entity before asking, so sweeping the view over a crowd sends no burst of queries.
        if (loadId == 0 && settle >= 2 && now >= retryAt && (nbt == null || now - nbtAt >= REFRESH_MS)) {
            if (source == Source.CLIENT) { got(written(e), now); return; }
            loadId = source == Source.SERVER ? query(player, e) : local(w, e);
            loadAt = now;
        }
    }

    /** The target stays while the cursor screen is open on it, edits wait or an apply runs. */
    boolean pinned() { return screenOpen && entity != null || edits.dirty() || apply != null; }

    /** The entity under the crosshair within reach (not past the first block), from the camera; null for none. */
    private static @Nullable Entity pick(MinecraftClient client, int reach) {
        var camera = client.getCameraEntity();
        if (camera == null) return null;
        var eye = camera.getCameraPosVec(1f);
        var look = camera.getRotationVec(1f);
        double range = reach;
        HitResult block = camera.raycast(reach, 1f, false);
        if (block.getType() != HitResult.Type.MISS) range = block.getPos().distanceTo(eye);
        var end = eye.add(look.multiply(range));
        var box = camera.getBoundingBox().stretch(look.multiply(range)).expand(1);
        var hit = ProjectileUtil.raycast(camera, eye, end, box, x -> !x.isSpectator() && x != client.player, range * range);
        return hit == null ? null : hit.getEntity();
    }

    private void retarget(@Nullable Entity to) {
        if (apply != null && to == null) say(true, DataPanel.t("entity.gone"));
        apply = null;
        entity = to;
        view = new Object();
        nbt = null;
        loadId = 0;
        settle = 0;
        retryAt = 0;
        noAnswer = false;
        edits.clear();
        if (to != null) note = null;
        version++;
    }

    private int nextId() {
        int id = nextId++;
        if (nextId > ID_LAST) nextId = ID_FIRST;
        return id;
    }

    private int query(ClientPlayerEntity player, Entity e) {
        int id = nextId();
        player.networkHandler.sendPacket(new QueryEntityNbtC2SPacket(id, e.getId()));
        return id;
    }

    /**
     * Source.LOCAL: the integrated server's entity of the same UUID, written on the server thread and handed back on
     * the client thread as a query answer would be. A failed read answers "no tag" and is tried again.
     */
    private int local(ClientWorld w, Entity e) {
        int id = nextId();
        var server = LocalServer.integrated();
        if (server == null) return id;
        var dimension = w.getRegistryKey();
        var uuid = e.getUuid();
        var client = MinecraftClient.getInstance();
        server.execute(() -> {
            NbtCompound read = null;
            try {
                var world = server.getWorld(dimension);
                var found = world == null ? null : world.getEntity(uuid);
                if (found != null) read = found.writeNbt(new NbtCompound());
            } catch (RuntimeException ex) {
                read = null;
            }
            var done = read;
            client.execute(() -> answered(id, done));
        });
        return id;
    }

    /**
     * Source.CLIENT: the client's copy of the entity written out. Risk: writeNbt was made for the server's entities;
     * a client copy missing what one expects throws, and the panel then shows nothing rather than failing the tick.
     */
    private static @Nullable NbtCompound written(Entity e) {
        try {
            return e.writeNbt(new NbtCompound());
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** ContainerNetMixin, client thread: takes the answer to one of this session's queries; false for other ids. */
    public static boolean answer(int transactionId, @Nullable NbtCompound tag) {
        return INSTANCE.answered(transactionId, tag);
    }

    private boolean answered(int id, @Nullable NbtCompound tag) {
        if (id < ID_FIRST || id > ID_LAST) return false;
        var a = apply;
        if (a != null && id == a.queryId) finish(a, tag);
        else if (id == loadId) {
            loadId = 0;
            got(tag, Util.getMeasuringTimeMs());
        }
        return true;
    }

    // ---- apply ------------------------------------------------------------------------------------------------

    /** One command per tick; two ticks after the last, the entity is read again (or the answer waited for). */
    private void step(Apply a, ClientPlayerEntity player, long now) {
        if (a.next < a.commands.size()) {
            player.networkHandler.sendChatCommand(a.commands.get(a.next++));
            version++;
            return;
        }
        if (a.queryId == 0) {
            if (++a.wait < 2) return;
            a.queryId = query(player, a.target);
            a.askedAt = now;
        } else if (now - a.askedAt > TIMEOUT_MS) {
            // The edits stay, so Apply can be pressed again once the server answers.
            apply = null;
            unavailable(now);
            say(true, DataPanel.t("timeout", a.commands.size()));
        }
    }

    /** The read after an apply: the new tag, and the touched keys that did not come out as asked. */
    private void finish(Apply a, @Nullable NbtCompound tag) {
        apply = null;
        if (tag == null) { unavailable(Util.getMeasuringTimeMs()); say(true, DataPanel.t("timeout", a.commands.size())); return; }
        nbt = tag;
        nbtAt = Util.getMeasuringTimeMs();
        var kept = new ArrayList<String>();
        for (String k : a.keys) if (!Objects.equals(a.wanted.get(k), tag.get(k))) kept.add(k);
        if (!a.alone) edits.clear();
        if (kept.isEmpty()) say(false, DataPanel.b("applied", a.commands.size()));
        else say(true, DataPanel.b("kept", a.commands.size(), String.join(", ", kept)));
    }

    @Override public void say(boolean bad, Text text) {
        note = text;
        noteBad = bad;
        version++;
    }

    /** A missing reply is not a fresh read. Back off and prevent writes until a valid answer arrives. */
    private void unavailable(long now) {
        loadId = 0;
        retryAt = now + RETRY_MS;
        noAnswer = true;
        nbt = null;
        view = new Object();
        version++;
    }

    private void got(@Nullable NbtCompound tag, long now) {
        if (tag == null) { unavailable(now); return; }
        retryAt = 0;
        nbtAt = now;
        noAnswer = false;
        if (!Objects.equals(tag, nbt)) {
            if (nbt == null) view = new Object();
            nbt = tag;
            version++;
        }
    }

    // ---- Subject ----------------------------------------------------------------------------------------------

    @Override public int version() { return version; }

    @Override public @Nullable Object target() { return entity == null ? null : view; }

    /** "minecraft:pig #123  12.3 64.0 -5.5", with the lock mark and the count of edits. */
    @Override public String heading() {
        var e = entity;
        if (e == null) return "-";
        var p = e.getPos();
        String out = Registries.ENTITY_TYPE.getId(e.getType()) + " #" + e.getId()
                + String.format(Locale.ROOT, "  %.1f %.1f %.1f", p.x, p.y, p.z);
        if (pinned()) out += "  " + DataPanel.b("pinned").getString();
        if (edits.dirty()) out += "  " + DataPanel.b("changed", edits.count()).getString();
        return out;
    }

    @Override public List<Text> notes() {
        var out = new ArrayList<Text>();
        var e = entity;
        if (e == null) { out.add(DataPanel.t("entity.no_target", reach)); return out; }
        if (!permitted) out.add(DataPanel.b("read_only"));
        else if (e instanceof PlayerEntity) out.add(DataPanel.t("entity.player"));
        if (source == Source.CLIENT) out.add(DataPanel.t("entity.client"));
        if (nbt == null) out.add(source == Source.CLIENT ? DataPanel.t("entity.unwritable") : noAnswer ? DataPanel.b("no_answer") : DataPanel.b("loading"));
        return out;
    }

    @Override public @Nullable NbtCompound shown() { return nbt == null ? null : edits.dirty() ? edits.on(nbt) : nbt; }

    @Override public DataSchema.Shape shape() { return entity == null ? DataSchema.Shape.EMPTY : DataSchema.entity(entity); }

    /** Permission level 2, the server's tag known, not a player (vanilla refuses data commands on players). */
    @Override public boolean editable() {
        return permitted && source == Source.SERVER && entity != null && !(entity instanceof PlayerEntity) && nbt != null && apply == null;
    }

    @Override public boolean touched(String top) { return edits.touched(top); }

    @Override public void set(List<Object> path, NbtElement value) { if (editable() && edits.set(nbt, path, value)) edited(); }

    @Override public void remove(List<Object> path) { if (editable() && edits.remove(nbt, path)) edited(); }

    @Override public void grow(List<Object> path) { if (editable() && edits.grow(nbt, path)) edited(); }

    @Override public void add(List<Object> path, NbtElement element) { if (editable() && edits.add(nbt, path, element)) edited(); }

    /** The player's main hand stack, the one "from hand" copies; null when empty. */
    @Override public @Nullable NbtCompound held() {
        var player = MinecraftClient.getInstance().player;
        var stack = player == null ? null : player.getMainHandStack();
        return stack == null || stack.isEmpty() ? null : stack.writeNbt(new NbtCompound());
    }

    @Override public void fill(List<Object> path, boolean now) {
        var held = held();
        var e = entity;
        var player = MinecraftClient.getInstance().player;
        if (!editable() || e == null || player == null) return;
        if (held == null) { say(true, DataPanel.t("fill_none")); return; }
        if (!now) {
            if (edits.set(nbt, path, TagEdits.keepSlot(held, TagEdits.at(shown(), path)))) edited();
            return;
        }
        String slot = slot(e, path), uuid = e.getUuidAsString();
        if (slot != null) {
            run(List.of("item replace entity " + uuid + " " + slot + " from entity @s weapon.mainhand"), path, held);
            return;
        }
        // The copied entry names the player's hotbar slot: a second command gives back the target's own slot
        // number (a chest minecart's Items), or drops it where stacks name none. The first always writes a Slot,
        // so the second never finds nothing to change.
        String at = path(path);
        var old = TagEdits.at(shown(), path);
        var value = TagEdits.keepSlot(held, old);
        String fix = value.contains("Slot") ? "data modify entity " + uuid + " " + at + ".Slot set value " + value.getByte("Slot") + "b"
                : "data remove entity " + uuid + " " + at + ".Slot";
        run(List.of("data modify entity " + uuid + " " + at + " set from entity @s Inventory[{Slot:" + player.getInventory().selectedSlot + "b}]", fix), path, value);
    }

    @Override public void clear(List<Object> path, boolean now) {
        var e = entity;
        if (!editable() || e == null) return;
        if (!now) {
            if (edits.set(nbt, path, new NbtCompound())) edited();
            return;
        }
        String slot = slot(e, path);
        if (slot == null) {
            if (edits.set(nbt, path, new NbtCompound())) run(List.of(), null, null);
            return;
        }
        run(List.of("item replace entity " + e.getUuidAsString() + " " + slot + " with minecraft:air"), path, new NbtCompound());
    }

    /** Passengers can be added and let off wherever edits are taken (never on a player, who cannot carry any). */
    @Override public boolean rides() { return editable(); }

    @Override public void ride(String type) {
        var e = entity;
        if (!editable() || e == null || DataSchema.name("entity_type", type) == null) return;
        String uuid = e.getUuidAsString();
        alone(List.of("execute at " + uuid + " summon " + type + " run ride @s mount " + uuid));
    }

    @Override public void dismount(int index) {
        var e = entity;
        var live = nbt;
        if (!editable() || e == null || live == null) return;
        var riders = live.getList("Passengers", NbtElement.COMPOUND_TYPE);
        if (index < 0 || index >= riders.size() || !riders.getCompound(index).containsUuid("UUID")) return;
        alone(List.of("ride " + riders.getCompound(index).getUuid("UUID") + " dismount"));
    }

    /** Sends commands without the waiting edits, which stay; the read afterwards shows what they did. */
    private void alone(List<String> commands) {
        var e = entity;
        var live = nbt;
        if (e == null || live == null) return;
        loadId = 0; // Ignore pre-write refresh replies.
        apply = new Apply(e, commands, Set.of(), live, true);
        note = null;
        version++;
    }

    /** The /item slot of a stack at path, for the stacks vanilla's slot names reach; null for the others. */
    private static @Nullable String slot(Entity e, List<Object> path) {
        if (path.size() == 2 && path.get(1) instanceof Integer i) {
            if ("HandItems".equals(path.get(0)) && i < 2) return i == 0 ? "weapon.mainhand" : "weapon.offhand";
            if ("ArmorItems".equals(path.get(0)) && i < 4) return new String[] {"armor.feet", "armor.legs", "armor.chest", "armor.head"}[i];
        }
        if (path.size() != 1) return null;
        Object k = path.get(0);
        if (e instanceof AbstractHorseEntity && "SaddleItem".equals(k)) return "horse.saddle";
        if (e instanceof HorseEntity && "ArmorItem".equals(k) || e instanceof LlamaEntity && "DecorItem".equals(k)) return "horse.armor";
        if (e instanceof ItemFrameEntity && "Item".equals(k)) return "container.0";
        return null;
    }

    /** A path as a data command writes it: keys quoted where needed, list indices in brackets. */
    private static String path(List<Object> path) {
        var out = new StringBuilder();
        for (Object step : path) {
            if (step instanceof Integer i) out.append('[').append(i).append(']');
            else {
                if (!out.isEmpty()) out.append('.');
                out.append(BlockDataPlan.key((String) step));
            }
        }
        return out.toString();
    }

    @Override public void revert(String top) {
        if (!editable()) return;
        edits.revert(top);
        edited();
    }

    @Override public @Nullable Text replace(NbtCompound whole) {
        if (!editable()) return null;
        edits.replace(nbt, whole);
        edited();
        return null;
    }

    private void edited() {
        note = null;
        version++;
    }

    @Override public boolean dirty() { return edits.dirty(); }

    @Override public void discard() {
        edits.clear();
        edited();
    }

    @Override public boolean canApply() { return editable() && edits.dirty(); }

    /** Plans the commands from what the edits change in the latest tag; nothing is sent when one would not fit. */
    @Override public void apply() { if (canApply()) run(List.of(), null, null); }

    /**
     * Sends the waiting edits and then extra commands (a stack from hand, a cleared slot), which leave value at path;
     * the read afterwards checks that key too.
     */
    private void run(List<String> extra, @Nullable List<Object> path, @Nullable NbtElement value) {
        var e = entity;
        var live = nbt;
        if (!editable() || e == null || live == null) return;
        var plan = BlockDataPlan.entity(e.getUuidAsString(), edits.changes(live));
        if (!plan.ok()) { say(true, DataPanel.t("too_long", String.join(", ", plan.tooLong()))); return; }
        var commands = new ArrayList<>(plan.commands());
        commands.addAll(extra);
        if (commands.isEmpty()) {
            edits.clear();
            say(false, DataPanel.b("nothing"));
            return;
        }
        var keys = new LinkedHashSet<>(edits.keys());
        var wanted = edits.on(live);
        if (path != null && value != null && put(wanted, path, value)) keys.add((String) path.get(0));
        loadId = 0; // Ignore pre-write refresh replies.
        apply = new Apply(e, commands, keys, wanted, false);
        note = null;
        version++;
    }

    /** Sets value at path inside tag, where the path exists; false otherwise. */
    private static boolean put(NbtCompound tag, List<Object> path, NbtElement value) {
        NbtElement at = tag;
        // Plain ifs: Loom's source remapper (Eclipse's parser) hangs on chained conditionals with patterns.
        for (int i = 0; i < path.size() - 1 && at != null; i++) at = step(at, path.get(i));
        Object last = path.get(path.size() - 1);
        if (at instanceof NbtCompound c && last instanceof String k) { c.put(k, value.copy()); return true; }
        return at instanceof NbtList l && last instanceof Integer n && n < l.size() && l.setElement(n, value.copy());
    }

    private static @Nullable NbtElement step(NbtElement at, Object step) {
        if (at instanceof NbtCompound c && step instanceof String k) return c.get(k);
        if (at instanceof NbtList l && step instanceof Integer n && n < l.size()) return l.get(n);
        return null;
    }

    @Override public boolean applying() { return apply != null; }

    @Override public Text applyLabel() {
        var a = apply;
        return a == null ? DataPanel.b("apply") : DataPanel.b("sending", a.next + "/" + a.commands.size());
    }

    @Override public @Nullable Text note() { return note; }

    @Override public boolean noteBad() { return noteBad; }

    /** The tag as SNBT, the way /data get entity prints it. */
    @Override public @Nullable String copyText() {
        var tag = shown();
        return tag == null ? null : tag.toString();
    }

    @Override public void copied(String text) {
        note = DataPanel.b("copied", text.length());
        noteBad = false;
        version++;
    }
}
