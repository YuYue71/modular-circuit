package tw.yuyue.modularcircuit.play;

import java.util.*;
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
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.mixin.InteractionAccessor;
import tw.yuyue.modularcircuit.sequence.Sequences;
import tw.yuyue.modularcircuit.visual.Draw;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * 1.6.0 mining features (2.0 release): Speed Mine, regrow mining (Insta Mine) and Vein Miner.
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
 * Depends on: Act, Control, LocalServer (singleplayer Haste), Routine.TickMonitor (server TPS), Sequences, Draw;
 * Building.broken forwards client break events.
 * Mixins: BuildHooksMixin (break events), MiningHooksMixin (tool before START, early finish), MiningAnswerMixin
 * (the server's answer to an early finish), MiningInputMixin (keeps automated breaks alive, yields to the use key),
 * SwingMixin (arm swing under high Haste), InteractionAccessor.
 */
public final class Mining {
    private Mining() {}
    /** Vanilla server: a STOP_DESTROY_BLOCK counts once delta x (server ticks since START + 1) reaches this. */
    private static final float ACCEPT = 0.7F;
    /** Vanilla server: block actions whose block center is farther than this from the eyes are ignored. */
    private static final double SERVER_REACH = 6;
    /** Client ticks (30 s) early finish stays off after the server refused one, time for the TPS estimate to catch up. */
    private static final int REFUSED_PAUSE = 600;
    static InstaMine insta;
    static VeinMiner vein;
    static SpeedMine speed;
    /** The note block stage (Notebot), whose cleanup breaks its own blocks through mineStep. */
    static NoteStage stage;
    /** Block that automation (holder, its feature id) breaks right now; only this break outlives attack being up. */
    private static BlockPos held;
    private static String holder = "";
    private static Direction heldFace = Direction.UP;
    /** Where and when (System.nanoTime) the last survival break started, for Speed Mine's early finish. */
    private static BlockPos startPos;
    private static long startNanos;
    /** Blocks an early finish broke that the server has not answered yet, by position (see answered). */
    private static final Map<BlockPos, Block> unanswered = new HashMap<>();
    /** Client ticks left in the pause after a refused early finish. */
    private static int refusedPause;

    public static void register(FeatureRegistrar r) {
        r.register(new SpeedMine());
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
     * attackBlock aborts any other break on the server, so automation loses its claim on that block; Speed Mine
     * switches to the best tool now so START already carries it.
     */
    public static void beforeAttack(BlockPos pos) {
        if (held != null && !held.equals(pos)) { held = null; holder = ""; }
        var s = speed;
        if (s != null) s.pickTool(pos);
    }

    /**
     * MiningHooksMixin, attackBlock RETURN (accepted is its result): notes the time when a survival break started at
     * pos from zero progress. When START went out for pos but the client still breaks another block (vanilla keeps
     * that state after an instant break), the server restarted its timer, so that block gets no early finish.
     */
    public static void afterAttack(BlockPos pos, boolean accepted) {
        var im = MinecraftClient.getInstance().interactionManager;
        if (!accepted || im == null || !im.isBreakingBlock()) return;
        var access = (InteractionAccessor) im;
        if (!pos.equals(access.modularCircuit$breakingPos())) startPos = null;
        else if (access.modularCircuit$progress() == 0) {
            startPos = pos.toImmutable();
            startNanos = System.nanoTime();
        }
    }

    /**
     * MiningHooksMixin, inside updateBlockBreakingProgress: the progress to add this tick for the block at pos.
     * With Speed Mine's boost it becomes 1, so vanilla finishes the block and sends STOP, as soon as a vanilla
     * server must accept it: the server ticks surely counted since START are the real time since START minus the
     * margin (ping jitter), divided by the tick length at the measured TPS. The very first update may finish at
     * once when delta alone reaches 0.7, because the server never counts fewer than 0 ticks. Never later than vanilla.
     * Vanilla pace while no TPS is measured yet (the first seconds in a world) and during the pause after a refusal.
     */
    public static float breakDelta(float delta, float progress, BlockPos pos) {
        var s = speed;
        if (s == null || !s.boost.get() || refusedPause > 0 || progress + delta >= 1 || !pos.equals(startPos)) return delta;
        double tps = Routine.TickMonitor.tps();
        if (tps <= 0) return delta;
        double sure = ((System.nanoTime() - startNanos) / 1e6 - s.margin.get()) * tps / 1000;
        int ticks = sure > 0 ? (int) sure : 0;
        // The server's own arithmetic: delta * (float) (ticks + 1) >= 0.7F with its delta at STOP time.
        if (delta * (ticks + 1) < ACCEPT) return delta;
        // Answers normally come within a ping; this many open ones means they stopped (world change, lost connection).
        if (unanswered.size() >= 64) unanswered.clear();
        unanswered.put(pos.toImmutable(), MinecraftClient.getInstance().world.getBlockState(pos).getBlock());
        return 1;
    }

    /**
     * MiningAnswerMixin, ClientWorld.processPendingUpdate: the server acknowledged the prediction at pos, and state is
     * what it reported there since, or the state from before the prediction when it reported nothing. For a block an
     * early finish broke, getting that block back means the server refused the finish and vanilla shows the block
     * again, so early finish pauses: the TPS estimate or the margin does not fit the server right now (lag spike,
     * sudden TPS drop, or a server that refuses for other reasons). Another state is an accepted break (air, or water
     * from ice).
     */
    public static void answered(BlockPos pos, BlockState state) {
        var block = unanswered.remove(pos);
        if (block != null && state.getBlock() == block) refusedPause = REFUSED_PAUSE;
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
                && im.isBreakingBlock() && held.equals(((InteractionAccessor) im).modularCircuit$breakingPos());
    }

    /**
     * Vein Miner, Regrow Mine or the stage cleanup still has work, so automation may hold a break and Speed Mine keeps
     * tool and Haste. Risk: an automated caller of mineStep missing here loses every survival break, because vanilla
     * aborts it on the next tick while attack is up (an instant creative break still works).
     */
    static boolean automating() {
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
        skipPause(im);
        if (!im.isBreakingBlock() || !pos.equals(access.modularCircuit$breakingPos())) {
            var face = Act.face(pos);
            if (!im.attackBlock(pos, face)) return false;
            heldFace = face;
            if (!im.isBreakingBlock() || !pos.equals(access.modularCircuit$breakingPos())) {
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

    /**
     * Speed Mine's break cooldown: shortens the client's pause after a finished block. ClientPlayerInteractionManager
     * sets blockBreakingCooldown to 5 ticks when a block finishes (breakBlock path in updateBlockBreakingProgress) and
     * counts it down once per updateBlockBreakingProgress call; a vanilla server has no matching rule (it only wants
     * 70% progress between START and STOP, ServerPlayerInteractionManager.processBlockBreakingAction), so the pause is
     * purely client side. The setting is in ms and the cap in ticks is rounded up, so 250 ms leaves vanilla's 5.
     * Creative keeps the pause, it spaces instant breaks.
     */
    private static void skipPause(ClientPlayerInteractionManager im) {
        var s = speed;
        var access = (InteractionAccessor) im;
        if (s == null || im.getCurrentGameMode().isCreative()) return;
        int cap = (s.breakCooldown.get() + 49) / 50;
        if (access.modularCircuit$cooldown() > cap) access.modularCircuit$setCooldown(cap);
    }

    // ---- 1.6.0 speed mine ---------------------------------------------------------------------------------

    /**
     * Any server: picks the fastest hotbar tool before each START, finishes each block as soon as a vanilla server
     * must accept it (breakDelta) and shortens the client's pause between blocks (break_cooldown_ms); a refused early finish pauses early
     * finishing for 30 s (answered). Singleplayer or a LAN world this client hosts: also real Haste on the integrated
     * server, requested only while mining because Haste also adds 10% attack speed per level; LocalServer's Haste
     * lapses within 2 s after the last request, which also bridges the gaps between blocks. From Haste V vanilla's
     * arm swing stops showing; SwingMixin keeps it animating.
     */
    static final class SpeedMine implements ToggleFeature, HudRenderer {
        /** The effect packet carries the amplifier as a signed byte: Haste 128 (amplifier 127) is the last that arrives intact. */
        private static final int MAX_HASTE = 128;
        private final Setting<Boolean> tool = bool("auto_tool", true), boost = bool("boost", true), progress = bool("progress", true);
        /** Pause between two blocks in ms: 0 none, 250 vanilla (5 ticks). Replaces the pause skip that boost used to include. */
        private final Setting<Integer> breakCooldown = millis("break_cooldown_ms", 0, 0, 250);
        private final Setting<Integer> haste = integer("haste", 10, 0, MAX_HASTE);
        private final Setting<Integer> margin = millis("margin", 50, 0, 1000).advanced();
        /** Slot before auto tool switched (-1 none) and the slot it switched to. */
        private int previous = -1, chosen = -1;
        /** The player changed slots during this mining session: auto tool stays out until mining stops. */
        private boolean manualSlot;
        public String id() { return "speed_mine"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(tool, boost, breakCooldown, haste, margin, progress); }
        public void onEnable() { speed = this; }

        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            var im = client.interactionManager;
            if (player == null || im == null) return;
            if (refusedPause > 0) refusedPause--;
            boolean mining = im.isBreakingBlock() || automating() || client.options.attackKey.isPressed()
                    && client.crosshairTarget != null && client.crosshairTarget.getType() == HitResult.Type.BLOCK;
            // Level 0 asks for amplifier -1, which is no Haste.
            LocalServer.haste(LocalServer.available() && mining && !im.getCurrentGameMode().isCreative() ? haste.get() - 1 : -1);
            skipPause(im);
            noticeManualSlot(player);
            if (!mining) {
                restore();
                manualSlot = false;
            }
        }

        /** A slot change since auto tool switched comes from the player: auto tool stays out until mining stops. */
        private void noticeManualSlot(ClientPlayerEntity player) {
            if (chosen < 0 || player.getInventory().selectedSlot == chosen) return;
            manualSlot = true;
            previous = -1;
            chosen = -1;
            Control.release(id());
        }

        /**
         * attackBlock is about to send START for pos: switches to the hotbar tool that harvests the block fastest and
         * syncs the slot at once, because the server judges START (its instant break check) with the held item.
         */
        void pickTool(BlockPos pos) {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            var im = client.interactionManager;
            if (!tool.get() || player == null || client.world == null || im == null || im.getCurrentGameMode().isCreative()) return;
            noticeManualSlot(player); // hotbar keys and scrolling are handled before this tick's attack
            if (manualSlot) return;
            // attackBlock's own refusals (adventure mode, world border): no break follows, so keep the slot.
            if (player.isBlockBreakingRestricted(client.world, pos, im.getCurrentGameMode()) || !client.world.getWorldBorder().contains(pos)) return;
            var state = client.world.getBlockState(pos);
            if (state.isAir()) return;
            var hand = player.getMainHandStack();
            boolean bestHarvest = harvests(hand, state);
            float bestSpeed = toolSpeed(hand, state);
            int best = -1;
            for (int i = 0; i < 9; i++) {
                var s = player.getInventory().getStack(i);
                // Leave nearly broken tools alone.
                if (s.isDamageable() && s.getMaxDamage() - s.getDamage() < 3) continue;
                boolean h = harvests(s, state);
                float v = toolSpeed(s, state);
                if (h && !bestHarvest || h == bestHarvest && v > bestSpeed + .01f) { best = i; bestHarvest = h; bestSpeed = v; }
            }
            int slot = player.getInventory().selectedSlot;
            if (best < 0 || best == slot || !Control.claim(id(), Control.Input.SLOT)) return;
            if (previous < 0) previous = slot;
            Act.select(best);
            chosen = best;
            ((InteractionAccessor) im).modularCircuit$syncSlot();
        }

        /** Whether the item makes the block drop (PlayerEntity.canHarvest); a tool that does always beats one that does not. */
        private static boolean harvests(ItemStack stack, BlockState state) { return !state.isToolRequired() || stack.isSuitableFor(state); }

        /** The item's part of PlayerEntity.getBlockBreakingSpeed: mining speed plus Efficiency; effects apply to every item alike. */
        private static float toolSpeed(ItemStack stack, BlockState state) {
            float v = stack.getMiningSpeedMultiplier(state);
            int efficiency = EnchantmentHelper.getLevel(Enchantments.EFFICIENCY, stack);
            return v > 1 && efficiency > 0 ? v + efficiency * efficiency + 1 : v;
        }

        /** Puts back the slot from before auto tool, unless the player picked another one meanwhile, and frees the slot input. */
        private void restore() {
            var player = MinecraftClient.getInstance().player;
            if (previous >= 0 && player != null && player.getInventory().selectedSlot == chosen) Act.select(previous);
            previous = -1;
            chosen = -1;
            Control.release(id());
        }

        public void onDisable() {
            if (speed == this) speed = null;
            LocalServer.haste(-1);
            restore();
            manualSlot = false;
            unanswered.clear();
            refusedPause = 0;
        }

        public void renderHud(DrawContext ctx, float delta) {
            var client = MinecraftClient.getInstance();
            if (!progress.get() || client.interactionManager == null || client.options.hudHidden) return;
            var access = (InteractionAccessor) client.interactionManager;
            if (!access.modularCircuit$breaking()) return;
            String text = Math.round(access.modularCircuit$progress() * 100) + "%";
            ctx.drawText(client.textRenderer, text, ctx.getScaledWindowWidth() / 2 + 8, ctx.getScaledWindowHeight() / 2 - 4, 0xE2C28A, false);
        }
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
            if (client.options.attackKey.isPressed() && im.isBreakingBlock() && !pos.equals(access.modularCircuit$breakingPos())) { stop(); return; }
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
