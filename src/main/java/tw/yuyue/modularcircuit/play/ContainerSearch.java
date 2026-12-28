package tw.yuyue.modularcircuit.play;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.block.*;
import net.minecraft.block.entity.*;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.mob.ShulkerEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.packet.c2s.play.CloseHandledScreenC2SPacket;
import net.minecraft.network.packet.c2s.play.QueryBlockNbtC2SPacket;
import net.minecraft.network.packet.s2c.play.InventoryS2CPacket;
import net.minecraft.network.packet.s2c.play.OpenScreenS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.screen.CrafterScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.slot.CrafterOutputSlot;
import net.minecraft.screen.slot.Slot;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import tw.yuyue.modularcircuit.analysis.ContainerContents;
import tw.yuyue.modularcircuit.analysis.ContainerContents.Query;

/**
 * Container search engine (2.0): remembers what the containers around the player hold and answers "where is this
 * item". It has no server component, so it takes the best source the current world allows, in this order:
 *
 * 1. LOCAL (singleplayer, or the host of a LAN world): the block entities are read on the integrated server thread
 *    with BlockEntity.createNbt, in small batches, and handed back to the client thread as immutable snapshots
 *    (LocalServer.integrated, MinecraftServer.execute, MinecraftClient.execute). No packets. Read only: chunks
 *    that are not loaded are never loaded or generated (ServerChunkManager.getWorldChunk answers null for them).
 * 2. NBT (a remote server, and the client player has permission level 2): the same query F3+I sends,
 *    QueryBlockNbtC2SPacket. Vanilla ServerPlayNetworkHandler.onQueryBlockNbt requires permission level 2, has no
 *    distance check and answers with BlockEntity.createNbt. DataQueryHandler keeps a single callback, so queries
 *    are sent here with their own transaction ids and the answers are taken in ContainerNetMixin before vanilla's
 *    handler sees them; that lets several be in flight. A server that never answers is given up on for 30 s.
 * 3. SEEN (a remote server without permission): vanilla sends no container items to clients (chests, barrels,
 *    shulker boxes and other LootableContainerBlockEntity do not override toInitialChunkDataNbt or
 *    toUpdatePacket), so the engine remembers what the player's own screens showed. The container's own slots are
 *    read once the server filled the screen handler (ScreenHandler revision above 0, set by
 *    updateSlotStacks from InventoryS2CPacket); double chests are split into their two halves. Optionally
 *    (auto open, off by default) it opens containers within reach itself, reads them from the handler without
 *    ever showing a screen (ContainerNetMixin takes the OpenScreenS2CPacket) and closes them. The next container
 *    is clicked in the tick the previous one was read, with no pause by default (the pause is a setting), and
 *    with "opens in flight" above 1 the next clicks are sent before the earlier screens came back: the server
 *    closes each screen itself when the next click opens another one (ServerPlayerEntity.openHandledScreen),
 *    and OpenQueue pairs every answer to its click in order.
 *
 * Campfires and decorated pots are the exception: vanilla sends their items to every client
 * (toInitialChunkDataNbt, toUpdatePacket), so they are read from the client's own block entity in every world.
 * Items nested in shulker boxes and bundles are counted (see ContainerContents). The ender chest belongs to the
 * player, not to the block: one shared entry, read from the integrated server or when the player opens one.
 *
 * Bounded work per tick: a few chunks of block entities are discovered, a few entries re-read or queried, and
 * the result list is rebuilt four times a second. The cache is keyed by position per dimension and lasts the
 * connection: what was read is kept however far the player walks (up to MAX_ENTRIES per dimension), a
 * portal trip puts the dimension's entries aside until the player comes back, and only a disconnect or turning the
 * feature off forgets them. The auto open therefore opens each container once; earlier versions re-opened old data,
 * barrels whose lid had moved, and everything after a walk away or a portal trip, cycling through whole storage
 * rooms. A block change at a position drops or flags its entry. Re-reads and queries stay inside the radius, so
 * remembered far entries never make the server load a chunk.
 * Depends on: ContainerContents (pure NBT logic), OpenQueue (auto open bookkeeping), LocalServer, Act,
 * ContainerNetMixin and ContainerChangeMixin.
 * Client thread only, except the server-thread task of readLocal, which touches no field of this class.
 */
public final class ContainerSearch {
    private ContainerSearch() {}

    /** Block entity kinds with item storage that the search knows. */
    public enum Kind {
        CHEST(true, false), TRAPPED_CHEST(true, false), BARREL(true, false), SHULKER_BOX(true, false),
        HOPPER(true, false), DROPPER(true, false), DISPENSER(true, false), FURNACE(true, false),
        BLAST_FURNACE(true, false), SMOKER(true, false), BREWING_STAND(true, false), CRAFTER(true, false),
        LECTERN(true, false), ENDER_CHEST(true, false),
        CHISELED_BOOKSHELF(false, false), JUKEBOX(false, false), CAMPFIRE(false, true), DECORATED_POT(false, true);

        /** Opens a screen when used, so the auto open may read it. The others change when used: never clicked. */
        final boolean screen;
        /** Vanilla sends the items to every client, so the client's own block entity has them. */
        final boolean shared;

        Kind(boolean screen, boolean shared) { this.screen = screen; this.shared = shared; }

        /** Language key suffix. */
        public String key() { return name().toLowerCase(Locale.ROOT); }

        /**
         * The kind of a client or server block entity, or null when it stores no searchable items. Not covered:
         * chest and hopper minecarts (entities, they need an entity NBT query), and block entities of other
         * mods. Brushable blocks hold archaeology loot, not storage, and are left out on purpose.
         */
        static Kind of(BlockEntity be) {
            if (be instanceof TrappedChestBlockEntity) return TRAPPED_CHEST;
            if (be instanceof ChestBlockEntity) return CHEST;
            if (be instanceof EnderChestBlockEntity) return ENDER_CHEST;
            if (be instanceof BarrelBlockEntity) return BARREL;
            if (be instanceof ShulkerBoxBlockEntity) return SHULKER_BOX;
            if (be instanceof HopperBlockEntity) return HOPPER;
            if (be instanceof DropperBlockEntity) return DROPPER;
            if (be instanceof DispenserBlockEntity) return DISPENSER;
            if (be instanceof BlastFurnaceBlockEntity) return BLAST_FURNACE;
            if (be instanceof SmokerBlockEntity) return SMOKER;
            if (be instanceof FurnaceBlockEntity) return FURNACE;
            if (be instanceof BrewingStandBlockEntity) return BREWING_STAND;
            if (be instanceof CrafterBlockEntity) return CRAFTER;
            if (be instanceof LecternBlockEntity) return LECTERN;
            if (be instanceof ChiseledBookshelfBlockEntity) return CHISELED_BOOKSHELF;
            if (be instanceof JukeboxBlockEntity) return JUKEBOX;
            if (be instanceof CampfireBlockEntity) return CAMPFIRE;
            if (be instanceof DecoratedPotBlockEntity) return DECORATED_POT;
            return null;
        }
    }

    /** Where the data of the current world comes from, in order of preference. */
    public enum Source {
        LOCAL, NBT, SEEN;
        public String key() { return name().toLowerCase(Locale.ROOT); }
    }

    /** FRESH: read recently. STALE: older than the stale time, or its block changed since. UNKNOWN: no usable data. */
    public enum State { FRESH, STALE, UNKNOWN }

    /** Settings the view hands over each tick. */
    public record Config(int radius, int intervalMs, int staleMs, int limit, boolean autoOpen, int openPauseMs, int openFlight,
                         boolean showUnknown, Query query) {}

    /**
     * One marked container (a double chest is one result). count is the matching total, partial when only one
     * half of a double chest is known, loot when the container's loot was never generated.
     */
    public record Result(BlockPos pos, BlockPos partner, Kind kind, int count, State state, boolean partial,
                         boolean loot, double distance) {}

    /** Immutable view for the renderer: the nearest matches, the nearest unknown containers, and the totals. */
    public record Snapshot(List<Result> matches, List<Result> unknown, int known, int total, Source source) {}

    private static final Snapshot EMPTY = new Snapshot(List.of(), List.of(), 0, 0, Source.SEEN);

    private static final class Entry {
        final BlockPos pos;
        final long key;
        final Kind kind;
        /** The other half of a double chest, null otherwise. */
        final BlockPos partner;
        ContainerContents contents;
        long at;
        /** A block update at this position since the data was read. */
        boolean dirty;
        long queryAt, refusedUntil;

        Entry(BlockPos pos, Kind kind, BlockPos partner) {
            this.pos = pos.toImmutable();
            this.key = pos.asLong();
            this.kind = kind;
            this.partner = partner;
        }

        void set(ContainerContents c, long now) { contents = c; at = now; dirty = false; }
    }

    private record Use(World world, BlockPos pos, long at) {}
    private record Watch(int syncId, BlockPos pos, int[] hash) {}
    private record Asked(Entry entry, long at) {}
    private record Read(long key, ContainerContents contents) {}

    /** A container the auto open clicked: the screen handler it built for the server's screen, once that arrived. */
    private static final class Opened {
        final BlockPos pos;
        final Kind kind;
        ScreenHandler handler;
        Opened(BlockPos pos, Kind kind) { this.pos = pos; this.kind = kind; }
    }

    /** Entries kept at most; the farthest are dropped first. */
    private static final int MAX_ENTRIES = 4096;
    private static final int CHUNKS_PER_TICK = 6, CHECKS_PER_TICK = 24;
    private static final int LOCAL_BATCH = 16, MAX_IN_FLIGHT = 8, QUERY_CAP = 4;
    private static final long QUERY_TIMEOUT_MS = 3000, OPEN_TIMEOUT_MS = 4000, REFUSED_MS = 60000;
    /** Most clicks the auto open keeps in flight, and how long after the player's own click it stays quiet. */
    private static final int MAX_FLIGHT = 4;
    private static final long PLAYER_CLICK_MS = 1500;
    private static final long NBT_DEAD_MS = 30000, EVAL_MS = 250, ORDER_MS = 1000;
    /** Where a vanilla client's own queries (F3+I) count up from 1; ours live far above that. */
    private static final int ID_FIRST = 0x20000000, ID_LAST = 0x3FFFFFFF;
    /** Eye to block center distance squared the auto open stays under: a margin inside ServerPlayNetworkHandler's 6 blocks. */
    private static final double OPEN_REACH_SQ = 30;

    private static final Map<Long, Entry> entries = new HashMap<>();
    private static final List<Entry> order = new ArrayList<>();
    private static final Map<Integer, Asked> asked = new HashMap<>();
    /** The read entries of the other dimensions visited on this connection, put aside by switchWorld. */
    private static final Map<RegistryKey<World>, List<Entry>> away = new HashMap<>();
    /** Display names by item id, in the language namesLanguage; emptied when the game language changes. */
    private static final Map<String, String> names = new HashMap<>();
    private static String namesLanguage = "";
    private static final Pace queryPace = new Pace(), localPace = new Pace(), openPace = new Pace();
    private static final List<Long> chunks = new ArrayList<>();

    /** The world the cache belongs to; a different object (dimension change, new world) empties it. */
    private static ClientWorld seen;
    private static boolean installed, orderDirty, busy;
    private static long orderAt, evalAt, busyAt, nbtDeadUntil, clientAt;
    private static int orderCursor, chunkCursor, timeouts, nextId = ID_FIRST, chunkX = Integer.MIN_VALUE, chunkZ, chunkRadius;
    private static Query lastQuery = Query.NONE;
    private static ContainerContents ender;
    private static long enderAt;
    private static Use lastUse;
    private static Watch watch;
    private static final OpenQueue<Opened> queue = new OpenQueue<>();
    /** True only while the auto open's own interactBlock runs, so UseBlockCallback does not record it as the player's. */
    private static boolean selfClick;
    private static volatile Snapshot snapshot = EMPTY;

    /** Registers the client events once, from the feature's registration. */
    public static void install() {
        if (installed) return;
        installed = true;
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            // Remember which block a click targeted; the screen it opens arrives a few ticks later.
            // The auto open's own click is not the player's: claim() tells the two apart by it.
            if (world.isClient && hand == Hand.MAIN_HAND && !selfClick) lastUse = new Use(world, hit.getBlockPos(), System.currentTimeMillis());
            return net.minecraft.util.ActionResult.PASS;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
    }

    public static Snapshot snapshot() { return snapshot; }

    /**
     * The feature paused while it stays switched on: closes a silent screen of ours and drops the queries in
     * flight, and keeps what was read. The next tick after the pause sorts out a new world object (switchWorld).
     */
    public static void pause() {
        abortOpening(true);
        asked.clear();
        watch = null;
    }

    /** Forgets everything: feature switched off, disconnect. Also closes a silent screen of ours. */
    public static void reset() {
        forgetWorld();
        away.clear();
        names.clear();
        ender = null;
    }

    /**
     * The client moved to another world object on the same connection: another dimension (a disconnect resets
     * first, and a respawn in the same dimension keeps the object). The read entries of the dimension left are put
     * aside, and those of the one entered come back if it was visited before. They keep their age, so their markers
     * show stale until read again; the auto open does not open them again. Work in flight belongs to the old world
     * and is dropped. The ender chest belongs to the player and stays.
     */
    private static void switchWorld(ClientWorld world) {
        if (seen != null) {
            var kept = new ArrayList<Entry>();
            for (var e : entries.values()) if (e.contents != null) kept.add(e);
            if (kept.isEmpty()) away.remove(seen.getRegistryKey());
            else away.put(seen.getRegistryKey(), kept);
        }
        forgetWorld();
        seen = world;
        var back = away.remove(world.getRegistryKey());
        if (back != null) for (var e : back) entries.put(e.key, e);
        orderDirty = true;
    }

    /** Drops what belongs to the current world object: its entries, the work in flight and the shown result. */
    private static void forgetWorld() {
        abortOpening(true);
        entries.clear();
        order.clear();
        asked.clear();
        chunks.clear();
        seen = null;
        busy = false;
        lastUse = null;
        watch = null;
        lastQuery = Query.NONE;
        chunkX = Integer.MIN_VALUE;
        timeouts = 0;
        nbtDeadUntil = 0;
        snapshot = EMPTY;
        queryPace.reset();
        localPace.reset();
        openPace.reset();
    }

    // ---- per tick ---------------------------------------------------------------------------------------

    /** Client thread, every tick while the feature is on. */
    public static void tick(Config cfg) {
        var client = MinecraftClient.getInstance();
        var player = client.player;
        var world = client.world;
        if (player == null || world == null || client.getNetworkHandler() == null) { reset(); return; }
        if (seen != world) switchWorld(world);
        long now = System.currentTimeMillis();
        Source mode = mode(client, player, world, now);
        discover(world, player, cfg.radius());
        maintain(world, player, cfg.radius(), now);
        readShared(world, player, cfg.radius(), now);
        switch (mode) {
            case LOCAL -> readLocal(client, world, cfg, now);
            case NBT -> queryNbt(player, cfg, now);
            case SEEN -> {}
        }
        stepQueue(client, player, now);
        screens(client, player, world, now);
        if (mode == Source.SEEN && cfg.autoOpen()) autoOpen(client, player, world, cfg, now);
        else if (!queue.isEmpty()) abortOpening(true);
        if (now - evalAt >= EVAL_MS || !cfg.query().equals(lastQuery)) evaluate(world, player, cfg, mode, now);
    }

    private static Source mode(MinecraftClient client, ClientPlayerEntity player, ClientWorld world, long now) {
        var server = LocalServer.integrated();
        if (server != null && server.getWorld(world.getRegistryKey()) != null) return Source.LOCAL;
        // ClientPlayerEntity.hasPermissionLevel follows the op level the server announced (entity status 24 to 28).
        if (player.hasPermissionLevel(2) && now >= nbtDeadUntil) return Source.NBT;
        return Source.SEEN;
    }

    // ---- discovery and upkeep ---------------------------------------------------------------------------

    /**
     * Finds containers by walking the loaded client chunks' block entities, a few chunks per tick, nearest first.
     * The client has a block entity for every block that provides one, filled or not, so no block is scanned.
     */
    private static void discover(ClientWorld world, ClientPlayerEntity player, int radius) {
        var at = player.getChunkPos();
        if (at.x != chunkX || at.z != chunkZ || radius != chunkRadius) {
            chunkX = at.x;
            chunkZ = at.z;
            chunkRadius = radius;
            chunks.clear();
            int reach = (radius + 15) / 16;
            for (int dx = -reach; dx <= reach; dx++) for (int dz = -reach; dz <= reach; dz++) chunks.add(ChunkPos.toLong(at.x + dx, at.z + dz));
            chunks.sort(Comparator.comparingLong(c -> {
                long dx = ChunkPos.getPackedX(c) - chunkX, dz = ChunkPos.getPackedZ(c) - chunkZ;
                return dx * dx + dz * dz;
            }));
            chunkCursor = 0;
        }
        if (chunks.isEmpty()) return;
        double r2 = (double) radius * radius;
        var eye = player.getPos();
        for (int n = 0; n < CHUNKS_PER_TICK; n++) {
            long c = chunks.get(chunkCursor++ % chunks.size());
            var chunk = world.getChunkManager().getWorldChunk(ChunkPos.getPackedX(c), ChunkPos.getPackedZ(c));
            if (chunk == null) continue;
            for (var be : chunk.getBlockEntities().values()) {
                Kind kind = Kind.of(be);
                if (kind == null || entries.containsKey(be.getPos().asLong())) continue;
                if (Vec3d.ofCenter(be.getPos()).squaredDistanceTo(eye) > r2) continue;
                add(world, be.getPos(), kind);
            }
        }
    }

    private static Entry add(ClientWorld world, BlockPos pos, Kind kind) {
        BlockPos partner = null;
        var state = world.getBlockState(pos);
        if ((kind == Kind.CHEST || kind == Kind.TRAPPED_CHEST) && state.getBlock() instanceof ChestBlock
                && state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE)
            partner = pos.offset(ChestBlock.getFacing(state)).toImmutable();
        var e = new Entry(pos, kind, partner);
        entries.put(e.key, e);
        orderDirty = true;
        return e;
    }

    /**
     * Keeps the distance order fresh, caps the size, and drops entries whose block entity is gone or became another
     * kind. Entries that were read stay however far away they are, so walking back does not open them again; ones
     * never read are dropped once well outside the radius. An entry in a chunk the client has not loaded is left
     * alone: the client has no block entities there, which says nothing about the block.
     */
    private static void maintain(ClientWorld world, ClientPlayerEntity player, int radius, long now) {
        var eye = player.getPos();
        if (orderDirty || now - orderAt >= ORDER_MS) {
            orderDirty = false;
            orderAt = now;
            order.clear();
            order.addAll(entries.values());
            order.sort(Comparator.comparingDouble(e -> Vec3d.ofCenter(e.pos).squaredDistanceTo(eye)));
            while (order.size() > MAX_ENTRIES) entries.remove(order.remove(order.size() - 1).key);
            double keep = (radius + 16.0) * (radius + 16.0);
            for (var it = order.iterator(); it.hasNext(); ) {
                var e = it.next();
                if (e.contents == null && Vec3d.ofCenter(e.pos).squaredDistanceTo(eye) > keep) { entries.remove(e.key); it.remove(); }
            }
            orderCursor = 0;
        }
        for (int n = 0; n < CHECKS_PER_TICK && !order.isEmpty(); n++) {
            if (orderCursor >= order.size()) orderCursor = 0;
            var e = order.get(orderCursor);
            if (world.getChunkManager().getWorldChunk(e.pos.getX() >> 4, e.pos.getZ() >> 4) == null) { orderCursor++; continue; }
            var be = world.getBlockEntity(e.pos);
            if (be == null || Kind.of(be) != e.kind) { entries.remove(e.key); order.remove(orderCursor); }
            else orderCursor++;
        }
    }

    /** Whether an entry is inside the search radius: only those are re-read, queried or shown. */
    private static boolean inRadius(Entry e, Vec3d eye, int radius) {
        return Vec3d.ofCenter(e.pos).squaredDistanceTo(eye) <= (double) radius * radius;
    }

    /**
     * ClientWorld.updateListeners: a block changed at a position. Another block ends the entry, and so does a chest
     * joining or leaving a double chest, since an entry's partner is fixed. A barrel's lid (BarrelBlock.OPEN) is not
     * a change of its contents: it moves whenever anyone opens the barrel, the auto open's own clicks included, which
     * made every barrel look changed right after it was read (and, in earlier versions, opened again and again).
     * Any other state change only flags the entry.
     */
    public static void blockChanged(BlockPos pos, BlockState old, BlockState now) {
        var e = entries.get(pos.asLong());
        if (e == null) return;
        if (old.getBlock() != now.getBlock() || chestType(old) != chestType(now)) { entries.remove(e.key); order.remove(e); }
        else if (!lidOnly(old, now)) e.dirty = true;
    }

    private static ChestType chestType(BlockState state) {
        return state.contains(ChestBlock.CHEST_TYPE) ? state.get(ChestBlock.CHEST_TYPE) : null;
    }

    /** True when two states of the same block differ in the barrel's OPEN property only. */
    private static boolean lidOnly(BlockState old, BlockState now) {
        return old.contains(BarrelBlock.OPEN) && now.contains(BarrelBlock.OPEN)
                && old.with(BarrelBlock.OPEN, now.get(BarrelBlock.OPEN)) == now;
    }

    /** Campfires and decorated pots: vanilla already sent their items, so the client's block entity is read. */
    private static void readShared(ClientWorld world, ClientPlayerEntity player, int radius, long now) {
        if (now - clientAt < EVAL_MS) return;
        clientAt = now;
        var eye = player.getPos();
        for (var e : order) {
            if (!e.kind.shared || !inRadius(e, eye, radius)) continue;
            var be = world.getBlockEntity(e.pos);
            if (be == null) continue;
            var c = ContainerContents.read(be.createNbt());
            if (!c.equals(e.contents) || e.dirty) e.set(c, now);
            else e.at = now;
        }
    }

    // ---- source 1: integrated server ---------------------------------------------------------------------

    private static void readLocal(MinecraftClient client, ClientWorld world, Config cfg, long now) {
        if (busy && now - busyAt < 5000) return;
        if (!localPace.ready(cfg.intervalMs())) return;
        long refresh = Math.max(500, Math.min(2000, cfg.staleMs() / 2));
        var keys = new ArrayList<Long>();
        var eye = client.player.getPos();
        for (var e : order) {
            if (keys.size() >= LOCAL_BATCH) break;
            if (e.kind.shared || e.kind == Kind.ENDER_CHEST || !inRadius(e, eye, cfg.radius())) continue;
            if (e.contents == null || e.dirty || now - e.at >= refresh) keys.add(e.key);
        }
        boolean wantEnder = ender == null || now - enderAt >= refresh;
        if (keys.isEmpty() && !wantEnder) return;
        var server = LocalServer.integrated();
        if (server == null) return;
        busy = true;
        busyAt = now;
        var dimension = world.getRegistryKey();
        var uuid = client.player.getUuid();
        var batch = List.copyOf(keys);
        // Server thread: reads only, and only chunks that are already loaded. Nothing here touches this class's fields.
        server.execute(() -> {
            var reads = new ArrayList<Read>();
            ContainerContents enderRead = null;
            try {
                var target = server.getWorld(dimension);
                if (target != null) {
                    for (long key : batch) {
                        var pos = BlockPos.fromLong(key);
                        var chunk = target.getChunkManager().getWorldChunk(pos.getX() >> 4, pos.getZ() >> 4);
                        if (chunk == null) continue;
                        var be = chunk.getBlockEntity(pos);
                        reads.add(new Read(key, be == null ? null : ContainerContents.read(be.createNbt())));
                    }
                }
                var host = server.getPlayerManager().getPlayer(uuid);
                if (wantEnder && host != null) {
                    var nbt = new NbtCompound();
                    nbt.put("Items", host.getEnderChestInventory().toNbtList());
                    enderRead = ContainerContents.read(nbt);
                }
            } catch (RuntimeException e) {
                // A failed read leaves the entries as they are; they are tried again on the next batch.
            }
            var done = enderRead;
            client.execute(() -> finishLocal(world, reads, done));
        });
    }

    /** Client thread: applies a batch the server thread read. A batch for another world is dropped. */
    private static void finishLocal(ClientWorld world, List<Read> reads, ContainerContents enderRead) {
        busy = false;
        if (seen != world) return;
        long now = System.currentTimeMillis();
        for (var r : reads) {
            var e = entries.get(r.key());
            if (e == null) continue;
            if (r.contents() == null) { entries.remove(e.key); order.remove(e); }
            else e.set(r.contents(), now);
        }
        if (enderRead != null) { ender = enderRead; enderAt = now; }
    }

    // ---- source 2: block NBT queries ---------------------------------------------------------------------

    private static void queryNbt(ClientPlayerEntity player, Config cfg, long now) {
        var expired = asked.entrySet().iterator();
        while (expired.hasNext()) {
            var a = expired.next();
            if (now - a.getValue().at() < QUERY_TIMEOUT_MS) continue;
            expired.remove();
            if (++timeouts >= 3) { nbtDeadUntil = now + NBT_DEAD_MS; timeouts = 0; asked.clear(); return; }
        }
        int budget = Math.min(queryPace.due(cfg.intervalMs(), QUERY_CAP), MAX_IN_FLIGHT - asked.size());
        if (budget <= 0) return;
        long refresh = Math.max(2000, cfg.staleMs() / 2L);
        var eye = player.getPos();
        // Containers never read come first, then the oldest data, each group nearest first.
        // Risk: vanilla answers a query by reading the block entity with chunk loading allowed, so a query for a far
        // remembered entry could make the server load its chunk; only entries inside the radius are asked for.
        for (int pass = 0; pass < 2 && budget > 0; pass++) {
            for (var e : order) {
                if (budget <= 0) break;
                if (e.kind.shared || e.kind == Kind.ENDER_CHEST || e.refusedUntil > now || now - e.queryAt < QUERY_TIMEOUT_MS
                        || !inRadius(e, eye, cfg.radius())) continue;
                boolean fresh = e.contents != null && !e.dirty && now - e.at < refresh;
                if (pass == 0 ? e.contents != null : fresh) continue;
                int id = nextId++;
                if (nextId > ID_LAST) nextId = ID_FIRST;
                e.queryAt = now;
                asked.put(id, new Asked(e, now));
                player.networkHandler.sendPacket(new QueryBlockNbtC2SPacket(id, e.pos));
                budget--;
            }
        }
    }

    /**
     * ClientPlayNetworkHandler.onNbtQueryResponse, client thread: takes the answer to one of our queries.
     * Returns false for ids that are not ours, which vanilla's DataQueryHandler then handles as usual.
     * A null tag means the server has no block entity there any more.
     */
    public static boolean answer(int transactionId, NbtCompound nbt) {
        var a = asked.remove(transactionId);
        if (a == null) return false;
        timeouts = 0;
        var e = a.entry();
        if (entries.get(e.key) != e) return true;
        if (nbt == null) { entries.remove(e.key); order.remove(e); }
        else e.set(ContainerContents.read(nbt), System.currentTimeMillis());
        return true;
    }

    // ---- source 3: screens the player sees, and the optional auto open ------------------------------------

    /** Every tick: remembers a screen the player has open. The auto open's silent screens are not the player's. */
    private static void screens(MinecraftClient client, ClientPlayerEntity player, ClientWorld world, long now) {
        ScreenHandler handler = player.currentScreenHandler;
        if (handler == player.playerScreenHandler) { watch = null; return; }
        if (queue.byId(handler.syncId) != null) return;
        // Revision 0 means no InventoryS2CPacket filled it yet; its slots are all empty, which must not be recorded.
        if (handler.getRevision() == 0) return;
        if (watch == null || watch.syncId() != handler.syncId) {
            watch = new Watch(handler.syncId, screenTarget(client, world, handler, now), new int[] {0});
        }
        if (watch.pos() == null) return;
        int hash = hash(handler, player);
        if (hash == watch.hash()[0]) return;
        watch.hash()[0] = hash;
        store(world, player, watch.pos(), handler, now);
    }

    /** The block a manual click opened this screen from: the last use within three seconds, if its container type fits. */
    private static BlockPos screenTarget(MinecraftClient client, ClientWorld world, ScreenHandler handler, long now) {
        var use = lastUse;
        if (use == null || use.world() != world || now - use.at() > 3000) return null;
        var kind = Kind.of(world.getBlockEntity(use.pos()));
        return kind != null && fits(kind, handler.getType()) ? use.pos() : null;
    }

    /** Whether a screen handler type is the one this container kind opens. */
    private static boolean fits(Kind kind, ScreenHandlerType<?> type) {
        return switch (kind) {
            case CHEST, TRAPPED_CHEST, BARREL, ENDER_CHEST -> type == ScreenHandlerType.GENERIC_9X3 || type == ScreenHandlerType.GENERIC_9X6;
            case SHULKER_BOX -> type == ScreenHandlerType.SHULKER_BOX;
            case HOPPER -> type == ScreenHandlerType.HOPPER;
            case DROPPER, DISPENSER -> type == ScreenHandlerType.GENERIC_3X3;
            case FURNACE -> type == ScreenHandlerType.FURNACE;
            case BLAST_FURNACE -> type == ScreenHandlerType.BLAST_FURNACE;
            case SMOKER -> type == ScreenHandlerType.SMOKER;
            case BREWING_STAND -> type == ScreenHandlerType.BREWING_STAND;
            case CRAFTER -> type == ScreenHandlerType.CRAFTER_3X3;
            case LECTERN -> type == ScreenHandlerType.LECTERN;
            default -> false;
        };
    }

    /** The container's own slots, in order, without the player's inventory and the crafter's predicted result. */
    private static List<ItemStack> ownStacks(ScreenHandler handler, ClientPlayerEntity player) {
        var out = new ArrayList<ItemStack>();
        for (Slot slot : handler.slots) {
            Inventory inventory = slot.inventory;
            if (inventory == player.getInventory() || slot instanceof CrafterOutputSlot) continue;
            out.add(slot.getStack());
        }
        return out;
    }

    private static int hash(ScreenHandler handler, ClientPlayerEntity player) {
        int h = 1;
        for (var stack : ownStacks(handler, player)) {
            h = 31 * h + (stack.isEmpty() ? 0 : net.minecraft.item.Item.getRawId(stack.getItem()) * 131 + stack.getCount());
            if (stack.hasNbt()) h = 31 * h + stack.getNbt().hashCode();
        }
        return h;
    }

    /**
     * Writes a screen's container slots into the entry of the block it belongs to. A double chest's 54 slots are
     * the right half's 27 followed by the left half's 27 (DoubleBlockProperties.toPropertySource: the FIRST type,
     * ChestType.RIGHT, is the first inventory of the DoubleInventory), so each half gets its own entry.
     */
    private static void store(ClientWorld world, ClientPlayerEntity player, BlockPos pos, ScreenHandler handler, long now) {
        var stacks = ownStacks(handler, player);
        var be = world.getBlockEntity(pos);
        Kind kind = Kind.of(be);
        if (kind == null) return;
        if (kind == Kind.ENDER_CHEST) { ender = contents(stacks); enderAt = now; return; }
        var entry = entries.get(pos.asLong());
        if (entry == null) entry = add(world, pos, kind);
        if (entry.partner != null && stacks.size() == 54) {
            boolean right = world.getBlockState(pos).get(ChestBlock.CHEST_TYPE) == ChestType.RIGHT;
            var first = contents(stacks.subList(0, 27));
            var second = contents(stacks.subList(27, 54));
            entry.set(right ? first : second, now);
            var other = entries.get(entry.partner.asLong());
            if (other == null && Kind.of(world.getBlockEntity(entry.partner)) != null)
                other = add(world, entry.partner, Kind.of(world.getBlockEntity(entry.partner)));
            if (other != null) other.set(right ? second : first, now);
        } else {
            entry.set(contents(stacks), now);
        }
    }

    private static ContainerContents contents(List<ItemStack> stacks) {
        var list = new ArrayList<NbtCompound>();
        for (var stack : stacks) if (!stack.isEmpty()) list.add(stack.writeNbt(new NbtCompound()));
        return ContainerContents.ofStacks(list);
    }

    // ---- auto open -----------------------------------------------------------------------------------------

    /**
     * Clicks containers within reach, when the player is doing nothing else. The click is the one a player
     * makes (ClientPlayerInteractionManager.interactBlock), so reach, the held item rules and the server's
     * checks stay vanilla: ServerPlayNetworkHandler.onPlayerInteractBlock wants the block center within 6 blocks.
     * Only blocks that open a screen are clicked; chiseled bookshelves, jukeboxes, campfires and pots change when
     * used and are left alone. Containers whose loot is not generated are skipped, since opening one rolls it.
     * Each container is opened once: one with any data, old or flagged by a block change, is not opened
     * again; its marker shows stale until the player opens it, and turning the feature off and on reads everything
     * anew. Re-opening by age made the auto open cycle through a storage room without end.
     * Up to cfg.openFlight() clicks are outstanding at once (the first is the one-per-round-trip case): the screen
     * of a click that was answered is closed in stepQueue in the tick it was read, and the next click goes out in
     * that same tick, after the pause setting. A click of the player's own within PLAYER_CLICK_MS holds everything.
     */
    private static void autoOpen(MinecraftClient client, ClientPlayerEntity player, ClientWorld world, Config cfg, long now) {
        if (client.currentScreen != null || client.interactionManager == null) return;
        // Only the auto open's own silent screens may be current: any other open screen is the player's.
        if (player.currentScreenHandler != player.playerScreenHandler && queue.byId(player.currentScreenHandler.syncId) == null) return;
        if (player.isUsingItem() || player.isSpectator()
                || client.interactionManager.isBreakingBlock() || client.options.useKey.isPressed() || client.options.attackKey.isPressed()) return;
        // A sneaking click with an item in hand skips the block's own use and would place or use the item instead.
        if (player.shouldCancelInteraction() && !(player.getMainHandStack().isEmpty() && player.getOffHandStack().isEmpty())) return;
        if (playerClicked(now)) return;
        int free = Math.min(Math.max(1, cfg.openFlight()), MAX_FLIGHT) - queue.unread();
        if (free <= 0) return;
        var eye = player.getEyePos();
        var picks = new ArrayList<Entry>();
        var taken = new HashSet<Long>();
        boolean enderQueued = false;
        for (var slot : queue.all()) enderQueued |= slot.item.kind == Kind.ENDER_CHEST;
        for (var e : order) {
            if (picks.size() >= free) break;
            if (!e.kind.screen || e.refusedUntil > now) continue;
            // Read once is enough; this also skips loot that was never rolled (its contents are LOOT, not null).
            if (e.contents != null) continue;
            if (e.kind == Kind.ENDER_CHEST && (enderQueued || ender != null)) continue;
            // Both halves of a double chest open the same screen, so only one of them is clicked.
            if (queue.has(e.key) || taken.contains(e.key) || e.partner != null && (queue.has(e.partner.asLong()) || taken.contains(e.partner.asLong()))) continue;
            if (eye.squaredDistanceTo(Vec3d.ofCenter(e.pos)) > OPEN_REACH_SQ || !opens(world, e)) continue;
            picks.add(e);
            taken.add(e.key);
            enderQueued |= e.kind == Kind.ENDER_CHEST;
        }
        if (picks.isEmpty()) return;
        int clicks = openPace.due(cfg.openPauseMs(), picks.size());
        for (int i = 0; i < clicks; i++) click(client, player, picks.get(i), eye, now);
    }

    /** One right click on the container, as the player would make it, queued so the answers can be paired to it. */
    private static void click(MinecraftClient client, ClientPlayerEntity player, Entry e, Vec3d eye, long now) {
        Vec3d center = Vec3d.ofCenter(e.pos);
        Direction face = Direction.getFacing(eye.x - center.x, eye.y - center.y, eye.z - center.z);
        var hit = new BlockHitResult(center.add(face.getOffsetX() * .5, face.getOffsetY() * .5, face.getOffsetZ() * .5), face, e.pos, false);
        queue.add(new Opened(e.pos, e.kind), e.key, e.pos.offset(face).asLong(), now);
        selfClick = true;
        try { client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit); } finally { selfClick = false; }
    }

    /** Whether the player clicked a block lately: their screen may be on its way, and a close of ours would hit it. */
    private static boolean playerClicked(long now) {
        var use = lastUse;
        return use != null && now - use.at() < PLAYER_CLICK_MS;
    }

    /** Whether vanilla would open this container now; a refused click only wastes a packet and makes a sound. */
    private static boolean opens(ClientWorld world, Entry e) {
        var state = world.getBlockState(e.pos);
        switch (e.kind) {
            case CHEST, TRAPPED_CHEST:
                // ChestBlock.createScreenHandlerFactory: a solid block or a cat on top of either half blocks it.
                return !ChestBlock.isChestBlocked(world, e.pos) && (e.partner == null || !ChestBlock.isChestBlocked(world, e.partner));
            case ENDER_CHEST:
                // EnderChestBlock.onUse: a solid block above refuses.
                return !world.getBlockState(e.pos.up()).isSolidBlock(world, e.pos.up());
            case SHULKER_BOX:
                // ShulkerBoxBlock.canOpen: a closed box needs room for its lid.
                if (!(world.getBlockEntity(e.pos) instanceof ShulkerBoxBlockEntity box) || !(state.getBlock() instanceof ShulkerBoxBlock)) return false;
                return box.getAnimationStage() != ShulkerBoxBlockEntity.AnimationStage.CLOSED
                        || world.isSpaceEmpty(ShulkerEntity.calculateBoundingBox(state.get(ShulkerBoxBlock.FACING), 0f, .5f).offset(e.pos).contract(1.0E-6));
            case LECTERN:
                // LecternBlock.onUse opens only with a book on it; without one the click would try to place the held item.
                return state.getBlock() instanceof LecternBlock && state.get(LecternBlock.HAS_BOOK);
            default:
                return true;
        }
    }

    /**
     * Every tick while clicks are outstanding: gives up on the ones the server never answered, and closes the newest
     * screen once it was read. Older read screens are closed by the server itself when the next click opens another
     * one (ServerPlayerEntity.openHandledScreen sends CloseScreen first), which closed() takes silently.
     * The close is the packet a closing screen sends; the server ignores its sync id and closes whatever screen is
     * open (ServerPlayNetworkHandler.onCloseHandledScreen), so it is only sent while our silent screen is the one
     * the client holds and the player has not clicked, never over a screen of the player's.
     */
    private static void stepQueue(MinecraftClient client, ClientPlayerEntity player, long now) {
        if (queue.isEmpty()) return;
        // The player opened a screen of their own: the server closed ours when it opened theirs.
        if (client.currentScreen != null) { abortOpening(false); return; }
        for (var slot : queue.all()) {
            if (slot.stage == OpenQueue.Stage.READ || now - slot.sentAt <= OPEN_TIMEOUT_MS) continue;
            // Locked, blocked or lost: remember that, and drop the whole queue because the pairing can no longer be trusted.
            var e = entries.get(slot.item.pos.asLong());
            if (e != null) e.refusedUntil = now + REFUSED_MS;
            abortOpening(true);
            return;
        }
        var last = queue.last();
        if (last.stage != OpenQueue.Stage.READ || playerClicked(now)) return;
        queue.remove(last);
        if (last.item.handler != null && player.currentScreenHandler == last.item.handler) {
            player.networkHandler.sendPacket(new CloseHandledScreenC2SPacket(last.syncId));
            player.currentScreenHandler = player.playerScreenHandler;
        }
    }

    /**
     * Forgets every outstanding click. With closeServer the screen the client still holds from the queue is closed
     * on the server too (when that is safe, see stepQueue); without it the server already closed ours.
     */
    private static void abortOpening(boolean closeServer) {
        if (queue.isEmpty()) return;
        var player = MinecraftClient.getInstance().player;
        if (player != null) {
            boolean ours = false;
            for (var slot : queue.all()) ours |= slot.item.handler != null && slot.item.handler == player.currentScreenHandler;
            if (ours) {
                if (closeServer && player.networkHandler != null && !playerClicked(System.currentTimeMillis()))
                    player.networkHandler.sendPacket(new CloseHandledScreenC2SPacket(player.currentScreenHandler.syncId));
                player.currentScreenHandler = player.playerScreenHandler;
            }
        }
        queue.clear();
    }

    /**
     * ClientPlayNetworkHandler.onOpenScreen, client thread: when the auto open is waiting for a screen of this
     * kind, builds its handler without a Screen, so nothing flickers open, and tells the mixin to skip vanilla.
     * HandledScreens.open would create the Screen and set currentScreenHandler; only the second is wanted here.
     * The screen belongs to the oldest click not yet ended by its block update (OpenQueue), and only when the kind
     * fits.
     */
    public static boolean claim(OpenScreenS2CPacket packet) {
        var client = MinecraftClient.getInstance();
        var player = client.player;
        var head = queue.awaiting();
        if (head == null || head.stage != OpenQueue.Stage.SENT || player == null || client.currentScreen != null) return false;
        // Risk: a screen the player clicked for after this click was sent is theirs and must open normally, not be
        // read and closed silently.
        var use = lastUse;
        if (use != null && use.at() >= head.sentAt) return false;
        ScreenHandlerType<?> type = packet.getScreenHandlerType();
        if (type == null) return false;
        var slot = queue.open(packet.getSyncId(), item -> fits(item.kind, type));
        if (slot == null) return false;
        slot.item.handler = type.create(packet.getSyncId(), player.getInventory());
        player.currentScreenHandler = slot.item.handler;
        return true;
    }

    /**
     * ClientPlayNetworkHandler.onInventory, client thread, before vanilla: the contents of one of our silent screens.
     * Read here, in packet order, because the server's CloseScreen for it can follow in the same batch of packets,
     * before the next client tick would look at the handler.
     */
    public static void inventory(InventoryS2CPacket packet) {
        var slot = queue.byId(packet.getSyncId());
        var client = MinecraftClient.getInstance();
        if (slot == null || slot.stage != OpenQueue.Stage.OPEN || slot.item.handler == null || client.player == null || client.world == null) return;
        slot.stage = OpenQueue.Stage.READ;
        try {
            slot.item.handler.updateSlotStacks(packet.getRevision(), packet.getContents(), packet.getCursorStack());
        } catch (RuntimeException unreadable) {
            // A packet that does not fit the handler (another mod's screen): nothing is stored for this container.
            return;
        }
        store(client.world, client.player, slot.item.pos, slot.item.handler, System.currentTimeMillis());
    }

    /**
     * ClientPlayNetworkHandler.onCloseScreen, client thread: the server closed a screen. Returns true for one of our
     * silent screens, which the mixin then keeps from vanilla: it would close whatever screen the player has open.
     */
    public static boolean closed(int syncId) {
        var slot = queue.byId(syncId);
        if (slot == null) return false;
        queue.remove(slot);
        var player = MinecraftClient.getInstance().player;
        if (player != null && slot.item.handler != null && player.currentScreenHandler == slot.item.handler)
            player.currentScreenHandler = player.playerScreenHandler;
        return true;
    }

    /**
     * ClientPlayNetworkHandler.onBlockUpdate, client thread, before vanilla applies it: the server ends every
     * handled interact with a block update at the clicked position (ServerPlayNetworkHandler.onPlayerInteractBlock).
     * One that ends a click which never got a screen means the server refused it, which is known at once instead of
     * after the timeout. A refusal echoes the block unchanged, so an update that changes the block of a click still
     * waiting for its screen is another change (a barrel's lid closing late after an earlier open, a furnace
     * lighting) and is let through; taken for a refusal, it dropped the click and the screen that followed opened in
     * front of the player, which also stopped the auto open. A refusal whose echo differs waits for the timeout.
     */
    public static void blockUpdate(BlockPos pos, BlockState state) {
        var head = queue.awaiting();
        var world = MinecraftClient.getInstance().world;
        if (head != null && head.stage == OpenQueue.Stage.SENT && head.pos == pos.asLong()
                && world != null && world.getBlockState(pos) != state) return;
        var slot = queue.ended(pos.asLong());
        if (slot == null || slot.stage != OpenQueue.Stage.SENT) return;
        var e = entries.get(slot.item.pos.asLong());
        if (e != null) e.refusedUntil = System.currentTimeMillis() + REFUSED_MS;
        queue.remove(slot);
    }

    // ---- results ---------------------------------------------------------------------------------------------

    private static String nameOf(String id) {
        return names.computeIfAbsent(id, key -> {
            var ident = Identifier.tryParse(key);
            return ident != null && Registries.ITEM.containsId(ident) ? Registries.ITEM.get(ident).getName().getString() : key;
        });
    }

    private static ContainerContents contentsOf(Entry e) { return e.kind == Kind.ENDER_CHEST ? ender : e.contents; }
    private static long atOf(Entry e) { return e.kind == Kind.ENDER_CHEST ? enderAt : e.at; }

    /** Rebuilds the result snapshot: counts per container, double chests joined, the nearest few of each group. */
    private static void evaluate(ClientWorld world, ClientPlayerEntity player, Config cfg, Source mode, long now) {
        evalAt = now;
        if (!cfg.query().equals(lastQuery)) lastQuery = cfg.query();
        String language = MinecraftClient.getInstance().getLanguageManager().getLanguage();
        if (!language.equals(namesLanguage)) { names.clear(); namesLanguage = language; }
        var eye = player.getPos();
        double r2 = (double) cfg.radius() * cfg.radius();
        var matches = new ArrayList<Result>();
        var unknown = new ArrayList<Result>();
        int known = 0, total = 0;
        for (var e : order) {
            Vec3d center = Vec3d.ofCenter(e.pos);
            double d2 = center.squaredDistanceTo(eye);
            if (d2 > r2) continue;
            Entry other = e.partner == null ? null : entries.get(e.partner.asLong());
            if (other != null && e.key > other.key) continue;
            total++;
            int parts = e.partner == null ? 1 : 2, have = 0;
            boolean stale = false, loot = false;
            ContainerContents sum = ContainerContents.EMPTY;
            for (var part : new Entry[] {e, other}) {
                if (part == null) continue;
                var c = contentsOf(part);
                if (c == null) continue;
                if (c.lootPending()) { loot = true; continue; }
                have++;
                sum = ContainerContents.merge(sum, c);
                if (part.dirty || now - atOf(part) > cfg.staleMs()) stale = true;
            }
            double distance = Math.sqrt(d2);
            if (have == 0) {
                if (cfg.showUnknown()) unknown.add(new Result(e.pos, e.partner, e.kind, 0, State.UNKNOWN, false, loot, distance));
                continue;
            }
            known++;
            int count = sum.count(cfg.query(), ContainerSearch::nameOf);
            if (count > 0) matches.add(new Result(e.pos, e.partner, e.kind, count, stale ? State.STALE : State.FRESH, have < parts, loot, distance));
        }
        Comparator<Result> nearest = Comparator.comparingDouble(Result::distance);
        matches.sort(nearest);
        unknown.sort(nearest);
        int limit = cfg.limit();
        snapshot = new Snapshot(List.copyOf(matches.subList(0, Math.min(limit, matches.size()))),
                List.copyOf(unknown.subList(0, Math.min(limit, unknown.size()))), known, total, mode);
    }
}
