package tw.yuyue.origo.editor;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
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
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.hit.HitResult;
import org.jetbrains.annotations.Nullable;
import tw.yuyue.origo.analysis.BlockDataPlan;
import tw.yuyue.origo.analysis.PlayerDataPlan;
import tw.yuyue.origo.gui.theme.Theme;
import tw.yuyue.origo.gui.theme.Ui;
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
 * put while the cursor screen is open, edits wait or an apply runs. The panel's first bar can show the player
 * themselves or a player chosen from a list instead (user request); a chosen player who goes out of range is shown
 * again when they come back. The list holds the players this client has loaded, the only ones a query can name.
 *
 * Editing (permission level 2 and the server's tag): edits are kept per top-level key (TagEdits), so values the game keeps changing, such as the position of a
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
 * Players (user request: one's own data and other players'): vanilla refuses data commands on them, so what the edits
 * change goes out as the command made for each key (PlayerDataPlan), or on the integrated server is set directly
 * (LocalEntities), which also reaches the keys no command does (health, hunger, air, abilities). Keys that cannot be
 * changed here are read only, with the reason in their tooltip (locked).
 * Passengers (user decision: added from a list of mobs, edited by aiming at them): + runs "execute at <uuid> summon
 * <type> run ride @s mount <uuid>" and the remove mark "ride <passenger> dismount", at once and alone, leaving the
 * waiting edits; data commands cannot change Passengers (vanilla reads them only when an entity is made).
 * Riding: the panel's second bar puts an existing entity on another one (EntityRiding).
 * Risk: as with the block data editor, an operator is exempt from the server's command spam kick; one command per
 * tick would exceed it otherwise.
 * Depends on: LocalServer (the integrated server), LocalEntities, EntityRiding, ProjectileUtil.raycast, TagEdits,
 * BlockDataPlan and PlayerDataPlan (commands).
 * Used by: EntityDataEditor
 * (ticks it), DataPanel (through Subject), ContainerNetMixin (answers). Client thread only.
 */
public final class EntityDataSession implements DataPanel.Subject {
    enum Source { SERVER, LOCAL, CLIENT }

    /** What the panel follows: the crosshair, the player themselves, or the player chosen from the list. */
    enum Mode { CROSSHAIR, SELF, PLAYER }

    private static final int ID_FIRST = 0x50000000, ID_LAST = 0x5FFFFFFF;
    private static final long TIMEOUT_MS = 4000, REFRESH_MS = 500, RETRY_MS = 2000;
    /** A player's tag is large (inventories, the recipe book), and following oneself never ends: read less often. */
    private static final long PLAYER_REFRESH_MS = 1000;
    private static final long RIDE_NOTE_MS = 5000;
    /** The chosen passenger's color: its outline and its line in the panel. */
    static final int RIDER = 0x70E070;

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
    /** Until when a new target leaves the note: how a ride went is not about the entity shown. */
    private long noteUntil;
    private int reach = 32;
    private Mode mode = Mode.CROSSHAIR;
    /** The player chosen from the list; null while none is. */
    private @Nullable UUID chosen;
    /** Whether the list of players is shown in the tag's place. */
    private boolean choosing;
    private int listAge;
    final EntityRiding riding = new EntityRiding();

    /** An apply in flight: its commands, the next to send, and the read that tells what the game kept. */
    private static final class Apply {
        final Entity target;
        final List<String> commands;
        /** The touched keys and the tag they were meant to give. */
        final Set<String> keys;
        final NbtCompound wanted;
        /** A passenger's commands alone: the waiting edits were not sent and stay. */
        final boolean alone;
        /** A player's edit: the touched keys before and after (PlayerDataPlan); null for other entities. */
        @Nullable NbtCompound before, after;
        /** The integrated server's part of a player's edit, which comes before the commands; null for none. */
        @Nullable CompletableFuture<String> local;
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
        chosen = null;
        choosing = mode == Mode.PLAYER;
        riding.clear();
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
            riding.clear();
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
        riding.tick(client);
        if (choosing && ++listAge % 10 == 0) version++; // The distances in the list move.
        if (!pinned()) {
            var aimed = switch (mode) {
                case CROSSHAIR -> pick(client, reach);
                case SELF -> player;
                case PLAYER -> chosen == null ? null : w.getPlayerByUuid(chosen);
            };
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
        if (loadId == 0 && settle >= 2 && now >= retryAt && (nbt == null || now - nbtAt >= (e instanceof PlayerEntity ? PLAYER_REFRESH_MS : REFRESH_MS))) {
            if (source == Source.CLIENT) { got(written(e), now); return; }
            loadId = source == Source.SERVER ? query(player, e) : local(w, e);
            loadAt = now;
        }
    }

    /** The target stays while the cursor screen is open on it, edits wait or an apply runs. */
    boolean pinned() { return screenOpen && entity != null || edits.dirty() || apply != null; }

    /** The entity under the crosshair within reach (not past the first block), from the camera; null for none. */
    static @Nullable Entity pick(MinecraftClient client, int reach) {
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

    /**
     * The first bar: what the panel follows. Refused while edits wait, so nothing typed is lost on the way. The
     * list's button opens the list again when a player is already shown, and closes it when it is open.
     */
    private void follow(Mode to) {
        var player = MinecraftClient.getInstance().player;
        if (edits.dirty() || apply != null) { say(true, DataPanel.t("entity.busy")); return; }
        choosing = to == Mode.PLAYER && !(mode == Mode.PLAYER && choosing && chosen != null);
        if (mode != to) {
            mode = to;
            chosen = null;
            retarget(to == Mode.SELF ? player : null);
        }
        note = null;
        version++;
    }

    private void choose(PlayerEntity player) {
        chosen = player.getUuid();
        choosing = false;
        retarget(player);
    }

    /** The players this client has loaded besides its own, nearest first. */
    private List<? extends PlayerEntity> players() {
        var client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return List.of();
        return client.world.getPlayers().stream().filter(p -> p != client.player && !p.isRemoved())
                .sorted(Comparator.comparingDouble(client.player::squaredDistanceTo)).toList();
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
        if (to != null && Util.getMeasuringTimeMs() >= noteUntil) note = null;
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
        if (a.local != null) {
            if (!a.local.isDone()) return;
            String reason = a.local.join();
            a.local = null;
            if (reason != null) {
                apply = null;
                say(true, DataPanel.t("ride." + reason));
                return;
            }
        }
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
        List<String> kept = new ArrayList<>();
        if (a.before != null && a.after != null) kept = PlayerDataPlan.kept(a.before, a.after, tag);
        else for (String k : a.keys) if (!Objects.equals(a.wanted.get(k), tag.get(k))) kept.add(k);
        if (!a.alone) edits.clear();
        if (kept.isEmpty()) say(false, a.commands.isEmpty() ? DataPanel.t("entity.applied") : DataPanel.b("applied", a.commands.size()));
        else if (a.commands.isEmpty()) say(true, DataPanel.t("entity.kept", String.join(", ", kept)));
        else say(true, DataPanel.b("kept", a.commands.size(), String.join(", ", kept)));
    }

    /** say for riding, whose answer may come after the crosshair has moved on. */
    private void rode(boolean bad, Text text) {
        say(bad, text);
        noteUntil = Util.getMeasuringTimeMs() + RIDE_NOTE_MS;
    }

    @Override public void say(boolean bad, Text text) {
        noteUntil = 0;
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

    /** "minecraft:pig" or a player's name, with the lock mark and the count of edits. */
    @Override public String heading() {
        var e = entity;
        if (e == null) return "-";
        String out = e instanceof PlayerEntity ? e.getName().getString() : Registries.ENTITY_TYPE.getId(e.getType()).toString();
        if (pinned()) out += "  " + DataPanel.b("pinned").getString();
        if (edits.dirty()) out += "  " + DataPanel.b("changed", edits.count()).getString();
        return out;
    }

    /** "#123  12.3 64.0 -5.5" */
    @Override public String detail() {
        var e = entity;
        return e == null ? "" : "#" + e.getId() + String.format(Locale.ROOT, "  %.1f %.1f %.1f", e.getX(), e.getY(), e.getZ());
    }

    @Override public int mark() { return entity == null ? 0 : 0xFF000000 | outline(); }

    /** The shown entity's outline in the world: blue, amber while edits wait, green when it is the chosen passenger. */
    int outline() { return riding.passenger() == entity ? RIDER : edits.dirty() ? 0xFFB040 : 0x60C8FF; }

    @Override public List<Text> notes() {
        var out = new ArrayList<Text>();
        var e = entity;
        var rider = riding.passenger();
        if (rider != null) out.add(DataPanel.t("ride.waiting", rider.getName()).copy().withColor(RIDER));
        if (choosing) { out.add(DataPanel.t(players().isEmpty() ? "entity.no_players" : "entity.choose_player")); return out; }
        if (e == null) { out.add(mode == Mode.PLAYER ? DataPanel.t("entity.player_away") : DataPanel.t("entity.no_target", reach)); return out; }
        if (!permitted) out.add(DataPanel.b("read_only"));
        else if (e instanceof PlayerEntity && !direct()) out.add(DataPanel.t("entity.player_commands"));
        if (source == Source.CLIENT) out.add(DataPanel.t("entity.client"));
        if (nbt == null) out.add(source == Source.CLIENT ? DataPanel.t("entity.unwritable") : noAnswer ? DataPanel.b("no_answer") : DataPanel.b("loading"));
        return out;
    }

    @Override public @Nullable NbtCompound shown() { return nbt == null ? null : edits.dirty() ? edits.on(nbt) : nbt; }

    @Override public DataSchema.Shape shape() { return entity == null ? DataSchema.Shape.EMPTY : DataSchema.entity(entity); }

    /** Permission level 2 and the server's tag known. */
    @Override public boolean editable() { return permitted && source == Source.SERVER && entity != null && nbt != null && apply == null; }

    /** Whether this is the client's own integrated server, where a player's data can be set directly. */
    private static boolean direct() { return LocalServer.integrated() != null; }

    @Override public @Nullable Text locked(List<Object> path) {
        if (!(entity instanceof PlayerEntity)) return null;
        return switch (PlayerDataPlan.access(path)) {
            case COMMAND -> null;
            case DIRECT -> direct() ? null : DataPanel.t("entity.locked_command");
            case NEVER -> DataPanel.t("entity.locked_game");
        };
    }

    @Override public boolean removable(List<Object> path) { return !(entity instanceof PlayerEntity) || PlayerDataPlan.removable(path); }

    @Override public @Nullable Text slotName(List<Object> path, int slot) {
        if (!(entity instanceof PlayerEntity) || path.size() != 1 || !"Inventory".equals(path.get(0))) return null;
        if (slot < 9) return DataPanel.t("item.slot_hotbar", slot + 1);
        if (slot < 36) return DataPanel.t("item.slot_inventory", slot - 8);
        return switch (slot) {
            case PlayerDataPlan.FEET -> DataPanel.t("item.slot_feet");
            case PlayerDataPlan.FEET + 1 -> DataPanel.t("item.slot_legs");
            case PlayerDataPlan.FEET + 2 -> DataPanel.t("item.slot_chest");
            case PlayerDataPlan.HEAD -> DataPanel.t("item.slot_head");
            case PlayerDataPlan.OFFHAND -> DataPanel.t("item.slot_offhand");
            default -> null;
        };
    }

    /** A player's empty armor and off hand, which + would reach only after every other slot is full. */
    @Override public int @Nullable [] vacant(List<Object> path, @Nullable NbtList list) {
        if (!(entity instanceof PlayerEntity) || path.size() != 1) return null;
        if ("EnderItems".equals(path.get(0))) return new int[0];
        if (!"Inventory".equals(path.get(0))) return null;
        var used = new HashSet<Integer>();
        if (list != null) for (var e : list) if (e instanceof NbtCompound c) used.add(c.getByte("Slot") & 255);
        return java.util.stream.IntStream.of(PlayerDataPlan.HEAD, PlayerDataPlan.FEET + 2, PlayerDataPlan.FEET + 1, PlayerDataPlan.FEET,
                PlayerDataPlan.OFFHAND).filter(s -> !used.contains(s)).toArray();
    }

    @Override public void fillSlot(List<Object> path, int slot, boolean now) {
        var held = held();
        var e = entity;
        if (!editable() || e == null || !(path.get(0) instanceof String key)) return;
        if (held == null) { say(true, DataPanel.t("fill_none")); return; }
        held.putByte("Slot", (byte) slot);
        String name = PlayerDataPlan.name(key, slot);
        if (!now || name == null) {
            if (edits.add(nbt, path, held)) edited();
            return;
        }
        var list = shown().getList(key, NbtElement.COMPOUND_TYPE).copy();
        list.add(held);
        run(List.of("item replace entity " + e.getUuidAsString() + " " + name + " from entity @s weapon.mainhand"), path, list);
    }

    @Override public List<DataPanel.Choice> views() {
        return List.of(follow("crosshair", Mode.CROSSHAIR), follow("self", Mode.SELF), follow("players", Mode.PLAYER));
    }

    @Override public List<DataPanel.Choice> actions() {
        return List.of(
                new DataPanel.Choice(DataPanel.t("ride.choose"), DataPanel.t("ride.choose_tip"), () -> entity != null && riding.passenger() == entity,
                        () -> permitted && entity != null && !riding.busy(), () -> { if (entity != null) riding.choose(entity, this::rode); }),
                new DataPanel.Choice(DataPanel.t("ride.mount"), DataPanel.t("ride.mount_tip"), () -> false,
                        () -> permitted && entity != null && riding.passenger() != null && riding.passenger() != entity && !riding.busy(),
                        () -> { if (entity != null) riding.mount(entity, this::rode); }),
                new DataPanel.Choice(DataPanel.t("ride.leave"), DataPanel.t("ride.leave_tip"), () -> false,
                        () -> permitted && entity != null && (entity.hasVehicle() || riding.passenger() == entity) && !riding.busy(), () -> {
                            if (entity == null) return;
                            if (entity.hasVehicle()) riding.off(entity, this::rode);
                            else riding.cancel(this::rode);
                        }));
    }

    private DataPanel.Choice follow(String key, Mode to) {
        return new DataPanel.Choice(DataPanel.t("entity." + key), DataPanel.t("entity." + key + "_tip"), () -> mode == to, () -> true, () -> follow(to));
    }

    /** A player to choose: face, name, and the distance at the right. */
    private static final class PlayerRow extends Ui.Node {
        private final PlayerEntity who;
        private final @Nullable PlayerEntity from;
        private final Runnable choose;

        PlayerRow(PlayerEntity who, @Nullable PlayerEntity from, Runnable choose) {
            this.who = who;
            this.from = from;
            this.choose = choose;
            h = DataList.ROW;
        }

        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            boolean hover = over(mx, my);
            if (hover) Theme.box(ctx, x, y, w, h, Theme.HOVER);
            int left = x + 2;
            if (who instanceof AbstractClientPlayerEntity seen) {
                PlayerSkinDrawer.draw(ctx, seen.getSkinTextures(), left, y + 2, 8);
                left += 12;
            }
            String far = (from == null ? 0 : Math.round(from.distanceTo(who))) + " m";
            int right = x + w - 4 - Theme.font().getWidth(far);
            Theme.text(ctx, Theme.fit(who.getName().getString(), right - left - 4), left, y + 2, Theme.TEXT);
            Theme.text(ctx, far, right, y + 2, hover ? Theme.TEXT : Theme.MUTED);
        }

        @Override public boolean click(double mx, double my, int button) {
            if (button != 0 || !over(mx, my)) return false;
            choose.run();
            return true;
        }
    }

    /** The players to choose from, in the tag's place while the list is open. */
    @Override public boolean rows(DataList list) {
        if (!choosing) return false;
        var player = MinecraftClient.getInstance().player;
        for (var p : players()) {
            var r = list.row(1, -1, Text.empty());
            r.wide = true;
            r.find = p.getName().getString();
            r.control = new PlayerRow(p, player, () -> choose(p));
        }
        return true;
    }

    @Override public boolean touched(String top) { return edits.touched(top); }

    @Override public void set(List<Object> path, NbtElement value) {
        if (editable() && locked(path) == null && edits.set(nbt, path, value)) edited();
    }

    @Override public void remove(List<Object> path) { if (editable() && edits.remove(nbt, path)) edited(); }

    @Override public void grow(List<Object> path) { if (editable() && edits.grow(nbt, path)) edited(); }

    @Override public void add(List<Object> path, NbtElement element) {
        if (!editable()) return;
        if (entity instanceof PlayerEntity p && path.equals(List.of("Attributes")) && element instanceof NbtCompound c) {
            // The list's own start value (0) would leave a player without health or speed: start from what they have.
            var attribute = Registries.ATTRIBUTE.get(Identifier.tryParse(c.getString("Name")));
            if (attribute == null || !p.getAttributes().hasAttribute(attribute)) { say(true, DataPanel.t("entity.no_attribute")); return; }
            c.putDouble("Base", p.getAttributeBaseValue(attribute));
        }
        if (edits.add(nbt, path, element)) edited();
    }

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
        if (e instanceof PlayerEntity) {
            var value = TagEdits.keepSlot(held, TagEdits.at(shown(), path));
            if (slot != null) run(List.of("item replace entity " + uuid + " " + slot + " from entity @s weapon.mainhand"), path, value);
            // A stack inside a stack (a shulker box's contents) goes out with the stack that holds it.
            else if (edits.set(nbt, path, value)) run(List.of(), null, null);
            return;
        }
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

    /** A new passenger comes by /summon and /ride, which refuses a player as the vehicle; letting one off works on any. */
    @Override public boolean rides() { return editable() && !(entity instanceof PlayerEntity); }

    @Override public boolean unseats() { return editable(); }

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
        var server = LocalServer.integrated();
        // On the own server directly, so a player it rode hears of it (LocalEntities); the read shows the rest.
        if (server != null && e instanceof PlayerEntity) {
            alone(List.of());
            if (apply != null) apply.local = LocalEntities.dismount(server, riders.getCompound(index).getUuid("UUID"));
            return;
        }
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
    private @Nullable String slot(Entity e, List<Object> path) {
        if (e instanceof PlayerEntity) {
            return path.size() == 2 && TagEdits.at(shown(), path) instanceof NbtCompound c && c.contains("Slot")
                    ? PlayerDataPlan.name((String) path.get(0), c.getByte("Slot") & 255) : null;
        }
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
        if (e instanceof PlayerEntity) { player(e, live, extra, path, value); return; }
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

    /**
     * run for a player: what the edits change, set directly on the integrated server or sent as each key's command.
     * Nothing goes out when a part of it cannot (a key no command reaches, a stack too long for the chat line).
     */
    private void player(Entity e, NbtCompound live, List<String> extra, @Nullable List<Object> path, @Nullable NbtElement value) {
        var server = LocalServer.integrated();
        NbtCompound before = edits.before(), after = edits.after();
        // + adds an empty tag for its name to be typed; until then there is nothing to send.
        if (PlayerDataPlan.tags(after).contains("")) { say(false, DataPanel.t("entity.tag_name")); return; }
        var refused = PlayerDataPlan.refused(before, after, server != null);
        if (!refused.isEmpty()) { say(true, DataPanel.t("entity.refused", String.join(", ", refused))); return; }
        boolean changes = !before.equals(after);
        var commands = new ArrayList<String>();
        if (server == null) {
            var plan = PlayerDataPlan.commands(e.getUuidAsString(), live, before, after);
            if (!plan.ok()) { say(true, DataPanel.t("entity.too_long", String.join(", ", plan.tooLong()))); return; }
            commands.addAll(plan.commands());
        }
        commands.addAll(extra);
        if (commands.isEmpty() && !(server != null && changes)) {
            edits.clear();
            say(false, DataPanel.b("nothing"));
            return;
        }
        var a = new Apply(e, commands, Set.of(), live, false);
        if (server != null && changes) a.local = LocalEntities.edit(server, e.getUuid(), live, before, after);
        if (path != null && value != null) {
            // The extra command's own slot, for the check afterwards; with the edits it was planned from left as they are.
            String top = (String) path.get(0);
            before = before.copy();
            after = after.copy();
            if (!edits.touched(top) && live.contains(top)) {
                before.put(top, live.get(top).copy());
                after.put(top, live.get(top).copy());
            }
            if (path.size() == 1) after.put(top, value.copy());
            else put(after, path, value);
        }
        a.before = before;
        a.after = after;
        loadId = 0; // Ignore pre-write refresh replies.
        apply = a;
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
        if (a == null) return DataPanel.b("apply");
        return a.commands.isEmpty() ? DataPanel.t("entity.setting") : DataPanel.b("sending", a.next + "/" + a.commands.size());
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
