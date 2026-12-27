package tw.yuyue.modularcircuit.play;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Elytra helpers (2.0) for Elytra Cruise and the fall guard: a sweep that looks for a touchdown along a velocity, the
 * prediction of the server's wall crash, and an estimate of the velocity the server's own glide simulation uses.
 *
 * The server simulates a gliding player itself. Every tick ServerPlayNetworkHandler.tick runs playerTick, whose
 * LivingEntity.travel fall-flying branch moves the player by the server's own velocity from the last reported
 * position, deals kinetic damage ((horizontal speed lost) x 10 - 3) when that move collides sideways, and then puts
 * the player back. That velocity follows vanilla glide physics with the look direction the client reports and never
 * sees the client's velocity, so while Elytra Cruise steers the two differ. track() mirrors it: the same physics,
 * firework boosts (FireworkRocketEntity.tick), collisions from the reported position, and the server's knockback and
 * explosion packets (VelocityMixin).
 *
 * Depends on: Entity.adjustMovementForCollisions (block and entity collision shapes only, so grass, water or open
 * doors never count). Client thread only.
 */
public final class Glide {
    private Glide() {}
    /** Estimated velocity of the server's glide; null when not gliding or not tracked. */
    private static Vec3d server;
    /** Client tick (player age) of the last track(), so Elytra Cruise and No fall damage can both call it in one tick. */
    private static int trackedAge = -1;

    /** Whether the estimate goes on while the client sees no glide (a hover session: the server may stop gliding and the hover starts it again). */
    private static boolean persist;
    /**
     * 2.1.1: the axes the last predicted crash was blocked on, as the sign of the server's velocity there (0 for an axis
     * that was not blocked; y unused). Safety.resume reads it to tell when the player sits against that obstacle.
     */
    private static Vec3d crashDir = Vec3d.ZERO;

    static void persist(boolean on) { persist = on; }

    static void reset() { server = null; trackedAge = -1; }

    /** The estimate of the server's glide velocity; null when not tracked. */
    static Vec3d velocity() { return server; }

    /** Blocked axes of the last crash kineticAhead predicted (see crashDir). */
    static Vec3d crashDir() { return crashDir; }

    /**
     * 2.1.1: starts the estimate of a glide the crash guard deployed again (Safety.resume) from what the server's
     * velocity is known to be, instead of the fresh-deploy guess in track(). The next track() advances it by the first
     * glide tick.
     */
    static void seed(Vec3d v) {
        server = v;
        trackedAge = -1;
    }

    /**
     * 2.1.1: whether the player's box, where the client stands (and last reported), touches an obstacle on every axis
     * of dir that is not 0, moving toward dir's sign. The server's own move from such a position collides on those
     * axes and so clears its velocity there (Entity.move). False when dir has no axis.
     */
    static boolean flush(ClientPlayerEntity player, Vec3d dir) {
        if (dir.x == 0 && dir.z == 0) return false;
        Vec3d probe = new Vec3d(dir.x * MARGIN, 0, dir.z * MARGIN);
        Vec3d moved = collide(player, probe, player.getBoundingBox());
        return (dir.x == 0 || !MathHelper.approximatelyEquals(moved.x, probe.x))
                && (dir.z == 0 || !MathHelper.approximatelyEquals(moved.z, probe.z));
    }

    /** Whether the estimate is live: advanced on this tick or the last one, so it still follows the server's glide. */
    static boolean tracking(ClientPlayerEntity player) { return server != null && player.age - trackedAge <= 1; }

    /** The server set the local player's velocity (knockback): its glide continues from there. */
    public static void knocked(double x, double y, double z) {
        if (server != null) server = new Vec3d(x, y, z);
    }

    /** An explosion pushed the local player: the server adds the same push to its own velocity. */
    public static void pushed(Vec3d push) {
        if (server != null) server = server.add(push);
    }

    /** Advances the estimate by one server tick; call once per client tick while the player glides. */
    static void track(ClientPlayerEntity player) {
        if (player.age == trackedAge && server != null) return;
        trackedAge = player.age;
        if (!(player.isFallFlying() || persist) || player.isTouchingWater() || player.isInLava()) { server = null; return; }
        if (server == null) {
            // At glide start the server falls as fast as the client, but without input it barely moves sideways.
            // Risk: a vanilla riptide launch moved both sides alike, so the client's velocity is kept then.
            Vec3d v = player.getVelocity();
            server = player.isUsingRiptide() ? v : new Vec3d(0, v.y, 0);
        }
        Vec3d look = player.getRotationVector();
        Vec3d v = server;
        if (!player.isFallFlying()) {
            // The server does not glide now (its move touched ground, or a crash was reported): its normal air physics run.
            Vec3d moved = collide(player, v, player.getBoundingBox());
            server = fall(new Vec3d(MathHelper.approximatelyEquals(moved.x, v.x) ? v.x : 0, moved.y != v.y ? 0 : v.y,
                    MathHelper.approximatelyEquals(moved.z, v.z) ? v.z : 0));
            return;
        }
        if (boosted(player))
            v = v.add(look.x * .1 + (look.x * 1.5 - v.x) * .5, look.y * .1 + (look.y * 1.5 - v.y) * .5,
                    look.z * .1 + (look.z * 1.5 - v.z) * .5);
        v = step(v, look, player.getPitch(), player.hasStatusEffect(StatusEffects.SLOW_FALLING));
        // The server's move starts where the client was reported, which is where it stands now (Entity.move).
        Vec3d moved = collide(player, v, player.getBoundingBox());
        server = new Vec3d(MathHelper.approximatelyEquals(moved.x, v.x) ? v.x : 0, moved.y != v.y ? 0 : v.y,
                MathHelper.approximatelyEquals(moved.z, v.z) ? v.z : 0);
    }

    /** Velocity after a tick of ordinary air physics (LivingEntity.travel, not gliding): gravity 0.08 and drag 0.98 on y, 0.91 on x and z. */
    static Vec3d fall(Vec3d v) { return new Vec3d(v.x * .91, (v.y - .08) * .98, v.z * .91); }

    /** Damage the server deals for a glide tick: speed before the tick, the velocity after its update and the move that came of it. */
    static double kinetic(double before, Vec3d v, Vec3d moved) {
        boolean x = !MathHelper.approximatelyEquals(moved.x, v.x), z = !MathHelper.approximatelyEquals(moved.z, v.z);
        if (!x && !z) return 0;
        return (before - Math.hypot(x ? 0 : v.x, z ? 0 : v.z)) * 10 - 3;
    }

    /**
     * Distance added to each predicted horizontal move along its own direction, so a wall just beyond this tick's move
     * is caught too. 2.1.1: only along the move. It used to grow the box on every side, and a box grown into a wall the
     * player glides along overlapped that wall's next block, which then stood in front of the move: every side touch
     * read as a head-on crash and ended the glide. The server moves the true box, which slides along such a wall.
     */
    private static final double MARGIN = .05;
    /** Damage below zero that still counts as a crash, so an estimate that is a little off does not let one through (0.15 blocks per tick of speed). */
    private static final double SLACK = 1.5;

    /**
     * Whether the server's next two glide ticks would hurt the player (LivingEntity.travel, flyIntoWall: damage over
     * -SLACK). Each server tick starts from the position the client last reported (it puts the player back after its
     * move), so the first tick starts where this tick's packet reports the player and the second where the next packet
     * will: one tick of the client's own motion further. A hover that holds still keeps the box in place; a glide or a
     * cruise carries it forward, and that second tick is what catches a moving glide's crash in time. False when the
     * glide is not tracked.
     */
    static boolean kineticAhead(ClientPlayerEntity player) {
        Vec3d s = server;
        if (s == null) return false;
        Vec3d look = player.getRotationVector();
        Box box = player.getBoundingBox();
        // Velocity the client moves by next tick (vanilla glide, cruise or hover), so where its next packet will be.
        Vec3d own = player.getVelocity();
        for (int t = 0; t < 2; t++) {
            double before = s.horizontalLength();
            Vec3d v = step(s, look, player.getPitch(), player.hasStatusEffect(StatusEffects.SLOW_FALLING));
            // The move a little longer along its own direction only (MARGIN); which axis it blocks decides the damage of v itself.
            Vec3d probe = v.add(Math.signum(v.x) * MARGIN, 0, Math.signum(v.z) * MARGIN);
            Vec3d moved = collide(player, probe, box);
            boolean blockedX = !MathHelper.approximatelyEquals(moved.x, probe.x), blockedZ = !MathHelper.approximatelyEquals(moved.z, probe.z);
            if ((blockedX || blockedZ) && (before - Math.hypot(blockedX ? 0 : v.x, blockedZ ? 0 : v.z)) * 10 - 3 > -SLACK) {
                crashDir = new Vec3d(blockedX ? Math.signum(v.x) : 0, 0, blockedZ ? Math.signum(v.z) : 0);
                return true;
            }
            box = box.offset(collide(player, own, box));
            s = new Vec3d(blockedX ? 0 : v.x, moved.y != probe.y ? 0 : v.y, blockedZ ? 0 : v.z);
        }
        return false;
    }

    /** Whether the server's own fall distance is capped near 1: its glide is tracked and not diving (Entity.limitFallDistance, y above -0.5). */
    static boolean capped() { return server != null && server.y > -.5; }

    /** One tick of the velocity update in LivingEntity.travel's fall-flying branch, before its move. */
    static Vec3d step(Vec3d v, Vec3d look, float pitch, boolean slowFalling) {
        double d = slowFalling && v.y <= 0 ? .01 : .08;
        float f = pitch * (float) (Math.PI / 180.0);
        double i = Math.sqrt(look.x * look.x + look.z * look.z);
        double j = v.horizontalLength();
        double l = Math.cos(f);
        l = l * l * Math.min(1.0, look.length() / .4);
        Vec3d r = v.add(0, d * (-1.0 + l * .75), 0);
        if (r.y < 0 && i > 0) {
            double m = r.y * -.1 * l;
            r = r.add(look.x * m / i, m, look.z * m / i);
        }
        if (f < 0 && i > 0) {
            double m = j * -MathHelper.sin(f) * .04;
            r = r.add(-look.x * m / i, m * 3.2, -look.z * m / i);
        }
        if (i > 0) r = r.add((look.x / i * j - r.x) * .1, 0, (look.z / i * j - r.z) * .1);
        return r.multiply(.99F, .98F, .99F);
    }

    /** Whether a firework rocket of this player rides along and boosts the glide. */
    private static boolean boosted(ClientPlayerEntity player) {
        return !player.getWorld().getEntitiesByClass(FireworkRocketEntity.class, player.getBoundingBox().expand(2),
                r -> r.getOwner() == player && !r.wasShotAtAngle()).isEmpty();
    }

    private static Vec3d collide(ClientPlayerEntity player, Vec3d v, Box box) {
        var world = player.getWorld();
        return Entity.adjustMovementForCollisions(player, v, box, world, world.getEntityCollisions(player, box.stretch(v)));
    }

    /** Whether moving at v reaches the ground within the given ticks (a downward move cut short by collision). */
    static boolean touchdown(ClientPlayerEntity player, Vec3d v, int ticks) {
        if (v.y >= 0) return false;
        Box box = player.getBoundingBox();
        for (int t = 0; t < ticks; t++) {
            Vec3d moved = collide(player, v, box);
            if (moved.y != v.y) return true;
            box = box.offset(moved);
        }
        return false;
    }
}
