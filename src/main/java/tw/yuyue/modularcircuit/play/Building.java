package tw.yuyue.modularcircuit.play;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.block.entity.LockableContainerBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.item.*;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.mixin.ClientAccessor;
import tw.yuyue.modularcircuit.mixin.InteractionAccessor;
import tw.yuyue.modularcircuit.sequence.ActionReceipt;
import tw.yuyue.modularcircuit.sequence.Sequences;
import tw.yuyue.modularcircuit.visual.Draw;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * 1.6.0 placing (2.0 release): Block sync, Air place, Scaffold, Fast use, Ghost hand and Reach; the mining
 * features live in Mining.
 * Shared rules: nothing runs while a screen is open or a replay is active; automation claims the inputs it
 * writes through Control and gives way to manual input; nothing is placed into or mined out of a
 * redstone component or its neighbors. Every click stays within what a vanilla server accepts from a vanilla
 * client (see Act); nothing needs server support or permission.
 * Depends on: Act, Pace, Control, Mining (break events), ActionReceipt (block acknowledgements), Draw.
 * Mixins: BuildHooksMixin (break events, reach), UseMixin (air place), ClientAccessor (item use cooldown).
 */
public final class Building {
    private Building() {}
    static BlockSync sync;
    static AirPlace air;
    static Reach reach;
    private static BlockPos breaking;
    private static BlockState breakingState;

    public static void register(FeatureRegistrar r) {
        r.register(new BlockSync());
        r.register(new AirPlace());
        r.register(new Scaffold());
        r.register(new FastUse());
        var hand = new GhostHand();
        r.register(hand);
        r.register(hand.open);
        r.register(new Reach());
    }

    // ---- hooks from mixins -------------------------------------------------------------------------------

    /** Remembers the state of a block the player is about to break. */
    public static void beforeBreak(BlockPos pos) {
        var world = MinecraftClient.getInstance().world;
        if (world == null) return;
        breaking = pos.toImmutable();
        breakingState = world.getBlockState(pos);
    }

    /** The client predicted a break at pos. */
    public static void broken(BlockPos pos) {
        if (breaking == null || !breaking.equals(pos)) return;
        var state = breakingState;
        if (sync != null) sync.predict(pos, Blocks.AIR.getDefaultState());
        Mining.broken(pos, state);
    }

    public static float reach(float vanilla) {
        var r = reach;
        var player = MinecraftClient.getInstance().player;
        if (r == null || player == null || player.isCreative()) return vanilla;
        // The vanilla server accepts block interactions up to 6 blocks from the eyes; never go beyond.
        return (float) Math.max(vanilla, Math.min(6, r.block.get()));
    }

    /** Air Place: consumes a use-key press aimed at nothing. Returns true when it placed. */
    public static boolean interceptUse() {
        var a = air;
        return a != null && a.use();
    }

    // ---- 1.6.0 block sync ---------------------------------------------------------------------------------

    /** Marks predicted block changes until the server acknowledges them, then flags mismatches. */
    static final class BlockSync implements ToggleFeature, WorldRenderer {
        private record Pending(BlockPos pos, BlockState expected, int sequence, long sentMs) {}
        /** Wait for the server's acknowledgement: a network round trip, so measured in real time, not ticks. */
        private final Setting<Integer> timeout = millis("timeout_ms", 2000, 500, 10000).ticks("timeout");
        private final Setting<Boolean> notify = bool("notify", true);
        private final List<Pending> pending = new ArrayList<>();
        /** Tick of the refusal or timeout per block; its outline stays a few seconds. */
        private final Map<BlockPos, Long> rejected = new HashMap<>(), unknown = new HashMap<>();
        private long clock;
        public String id() { return "block_sync"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(timeout, notify); }
        public void onEnable() { sync = this; }
        public void onDisable() { if (sync == this) sync = null; pending.clear(); rejected.clear(); unknown.clear(); }

        void predict(BlockPos pos, BlockState expected) {
            var world = MinecraftClient.getInstance().world;
            if (!(world instanceof ActionReceipt receipt)) return;
            pending.add(new Pending(pos.toImmutable(), expected, receipt.modularCircuit$sent(), Util.getMeasuringTimeMs()));
            if (pending.size() > 256) pending.remove(0);
        }

        public void tick() {
            clock++;
            var world = MinecraftClient.getInstance().world;
            if (!(world instanceof ActionReceipt receipt)) return;
            int acked = receipt.modularCircuit$acknowledged();
            long now = Util.getMeasuringTimeMs();
            for (var it = pending.iterator(); it.hasNext(); ) {
                var p = it.next();
                if (acked >= p.sequence) {
                    // Acknowledged: the client now shows the server's answer. A different block means it was refused.
                    if (world.getBlockState(p.pos).getBlock() != p.expected.getBlock()) rejected.put(p.pos, clock);
                    it.remove();
                } else if (now - p.sentMs > timeout.get()) {
                    unknown.put(p.pos, clock);
                    if (notify.get()) Act.tell("mc.ui.block_sync_unknown", p.pos.toShortString());
                    it.remove();
                }
            }
            rejected.values().removeIf(t -> clock - t > 60);
            unknown.values().removeIf(t -> clock - t > 100);
        }

        public void renderWorld(WorldRenderContext ctx) {
            var waiting = new ArrayList<Box>();
            for (var p : pending) waiting.add(new Box(p.pos).contract(.1));
            Draw.outlines(ctx, waiting, 0x9CABB7, true, id());
            Draw.outlines(ctx, rejected.keySet().stream().map(p -> new Box(p).expand(.02)).toList(), 0xFF6B6B, true, id());
            Draw.outlines(ctx, unknown.keySet().stream().map(p -> new Box(p).expand(.02)).toList(), 0xFFD25C, true, id());
        }
    }

    // ---- 1.6.0 air place ----------------------------------------------------------------------------------

    /**
     * A use-key press aimed at nothing places the held block in the air along the look direction. A vanilla server
     * accepts that from any client; Act.placeInAir lists the checks it passes.
     */
    static final class AirPlace implements ToggleFeature, WorldRenderer {
        private final Setting<Double> distance = decimal("distance", 3, 1, 5);
        public String id() { return "air_place"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(distance); }
        public void onEnable() { air = this; }
        public void onDisable() { if (air == this) air = null; }

        /**
         * The cell a press would fill, or null: on the look ray, empty, inside the build height, center in reach, and
         * the block may stand there (BlockItem.canPlace: canPlaceAt, and clear of every entity including the player's
         * own box). The outline therefore shows only cells that take the block.
         */
        private BlockPos target() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            var world = client.world;
            if (player == null || world == null || player.isSpectator() || client.crosshairTarget == null
                    || client.crosshairTarget.getType() != HitResult.Type.MISS) return null;
            if (!(player.getMainHandStack().getItem() instanceof BlockItem item)) return null;
            // Half a block diagonal short of reach, so the cell center the server measures stays in reach.
            Vec3d at = player.getEyePos().add(player.getRotationVec(1).multiply(Math.min(distance.get(), Act.reach() - .87)));
            var pos = BlockPos.ofFloored(at);
            var state = item.getBlock().getDefaultState();
            if (!Act.replaceable(pos) || world.isOutOfHeightLimit(pos) || !Act.inReach(Vec3d.ofCenter(pos))
                    || !state.canPlaceAt(world, pos) || !world.canPlace(state, pos, ShapeContext.of(player))) return null;
            return pos;
        }

        /** Places at the target. When it did, doItemUse is skipped, so its 4 tick repeat delay is set here instead. */
        boolean use() {
            var client = MinecraftClient.getInstance();
            if (client.interactionManager == null || client.interactionManager.isBreakingBlock()) return false;
            var pos = target();
            if (pos == null || !Act.placeInAir(pos, Hand.MAIN_HAND)) return false;
            ((ClientAccessor) client).modularCircuit$setUseCooldown(4);
            return true;
        }

        public void renderWorld(WorldRenderContext ctx) {
            var pos = target();
            if (pos != null) Draw.outlines(ctx, List.of(new Box(pos)), 0x7FC9B3, false, id());
        }
    }

    // ---- 1.6.0 scaffold -----------------------------------------------------------------------------------

    /**
     * Places a block under the feet when walking off an edge, taking it from either hand or the hotbar.
     *
     * Each tick (END_CLIENT_TICK, after this tick's move) it looks at the box moved on by this tick's step, about where
     * the next move ends. While the box keeps its support it fills only a gap opening under the center, as a player
     * does when bridging while sneaking (sneaking and Safe Walk hold the box on the edge, so only the center crosses
     * it). When the box would stand on nothing it fills a cell under it one tick early; when it already stands on
     * nothing it fills one at once, which still works in the tick the box left its support because
     * Entity.adjustMovementForCollisions settles the vertical move first, at the old position, so the feet have not
     * dropped yet. Cells under the box are tried nearest its center first; a cell that meets the bridge only along an
     * edge (walking at an angle, or crossing a side and the front edge in one tick) gets a helper cell beside it
     * first, clicked in the same tick.
     * Cells lie at the highest level whose top is at or under the feet, so nothing is placed into the player's box
     * (BlockItem.canPlace refuses that on client and server alike). While jumping it keeps the level last stood on;
     * with step_down a one-block step onto solid ground stays open so walking downhill works.
     * Never places into or next to a redstone component (Act rules).
     */
    static final class Scaffold implements ToggleFeature {
        private static final int NONE = Integer.MIN_VALUE;
        private final Setting<String> blocks = string("blocks", "", 512);
        private final Setting<Boolean> restore = bool("restore_slot", true);
        private final Setting<Boolean> stepDown = bool("step_down", true);
        /** Slot before Scaffold switched and the slot it switched to (-1: none); ticks without work; level stood on. */
        private int previous = -1, chosen = -1, idle, ground = NONE;
        public String id() { return "scaffold"; }
        public String category() { return "other"; }
        public String subcategory() { return "building"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(blocks, restore, stepDown); }

        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            var world = client.world;
            if (player == null || world == null || client.interactionManager == null || client.currentScreen != null
                    || player.isSpectator() || player.getAbilities().flying || player.isFallFlying() || player.hasVehicle()
                    || player.isClimbing() || player.isTouchingWater() || player.isInLava() || Sequences.active()) {
                ground = NONE;
                release();
                return;
            }
            int level = MathHelper.floor(player.getY() + 1e-6) - 1;
            if (player.isOnGround()) ground = level;
            else if (ground != NONE && level == ground + 1) level = ground; // a jump: land back on the level it left
            if (player.getVelocity().y > .1) { rest(); return; }            // still rising
            Box box = player.getBoundingBox();
            double dx = player.getX() - player.prevX, dz = player.getZ() - player.prevZ;
            if (dx * dx + dz * dz > 1) dx = dz = 0;                         // a teleport or correction, not a step
            boolean now = standing(world, player, box);
            Box next = box.offset(dx, 0, dz);
            Box feet = now ? next : box;                                    // where support is needed first
            List<BlockPos> cells;
            if (now && standing(world, player, next)) {
                // Still supported: only a gap under the center counts. Ground within one block under it (two with
                // step_down, so walking downhill works) is no gap.
                Vec3d c = feet.getCenter();
                double depth = stepDown.get() ? 2 : 1;
                if (!world.isSpaceEmpty(player, new Box(c.x - 1e-3, feet.minY - depth, c.z - 1e-3, c.x + 1e-3, feet.minY, c.z + 1e-3))) {
                    rest();
                    return;
                }
                cells = List.of(BlockPos.ofFloored(c.x, level, c.z));
            } else {
                cells = under(feet, level);
                for (var c : cells) if (solid(world, c)) { rest(); return; }   // it comes down on this level anyway
                if (stepDown.get()) for (var c : cells) if (solid(world, c.down())) { rest(); return; } // walking downhill
            }

            var allowed = Act.items(blocks.get());
            Hand hand = null;
            int slot = -1;
            if (fits(player.getMainHandStack(), allowed, world)) hand = Hand.MAIN_HAND;
            else if (fits(player.getOffHandStack(), allowed, world)) hand = Hand.OFF_HAND;
            else if ((slot = Act.hotbar(s -> fits(s, allowed, world))) >= 0) hand = Hand.MAIN_HAND;
            if (hand == null) { rest(); return; }
            var stack = slot >= 0 ? player.getInventory().getStack(slot) : player.getStackInHand(hand);
            var state = ((BlockItem) stack.getItem()).getBlock().getDefaultState();

            // Choose before claiming anything, so a gap that cannot be filled leaves the inputs to other features.
            BlockPos target = null, helper = null;
            for (var c : cells) if (fillable(world, player, c, state) && Act.clickFor(c) != null) { target = c; break; }
            if (target == null) search: for (var c : cells) {
                if (!fillable(world, player, c, state)) continue;
                for (var h : beside(c, feet.getCenter()))
                    if (fillable(world, player, h, state) && Act.clickFor(h) != null) { target = c; helper = h; break search; }
            }
            if (target == null) { rest(); return; }
            boolean claimed = slot >= 0 ? Control.claim(id(), Control.Input.SLOT, Control.Input.USE)
                    : Control.claim(id(), Control.Input.USE);
            if (!claimed) { rest(); return; }
            idle = 0;
            if (slot >= 0) {
                if (previous < 0) previous = player.getInventory().selectedSlot;
                Act.select(slot);
                chosen = slot;
            }
            // The second click goes against the block the first one predicted, which the client shows at once.
            if (helper != null && !Act.placeAgainst(helper, hand)) return;
            Act.placeAgainst(target, hand);
        }

        /** Whether something solid is right under the box (within 0.05 blocks), a boat or other vehicle included. */
        private static boolean standing(ClientWorld world, ClientPlayerEntity player, Box box) {
            return !world.isSpaceEmpty(player, new Box(box.minX, box.minY - .05, box.minZ, box.maxX, box.minY, box.maxZ));
        }

        private static boolean solid(ClientWorld world, BlockPos pos) {
            return !world.getBlockState(pos).getCollisionShape(world, pos).isEmpty();
        }

        /** Cells at level under the box (one to four), nearest the box center first. */
        private static List<BlockPos> under(Box box, int level) {
            var out = new ArrayList<BlockPos>();
            for (int x = MathHelper.floor(box.minX + 1e-4); x <= MathHelper.floor(box.maxX - 1e-4); x++)
                for (int z = MathHelper.floor(box.minZ + 1e-4); z <= MathHelper.floor(box.maxZ - 1e-4); z++)
                    out.add(new BlockPos(x, level, z));
            var center = box.getCenter();
            out.sort(Comparator.comparingDouble(p -> MathHelper.square(p.getX() + .5 - center.x) + MathHelper.square(p.getZ() + .5 - center.z)));
            return out;
        }

        /** The four horizontal neighbors of a cell, nearest the given point first. */
        private static List<BlockPos> beside(BlockPos cell, Vec3d near) {
            var out = new ArrayList<BlockPos>();
            for (var d : Direction.Type.HORIZONTAL) out.add(cell.offset(d));
            out.sort(Comparator.comparingDouble(p -> MathHelper.square(p.getX() + .5 - near.x) + MathHelper.square(p.getZ() + .5 - near.z)));
            return out;
        }

        /** Empty, inside the world, away from redstone, and clear of every entity for this block (BlockItem.canPlace). */
        private static boolean fillable(ClientWorld world, ClientPlayerEntity player, BlockPos pos, BlockState state) {
            return Act.replaceable(pos) && !world.isOutOfHeightLimit(pos) && !Act.nearCircuit(pos)
                    && world.canPlace(state, pos, ShapeContext.of(player));
        }

        /**
         * A listed block, or with an empty list any plain full block: opaque, not falling (sand or gravel would drop
         * out from under the player) and inert (Act.inert), because clickFor never clicks any other block, so the
         * bridge could not go on from it.
         */
        private static boolean fits(ItemStack stack, Set<Item> allowed, ClientWorld world) {
            if (!(stack.getItem() instanceof BlockItem b)) return false;
            if (!allowed.isEmpty()) return allowed.contains(b);
            var state = b.getBlock().getDefaultState();
            return state.isOpaqueFullCube(world, BlockPos.ORIGIN) && !(b.getBlock() instanceof FallingBlock)
                    && Act.inert(world, BlockPos.ORIGIN, state);
        }

        /** Nothing to do this tick; after half a second of that the inputs and the slot are given back. */
        private void rest() { if (++idle > 10) release(); }

        /** Gives the inputs back and restores the slot, unless the player picked another one meanwhile. */
        private void release() {
            var player = MinecraftClient.getInstance().player;
            if (previous >= 0 && restore.get() && player != null && player.getInventory().selectedSlot == chosen) Act.select(previous);
            previous = chosen = -1;
            idle = 0;
            Control.release(id());
        }

        public void onDisable() { ground = NONE; release(); }
    }

    // ---- 2.0 fast use -------------------------------------------------------------------------------------

    /**
     * Holding the use key uses the held item or tool again every interval instead of vanilla's 200 ms.
     *
     * While it runs it makes the repeats itself (END_CLIENT_TICK) with the steps MinecraftClient.doItemUse takes for a
     * block or empty target, and holds itemUseCooldown at 2 or more so vanilla's own held-key repeat, which fires at 0
     * after tick() counts down, never adds a second, unpaced use; once it stops, vanilla's countdown runs on as usual.
     * Intervals below 50 ms give several uses per tick (Pace). Every repeat aims again first
     * (GameRenderer.updateTargetedEntity) and clicks a block face at most once per tick, so one spot never gets two
     * placements in a tick. A use that does nothing waits vanilla's 200 ms before the next try and frees the use
     * input meanwhile, so a useless item never floods the server or blocks Scaffold.
     * Charged items (bow, crossbow, trident) are released by this feature while the use key is held, see releaseCharged;
     * this is the former Rapid Fire. Items cooling down (ender pearls, chorus fruit) are left to vanilla: the server
     * passes on any item on cooldown (ServerPlayerInteractionManager.interactItem), so a repeat cannot lift it.
     * Left to vanilla: anything else held (a use
     * time above 0: shields, spyglasses, food, drinks, goat horns, riptide tridents), items a repeat would undo (fishing
     * rod, buckets, armor, elytra), aiming at an entity, and blocks a click would toggle or open (Act.inert). A repeat
     * never places a block next to a redstone component.
     */
    static final class FastUse implements ToggleFeature {
        /** MinecraftClient.doItemUse sets itemUseCooldown to 4 ticks: vanilla's held-key rhythm. */
        private static final int VANILLA_MS = 200;
        private record Click(BlockPos pos, Direction side) {}
        private final Setting<Integer> interval = millis("interval_ms", 50, 10, VANILLA_MS).ticks("interval");
        /**
         * Pause between two broken blocks in ms, survival and creative: 0 removes the pause, 250 is vanilla's 5 ticks.
         * ClientPlayerInteractionManager sets blockBreakingCooldown to 5 after a finished break and after every instant
         * creative break; this caps it each tick. A vanilla server has no matching rule (survival wants 70 percent
         * progress, creative breaks at once). Speed Mine caps the same counter in survival; the smaller cap wins.
         */
        private final Setting<Integer> breakInterval = millis("break_interval_ms", 0, 0, 250);
        private final Setting<Boolean> bow = bool("bow", true), crossbow = bool("crossbow", true), trident = bool("trident", true);
        /**
         * Draw time before each release. Client and server both count it in whole game ticks
         * (LivingEntity.tickActiveItemStack), so values round up to ticks. BowItem.getPullProgress reaches 1 (full
         * power, critical arrow) after 20 ticks = 1000 ms; BowItem.onStoppedUsing shoots nothing under 0.1 pull. The
         * server counts from when the use packet reached it, up to a tick behind, so the shortest is 4 ticks.
         */
        private final Setting<Integer> bowCharge = millis("bow_charge_ms", 1000, 200, 1000);
        /**
         * Extra wait before releasing a crossbow, 0 = as soon as it can load. CrossbowItem.onStoppedUsing loads only at
         * pull progress 1, that is CrossbowItem.getPullTime ticks (25, minus 5 per Quick Charge level), so the
         * release never comes earlier than that plus one tick of margin.
         */
        private final Setting<Integer> crossbowCharge = millis("crossbow_charge_ms", 0, 0, 1500);
        /**
         * TridentItem.onStoppedUsing needs 10 ticks of use, and its throw power does not grow with more, so the
         * shortest is 11 ticks (the server may count one tick fewer).
         */
        private final Setting<Integer> tridentCharge = millis("trident_charge_ms", 600, 550, 1500);
        private final Pace pace = new Pace();
        private boolean running;
        public String id() { return "fast_use"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(interval, breakInterval, bow, bowCharge, crossbow, crossbowCharge, trident, tridentCharge); }
        public void onDisable() { stop(); }

        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            capBreakPause(client);
            releaseCharged(client, player);
            if (!holding(client, player)) { stop(); return; }
            client.gameRenderer.updateTargetedEntity(1.0F); // aim from where this tick's move left the player
            if (!aimed(client, player)) { stop(); return; }
            if (!running) {
                // The press itself, or vanilla's last repeat, was the first use: repeats start one interval later.
                running = true;
                pace.reset();
                pace.ready(interval.get());
            }
            int due = pace.due(interval.get(), Math.max(1, 100 / interval.get()));
            if (due > 0) {
                // Another automation holds the use input: leave the repeat to vanilla until it lets go.
                if (!Control.claim(id(), Control.Input.USE)) { stop(); return; }
                var clicked = new HashSet<Click>();
                for (int i = 0; i < due; i++) {
                    if (i > 0) {
                        client.gameRenderer.updateTargetedEntity(1.0F); // the last use may have placed what is aimed at
                        if (!holding(client, player) || !aimed(client, player)) break;
                    }
                    if (client.crosshairTarget instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                            && !clicked.add(new Click(hit.getBlockPos(), hit.getSide()))) break;
                    if (!useOnce(client, player)) {
                        pace.restart(VANILLA_MS);
                        Control.release(id());
                        break;
                    }
                }
            }
            var access = (ClientAccessor) client;
            if (access.modularCircuit$useCooldown() < 2) access.modularCircuit$setUseCooldown(2);
        }

        /** Ticks of break pause for a setting in ms, rounded up so the pause never ends early (250 ms = vanilla's 5). */
        static int breakCapTicks(int ms) { return (ms + 49) / 50; }

        /** Caps the client's pause between broken blocks, in survival and creative; runs every tick so it applies before the next break. */
        private void capBreakPause(MinecraftClient client) {
            var im = client.interactionManager;
            if (im == null) return;
            var access = (InteractionAccessor) im;
            int cap = breakCapTicks(breakInterval.get());
            if (access.modularCircuit$cooldown() > cap) access.modularCircuit$setCooldown(cap);
        }

        /**
         * While the use key is held and a charged item is being drawn, stops the use once its charge time has passed,
         * the way vanilla does on key release (ClientPlayerInteractionManager.stopUsingItem sends RELEASE_USE_ITEM and
         * ends the use). The held key then starts the next cycle through vanilla's own repeat in a later tick, so the
         * release and the next use never share a tick (one use packet per tick). A bow shoots on release; a crossbow
         * loads on release, fires on the next use (CrossbowItem.use on a charged crossbow) and charges on the one
         * after; a trident throws on release. Riptide tridents are left alone: they need water or rain
         * (TridentItem.onStoppedUsing) and belong to the riptide features.
         */
        private void releaseCharged(MinecraftClient client, ClientPlayerEntity player) {
            if (player == null || client.interactionManager == null || client.currentScreen != null
                    || !client.options.useKey.isPressed() || !player.isUsingItem() || Sequences.active()) return;
            ItemStack stack = player.getActiveItem();
            int ticks;
            if (stack.getItem() instanceof BowItem && bow.get()) ticks = ticksOf(bowCharge.get());
            else if (stack.getItem() instanceof CrossbowItem && crossbow.get())
                ticks = Math.max(ticksOf(crossbowCharge.get()), CrossbowItem.getPullTime(stack) + 1);
            else if (stack.getItem() instanceof TridentItem && trident.get() && EnchantmentHelper.getRiptide(stack) == 0)
                ticks = ticksOf(tridentCharge.get());
            else return;
            if (player.getItemUseTime() >= ticks) client.interactionManager.stopUsingItem(player);
        }

        private static int ticksOf(int ms) { return (ms + 49) / 50; }

        /** Hands the held-key repeat back to vanilla, whose itemUseCooldown counts down from where it is. */
        private void stop() {
            if (!running) return;
            running = false;
            pace.reset();
            Control.release(id());
        }

        /** The use key is held for a repeatable item and nothing else has the hands (doItemUse's own conditions). */
        private static boolean holding(MinecraftClient client, ClientPlayerEntity player) {
            return player != null && client.world != null && client.interactionManager != null && client.currentScreen == null
                    && client.options.useKey.isPressed() && !player.isUsingItem() && !player.isRiding() && !player.isSpectator()
                    && !client.interactionManager.isBreakingBlock() && !Sequences.active() && eligible(player);
        }

        /** The hand doItemUse tries first holds an item worth repeating, and no item a repeat would undo waits in the other. */
        private static boolean eligible(ClientPlayerEntity player) {
            ItemStack main = player.getMainHandStack(), off = player.getOffHandStack();
            ItemStack first = main.isEmpty() ? off : main;
            // doItemUse moves on to the offhand whenever the main hand's use passes.
            return !first.isEmpty() && repeatable(player, first) && (main.isEmpty() || !undoes(off.getItem()));
        }

        /** Not cooling down, not held or charged, and not undone by the next use. */
        private static boolean repeatable(ClientPlayerEntity player, ItemStack stack) {
            Item item = stack.getItem();
            if (player.getItemCooldownManager().isCoolingDown(item)) return false;
            // A use time means vanilla times a hold. Splash and lingering potions report PotionItem's drinking time
            // but ThrowablePotionItem.use throws them at once.
            if (stack.getMaxUseTime() > 0 && !(item instanceof ThrowablePotionItem)) return false;
            return !undoes(item);
        }

        /** Items whose next use reverses the last: cast and reel, place and scoop fluid, wear and take off. */
        private static boolean undoes(Item item) {
            return item instanceof FishingRodItem || item instanceof FluidModificationItem || item instanceof Equipment;
        }

        /**
         * Whether the current aim may be repeated: nothing, or a block whose click reaches the item (Act.inert, or
         * sneaking with an item, which skips the block's own use in ServerPlayerInteractionManager.interactBlock) and is
         * no redstone component, with any block placed there landing clear of redstone. Never an entity: feeding,
         * trading and item frames stay at vanilla's pace.
         */
        private static boolean aimed(MinecraftClient client, ClientPlayerEntity player) {
            var target = client.crosshairTarget;
            if (target == null || target.getType() == HitResult.Type.MISS) return true;
            if (!(target instanceof BlockHitResult hit) || target.getType() != HitResult.Type.BLOCK) return false;
            var world = client.world;
            var pos = hit.getBlockPos();
            var state = world.getBlockState(pos);
            boolean itemOnly = player.shouldCancelInteraction() && !(player.getMainHandStack().isEmpty() && player.getOffHandStack().isEmpty());
            if (Act.circuit(state) || !itemOnly && !Act.inert(world, pos, state)) return false;
            boolean places = player.getMainHandStack().getItem() instanceof BlockItem || player.getOffHandStack().getItem() instanceof BlockItem;
            return !places || !Act.nearCircuit(state.isReplaceable() ? pos : pos.offset(hit.getSide()));
        }

        /**
         * One use the way MinecraftClient.doItemUse makes it for a block or empty target: each hand in turn, the block
         * click first and then the item, a FAIL ends it. Air place gets an empty target first, as its doItemUse hook
         * does. True when some hand's action took.
         */
        private static boolean useOnce(MinecraftClient client, ClientPlayerEntity player) {
            var target = client.crosshairTarget;
            if ((target == null || target.getType() == HitResult.Type.MISS) && interceptUse()) return true;
            for (Hand hand : Hand.values()) {
                ItemStack stack = player.getStackInHand(hand);
                if (!stack.isItemEnabled(client.world.getEnabledFeatures())) return false;
                if (target instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
                    int count = stack.getCount();
                    ActionResult result = client.interactionManager.interactBlock(player, hand, hit);
                    if (result.isAccepted()) {
                        if (result.shouldSwingHand()) {
                            player.swingHand(hand);
                            if (!stack.isEmpty() && (stack.getCount() != count || client.interactionManager.hasCreativeInventory()))
                                client.gameRenderer.firstPersonRenderer.resetEquipProgress(hand);
                        }
                        return true;
                    }
                    if (result == ActionResult.FAIL) return false;
                }
                if (!stack.isEmpty()) {
                    ActionResult result = client.interactionManager.interactItem(player, hand);
                    if (result.isAccepted()) {
                        if (result.shouldSwingHand()) player.swingHand(hand);
                        client.gameRenderer.firstPersonRenderer.resetEquipProgress(hand);
                        return true;
                    }
                }
            }
            return false;
        }
    }

    // ---- 1.6.0 ghost hand ---------------------------------------------------------------------------------

    /** Shows the container behind the block you look at; its key opens it. The server still checks reach. */
    static final class GhostHand implements ToggleFeature, WorldRenderer {
        final ActionFeature open = new ActionFeature() {
            public String id() { return "ghost_hand_open"; }
            public String category() { return "fixes"; }
            public boolean listed() { return false; }
            public String parentId() { return "ghost_hand"; }
            public boolean requiresWorld() { return true; }
            public void execute() {
                var pos = target();
                var client = MinecraftClient.getInstance();
                var player = client.player;
                if (pos == null || client.interactionManager == null || player == null) { Act.tell("mc.ui.ghost_hand_none"); return; }
                // Sneaking with an item skips the container's own use: the click would use the item behind the wall.
                if (player.shouldCancelInteraction() && !(player.getMainHandStack().isEmpty() && player.getOffHandStack().isEmpty())) {
                    Act.tell("mc.ui.ghost_hand_sneaking");
                    return;
                }
                client.interactionManager.interactBlock(player, Hand.MAIN_HAND,
                        new BlockHitResult(Vec3d.ofCenter(pos), Direction.UP, pos, false));
            }
        };
        public String id() { return "ghost_hand"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }

        /** The first container on the look ray behind a block with collision, within the range a vanilla server opens. */
        static BlockPos target() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.world == null) return null;
            Vec3d eye = player.getEyePos(), dir = player.getRotationVec(1);
            boolean blocked = false;
            BlockPos last = null;
            for (double d = 0; d <= Act.reach(); d += .1) {
                var pos = BlockPos.ofFloored(eye.add(dir.multiply(d)));
                if (pos.equals(last)) continue;
                last = pos;
                if (client.world.getBlockEntity(pos) instanceof LockableContainerBlockEntity) {
                    // ServerPlayNetworkHandler.onPlayerInteractBlock ignores a click on a block centered beyond 6 blocks.
                    return blocked && eye.squaredDistanceTo(Vec3d.ofCenter(pos)) <= Act.SERVER_REACH_SQ ? pos.toImmutable() : null;
                }
                if (!client.world.getBlockState(pos).getCollisionShape(client.world, pos).isEmpty()) blocked = true;
            }
            return null;
        }

        public void renderWorld(WorldRenderContext ctx) {
            var pos = target();
            if (pos != null) Draw.outlines(ctx, List.of(new Box(pos).expand(.01)), 0xE2C28A, true, id());
        }
    }

    // ---- 1.6.0 reach --------------------------------------------------------------------------------------

    /** Shows building and attack reach; building reach may grow up to the vanilla server's 6 block limit. */
    static final class Reach implements ToggleFeature, HudRenderer {
        final Setting<Double> block = decimal("block_reach", 5, 4.5, 6);
        private final Setting<Boolean> hud = bool("show_hud", true);
        public String id() { return "reach"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(block, hud); }
        public void onEnable() { reach = this; }
        public void onDisable() { if (reach == this) reach = null; }
        public void renderHud(DrawContext ctx, float delta) {
            if (!hud.get()) return;
            var client = MinecraftClient.getInstance();
            if (client.player == null || client.options.hudHidden) return;
            String text = net.minecraft.client.resource.language.I18n.translate("mc.ui.reach_hud",
                    String.format(Locale.ROOT, "%.1f", Act.reach()), client.player.isCreative() ? "5.0" : "3.0");
            int w = client.textRenderer.getWidth(text);
            ctx.drawText(client.textRenderer, text, ctx.getScaledWindowWidth() / 2 - w / 2, ctx.getScaledWindowHeight() / 2 + 12, 0xB0E6EBEF, false);
        }
    }
}
