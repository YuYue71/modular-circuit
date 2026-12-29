package tw.yuyue.origoblack.play;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.block.Blocks;
import net.minecraft.block.PointedDripstoneBlock;
import net.minecraft.block.enums.Thickness;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import tw.yuyue.origo.play.Protection;

/**
 * Fall guard, the Anti Hunger packet rule and the setback backoff of client-side movement (2.0).
 *
 * Fall guard. A vanilla server takes fall damage only from movement packets: ServerPlayNetworkHandler.onPlayerMove
 * passes packet.isOnGround() to ServerPlayerEntity.handleFall, and Entity.fall adds every reported drop to
 * fallDistance while the flag is false and applies LivingEntity.computeFallDamage (distance - 3, times the block's
 * factor) once it turns true. The server's own physics never adds any (ServerPlayerEntity.fall is empty); an upward
 * packet clears it without damage (onPlayerMove calls onLanding for upward moves), and so do water, ladders, slow
 * falling, levitation and riding. So this class keeps "fallen", an upper bound of the server's fall distance built
 * from the packets it sends, and while a holder (No fall damage, Flight) or a pending landing asks for it, it reports
 * onGround on the packet that would take the bound past LIMIT. That landing applies at most LIMIT blocks, below the
 * damage threshold, and the count starts again, so the real landing never hurts.
 * When the bound is unknown or already too high (after a teleport, or protection switched on mid-fall), a spoof would
 * apply it, so the player is lifted for one tick instead: the upward packet clears the server's count harmlessly.
 * The fall guard never spoofs a glide, because the server ends a glide on the ground (LivingEntity.tickFallFlying); a
 * guarded glide gets one tick of lift right before touchdown instead (flare). The crash guard does so on purpose: a
 * landing report ends a glide the server would crash into a wall (crash, guardCrash). 2.1.1: the elytra then deploys
 * again by itself once the server's push into the wall is gone (resume), so a crash costs a short drop, not the flight.
 *
 * Anti Hunger. Sprint exhaustion and the jump check only apply while the server believes the player stands on the
 * ground (ServerPlayerEntity.increaseTravelMotionStats, the jump test in onPlayerMove), so level ground is reported
 * as airborne while nothing has been gathered. The server's fall distance then stays exactly 0: no fall damage and
 * no critical hits can come of it.
 *
 * Setbacks: a server position correction while client-side movement runs means the server rejected it. Movement
 * pauses briefly; three corrections within ten seconds trip a stop.
 *
 * Depends on: Movement.moving (setback counting), Protection.tell, Glide. Mixins: FallGuardMixin (packet flag),
 * SetbackMixin (teleports), GlideStartMixin (elytra start after a spoof). Client thread only; packets the integrated
 * server decodes for LAN guests are built on its own thread and never reach ground().
 */
public final class Safety {
    private Safety() {}

    /** Largest fall distance the guard lets the server gather before it reports a landing. */
    static final double LIMIT = 2;
    /** Largest fall distance a reported landing may apply: damage starts above 3, the rest is float margin. */
    static final double SAFE = 2.9;
    /** Same over an upward dripstone tip, which hurts with (distance + 2) x 2 (PointedDripstoneBlock.onLandedUpon). */
    static final double SAFE_TIP = .9;
    /** Upward speed that makes the next packet rise, which clears the server's fall distance without damage. */
    static final double LIFT = .12;

    private static long clock, pausedUntil, tripStart, landingSince;
    private static int setbacks, lifts;
    private static boolean tripped;

    /** Upper bound of the server's fall distance from the packets sent so far; infinite when unknown. */
    private static double fallen = Double.POSITIVE_INFINITY;
    /** Height of the last position packet; NaN when unknown, so the next one starts counting fresh. */
    private static double lastY = Double.NaN;
    /** Whether the last packet reported onGround while the player was airborne. */
    private static boolean spoofed;
    /** onGround flag of the last movement packet; the server keeps it until the next one. */
    private static boolean sentGround;
    /** Player the state above belongs to; a new player object (join, respawn, dimension change) starts fresh. */
    private static ClientPlayerEntity owner;

    /** Features that keep the guard on while they run: no_fall, flight. */
    private static final Set<String> HOLDERS = new HashSet<>();
    /** Features that flare glide touchdowns: elytra_cruise while enabled. */
    private static final Set<String> GLIDERS = new HashSet<>();
    /** Protection until the player is down again, for launches and stops this mod caused. */
    private static boolean untilLanding, leftGround;
    private static boolean hunger;
    /** No fall damage's wall crash immunity: a glide that would hurt on the server is ended by a landing report. */
    private static boolean kinetic;
    /** A hover session also needs the prediction, whatever No fall damage says: the server glides under it. */
    private static boolean hoverGuard;
    /** Player age of the last crash report, so one tick sends one. */
    private static int crashAge = -1;
    /** Drop that the airborne packets of tick dropAge added to the server's count; a later landing report applies it too. */
    private static double tickDrop;
    private static int dropAge = -1;
    /** Set when lift() asked for an upward tick; a hover, which sets its whole velocity, reads it (takeLift). */
    private static boolean lifted;

    /** 2.1.1 resume: armed by a crash report (clock resumeFrom), until resume() deploys again or gives up. */
    private static boolean resumeArmed;
    private static long resumeFrom;
    /** Blocked axes of the crash that armed it (Glide.crashDir) and the estimate of the server's velocity at the report. */
    private static Vec3d resumeDir = Vec3d.ZERO, resumeSpeed = Vec3d.ZERO;
    /** Ticks in a row, since the report, that the reported position sat against the obstacle on every blocked axis. */
    private static int flushTicks;
    /** Re-deploys in the current run of crashes and the clock of the last one. */
    private static int resumes;
    private static long lastResume = Long.MIN_VALUE / 2;
    /** A hover session runs: it deploys its own glides (Hover.redeploy), so resume() leaves them alone. */
    private static boolean ownDeploys;
    /**
     * Ticks the reported position has to sit against the obstacle before the deploy. One server air tick from there
     * clears the velocity into it (Entity.move); the other two are margin for packets that reach the server bunched up.
     */
    private static final int RESUME_FLUSH = 3;
    /** Ticks after the report that resume() waits at most; then the way down stays protected as before 2.1.1. */
    private static final int RESUME_WINDOW = 40;
    /** Re-deploys in a row (each within RUN_GAP ticks of the last) before the glide stays ended, so a wall cannot make it flicker. */
    private static final int MAX_RESUMES = 3, RUN_GAP = 60;
    /**
     * Without a wall to sit against, the deploy waits until an upper bound of the server's speed is under this: a glide
     * tick into a wall then loses less than the 0.3 blocks per tick that hurt. The bound is the estimate times 1.3 plus
     * 0.1 (it ran up to about 22 % low in a measured glide), decayed by air drag 0.91 per tick.
     */
    private static final double RESUME_SAFE = .25;

    /** Keeps the guard on while held, for the feature with this id. */
    static void hold(String id, boolean on) {
        if (on) HOLDERS.add(id);
        else HOLDERS.remove(id);
    }

    /** Flares glide touchdowns while on, for the feature with this id. */
    static void guardGlides(String id, boolean on) {
        if (on) GLIDERS.add(id);
        else GLIDERS.remove(id);
    }

    /** Protects until the player lands, touches water or mounts. Repeated calls keep the first arming. */
    static void untilLanding() {
        if (untilLanding) return;
        untilLanding = true;
        leftGround = false;
        landingSince = clock;
    }

    /** Crash immunity switch (No fall damage, kinetic). */
    static void kinetic(boolean on) { kinetic = on; }

    /** Crash prediction while Elytra Cruise is on (cruise and hover glides), independent of No fall damage. */
    static void hoverGuard(boolean on) { hoverGuard = on; }

    static boolean kinetic() { return kinetic || hoverGuard; }

    /** Elytra Cruise's hover session while it runs: it deploys again by itself, so resume() leaves its glides alone. */
    static void ownDeploys(boolean on) {
        ownDeploys = on;
        if (on) noResume();
    }

    /** A fold (double jump) ends the glide on purpose: a crash report of the same tick must not deploy it again. */
    static void noResume() {
        resumeArmed = false;
        flushTicks = 0;
    }

    /** Anti Hunger switch. */
    static void hunger(boolean on) { hunger = on; }

    /** Whether the last packet told the server the player stood on the ground while airborne. */
    public static boolean spoofed() { return spoofed; }

    /** onGround flag of the last movement packet, which the server's next tick runs with (Glide reads its air drag from it). */
    static boolean sentGround() { return sentGround; }

    /** Whether the server may have gathered more than the guard allows, so a glide left here needs a lift. */
    static boolean unsettled() { return fallen > LIMIT; }

    /**
     * Decides the onGround flag of a movement packet about to be sent (FallGuardMixin). real is the vanilla flag,
     * position tells whether the packet carries a position and y is its height.
     */
    public static boolean ground(boolean real, boolean position, double y) {
        var client = MinecraftClient.getInstance();
        var player = client.player;
        if (player == null) return real;
        if (player != owner) {
            owner = player;
            fallen = Double.POSITIVE_INFINITY;
            lastY = Double.NaN;
        }
        double drop = 0;
        boolean rising = false;
        if (position) {
            if (!Double.isNaN(lastY)) {
                drop = lastY - y;
                rising = y > lastY;
            }
            lastY = y;
        }
        spoofed = false;
        if (player.hasVehicle()) {
            // PlayerEntity.tickRiding clears it every server tick; riding packets carry no position.
            fallen = 0;
            lastY = Double.NaN;
            sentGround = real;
            return real;
        }
        boolean send = real;
        if (real) {
            if (skipHunger(client, player, drop)) send = false;
            else fallen = 0;
        } else if (rising) {
            fallen = 0;
        } else if (drop > 0) {
            boolean guard = guarding(player), tip = guard && spikes(player);
            if (guard && fallen + drop > (tip ? 0 : LIMIT) && fallen <= (tip ? SAFE_TIP : SAFE)) {
                send = true;
                spoofed = true;
                fallen = 0;
            } else {
                // Above the safe amount a spoof would apply it; tick() lifts the player instead.
                fallen += drop;
            }
        }
        if (!send && crash(player, drop)) {
            send = true;
            crashAge = player.age;
            spoofed = true;
            fallen = 0;
            Glide.stopped();
            armResume();
        }
        boolean cleared = serverClears(player);
        if (cleared) fallen = 0;
        // guardCrash may report a landing after this packet; that landing would apply what this tick's airborne packets added.
        if (dropAge != player.age) { dropAge = player.age; tickDrop = 0; }
        tickDrop = send || rising || cleared ? 0 : tickDrop + Math.max(0, drop);
        sentGround = send;
        return send;
    }

    /**
     * Wall crash immunity: whether this packet must report the ground because the server's own glide simulation would
     * crash the player into a wall next tick (LivingEntity.travel deals flyIntoWall in its fall-flying branch). A landing
     * report makes the server clear the glide flag before that tick (LivingEntity.tickFallFlying), so no damage comes of it.
     * Only when the landing itself is harmless: the server caps its fall distance near 1 while its glide is not diving
     * (Entity.limitFallDistance), plus this packet's drop, must stay under SAFE. Otherwise the crash is left to happen.
     */
    private static boolean crash(ClientPlayerEntity player, double drop) {
        if (!kinetic() || !player.isFallFlying() || player.isCreative() || player.isSpectator()) return false;
        return harmlessLanding(player, drop) && Glide.kineticAhead(player);
    }

    /**
     * Whether a landing report now applies a harmless fall (the server's count stays under SAFE). fallen bounds that count
     * from the packets sent. A glide the server has run for a tick or more without diving also caps it near 1
     * (Entity.limitFallDistance), plus what this tick's packets added (drop); right at glide start that cap has not run.
     */
    private static boolean harmlessLanding(ClientPlayerEntity player, double drop) {
        if (fallen <= SAFE) return true;
        // getRoll() is the glide tick count (LivingEntity.tick: it counts while fall flying, 0 otherwise).
        return Glide.capped() && player.getRoll() >= 2 && 1 + Math.max(0, drop) <= SAFE;
    }

    /**
     * Elytra Cruise calls this at the end of every tick it guards the glide. A player who holds still sends no movement
     * packet for most ticks (ClientPlayerEntity.sendMovementPackets: a position only after a move or every 20 ticks), so
     * ground() never sees the crash coming; this sends the landing report itself, as a packet with no position, unless
     * ground() already reported one this tick. The report reaches the server before its glide tick that would crash.
     */
    static void guardCrash(ClientPlayerEntity player) {
        if (crashAge == player.age) return;
        // Risk: a packet sent earlier this tick may have added a drop (a fast cruise descent); the landing applies it too.
        if (!crash(player, dropAge == player.age ? tickDrop : 0)) return;
        report(player);
        armResume();
    }

    /**
     * The crash guard just ended the server's glide; from its next tick the server runs ordinary air physics. A report
     * in the next ticks of the same crash (the client glides on for a round trip and may predict it again) keeps the
     * first arming and adds its axes.
     */
    private static void armResume() {
        if (ownDeploys) return;
        Vec3d dir = Glide.crashDir(), v = Glide.velocity();
        if (resumeArmed && clock - resumeFrom <= 2) {
            resumeDir = new Vec3d(resumeDir.x != 0 ? resumeDir.x : dir.x, 0, resumeDir.z != 0 ? resumeDir.z : dir.z);
            return;
        }
        resumeArmed = true;
        resumeFrom = clock;
        resumeDir = dir;
        resumeSpeed = v == null ? Vec3d.ZERO : v;
        flushTicks = 0;
    }

    /**
     * 2.1.1, every tick (END_CLIENT_TICK, after this tick's move packet): deploys the elytra again after the crash guard
     * ended a glide, once the server's velocity into the obstacle is gone, so the new glide cannot crash. Measured on the
     * integrated server: the report goes out up to two ticks before the wall, and the server's air ticks only decay its
     * velocity (0.55, then 0.91 per tick) until it moves from a position the client reported against the wall; that
     * move collides and clears the velocity on the blocked axis (Entity.move). Deploying earlier (2.1.1 first try, as
     * soon as the client saw the glide end) restarted the glide at 0.3 blocks per tick into the wall and it hurt.
     * So it waits until the reported position has sat against the obstacle on every blocked axis (Glide.flush) for
     * RESUME_FLUSH ticks, or, without such a wall, until the bound of the server's speed is under RESUME_SAFE. Then one
     * on-ground-false packet (the server refuses the start while it keeps a reported landing; the fall guard reports
     * them on the way down), checkFallFlying and START_FALL_FLYING, as Elytra Cruise's hover deploys. Never while the
     * client still glides: a START during a glide stops it (ServerPlayNetworkHandler.onClientCommand). The new glide's
     * estimate starts from what is known (Glide.seed): 0 on the cleared axes, the decayed estimate on the others.
     * Gives up after RESUME_WINDOW ticks, on the ground, in water or lava, climbing, riding, flying, for a new player
     * object and in a hover session; after MAX_RESUMES in a row the glide stays ended. The way down stays protected
     * by whoever guarded the glide (No fall damage, Elytra Cruise's untilLanding).
     * Risk: the speed bound rests on the open-loop estimate; the flush path does not.
     */
    private static void resume(ClientPlayerEntity player) {
        if (!resumeArmed) return;
        long since = clock - resumeFrom;
        if (player != owner || ownDeploys || since > RESUME_WINDOW || player.isOnGround() || player.isTouchingWater()
                || player.isInLava() || player.hasVehicle() || player.isClimbing() || player.getAbilities().flying
                || player.isCreative() || player.isSpectator() || !player.isAlive()) { noResume(); return; }
        flushTicks = Glide.flush(player, resumeDir) ? flushTicks + 1 : 0;
        if (player.isFallFlying()) return; // the server's glide flag has not reached the client yet
        double decay = Math.pow(.91, since);
        boolean cleared = flushTicks >= RESUME_FLUSH;
        if (!cleared && (resumeSpeed.horizontalLength() * 1.3 + .1) * decay >= RESUME_SAFE) return;
        noResume();
        if (clock - lastResume > RUN_GAP) resumes = 0;
        if (resumes >= MAX_RESUMES) return;
        player.networkHandler.sendPacket(new PlayerMoveC2SPacket.OnGroundOnly(false));
        spoofed = false;
        sentGround = false;
        if (!player.checkFallFlying()) return;
        player.networkHandler.sendPacket(new ClientCommandC2SPacket(player, ClientCommandC2SPacket.Mode.START_FALL_FLYING));
        resumes++;
        lastResume = clock;
        Glide.seed(new Vec3d(cleared && resumeDir.x != 0 ? 0 : resumeSpeed.x * decay, player.getVelocity().y,
                cleared && resumeDir.z != 0 ? 0 : resumeSpeed.z * decay));
    }

    /**
     * A singleplayer hover session calls this every tick: while the client sees a glide, a landing report ends the
     * server's glide, so no glide of the server's own can crash the player. Not for remote servers, where a hover must
     * keep gliding or be kicked for floating. Only the packet bound proves that landing harmless: the glide cap rests on
     * the estimate of the server's velocity, which a teleport or a client-side move can leave far off. While the bound is
     * unknown or too high the hover rises for one tick first (settleCount).
     */
    static void endGlide(ClientPlayerEntity player) {
        if (crashAge == player.age || !player.isFallFlying()) return;
        if (fallen <= SAFE) report(player);
        else settleCount(false);
    }

    /**
     * For a hover session, every tick: while the server's fall count is unknown or above SAFE (after a teleport, a fall
     * before the deploy), asks the hover for one tick of lift. The upward packet makes the server clear the count
     * (onPlayerMove calls onLanding for upward moves, gliding or not) and ground() then knows it is 0, so the landing
     * reports that follow apply nothing. descending: the player steers down, which the lift would fight, so it waits for
     * the descent to end. Shares lift()'s three tries, so a ceiling cannot pin the player; the bound then stays high.
     */
    static void settleCount(boolean descending) {
        if (fallen <= SAFE || descending || lifts >= 3) return;
        lifts++;
        lifted = true;
    }

    /** Sends a landing report with no position and records what the server now counts. */
    private static void report(ClientPlayerEntity player) {
        crashAge = player.age;
        player.networkHandler.sendPacket(new PlayerMoveC2SPacket.OnGroundOnly(true));
        // The server ends its glide on its next tick: the estimate follows its air physics from now on (Glide.stopped).
        Glide.stopped();
        // The server now counts the player as landed, as after ground()'s own report; GlideStartMixin reads spoofed, so a
        // jump that deploys the elytra again first tells the server the player is airborne.
        spoofed = true;
        sentGround = true;
        fallen = 0;
        tickDrop = 0;
    }

    /** A server teleport (SetbackMixin, before the answer packet goes out): position and count start over. */
    public static void teleported() {
        lastY = Double.NaN;
        // A setback means packets were rejected, and a rejected upward packet cleared nothing on the server.
        fallen = Double.POSITIVE_INFINITY;
    }

    /** Whether the fall guard is on for this player now. Creative and spectator players take no fall damage anyway. */
    private static boolean guarding(ClientPlayerEntity player) {
        if (player.isCreative() || player.isSpectator() || player.isFallFlying()) return false;
        return !HOLDERS.isEmpty() || untilLanding;
    }

    /** Whether glide touchdowns are flared for this player now. */
    private static boolean guardingGlide(ClientPlayerEntity player) {
        if (player.isCreative() || player.isSpectator() || !player.isFallFlying()) return false;
        return !HOLDERS.isEmpty() || untilLanding || !GLIDERS.isEmpty();
    }

    /**
     * Resets the server applies on its own at the reported position before the next packet counts: water
     * (Entity.checkWaterState), a climbable block (LivingEntity.applyClimbingSpeed; a Spider wall is not one),
     * slow falling or levitation (LivingEntity.tickMovement).
     */
    private static boolean serverClears(ClientPlayerEntity player) {
        return player.isTouchingWater() || player.getBlockStateAtPos().isIn(BlockTags.CLIMBABLE)
                || player.hasStatusEffect(StatusEffects.SLOW_FALLING) || player.hasStatusEffect(StatusEffects.LEVITATION);
    }

    /** Whether an upward pointed dripstone tip lies within the next tick of falling, plus a block of margin. */
    private static boolean spikes(ClientPlayerEntity player) {
        Vec3d v = player.getVelocity();
        Box box = player.getBoundingBox();
        int x0 = MathHelper.floor(box.minX + Math.min(0, v.x)), x1 = MathHelper.floor(box.maxX + Math.max(0, v.x));
        int z0 = MathHelper.floor(box.minZ + Math.min(0, v.z)), z1 = MathHelper.floor(box.maxZ + Math.max(0, v.z));
        int y1 = MathHelper.floor(box.minY), y0 = MathHelper.floor(box.minY + Math.min(0, v.y) - 1.2);
        // Risk: very fast movement skips the scan; such speeds outrun a one-tick lookahead anyway.
        if ((long) (x1 - x0 + 1) * (z1 - z0 + 1) * (y1 - y0 + 1) > 512) return false;
        var world = player.getWorld();
        var pos = new BlockPos.Mutable();
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++)
                for (int y = y0; y <= y1; y++) {
                    var state = world.getBlockState(pos.set(x, y, z));
                    if (state.isOf(Blocks.POINTED_DRIPSTONE) && state.get(PointedDripstoneBlock.VERTICAL_DIRECTION) == Direction.UP
                            && state.get(PointedDripstoneBlock.THICKNESS) == Thickness.TIP) return true;
                }
        return false;
    }

    /**
     * Anti Hunger: whether this on-ground packet is reported as airborne. Only on level or rising ground with nothing
     * gathered, so the server's fall distance stays 0. The truth goes out whenever the server needs it: aiming at a
     * block or mob (instant mining at START_DESTROY_BLOCK, mining speed and sweep attacks read the server's onGround),
     * mining, swimming, climbing, flying, and Frost Walker near water (FrostWalkerEnchantment.freezeWater).
     */
    private static boolean skipHunger(MinecraftClient client, ClientPlayerEntity player, double drop) {
        if (!hunger || fallen != 0 || drop > 0 || player.isCreative() || player.isSpectator()) return false;
        // Leaving a reported ground while rising reads as a jump (ServerPlayNetworkHandler.onPlayerMove calls
        // jump), which costs the hunger this saves; start reporting airborne on level ground instead.
        if (drop < 0 && sentGround) return false;
        if (player.isTouchingWater() || player.isInLava() || player.getAbilities().flying
                || player.getBlockStateAtPos().isIn(BlockTags.CLIMBABLE)) return false;
        var target = client.crosshairTarget;
        if (target != null && target.getType() != HitResult.Type.MISS) return false;
        if (client.options.attackKey.isPressed()
                || client.interactionManager != null && client.interactionManager.isBreakingBlock()) return false;
        return !freezes(player);
    }

    /** Whether Frost Walker could freeze water around the player, which needs the server to see it on the ground. */
    private static boolean freezes(ClientPlayerEntity player) {
        int level = EnchantmentHelper.getEquipmentLevel(Enchantments.FROST_WALKER, player);
        if (level <= 0) return false;
        int r = Math.min(16, 2 + level) + 1;
        BlockPos below = player.getBlockPos().down();
        var world = player.getWorld();
        for (BlockPos p : BlockPos.iterate(below.add(-r, 0, -r), below.add(r, 0, r)))
            if (world.getFluidState(p).isIn(FluidTags.WATER)) return true;
        return false;
    }

    /**
     * Whether a glide moving at velocity v needs a flare now: glides are guarded, the ground is within two ticks and
     * the server may have gathered more than LIMIT. The caller then sets the vertical speed to LIFT.
     */
    static boolean flare(ClientPlayerEntity player, Vec3d v) {
        return guardingGlide(player) && fallen > LIMIT && Glide.touchdown(player, v, 2);
    }

    public static void tick(MinecraftClient client) {
        clock++;
        if (tripped && clock - tripStart > 200) { tripped = false; setbacks = 0; }
        var player = client.player;
        if (player == null) { untilLanding = false; noResume(); return; }
        resume(player);
        if (untilLanding) {
            boolean down = player.isOnGround() || player.isTouchingWater() || player.hasVehicle()
                    || player.getBlockStateAtPos().isIn(BlockTags.CLIMBABLE);
            if (!down) leftGround = true;
            // A launch that never leaves the ground ends after a second.
            else if (leftGround || clock - landingSince > 20) untilLanding = false;
        }
        lift(player);
    }

    /**
     * One tick of lift when the next landing could hurt: a guarded fall whose count is unknown or above the safe
     * amount (a spoof would apply it), or a guarded glide right before touchdown. Elytra Cruise steers after this
     * and repeats the glide check on its own velocity. At most three tries per fall, so a ceiling cannot pin the
     * player in the air.
     */
    private static void lift(ClientPlayerEntity player) {
        if (player.isOnGround() || player.hasVehicle() || player.isTouchingWater()) { lifts = 0; return; }
        Vec3d v = player.getVelocity();
        boolean needed = player.isFallFlying() ? flare(player, v)
                : guarding(player) && fallen > (spikes(player) ? SAFE_TIP : SAFE);
        if (!needed) {
            if (fallen <= LIMIT) lifts = 0;
            return;
        }
        if (lifts >= 3 || v.y >= LIFT) return;
        lifts++;
        lifted = true;
        player.setVelocity(v.x, LIFT, v.z);
    }

    /**
     * Whether the last lift() asked for an upward tick since this was last called. Elytra Cruise's hover replaces the
     * whole velocity each tick, so it applies the lift itself.
     */
    static boolean takeLift() {
        boolean was = lifted;
        lifted = false;
        return was;
    }

    /** Called for every server position correction (SetbackMixin, after the answer packet). */
    public static void setback() {
        if (!Movement.moving()) return;
        if (clock - tripStart > 200) { tripStart = clock; setbacks = 0; }
        setbacks++;
        pausedUntil = clock + 40;
        if (setbacks >= 3 && !tripped) {
            tripped = true;
            Protection.tell("mc.ui.setback_trip");
        } else if (!tripped) Protection.tell("mc.ui.setback");
    }

    /** Client-side movement should not push this tick. */
    public static boolean holding() { return tripped || clock < pausedUntil; }
    public static boolean tripped() { return tripped; }

    /** Disconnect: the next world starts with an unknown count and no pending landing. Holders stay with their features. */
    public static void reset() {
        untilLanding = false;
        tripped = false;
        setbacks = 0;
        pausedUntil = 0;
        lifts = 0;
        lifted = false;
        crashAge = -1;
        tickDrop = 0;
        dropAge = -1;
        spoofed = false;
        noResume();
        resumes = 0;
        lastResume = Long.MIN_VALUE / 2;
        owner = null;
        fallen = Double.POSITIVE_INFINITY;
        lastY = Double.NaN;
        Glide.reset();
    }
}
