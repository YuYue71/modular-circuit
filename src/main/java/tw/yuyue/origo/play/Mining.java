package tw.yuyue.origo.play;

import java.util.*;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.control.Control;
import tw.yuyue.origo.mixin.InteractionAccessor;
import tw.yuyue.origo.sequence.Sequences;
import tw.yuyue.origo.visual.Draw;
import static tw.yuyue.origo.api.Setting.*;

/**
 * 1.6.0 mining features (2.0 release): regrow mining (Insta Mine) and Vein Miner, and the shared automated mining
 * (mineStep) the note block stage cleanup also uses.
 * Shared rules: nothing runs while a screen is open or a replay is active; automation claims the attack input
 * through Control and waits while the player attacks or uses an item; nothing is mined out of a redstone
 * component or its neighbors.
 *
 * Everything stays within what a vanilla server accepts (ServerPlayerInteractionManager.processBlockBreakingAction):
 * any action is ignored when the block center is more than 6 blocks from the player's eyes ("too far");
 * START_DESTROY_BLOCK breaks at once only when the server's break delta is 1 or more; STOP_DESTROY_BLOCK counts
 * when delta x (server ticks since START + 1) reaches 0.7, otherwise the server breaks the block itself once that
 * product reaches 1 (for one block at a time) and the client shows it again meanwhile. The 5 tick pause after each
 * block exists on the client only. Automation mines the way the vanilla client does: attackBlock (START) once, then
 * updateBlockBreakingProgress in the same tick and every tick after it, so client progress and server ticks agree.
 *
 * Depends on: Act, Control, Sequences, Draw; Building.broken forwards client break events.
 * Mixins: BuildHooksMixin (break events), MiningHooksMixin (claim on START), MiningInputMixin (keeps automated
 * breaks alive, yields to the use key), InteractionAccessor.
 */
public final class Mining {
    private Mining() {}
    /** Vanilla server: block actions whose block center is farther than this from the eyes are ignored. */
    private static final double SERVER_REACH = 6;
    static InstaMine insta;
    static VeinMiner vein;
    /** The note block stage (Notebot), whose cleanup breaks its own blocks through mineStep. */
    static NoteStage stage;
    /** Block that automation (holder, its feature id) breaks right now; only this break outlives attack being up. */
    private static BlockPos held;
    private static String holder = "";
    private static Direction heldFace = Direction.UP;
    /**
     * Runs before every automated mining step with the interaction manager, so an add-on can shorten the client-only
     * pause between blocks for automation too. The default does nothing.
     */
    public static volatile Consumer<ClientPlayerInteractionManager> beforeStep = im -> {};

    public static void register(FeatureRegistrar r) {
        r.register(new InstaMine());
        r.register(new VeinMiner());
    }

    /** The client predicted that the player broke state at pos (from Building.broken). */
    static void broken(BlockPos pos, BlockState state) {
        if (insta != null) insta.broken(pos, state);
        if (vein != null) vein.broken(pos, state);
    }

    // ---- hooks from the mining mixins (client thread) -----------------------------------------------------

    /**
     * MiningHooksMixin, attackBlock HEAD: a break at pos is about to start, from vanilla input or automation.
     * attackBlock aborts any other break on the server, so automation loses its claim on that block.
     */
    public static void beforeAttack(BlockPos pos) {
        if (held != null && !held.equals(pos)) { held = null; holder = ""; }
    }

    /**
     * MiningInputMixin, before vanilla handleBlockBreaking aborts the current break because attack is up:
     * true keeps it when automation owns it. While attack is held, vanilla decides, so manual mining wins.
     */
    public static boolean holdsBreak() {
        var client = MinecraftClient.getInstance();
        return !client.options.attackKey.isPressed() && automating() && breakingHeld(client);
    }

    /** MiningInputMixin, doItemUse HEAD: vanilla refuses item use during a break, so the player's use ends an automated one. */
    public static void beforeUse() {
        var client = MinecraftClient.getInstance();
        if (automating() && breakingHeld(client)) client.interactionManager.cancelBlockBreaking();
    }

    // ---- shared automation (Vein Miner, Regrow Mine, the note block stage cleanup) ------------------------

    /** Whether the interaction manager is breaking exactly the block automation holds. */
    private static boolean breakingHeld(MinecraftClient client) {
        var im = client.interactionManager;
        return held != null && im != null && client.world != null && client.player != null
                && im.isBreakingBlock() && held.equals(((InteractionAccessor) im).origo$breakingPos());
    }

    /**
     * Vein Miner, Regrow Mine or the stage cleanup still has work, so automation may hold a break and add-on mining aids keep
     * tool and Haste. Risk: an automated caller of mineStep missing here loses every survival break, because vanilla
     * aborts it on the next tick while attack is up (an instant creative break still works).
     */
    public static boolean automating() {
        return vein != null && vein.busy() || insta != null && insta.active() || stage != null && stage.cleaning();
    }

    /** Automation waits while the player attacks (vanilla mines the crosshair block itself) or uses an item. */
    static boolean manual(MinecraftClient client) {
        return client.options.attackKey.isPressed() || client.options.useKey.isPressed() || client.player.isUsingItem();
    }

    /**
     * Whether the player could target pos and the server accepts breaking it: the nearest point of the block within
     * the player's reach (as far as the crosshair ray goes) and its center half a block inside the server's 6 block
     * limit, leaving room for the server's view of the player position.
     */
    static boolean canReach(BlockPos pos) {
        var player = MinecraftClient.getInstance().player;
        if (player == null) return false;
        var eye = player.getEyePos();
        double reach = Act.reach(), limit = SERVER_REACH - .5;
        return new Box(pos).squaredMagnitude(eye) <= reach * reach && eye.squaredDistanceTo(Vec3d.ofCenter(pos)) <= limit * limit;
    }

    /**
     * One tick of an automated break at pos: attackBlock (START) once, then updateBlockBreakingProgress from the same
     * tick on with one face, and an arm swing each tick. A break the player started at pos is taken over as it is.
     * Returns false when the client refused to start or go on (Protection, world border, adventure mode); callers
     * check that the block is still there first, so a false from updateBlockBreakingProgress is such a refusal.
     */
    static boolean mineStep(String owner, BlockPos pos) {
        var client = MinecraftClient.getInstance();
        var im = client.interactionManager;
        var access = (InteractionAccessor) im;
        beforeStep.accept(im);
        if (!im.isBreakingBlock() || !pos.equals(access.origo$breakingPos())) {
            var face = Act.face(pos);
            if (!im.attackBlock(pos, face)) return false;
            heldFace = face;
            if (!im.isBreakingBlock() || !pos.equals(access.origo$breakingPos())) {
                client.player.swingHand(Hand.MAIN_HAND); // broken at once (or creative)
                return true;
            }
        } else if (!pos.equals(held)) heldFace = Act.face(pos);
        if (!pos.equals(held)) held = pos.toImmutable();
        holder = owner;
        boolean going = im.updateBlockBreakingProgress(pos, heldFace);
        client.player.swingHand(Hand.MAIN_HAND);
        return going;
    }

    /** Ends owner's claim on its break and aborts the break if it is still running, as releasing attack would. */
    static void release(String owner) {
        if (!owner.equals(holder)) return;
        var client = MinecraftClient.getInstance();
        if (breakingHeld(client)) client.interactionManager.cancelBlockBreaking();
        held = null;
        holder = "";
    }

    // ---- 1.6.0 insta mine (regrow mining) -------------------------------------------------------------------

    /** Keeps mining one position whenever the same block grows back there, as in a stone generator, with attack released. */
    static final class InstaMine implements ToggleFeature, WorldRenderer {
        /** Gives up after this long without a mining step; 1.x stored it in seconds under "timeout". */
        private final Setting<Integer> timeout = millis("timeout_ms", 10000, 1000, 120000).seconds("timeout");
        private BlockPos pos;
        private Block block;
        /** Client ticks (50 ms each) since the last mining step; screens and replays do not count. */
        private int idle;
        public String id() { return "insta_mine"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(timeout); }
        public void onEnable() { insta = this; }
        public void onDisable() { stop(); if (insta == this) insta = null; }
        boolean active() { return pos != null; }

        void broken(BlockPos at, BlockState state) {
            if (vein != null && vein.busy() || Act.circuit(state)) return;
            pos = at.toImmutable();
            block = state.getBlock();
            idle = 0;
        }

        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            var im = client.interactionManager;
            if (pos == null || player == null || im == null || client.currentScreen != null || Sequences.active()) return;
            if (++idle * 50L > timeout.get() || !canReach(pos)) { stop(); return; }
            // Manual mining elsewhere hands control back to the player.
            var access = (InteractionAccessor) im;
            if (client.options.attackKey.isPressed() && im.isBreakingBlock() && !pos.equals(access.origo$breakingPos())) { stop(); return; }
            if (manual(client)) return;
            var state = client.world.getBlockState(pos);
            if (state.isAir()) return; // waiting for the block to grow back
            if (state.getBlock() != block) { stop(); return; } // something else grew there
            if (!Control.claim(id(), Control.Input.ATTACK)) return;
            idle = 0;
            if (!mineStep(id(), pos)) stop();
        }

        private void stop() {
            release(id());
            pos = null;
            Control.release(id());
        }

        public void renderWorld(WorldRenderContext ctx) {
            if (pos != null) Draw.outlines(ctx, List.of(new Box(pos).contract(.05)), 0x45E0FF, true, id());
        }
    }

    // ---- 1.6.0 vein miner -----------------------------------------------------------------------------------

    /** After breaking one block, mines the connected blocks of the same kind, with a preview and stop rules. */
    static final class VeinMiner implements ToggleFeature, WorldRenderer {
        private final Setting<Integer> limit = integer("limit", 32, 1, 256), radius = integer("radius", 8, 1, 16);
        private final Setting<Integer> durability = integer("min_durability", 10, 0, 500);
        private final Setting<String> only = string("blocks", "", 1024);
        private final Deque<BlockPos> queue = new ArrayDeque<>();
        private BlockPos current;
        private Block block;
        public String id() { return "vein_miner"; }
        public String category() { return "other"; }
        public String subcategory() { return "building"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(limit, radius, durability, only); }
        public void onEnable() { vein = this; }
        public void onDisable() { stop(); if (vein == this) vein = null; }
        boolean busy() { return !queue.isEmpty() || current != null; }

        void broken(BlockPos origin, BlockState state) {
            var world = MinecraftClient.getInstance().world;
            if (busy()) {
                // The block in work broke: move on and never retry that spot, even if the server puts it back.
                if (origin.equals(current)) current = null;
                return;
            }
            if (world == null || state.isAir() || Act.circuit(state)) return;
            var allowed = Act.blocks(only.get());
            if (!allowed.isEmpty() && !allowed.contains(state.getBlock())) return;
            block = state.getBlock();
            var seen = new HashSet<BlockPos>();
            var open = new ArrayDeque<BlockPos>();
            open.add(origin);
            seen.add(origin);
            while (!open.isEmpty() && queue.size() < limit.get()) {
                var p = open.poll();
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    var n = p.add(dx, dy, dz);
                    if (!seen.add(n) || n.getManhattanDistance(origin) > radius.get() * 3 || Math.abs(n.getX() - origin.getX()) > radius.get()
                            || Math.abs(n.getY() - origin.getY()) > radius.get() || Math.abs(n.getZ() - origin.getZ()) > radius.get()) continue;
                    if (world.getBlockState(n).getBlock() != block || Act.nearCircuit(n)) continue;
                    if (queue.size() >= limit.get()) break;
                    queue.add(n.toImmutable());
                    open.add(n);
                }
            }
        }

        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.interactionManager == null || !busy()) return;
            if (client.currentScreen != null || Sequences.active()) return;
            var tool = player.getMainHandStack();
            if (durability.get() > 0 && tool.isDamageable() && tool.getMaxDamage() - tool.getDamage() <= durability.get()) {
                Act.tell("mc.ui.vein_tool");
                stop();
                return;
            }
            // Manual input keeps priority; the queue waits until the player lets go of attack and use.
            if (manual(client)) return;
            if (!Control.claim(id(), Control.Input.ATTACK)) return;
            // Unreachable blocks are dropped: the server ignores breaks over 6 blocks from the eyes.
            while (current == null || !mineable(client, current)) {
                current = queue.poll();
                if (current == null) { stop(); return; }
            }
            if (!mineStep(id(), current)) current = null; // refused (Protection, border): skip it
        }

        /** Still the vein's kind, in reach, and no redstone component placed next to it since it was queued. */
        private boolean mineable(MinecraftClient client, BlockPos pos) {
            return client.world.getBlockState(pos).getBlock() == block && canReach(pos) && !Act.nearCircuit(pos);
        }

        private void stop() {
            release(id());
            queue.clear();
            current = null;
            Control.release(id());
        }

        public void renderWorld(WorldRenderContext ctx) {
            if (!busy()) return;
            var boxes = new ArrayList<Box>();
            for (var p : queue) boxes.add(new Box(p).contract(.08));
            if (current != null) boxes.add(new Box(current).expand(.01));
            Draw.outlines(ctx, boxes, 0x7CFF6B, true, id());
        }
    }
}
