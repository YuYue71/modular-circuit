package tw.yuyue.modularcircuit.play;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * 2.3 No slowdown, Fluid freedom and Blink: the local player's own physics ignore what normally holds it back.
 *
 * What a vanilla 1.20.4 server accepts (ServerPlayNetworkHandler.onPlayerMove): it never runs the player's physics.
 * It replays each move packet's displacement through player.move and
 * - "moved too quickly": refuses a packet farther than sqrt(100 x n) blocks from where the player stood when the
 *   server tick began (lastTickX), less the server-side velocity, where n counts the move packets of that tick and
 *   restarts at 1 past 5. One packet a tick may move about 10 blocks, five packets about 22.4 in all.
 * - "moved wrongly": refuses a replayed move that ends more than 0.25 blocks from the requested position
 *   horizontally (a vanilla bug zeroes the vertical difference), when the old position was free. Otherwise the
 *   server takes the client's position exactly.
 *
 * No slowdown (NoSlowMixin, NoSlowPlayerMixin, SlimeStepMixin, HoneySlideMixin): cobwebs, sweet berry bushes and powder
 * snow call Entity.slowMovement, which scales the next move; soul sand and honey lower getVelocityMultiplier, honey also
 * the jump and slows a slide down its sides; slime damps the walk on it (SlimeBlock.onSteppedOn). Each is skipped for
 * the local player. The server's own copy of the player still collides with the first three and scales the replayed
 * move, so the difference grows with speed: at walking and sprinting speed (0.22-0.28 blocks a tick) a cobweb's 0.25
 * leaves 0.16-0.21, under the 0.25 limit, and the client's position stands; faster moves through a cobweb (Speed) are
 * pulled back. The others change only velocity, which the server does not replay, so they pass at any speed.
 *
 * Fluid freedom (FluidFreeMixin, NoSlowPlayerMixin): shouldSwimInFluids picks the fluid branches of LivingEntity.travel,
 * so answering false there for the local player moves it in water and lava with the land physics: full walking speed,
 * normal gravity, no slow sinking. The same method also gates every jump in tickMovement, so it is answered only inside
 * travel (2.3 testing found jumps dead, on land too, while the whole method answered false); a jump key in a fluid
 * then reaches swimUpward, which becomes a land jump from the bottom. Swimming (the sprint pose) is kept off as well, since
 * its pitch steering is what lifts a swimmer, and isPushedByFluids answers false with the current option, so flowing
 * water no longer carries the player. The server replays positions only and the floating kick never counts a player
 * inside a fluid, so a vanilla server accepts it.
 *
 * Blink: moves the player up to a set distance along its facing, level, straight up or down (auto: by how steep the
 * look is) or along the full look. The client is placed at the end at once; the server is walked there by the
 * plan's packets in the next few ticks, while vanilla's own movement packets wait (BlinkPacketMixin). The path is
 * planned once on the client with the same block collision the server replays (Entity.adjustMovementForCollisions)
 * and stops at the first block in the way.
 * Through blocks (off by default; the user's choice after 2.3 testing): the server pulls a player back only when the
 * packet's position itself collides (isPlayerNotCollidingWithBlocks) or, for "moved wrongly", when the replay ends
 * apart horizontally; creative and spectator skip "moved wrongly" and the vertical difference is always zeroed. So
 * a straight up or down blink passes floors and ceilings in survival, and in creative any direction passes walls;
 * other survival blinks stop at blocks as before. The path is then scanned for its free stretches (spans) and every
 * packet lands in one: a stretch is reachable when the blocks before it are one hop thin (STEADY, or the whole
 * forced burst allowance). Straight up ends standing on the highest block passed within the distance; any other
 * direction goes as far as the last reachable stretch allows. Never below the world's bottom (the void) or into an unloaded chunk.
 * Risk: any anti-cheat plugin pulls these back; the help says so.
 * Two modes:
 * - steady: one packet a tick, STEADY blocks each, so two packets bunched into one server tick by lag still pass.
 * - forced: bursts of up to BURST packets in one tick, the k-th at FORCED x sqrt(k) blocks from the burst start, about
 *   20 blocks at once, with GAP quiet ticks between bursts. Risk: this leans on the per-tick packet allowance; lag
 *   that merges a burst with the next tick's packets, or any anti-cheat plugin, gets it pulled back or kicked. The user
 *   authorised it as an exception to the project's no packet timing rule, with that warning in its help.
 * A server teleport or correction during the blink (SetbackMixin), or the player found away from the end, ends it and
 * hands the packets back to vanilla. A blink that goes down arms Safety.untilLanding before its first packet: the
 * server adds every airborne packet's drop to the fall distance and applies it on the grounded last one, so the guard
 * must report the landings on the way (2.3 found this missing for down blinks). One that ends in the air arms it too.
 *
 * Depends on: Safety (landing protection), Setting. Ticks: START_CLIENT_TICK, client thread. The mixin hooks answer
 * vanilla for every entity but the local client player.
 */
public final class Unhindered {
    private Unhindered() {}

    static NoSlow slow;
    static FluidFree fluid;
    private static Blink blink;

    public static void register(FeatureRegistrar r) {
        r.register(new NoSlow());
        r.register(new FluidFree());
        r.register(blink = new Blink());
        // A blink under way finishes even when the cheat restriction withholds Blink meanwhile: it lasts at most about
        // 11 ticks, and cutting its plan would leave the client at the end with the server partway, a pull back.
        ClientTickEvents.START_CLIENT_TICK.register(client -> { if (blink != null) blink.step(client); });
    }

    /** Whether an entity is the local client player. Hot path: an identity test after a null check. */
    private static boolean local(Entity entity) {
        var player = MinecraftClient.getInstance().player;
        return player != null && entity == player;
    }

    // ---- No slowdown --------------------------------------------------------------------------------------------

    static final class NoSlow implements ToggleFeature {
        final Setting<Boolean> cobweb = bool("cobweb", true), berry = bool("berry_bush", true),
                snow = bool("powder_snow", true), soulSand = bool("soul_sand", true), honey = bool("honey", true),
                slime = bool("slime", true);
        public String id() { return "no_slow"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(cobweb, berry, snow, soulSand, honey, slime); }
        public void onEnable() { slow = this; }
        public void onDisable() { if (slow == this) slow = null; }
    }

    /** Whether Entity.slowMovement from this block is skipped for the entity (NoSlowMixin, HEAD). */
    public static boolean skipSlow(Entity entity, BlockState state) {
        var s = slow;
        if (s == null || !local(entity)) return false;
        return state.isOf(Blocks.COBWEB) ? s.cobweb.get()
                : state.isOf(Blocks.SWEET_BERRY_BUSH) ? s.berry.get()
                : state.isOf(Blocks.POWDER_SNOW) && s.snow.get();
    }

    /**
     * Walking speed factor of the block under the local player (NoSlowPlayerMixin, PlayerEntity.getVelocityMultiplier):
     * 1 instead of soul sand's or honey's 0.4 when that option is on. Entity.getVelocityMultiplier reads the block at
     * the feet, then the one half a block below; both are checked here, any other slowing block stays.
     */
    public static float velocity(Entity entity, float vanilla) {
        var s = slow;
        if (s == null || vanilla >= 1 || !local(entity)) return vanilla;
        World world = entity.getWorld();
        BlockState at = world.getBlockState(entity.getBlockPos());
        BlockState below = world.getBlockState(BlockPos.ofFloored(entity.getX(), entity.getY() - 0.500001, entity.getZ()));
        return lifted(at, s) || lifted(below, s) ? 1 : vanilla;
    }

    private static boolean lifted(BlockState state, NoSlow s) {
        return state.isOf(Blocks.SOUL_SAND) && s.soulSand.get() || state.isOf(Blocks.HONEY_BLOCK) && s.honey.get();
    }

    /** Jump factor (NoSlowMixin, Entity.getJumpVelocityMultiplier): 1 instead of honey's 0.5 with the honey option. */
    public static float jump(Entity entity, float vanilla) {
        var s = slow;
        if (s == null || vanilla >= 1 || !s.honey.get() || !local(entity)) return vanilla;
        World world = entity.getWorld();
        boolean honey = world.getBlockState(entity.getBlockPos()).isOf(Blocks.HONEY_BLOCK)
                || world.getBlockState(BlockPos.ofFloored(entity.getX(), entity.getY() - 0.500001, entity.getZ())).isOf(Blocks.HONEY_BLOCK);
        return honey ? 1 : vanilla;
    }

    /** Whether the slime block's walking damp is skipped (SlimeStepMixin, SlimeBlock.onSteppedOn HEAD). */
    public static boolean skipSlime(Entity entity) {
        var s = slow;
        return s != null && s.slime.get() && local(entity);
    }

    /** Whether the slow slide down a honey block's side is skipped (HoneySlideMixin, HoneyBlock.onEntityCollision HEAD). */
    public static boolean skipHoneySlide(Entity entity) {
        var s = slow;
        return s != null && s.honey.get() && local(entity);
    }

    // ---- Fluid freedom ------------------------------------------------------------------------------------------

    static final class FluidFree implements ToggleFeature {
        final Setting<Boolean> lava = bool("lava", false), current = bool("no_current", true);
        public String id() { return "fluid_free"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(lava, current); }
        public void onEnable() { fluid = this; }
        public void onDisable() { if (fluid == this) fluid = null; }
    }

    /** Whether the local player moves with land physics in its fluid: always in water, in lava with that option. */
    private static boolean free(Entity entity) {
        var f = fluid;
        if (f == null || !local(entity)) return false;
        return !entity.isInLava() || f.lava.get();
    }

    /** LivingEntity.shouldSwimInFluids as LivingEntity.travel asks it, for the local player (FluidFreeMixin). */
    public static boolean swims(Entity entity, boolean vanilla) { return vanilla && !free(entity); }

    /**
     * Whether PlayerEntity.updateSwimming is replaced by "not swimming" (NoSlowPlayerMixin, HEAD), and swimUpward by a
     * land jump (FluidFreeMixin).
     */
    public static boolean noSwimming(Entity entity) { return free(entity); }

    /** PlayerEntity.isPushedByFluids for the local player: false with the current option (NoSlowPlayerMixin). */
    public static boolean pushed(Entity entity, boolean vanilla) {
        var f = fluid;
        return vanilla && !(f != null && f.current.get() && local(entity));
    }

    // ---- Blink --------------------------------------------------------------------------------------------------

    /** Blocks a steady blink moves each tick: two of them bunched into one server tick stay under its 14.1 limit. */
    static final double STEADY = 6;
    /** Forced burst: k-th packet at FORCED x sqrt(k) blocks, 90% of the server's sqrt(100 x k) allowance. */
    static final double FORCED = 9;
    static final int BURST = 5, GAP = 2;
    /** Longest blink in blocks. */
    static final int MAX_DISTANCE = 64;
    /** Collision probe step while planning, and the search depth for the last free point of a blocked step. */
    private static final double PROBE = .5;
    private static final int SEARCH = 12;
    /** Distance from the end at which the held player counts as moved away (pulled back, pushed) and the blink ends. */
    private static final double PULLED = 2;
    /** Auto direction: a look this many degrees up or down blinks straight up or down, anything flatter level. */
    static final float STEEP = 45;

    static final class Blink implements ActionFeature {
        final Setting<Integer> distance = integer("distance", 16, 1, MAX_DISTANCE);
        final Setting<String> mode = choice("mode", "steady", "steady", "forced");
        final Setting<String> aim = choice("direction", "auto", "auto", "level", "view");
        final Setting<Boolean> through = bool("through", false);
        /** Planned ticks still to send: each holds the positions sent that tick (none for a quiet tick). */
        private final ArrayDeque<List<Vec3d>> plan = new ArrayDeque<>();
        private Vec3d start;
        /** Where the client already stands while the plan walks the server there; null when no blink runs. */
        private Vec3d end;
        /** A server teleport arrived during the blink (Unhindered.teleported, client thread). */
        private boolean teleported;
        public String id() { return "blink"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(distance, mode, aim, through); }

        /**
         * Plans the path and puts the client at its end at once, without interpolation, so the blink looks instant
         * (2.3 testing: stepping the client along with the packets looked like being dragged frame by frame). The
         * server is walked there by the plan's packets over the next ticks; until then vanilla's own movement packets
         * stay quiet (BlinkPacketMixin), since they would send the end before the server may accept it.
         */
        public void execute() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.world == null || player.hasVehicle() || player.isSleeping() || end != null) return;
            Vec3d dir = direction(player.getYaw(), player.getPitch(), aim.get());
            double max = Math.min(distance.get(), MAX_DISTANCE);
            boolean forced = mode.get().equals("forced");
            double reach;
            List<double[]> ticks;
            if (through.get() && (player.isCreative() || player.isSpectator() || (dir.x == 0 && dir.z == 0))) {
                double[] spans = spans(player, dir, max);
                reach = throughEnd(spans, dir.x == 0 && dir.z == 0 && dir.y > 0, forced);
                ticks = schedule(spans, reach, forced);
            } else {
                reach = reach(player, dir, max);
                ticks = schedule(reach, forced);
            }
            if (reach < .05 || ticks.isEmpty()) return;
            start = player.getPos();
            if (dir.y < 0) Safety.untilLanding();
            for (var tick : ticks) {
                var points = new ArrayList<Vec3d>(tick.length);
                for (double s : tick) points.add(start.add(dir.multiply(s)));
                plan.add(points);
            }
            end = start.add(dir.multiply(reach));
            teleported = false;
            player.setVelocity(Vec3d.ZERO);
            player.setPosition(end);
            player.resetPosition();
        }

        /**
         * One planned tick (START_CLIENT_TICK): sends its positions and holds the client at the end. The tick after the
         * last send releases the hold, so vanilla's next packet starts a new server tick and never joins a burst.
         */
        void step(MinecraftClient client) {
            if (end == null) return;
            var player = client.player;
            var net = client.getNetworkHandler();
            if (player == null || net == null || player.hasVehicle() || teleported || player.getPos().distanceTo(end) > PULLED) {
                // Pulled back, mounted or gone: the rest of the plan no longer starts where the server has the player.
                plan.clear();
                end = null;
                return;
            }
            if (plan.isEmpty()) {
                // Arrived on the server too: hand the packets back to vanilla.
                Box at = player.getBoundingBox().offset(end.subtract(player.getPos()));
                if (end.y < start.y - 2.5 || !grounded(player, at)) Safety.untilLanding();
                end = null;
                return;
            }
            var points = plan.poll();
            // Held at the end (a few ticks at most), so a server correction shows as a jump away from it.
            player.setVelocity(Vec3d.ZERO);
            player.setPosition(end);
            Box base = player.getBoundingBox().offset(start.subtract(player.getPos()));
            for (Vec3d p : points) {
                // Risk (forced): a burst shares one server tick; see the class comment.
                net.sendPacket(new PlayerMoveC2SPacket.Full(p.x, p.y, p.z, player.getYaw(), player.getPitch(),
                        grounded(player, base.offset(p.subtract(start)))));
            }
        }
    }

    /** Whether a blink is moving the server and vanilla's movement packets must wait (BlinkPacketMixin, HEAD). */
    public static boolean holdPackets() {
        var b = blink;
        return b != null && b.end != null;
    }

    /** A server teleport or correction arrived (SetbackMixin, client thread): a running blink stops. */
    public static void teleported() {
        var b = blink;
        if (b != null && b.end != null) b.teleported = true;
    }

    /**
     * Unit blink vector. level: the horizontal facing. view: the full look. auto: straight up or down for a look
     * STEEP degrees or more up or down, else level.
     */
    static Vec3d direction(float yaw, float pitch, String aim) {
        if (aim.equals("auto") && Math.abs(pitch) >= STEEP) return new Vec3d(0, pitch > 0 ? -1 : 1, 0);
        float p = aim.equals("view") ? pitch : 0;
        float f = p * MathHelper.RADIANS_PER_DEGREE, g = -yaw * MathHelper.RADIANS_PER_DEGREE;
        float h = MathHelper.cos(g), i = MathHelper.sin(g), j = MathHelper.cos(f), k = MathHelper.sin(f);
        return new Vec3d(i * j, -k, h * j);
    }

    /**
     * How far the player's box can travel along dir, up to max, before it touches a block: PROBE steps with the
     * server's collision, the blocked step searched for its last free fraction. Stops at unloaded chunks too.
     */
    private static double reach(ClientPlayerEntity player, Vec3d dir, double max) {
        World world = player.getWorld();
        Box box = player.getBoundingBox();
        double done = 0;
        while (done < max - 1e-9) {
            double len = Math.min(PROBE, max - done);
            if (!free(player, box, dir.multiply(len), world)) {
                double lo = 0, hi = len;
                for (int n = 0; n < SEARCH; n++) {
                    double mid = (lo + hi) / 2;
                    if (free(player, box, dir.multiply(mid), world)) lo = mid;
                    else hi = mid;
                }
                return done + lo;
            }
            box = box.offset(dir.multiply(len));
            done += len;
            Vec3d centre = box.getCenter();
            if (!world.isChunkLoaded(MathHelper.floor(centre.x) >> 4, MathHelper.floor(centre.z) >> 4)) return done - len;
        }
        return done;
    }

    /**
     * Free stretches of the path for a through-blocks blink, as [start0, end0, start1, end1, ...] distances along dir
     * up to max. A position is free when the player's box there touches no block, entity or world border
     * (isSpaceEmpty, the server's test of a packet's position); the start counts as free, since the server ignores
     * blocks the old box already touches. Boundaries are searched to SEARCH halvings inside each PROBE step; a free
     * pocket shorter than a step can be missed, which only makes the blink pass it. The scan ends at an unloaded
     * chunk or below the world's bottom, closing an open stretch at the last free probe.
     */
    private static double[] spans(ClientPlayerEntity player, Vec3d dir, double max) {
        World world = player.getWorld();
        Box box = player.getBoundingBox();
        var out = new ArrayList<Double>();
        out.add(0.0);
        boolean open = true;
        double prev = 0;
        while (prev < max - 1e-9) {
            double at = Math.min(prev + PROBE, max);
            Box there = box.offset(dir.multiply(at));
            Vec3d centre = there.getCenter();
            if (there.minY < world.getBottomY() || !world.isChunkLoaded(MathHelper.floor(centre.x) >> 4, MathHelper.floor(centre.z) >> 4)) {
                if (open) out.add(prev);
                return unbox(out);
            }
            boolean ok = room(player, box, dir, at, world);
            if (ok != open) {
                double lo = prev, hi = at;
                for (int n = 0; n < SEARCH; n++) {
                    double mid = (lo + hi) / 2;
                    if (room(player, box, dir, mid, world) == open) lo = mid;
                    else hi = mid;
                }
                out.add(open ? lo : hi);
                open = ok;
            }
            prev = at;
        }
        if (open) out.add(max);
        return unbox(out);
    }

    /** Whether the player's box moved s along dir is free (contracted a little, so resting on a block counts as free). */
    private static boolean room(Entity player, Box box, Vec3d dir, double s, World world) {
        return world.isSpaceEmpty(player, box.offset(dir.multiply(s)).contract(1e-7));
    }

    private static double[] unbox(List<Double> list) {
        return list.stream().mapToDouble(Double::doubleValue).toArray();
    }

    /** Widest block run one hop may cross: a steady packet's STEADY, or a whole forced burst's allowance. */
    static double hop(boolean forced) { return forced ? FORCED * Math.sqrt(BURST) : STEADY; }

    /**
     * Where a through-blocks blink ends, from its free spans: the last stretch reachable from the start (each block
     * run before it at most one hop), then its start when going up (standing on the highest block passed) or its end
     * otherwise. Up with nothing passed ends where the first stretch does, as a normal blink.
     */
    static double throughEnd(double[] spans, boolean up, boolean forced) {
        int last = 0;
        for (int j = 1; 2 * j + 1 < spans.length; j++) {
            if (spans[2 * j] - spans[2 * j - 1] > hop(forced) + 1e-9) break;
            last = j;
        }
        return up && last > 0 ? spans[2 * last] : spans[2 * last + 1];
    }

    /** The farthest free distance in spans not beyond limit, or -1 when none is. */
    private static double farthest(double[] spans, double limit) {
        double best = -1;
        for (int i = 0; i + 1 < spans.length && spans[i] <= limit + 1e-9; i += 2) best = Math.min(spans[i + 1], limit);
        return best;
    }

    /** Whether the box moves by the whole vector without any block shortening it. */
    private static boolean free(Entity player, Box box, Vec3d move, World world) {
        Vec3d got = Entity.adjustMovementForCollisions(player, move, box, world, List.of());
        return got.squaredDistanceTo(move) < 1e-10;
    }

    /** Whether a box would rest on a block: something to collide with just under it. */
    private static boolean grounded(Entity player, Box box) {
        Box under = new Box(box.minX, box.minY - .05, box.minZ, box.maxX, box.minY, box.maxZ);
        return !player.getWorld().isSpaceEmpty(player, under);
    }

    /**
     * Distances along the path sent in each planned tick, for a blink of reach blocks. Steady: one point every
     * STEADY blocks, one a tick. Forced: bursts of up to BURST points at FORCED x sqrt(k) from the burst start, GAP
     * empty ticks between bursts; the last point of every plan is the reach itself.
     */
    static List<double[]> schedule(double reach, boolean forced) {
        return schedule(new double[] {0, reach}, reach, forced);
    }

    /**
     * The same plan for a path whose free stretches are spans (through blocks): every point is the farthest free
     * distance the tick's allowance reaches, so a packet never stands inside a block. When a forced burst cannot
     * cross the block run ahead yet, it sends its next packet where it stands: the server's allowance grows with each
     * packet of the tick (sqrt(100 x n)), the same packet count risk as the burst itself. Empty when end cannot be
     * reached (a run wider than one hop), so the caller does nothing.
     */
    static List<double[]> schedule(double[] spans, double end, boolean forced) {
        var ticks = new ArrayList<double[]>();
        double at = 0;
        while (at < end - 1e-9) {
            if (!forced) {
                double next = farthest(spans, Math.min(end, at + STEADY));
                if (next <= at + 1e-9) return List.of();
                at = next;
                ticks.add(new double[] {at});
                continue;
            }
            if (!ticks.isEmpty()) for (int g = 0; g < GAP; g++) ticks.add(new double[0]);
            var burst = new ArrayList<Double>();
            double from = at;
            for (int k = 1; k <= BURST && at < end - 1e-9; k++) {
                at = Math.max(at, farthest(spans, Math.min(end, from + FORCED * Math.sqrt(k))));
                burst.add(at);
            }
            if (at <= from + 1e-9) return List.of();
            ticks.add(burst.stream().mapToDouble(Double::doubleValue).toArray());
        }
        return ticks;
    }
}
