package tw.yuyue.modularcircuit.play;

import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EntityPose;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Util;
import net.minecraft.util.math.*;
import net.minecraft.world.EmptyBlockView;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.core.CommandKeys;
import tw.yuyue.modularcircuit.play.note.*;
import tw.yuyue.modularcircuit.visual.Draw;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * Note block stage builder (2.1, child feature notebot_stage of Notebot): plans the note blocks the selected song
 * still lacks around the spot the player stands on (StagePlan), shows them as a preview, and after the build key
 * places them from the inventory; a later cleanup breaks only the blocks it placed.
 * Flow: switching the feature on plans at the song's remembered stage (same world and dimension, within 64 blocks)
 * or where the player stands, with the corridor behind the player; notebot_stage_here plans again where the player
 * stands; notebot_stage_build starts or stops placing; notebot_stage_clear asks once, then breaks what the stage
 * placed (the second press within 5 s confirms). The stage's spot, corridor and placed blocks are remembered per song
 * in SongSettings.
 * Placing: bases first, one instrument at a time (fewer item swaps), then the note blocks, nearest first, paced by
 * interval_ms. A base goes against a neighbour face when one can be clicked, otherwise into the air (Act.placeInAir:
 * the vanilla rule that a click on a replaceable block places there); a note block goes on top of its base, which
 * gives it its instrument (NoteBlock.getStateWithInstrument reads the block below). Survival takes the items from the
 * inventory: a hotbar stack is selected, a stack elsewhere is swapped into one work slot (SWAP click, as the number
 * keys do in the inventory screen) and swapped back afterwards. Creative puts the items into the work slot through
 * the creative inventory (clickCreativeStack, which a vanilla server accepts in creative only), note blocks already
 * tuned to their planned note (BlockStateTag, applied by BlockItem.placeFromNbt), and puts the slot's own item back
 * when done. A placement the server refuses is tried at most 4 times.
 * Cleanup: Mining.mineStep with the best hotbar tool; blocks that need a tool the hotbar lacks are left, so nothing
 * is broken without its drop.
 * Rules: preview before placing, nothing broken while building, the player's own input wins (SiteWork.paused,
 * Control), no blocks next to other redstone components (StagePlan). Notebot waits while this builds or cleans
 * (busy) and starts over with the new blocks; play_when_built turns it on after a finished build.
 * Depends on: Notebot (song, settings, registrar), StagePlan, Assign, SongSettings, Tuner (scan, names), Act,
 * SiteWork (paused), Gear (inventory pacing), Mining (breaking), Pace, Control, CommandKeys.here, visual.Draw.
 * Client thread only.
 */
final class NoteStage implements ToggleFeature, WorldRenderer {
    enum Mode { PREVIEW, BUILDING, CLEANING }

    /** The plan on screen: for which song and spot, the slots, what found no room, what was already there. */
    record Plan(String song, String world, String dimension, BlockPos anchor, Direction corridor,
                List<StagePlan.Slot> slots, List<StagePlan.Need> unplaced, int existing, int keys) {}

    /** Blocks still to place by instrument, the note blocks, and what the inventory holds (creative: unlimited). */
    record Materials(EnumMap<Voice, Integer> bases, int notes, EnumMap<Voice, Integer> haveBases, int haveNotes, boolean creative) {
        int missingNotes() { return creative ? 0 : Math.max(0, notes - haveNotes); }
        int missing(Voice v) { return creative ? 0 : Math.max(0, bases.getOrDefault(v, 0) - haveBases.getOrDefault(v, 0)); }
    }

    private static final int BURST = 4, MAX_ATTEMPTS = 4, REMEMBER_RANGE = 64;
    private static final long CONFIRM_MS = 5000, SAVE_EVERY_MS = 2000;
    /** Outline colour per voice, in Voice order; harp, the most common, is violet: white vanished against sky and snow. */
    private static final int[] COLORS = {0xC792EA, 0x8A8F99, 0xE3D08A, 0xA8E1F0, 0x9C6B3E, 0x8FB3D9, 0xF2C94C, 0xE07A7A,
            0x9AD0EC, 0xF2E6C9, 0xC0C7D0, 0x7A5A44, 0xE89A3C, 0x5DD39E, 0xD9C36A, 0xFFE38A};
    /** Creative: the base placed for each voice when the hotbar holds none, in Voice order. */
    private static final Item[] CREATIVE_BASE = {Items.DIRT, Items.STONE, Items.SAND, Items.GLASS, Items.OAK_PLANKS,
            Items.CLAY, Items.GOLD_BLOCK, Items.WHITE_WOOL, Items.PACKED_ICE, Items.BONE_BLOCK, Items.IRON_BLOCK,
            Items.SOUL_SAND, Items.PUMPKIN, Items.EMERALD_BLOCK, Items.HAY_BLOCK, Items.GLOWSTONE};

    private final Setting<Integer> interval = millis("interval_ms", 50, 20, 1000);
    private final Setting<Boolean> corridor = bool("corridor", true);
    private final Setting<Boolean> playWhenBuilt = bool("play_when_built", true);
    private final Setting<Boolean> labels = bool("labels", true);

    private final Notebot bot;
    final ActionFeature build = child("notebot_stage_build", this::toggleBuild);
    final ActionFeature here = child("notebot_stage_here", this::recenter);
    final ActionFeature clear = child("notebot_stage_clear", this::toggleClear);

    private boolean active;
    private Mode mode = Mode.PREVIEW;
    private Plan plan;
    /** Why there is no plan (song missing or unreadable), or null; for which song, and when to try again. */
    private Text planError;
    private String errorSong = "";
    private long retryAt;
    private ClientWorld seen;
    private final Pace pace = new Pace();
    private final Map<BlockPos, Integer> attempts = new HashMap<>();
    private final Map<BlockPos, Long> backoff = new HashMap<>();
    /** Voices whose base ran out during this build (survival). */
    private final Set<Voice> lacking = EnumSet.noneOf(Voice.class);
    private boolean notesLacking;
    /** What the stage placed for the planned song, kept in SongSettings. */
    private final List<SongSettings.Placed> placed = new ArrayList<>();
    private boolean placedDirty;
    private long lastSave, armedClear, lastHint;
    private int placedThisRun, skippedThisRun;
    // Item handling while building: the work slot, the inventory slot its item went to, and what to restore.
    private int workSlot = -1, swappedFrom = -1, previousSlot = -1;
    private ItemStack creativeOriginal;
    /** Cleanup: blocks left because the hotbar has no tool that drops them, or the client refused to mine them. */
    private final Set<BlockPos> leftAlone = new HashSet<>();

    NoteStage(Notebot bot) {
        this.bot = bot;
        Mining.stage = this;
    }

    private ActionFeature child(String id, Runnable run) {
        return new ActionFeature() {
            public String id() { return id; }
            public String category() { return "other"; }
            public String subcategory() { return "building"; }
            public boolean listed() { return false; }
            public String parentId() { return "notebot_stage"; }
            public boolean requiresWorld() { return true; }
            public void execute() { run.run(); }
        };
    }

    public String id() { return "notebot_stage"; }
    public String category() { return "other"; }
    public String subcategory() { return "building"; }
    public String parentId() { return "notebot"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(interval, corridor, playWhenBuilt, labels); }

    public void onEnable() {
        active = true;
        mode = Mode.PREVIEW;
        seen = null;
        plan = null;
    }

    public void onDisable() {
        if (mode != Mode.PREVIEW) stopWork();
        active = false;
        plan = null;
        planError = null;
    }

    boolean active() { return active; }
    Mode mode() { return mode; }
    /** Mining.automating: the cleanup holds its survival breaks while attack is up. */
    boolean cleaning() { return mode == Mode.CLEANING; }
    Plan plan() { return plan; }
    Text planError() { return planError; }
    /** Notebot waits while blocks are placed or broken. */
    boolean busy() { return active && mode != Mode.PREVIEW; }

    /** Turns the preview on from the setup screen; the registrar runs onEnable. */
    void show() { if (!active) bot.registrar.setEnabled(this, true); }

    /** The song's arrangement or settings changed: plan again at the same spot. */
    void refresh() {
        if (active && plan != null && mode == Mode.PREVIEW) replan(plan.anchor(), plan.corridor(), false);
    }

    // ---- tick ------------------------------------------------------------------------------------------------

    public void tick() {
        var client = MinecraftClient.getInstance();
        var world = client.world;
        var player = client.player;
        if (world == null || player == null || client.interactionManager == null) return;
        long now = Util.getMeasuringTimeMs();
        if (world != seen) {
            if (mode != Mode.PREVIEW) stopWork();
            seen = world;
            plan = null;
            planError = null;
        }
        // Plan when there is none, when another song was chosen, and again a while after an unreadable song.
        String song = bot.songName();
        if (mode == Mode.PREVIEW && (plan != null ? !plan.song().equals(song) : planError == null || !song.equals(errorSong) || now >= retryAt))
            start(player);
        if (placedDirty && now - lastSave >= SAVE_EVERY_MS) saveMemory();
        backoff.values().removeIf(at -> now >= at);
        if (mode == Mode.BUILDING) buildTick(client, player, world, now);
        else if (mode == Mode.CLEANING) cleanTick(client, player, world, now);
    }

    /** Plans at the remembered stage of the song when it is near, otherwise where the player stands. */
    private void start(ClientPlayerEntity player) {
        String song = bot.songName();
        var memory = bot.songSettings.stage(song);
        var world = MinecraftClient.getInstance().world;
        placed.clear();
        if (memory != null && memory.world().equals(CommandKeys.here()) && memory.dimension().equals(dimension(world))) {
            placed.addAll(memory.placed());
            var anchor = new BlockPos(memory.x(), memory.y(), memory.z());
            if (anchor.isWithinDistance(player.getBlockPos(), REMEMBER_RANGE)) {
                replan(anchor, Direction.byId(memory.facing()), true);
                if (plan != null) Tuner.chat("mc.ui.notebot_stage_remembered", anchor.getX(), anchor.getY(), anchor.getZ());
                return;
            }
        }
        replan(player.getBlockPos(), corridorFor(player), true);
    }

    private static Direction corridorFor(ClientPlayerEntity player) { return player.getHorizontalFacing().getOpposite(); }

    /** notebot_stage_here: plans again where the player stands, keeping what the stage placed before. */
    void recenter() {
        var player = MinecraftClient.getInstance().player;
        if (!active) { show(); return; }
        if (player == null || mode != Mode.PREVIEW) return;
        replan(player.getBlockPos(), corridorFor(player), true);
    }

    /** Builds the plan for the selected song at anchor; report: the plan summary goes to chat. */
    private void replan(BlockPos anchor, Direction way, boolean report) {
        var client = MinecraftClient.getInstance();
        var world = client.world;
        var player = client.player;
        if (world == null || player == null) return;
        String song = bot.songName();
        planError = null;
        errorSong = song;
        Notebot.Prepared prepared;
        try {
            prepared = bot.prepare(song);
            if (prepared == null) planError = Text.translatable("mc.ui.notebot_missing", song);
            else if (prepared.fit().notes().isEmpty()) planError = Text.translatable("mc.ui.notebot_empty");
        } catch (SongFormatException e) {
            planError = Text.translatable("mc.ui.notebot_error_" + e.key(), e.detail());
            prepared = null;
        } catch (IOException e) {
            planError = Text.translatable("mc.ui.book_bot_error", e.getClass().getSimpleName());
            prepared = null;
        }
        if (planError != null) {
            plan = null;
            retryAt = Util.getMeasuringTimeMs() + 5000;
            if (report) Act.tell("mc.ui.notebot_stage_error", planError);
            return;
        }
        var uses = prepared.uses();
        double eyeHeight = player.getEyeHeight(EntityPose.STANDING), reach = Act.reach();
        var eye = Vec3d.of(anchor).add(.5, eyeHeight, .5);
        var positions = new ArrayList<BlockPos>();
        var blocks = new ArrayList<Assign.Block>();
        Tuner.scan(world, eye, Math.min(reach, Math.sqrt(Act.SERVER_REACH_SQ)), positions, blocks);
        var assigned = Assign.assign(uses, blocks);
        var needs = new ArrayList<StagePlan.Need>();
        for (var k : assigned.missing()) needs.add(new StagePlan.Need(k.voice(), k.note(), uses.get(k)));
        int cx = corridor.get() ? way.getOffsetX() : 0, cz = corridor.get() ? way.getOffsetZ() : 0;
        var spot = new StagePlan.Spot(anchor.getX(), anchor.getY(), anchor.getZ(), eyeHeight, reach, cx, cz);
        var result = StagePlan.plan(spot, needs, new View(world));
        plan = new Plan(song, CommandKeys.here(), dimension(world), anchor.toImmutable(), way, result.slots(), result.unplaced(),
                assigned.blocks().size(), uses.size());
        if (report) summary();
    }

    private static String dimension(ClientWorld world) { return world.getRegistryKey().getValue().toString(); }

    /** Chat: what the plan adds, what found no room, and the materials (with inventory counts in survival). */
    void summary() {
        if (plan == null) return;
        Tuner.chat("mc.ui.notebot_stage_plan", plan.slots().size(), plan.existing(), plan.keys(), plan.unplaced().size(),
                plan.anchor().getX(), plan.anchor().getY(), plan.anchor().getZ());
        var m = materials();
        if (m == null) return;
        if (m.notes() > 0) Tuner.chat(m.creative() ? "mc.ui.notebot_stage_need_creative" : "mc.ui.notebot_stage_need",
                Text.translatable("block.minecraft.note_block"), m.notes(), m.haveNotes());
        for (var e : m.bases().entrySet())
            Tuner.chat(m.creative() ? "mc.ui.notebot_stage_need_creative" : "mc.ui.notebot_stage_need",
                    Text.translatable("mc.ui.notebot_stage_base", Tuner.baseHint(e.getKey()), Tuner.voiceName(e.getKey())),
                    e.getValue(), m.haveBases().getOrDefault(e.getKey(), 0));
        if (!plan.unplaced().isEmpty()) Tuner.chat("mc.ui.notebot_stage_room");
        if (m.notes() == 0 && m.bases().isEmpty()) return;
        // The next step, naming the build key (or where its button is while no key is bound).
        boolean lacking = !m.creative() && (m.missingNotes() > 0 || m.bases().keySet().stream().anyMatch(v -> m.missing(v) > 0));
        Tuner.chat(lacking ? "mc.ui.notebot_stage_next_gather" : "mc.ui.notebot_stage_next_build", keyHint(build));
    }

    /** A stage action's key for chat hints, or where its button is when no key is bound. */
    private Text keyHint(ActionFeature action) {
        String key = bot.registrar.key(action);
        if (key == null || key.isBlank())
            return Text.translatable("mc.ui.notebot_stage_key_none", Text.translatable("mc.feature." + action.id() + ".name"));
        return Text.literal(key.replace(",", " + "));
    }

    /** Materials for what is still to place; null without a plan. */
    Materials materials() {
        var client = MinecraftClient.getInstance();
        var world = client.world;
        var player = client.player;
        if (plan == null || world == null || player == null || client.interactionManager == null) return null;
        var bases = new EnumMap<Voice, Integer>(Voice.class);
        int notes = 0;
        for (var s : plan.slots()) {
            var note = new BlockPos(s.x(), s.y(), s.z());
            if (!free(world, note)) continue;
            notes++;
            if (s.placeBase() && free(world, note.down())) bases.merge(s.voice(), 1, Integer::sum);
        }
        boolean creative = client.interactionManager.getCurrentGameMode().isCreative();
        var have = new EnumMap<Voice, Integer>(Voice.class);
        int haveNotes = 0;
        var inv = player.getInventory();
        for (int i = 0; i < 36; i++) {
            var stack = inv.main.get(i);
            if (stack.isEmpty()) continue;
            if (stack.isOf(Items.NOTE_BLOCK)) { haveNotes += stack.getCount(); continue; }
            for (var v : bases.keySet()) if (baseItem(stack, v)) have.merge(v, stack.getCount(), Integer::sum);
        }
        return new Materials(bases, notes, have, haveNotes, creative);
    }

    // ---- building --------------------------------------------------------------------------------------------

    /** notebot_stage_build: preview first, then start placing; stops when placing. */
    void toggleBuild() {
        var client = MinecraftClient.getInstance();
        if (!active) { show(); Act.tell("mc.ui.notebot_stage_preview"); return; }
        if (mode == Mode.BUILDING) { stopWork(); Act.tell("mc.ui.notebot_stage_stopped", placedThisRun); return; }
        if (mode == Mode.CLEANING) return;
        if (plan == null) {
            if (planError != null) Act.tell("mc.ui.notebot_stage_error", planError);
            else Act.tell("mc.ui.notebot_stage_none");
            return;
        }
        String why = Tuner.blocked(client);
        if (why != null) { Act.tell(why); return; }
        var m = materials();
        if (m == null || m.notes() == 0) { Act.tell("mc.ui.notebot_stage_nothing"); return; }
        if (!m.creative() && m.haveNotes() == 0) { Act.tell("mc.ui.notebot_stage_no_notes"); return; }
        mode = Mode.BUILDING;
        pace.reset();
        attempts.clear(); backoff.clear(); lacking.clear();
        notesLacking = false;
        placedThisRun = 0; skippedThisRun = 0;
        workSlot = -1; swappedFrom = -1; creativeOriginal = null;
        previousSlot = client.player.getInventory().selectedSlot;
        rememberSpot();
        Act.tell("mc.ui.notebot_stage_building", m.notes());
    }

    /** Stores the stage's spot for the song (placed blocks so far included). */
    private void rememberSpot() {
        if (plan == null) return;
        var a = plan.anchor();
        bot.songSettings.setStage(plan.song(), new SongSettings.Stage(plan.world(), plan.dimension(), a.getX(), a.getY(), a.getZ(),
                plan.corridor().getId(), placed));
        placedDirty = false;
        lastSave = Util.getMeasuringTimeMs();
    }

    private void saveMemory() {
        if (plan == null) return;
        var memory = bot.songSettings.stage(plan.song());
        if (memory == null) rememberSpot();
        else bot.songSettings.setStage(plan.song(), memory.withPlaced(placed));
        placedDirty = false;
        lastSave = Util.getMeasuringTimeMs();
    }

    /** One thing to place: a base or a note block, at pos, for a slot. */
    private record Task(StagePlan.Slot slot, BlockPos pos, boolean note) {}

    private void buildTick(MinecraftClient client, ClientPlayerEntity player, ClientWorld world, long now) {
        if (Tuner.blocked(client) != null) { stopWork(); Act.tell(Tuner.blocked(client)); return; }
        if (SiteWork.paused(client)) { Control.release(id()); return; }
        boolean creative = client.interactionManager.getCurrentGameMode().isCreative();
        int due = -1, done = 0;
        while (true) {
            var tasks = tasks(world, player);
            if (tasks.isEmpty()) break;
            Task task = null;
            boolean reachable = false;
            for (var t : tasks) {
                if (!Act.inReach(Vec3d.ofCenter(t.pos()))) continue;
                reachable = true;
                if (!backoff.containsKey(t.pos())) { task = t; break; }
            }
            if (task == null) {
                // Out of reach: the player left the spot. In reach but waiting: the server has not answered yet.
                Control.release(id());
                if (!reachable && now - lastHint > 3000) {
                    lastHint = now;
                    Act.tell("mc.ui.notebot_stage_reach", plan.anchor().getX(), plan.anchor().getY(), plan.anchor().getZ());
                }
                return;
            }
            if (due < 0) due = pace.due(interval.get(), BURST);
            if (done >= due) return;
            var state = task.note() ? Blocks.NOTE_BLOCK.getDefaultState() : null;
            var equipped = creative ? equipCreative(client, player, task) : equipSurvival(client, player, task);
            if (equipped == Equip.WAIT) return;
            if (equipped == Equip.NONE) {
                if (task.note()) notesLacking = true; else lacking.add(task.slot().voice());
                continue;
            }
            var stack = player.getInventory().getStack(player.getInventory().selectedSlot);
            if (state == null && stack.getItem() instanceof BlockItem bi) state = bi.getBlock().getDefaultState();
            backoff.put(task.pos(), now + 500);
            if (state == null || !world.canPlace(state, task.pos(), ShapeContext.absent())) continue; // someone stands there
            if (attempts.merge(task.pos(), 1, Integer::sum) > MAX_ATTEMPTS) { skippedThisRun++; continue; }
            if (!Control.claim(id(), Control.Input.SLOT, Control.Input.USE)) return;
            String block = Registries.BLOCK.getId(state.getBlock()).toString();
            boolean ok = Act.clickFor(task.pos()) != null ? Act.placeAgainst(task.pos(), Hand.MAIN_HAND) : Act.placeInAir(task.pos(), Hand.MAIN_HAND);
            if (ok) {
                record(task.pos(), block);
                placedThisRun++;
            }
            done++;
        }
        finishBuild();
    }

    /** Remembers a placed block once. */
    private void record(BlockPos pos, String block) {
        placed.removeIf(p -> p.x() == pos.getX() && p.y() == pos.getY() && p.z() == pos.getZ());
        placed.add(new SongSettings.Placed(pos.getX(), pos.getY(), pos.getZ(), block));
        placedDirty = true;
    }

    /**
     * What is left to place now, in placing order: bases (the instrument held now first, then by instrument, nearest
     * first), then note blocks on finished bases. Slots that gave up, lack material or were filled otherwise drop out.
     */
    private List<Task> tasks(ClientWorld world, ClientPlayerEntity player) {
        var eye = player.getEyePos();
        var bases = new ArrayList<Task>();
        var notes = new ArrayList<Task>();
        for (var s : plan.slots()) {
            var note = new BlockPos(s.x(), s.y(), s.z());
            if (!free(world, note) || !world.getBlockState(note.up()).isAir()) continue;
            var base = note.down();
            if (free(world, base)) {
                if (!s.placeBase() || lacking.contains(s.voice()) || attempts.getOrDefault(base, 0) >= MAX_ATTEMPTS) continue;
                if (StagePlan.falls(s.voice()) && FallingBlock.canFallThrough(world.getBlockState(base.down()))) continue;
                bases.add(new Task(s, base, false));
            } else if (voiceOf(world.getBlockState(base)) == s.voice()) {
                if (notesLacking || attempts.getOrDefault(note, 0) >= MAX_ATTEMPTS) continue;
                notes.add(new Task(s, note, true));
            }
        }
        Voice held = heldVoice(player);
        bases.sort(Comparator.<Task>comparingInt(t -> t.slot().voice() == held ? 0 : 1)
                .thenComparingInt(t -> t.slot().voice().ordinal())
                .thenComparingDouble(t -> eye.squaredDistanceTo(Vec3d.ofCenter(t.pos()))));
        notes.sort(Comparator.comparingDouble(t -> eye.squaredDistanceTo(Vec3d.ofCenter(t.pos()))));
        bases.addAll(notes);
        return bases;
    }

    /** The voice of the base block in the selected slot, so placing goes on with it before swapping. */
    private static Voice heldVoice(ClientPlayerEntity player) {
        var stack = player.getMainHandStack();
        if (!(stack.getItem() instanceof BlockItem bi)) return null;
        return voiceOf(bi.getBlock().getDefaultState());
    }

    private enum Equip { READY, WAIT, NONE }

    /**
     * Survival: selects a hotbar stack of what the task needs, or swaps one from the inventory into the work slot
     * (after swapping the previous one back). NONE when the inventory has none, WAIT while Gear paces inventory clicks.
     */
    private Equip equipSurvival(MinecraftClient client, ClientPlayerEntity player, Task task) {
        Predicate<ItemStack> want = task.note() ? s -> s.isOf(Items.NOTE_BLOCK) : s -> baseItem(s, task.slot().voice());
        var inv = player.getInventory();
        if (want.test(inv.getStack(inv.selectedSlot))) return Equip.READY;
        int slot = Act.hotbar(want);
        if (slot >= 0) { Act.select(slot); return Equip.READY; }
        if (Gear.find(player, want) < 0) return Equip.NONE;
        if (!Gear.ready(client)) return Equip.WAIT;
        if (workSlot < 0) workSlot = workSlot(player);
        int sync = player.playerScreenHandler.syncId;
        if (swappedFrom >= 0) {
            client.interactionManager.clickSlot(sync, Gear.handlerSlot(swappedFrom), workSlot, SlotActionType.SWAP, player);
            swappedFrom = -1;
        }
        int from = Gear.find(player, want);
        if (from < 0) return Equip.NONE;
        if (from >= 9) {
            client.interactionManager.clickSlot(sync, Gear.handlerSlot(from), workSlot, SlotActionType.SWAP, player);
            swappedFrom = from;
            Gear.settle(client);
            Act.select(workSlot);
        } else Act.select(from);
        return Equip.READY;
    }

    /** An empty hotbar slot, else the last one: the slot inventory items pass through. */
    private static int workSlot(ClientPlayerEntity player) {
        for (int i = 0; i < 9; i++) if (player.getInventory().getStack(i).isEmpty()) return i;
        return 8;
    }

    /**
     * Creative: a hotbar base of the voice if there is one, else the voice's default base; note blocks pre-tuned to
     * the slot's note. The work slot's own item is put back when the build ends.
     */
    private Equip equipCreative(MinecraftClient client, ClientPlayerEntity player, Task task) {
        var inv = player.getInventory();
        ItemStack want;
        if (task.note()) {
            want = new ItemStack(Items.NOTE_BLOCK, 64);
            want.getOrCreateSubNbt(BlockItem.BLOCK_STATE_TAG_KEY).putString("note", Integer.toString(task.slot().note()));
        } else {
            int slot = Act.hotbar(s -> baseItem(s, task.slot().voice()));
            if (slot >= 0) { Act.select(slot); return Equip.READY; }
            want = new ItemStack(CREATIVE_BASE[task.slot().voice().ordinal()], 64);
        }
        if (workSlot < 0) workSlot = workSlot(player);
        var current = inv.getStack(workSlot);
        if (!ItemStack.canCombine(current, want)) {
            if (creativeOriginal == null) creativeOriginal = current.copy();
            inv.setStack(workSlot, want);
            client.interactionManager.clickCreativeStack(want, 36 + workSlot);
        }
        Act.select(workSlot);
        return Equip.READY;
    }

    /** Ends building or cleaning: items back, inputs released, the memory saved; the preview stays. */
    private void stopWork() {
        var client = MinecraftClient.getInstance();
        var player = client.player;
        if (player != null && client.interactionManager != null) {
            if (swappedFrom >= 0 && workSlot >= 0)
                client.interactionManager.clickSlot(player.playerScreenHandler.syncId, Gear.handlerSlot(swappedFrom), workSlot, SlotActionType.SWAP, player);
            if (creativeOriginal != null && workSlot >= 0 && client.interactionManager.getCurrentGameMode().isCreative()) {
                player.getInventory().setStack(workSlot, creativeOriginal);
                client.interactionManager.clickCreativeStack(creativeOriginal, 36 + workSlot);
            }
            if (previousSlot >= 0) Act.select(previousSlot);
        }
        swappedFrom = -1; workSlot = -1; previousSlot = -1; creativeOriginal = null;
        Control.release(id());
        Mining.release(id());
        mode = Mode.PREVIEW;
        if (plan != null) saveMemory();
    }

    /** A build that ran out of work: report, plan again (what is left shows), and let the song play. */
    private void finishBuild() {
        stopWork();
        var lackingNames = new ArrayList<String>();
        for (var v : lacking) lackingNames.add(Tuner.baseHint(v).getString());
        if (notesLacking) lackingNames.add(0, Text.translatable("block.minecraft.note_block").getString());
        Tuner.chat("mc.ui.notebot_stage_built", placedThisRun, skippedThisRun);
        if (!lackingNames.isEmpty()) Tuner.chat("mc.ui.notebot_stage_lacking", String.join(", ", lackingNames));
        var player = MinecraftClient.getInstance().player;
        if (plan != null) {
            replan(plan.anchor(), plan.corridor(), false);
            if (player != null && plan != null && !player.getBlockPos().equals(plan.anchor()))
                Tuner.chat("mc.ui.notebot_stage_stand", plan.anchor().getX(), plan.anchor().getY(), plan.anchor().getZ());
        }
        if (playWhenBuilt.get() && !bot.running()) bot.registrar.setEnabled(bot, true);
    }

    // ---- cleanup ---------------------------------------------------------------------------------------------

    /** notebot_stage_clear: the first press shows what goes, a second within 5 s breaks it; a press while cleaning stops. */
    void toggleClear() {
        if (!active) { show(); Act.tell("mc.ui.notebot_stage_preview_clear"); return; }
        if (mode == Mode.CLEANING) { stopWork(); Act.tell("mc.ui.notebot_stage_clear_stopped"); return; }
        if (mode == Mode.BUILDING) return;
        var world = MinecraftClient.getInstance().world;
        int count = world == null ? 0 : cleanTargets(world).size();
        if (count == 0) { Act.tell("mc.ui.notebot_stage_clear_none"); return; }
        long now = Util.getMeasuringTimeMs();
        if (now - armedClear > CONFIRM_MS) { armedClear = now; Act.tell("mc.ui.notebot_stage_clear_confirm", count); return; }
        armedClear = 0;
        if (Tuner.blocked(MinecraftClient.getInstance()) != null) { Act.tell(Tuner.blocked(MinecraftClient.getInstance())); return; }
        mode = Mode.CLEANING;
        leftAlone.clear();
        previousSlot = MinecraftClient.getInstance().player.getInventory().selectedSlot;
        Act.tell("mc.ui.notebot_stage_clearing", count);
    }

    /** Whether the confirmation of a cleanup is pending (for the setup screen's button). */
    boolean clearArmed() { return Util.getMeasuringTimeMs() - armedClear <= CONFIRM_MS; }

    /** Placed blocks still there as placed, note blocks first, higher first, each group nearest first. */
    private List<BlockPos> cleanTargets(ClientWorld world) {
        var out = new ArrayList<BlockPos>();
        for (var p : placed) {
            var pos = new BlockPos(p.x(), p.y(), p.z());
            if (Registries.BLOCK.getId(world.getBlockState(pos).getBlock()).toString().equals(p.block())) out.add(pos);
        }
        var player = MinecraftClient.getInstance().player;
        var eye = player == null ? Vec3d.ZERO : player.getEyePos();
        out.sort(Comparator.<BlockPos>comparingInt(p -> world.getBlockState(p).getBlock() instanceof NoteBlock ? 0 : 1)
                .thenComparing(Comparator.<BlockPos>comparingInt(BlockPos::getY).reversed())
                .thenComparingDouble(p -> eye.squaredDistanceTo(Vec3d.ofCenter(p))));
        return out;
    }

    private void cleanTick(MinecraftClient client, ClientPlayerEntity player, ClientWorld world, long now) {
        if (Tuner.blocked(client) != null) { stopWork(); Act.tell(Tuner.blocked(client)); return; }
        if (SiteWork.paused(client) || Mining.manual(client)) { Mining.release(id()); return; }
        // Entries whose block is gone (broken by us or anyone) are forgotten.
        int before = placed.size();
        placed.removeIf(p -> !Registries.BLOCK.getId(world.getBlockState(new BlockPos(p.x(), p.y(), p.z())).getBlock()).toString().equals(p.block()));
        if (placed.size() != before) placedDirty = true;
        var targets = cleanTargets(world);
        targets.removeIf(leftAlone::contains);
        if (targets.isEmpty()) {
            stopWork();
            Tuner.chat(leftAlone.isEmpty() ? "mc.ui.notebot_stage_cleared" : "mc.ui.notebot_stage_cleared_left", leftAlone.size());
            if (plan != null) replan(plan.anchor(), plan.corridor(), false);
            return;
        }
        BlockPos target = null;
        for (var t : targets) if (Mining.canReach(t)) { target = t; break; }
        if (target == null) {
            Mining.release(id());
            if (now - lastHint > 3000) { lastHint = now; Act.tell("mc.ui.notebot_stage_clear_reach"); }
            return;
        }
        var state = world.getBlockState(target);
        boolean creative = client.interactionManager.getCurrentGameMode().isCreative();
        if (!creative) {
            int tool = bestTool(player, state);
            if (tool < 0) { leftAlone.add(target); return; }
            Act.select(tool);
        }
        if (!Mining.mineStep(id(), target)) { leftAlone.add(target); Mining.release(id()); }
    }

    /** The hotbar slot that mines the block fastest and still drops it; -1 when the block needs a tool none is. */
    private static int bestTool(ClientPlayerEntity player, BlockState state) {
        int best = -1;
        float speed = -1;
        for (int i = 0; i < 9; i++) {
            var stack = player.getInventory().getStack(i);
            if (state.isToolRequired() && !stack.isSuitableFor(state)) continue;
            float s = stack.getMiningSpeedMultiplier(state);
            if (s > speed) { speed = s; best = i; }
        }
        return best;
    }

    // ---- world -----------------------------------------------------------------------------------------------

    /** A cell a block can go into without breaking anything; fluids are left alone. */
    private static boolean free(ClientWorld world, BlockPos pos) {
        var s = world.getBlockState(pos);
        return s.isReplaceable() && s.getFluidState().isEmpty();
    }

    /** The voice a note block above this block plays; null for blocks that give none (free cells, mob heads). */
    static Voice voiceOf(BlockState state) {
        if (state.isReplaceable()) return null;
        var instrument = state.getInstrument();
        return instrument.isNotBaseBlock() ? null : Voice.byId(instrument.asString());
    }

    /**
     * Whether a stack can be a stage base for the voice: a plain full block (no block entity, no redstone component,
     * not a note block) whose instrument is the voice; snare bases fall, the others must not.
     */
    static boolean baseItem(ItemStack stack, Voice voice) {
        if (!(stack.getItem() instanceof BlockItem bi)) return false;
        var block = bi.getBlock();
        if (block instanceof NoteBlock || block instanceof BlockWithEntity || block instanceof MagmaBlock) return false;
        if ((block instanceof FallingBlock) != StagePlan.falls(voice)) return false;
        var state = block.getDefaultState();
        if (Act.circuit(state) || voiceOf(state) != voice) return false;
        return Block.isShapeFullCube(state.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN));
    }

    /** StagePlan's view of the client world. */
    private record View(ClientWorld world) implements StagePlan.View {
        public boolean air(int x, int y, int z) { return world.getBlockState(new BlockPos(x, y, z)).isAir(); }
        public boolean free(int x, int y, int z) { return NoteStage.free(world, new BlockPos(x, y, z)); }
        public Voice base(int x, int y, int z) { return voiceOf(world.getBlockState(new BlockPos(x, y, z))); }
        public boolean circuit(int x, int y, int z) {
            var s = world.getBlockState(new BlockPos(x, y, z));
            return Act.circuit(s) && !(s.getBlock() instanceof NoteBlock);
        }
        public boolean holds(int x, int y, int z) { return !FallingBlock.canFallThrough(world.getBlockState(new BlockPos(x, y, z))); }
    }

    // ---- preview ---------------------------------------------------------------------------------------------

    /** Slots still to build in their voice colour (base and note block), the spot to stand on, or what a cleanup removes. */
    public void renderWorld(WorldRenderContext ctx) {
        var world = MinecraftClient.getInstance().world;
        if (world == null || plan == null) return;
        if (mode == Mode.CLEANING || clearArmed()) {
            var boxes = new ArrayList<Box>();
            for (var p : cleanTargets(world)) boxes.add(new Box(p).expand(.01));
            Draw.outlines(ctx, boxes, 0xFF6B6B, true, id());
            return;
        }
        var byVoice = new EnumMap<Voice, List<Box>>(Voice.class);
        var text = new ArrayList<Draw.Label>();
        var names = new EnumMap<Voice, String>(Voice.class);
        for (var s : plan.slots()) {
            var note = new BlockPos(s.x(), s.y(), s.z());
            if (!free(world, note)) continue;
            var list = byVoice.computeIfAbsent(s.voice(), v -> new ArrayList<>());
            list.add(new Box(note).contract(.12));
            if (s.placeBase() && free(world, note.down())) list.add(new Box(note.down()).contract(.02));
            if (labels.get()) text.add(new Draw.Label(Vec3d.ofCenter(note).add(0, .2, 0),
                    names.computeIfAbsent(s.voice(), v -> Tuner.voiceName(v).getString()), COLORS[s.voice().ordinal()]));
        }
        for (var e : byVoice.entrySet()) Draw.outlines(ctx, e.getValue(), COLORS[e.getKey().ordinal()], false, id());
        var a = plan.anchor();
        Draw.outlines(ctx, List.of(new Box(a.getX() + .1, a.getY(), a.getZ() + .1, a.getX() + .9, a.getY() + .06, a.getZ() + .9)), 0x7FC9B3, true, id());
        var player = MinecraftClient.getInstance().player;
        if (player != null && !player.getBlockPos().equals(a))
            text.add(new Draw.Label(Vec3d.ofCenter(a).add(0, .2, 0), Text.translatable("mc.ui.notebot_stage_spot").getString(), 0x7FC9B3));
        Draw.labels(ctx, text);
    }
}
