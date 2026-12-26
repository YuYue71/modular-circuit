package tw.yuyue.modularcircuit.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;

/**
 * Aim solver for everything a player shoots or throws in vanilla 1.20.4 (Aim assist). Pure math, no Minecraft
 * classes, so it can be tested without a world: the caller supplies the target's predicted motion and, for water
 * drag, a callback.
 *
 * The flight is simulated tick by tick with the exact vanilla order and numbers (see Kind). The aim is found by
 * iteration: launch, fly, take the closest approach to where the target will be at that moment, move the aim point
 * by the miss and repeat. Target lead, gravity, drag, the pitch offset of potions and the shooter's inherited
 * velocity all sit inside the simulation, so none of them needs a closed form.
 *
 * Depends on: nothing. Used by: play.Combat (Aim assist).
 */
public final class Aim {
    private Aim() {}

    /** Iterations after which the best aim found is taken; a ballistic miss converges in 3 to 6. */
    static final int MAX_ITERATIONS = 16;
    /** A miss below this many blocks counts as centred; iteration stops. */
    static final double CENTRED = .05;

    public record Vec(double x, double y, double z) {
        Vec plus(Vec o) { return new Vec(x + o.x, y + o.y, z + o.z); }
        Vec minus(Vec o) { return new Vec(x - o.x, y - o.y, z - o.z); }
        Vec times(double k) { return new Vec(x * k, y * k, z * k); }
        double length() { return Math.sqrt(x * x + y * y + z * z); }
    }

    /**
     * What a player launches. Each number comes from the vanilla class named beside it:
     * speed, roll (pitch offset) and divergence from the item that creates the projectile, gravity and drags from the
     * entity's tick, drop from the entity constructor (the projectile starts that far below the eyes).
     */
    public enum Kind {
        /** BowItem.onStoppedUsing: speed pull * 3.0. PersistentProjectileEntity.tick: drag 0.99, in water getDragInWater 0.6, gravity 0.05. */
        BOW(3.0, .05, .99, .6, 0, .1, true),
        /** CrossbowItem.getSpeed 3.15 and shoot: setVelocity(x, y, z, speed, divergence) without a shooter, so nothing is inherited. */
        CROSSBOW(3.15, .05, .99, .6, 0, .1, false),
        /**
         * CrossbowItem.getSpeed 1.6 with a firework, shot at an angle (FireworkRocketEntity.tick): the velocity stays as it
         * was launched, no gravity, no drag; it starts at eye height - 0.15 (CrossbowItem.shoot).
         */
        ROCKET(1.6, 0, 1, 1, 0, .15, false),
        /** TridentItem.onStoppedUsing: 2.5; TridentEntity.getDragInWater 0.99, otherwise the arrow tick. */
        TRIDENT(2.5, .05, .99, .99, 0, .1, true),
        /** SnowballItem, EggItem, EnderPearlItem: 1.5; ThrownEntity.tick: drag 0.99, in water 0.8, gravity 0.03. */
        SNOWBALL(1.5, .03, .99, .8, 0, .1, true),
        EGG(1.5, .03, .99, .8, 0, .1, true),
        ENDER_PEARL(1.5, .03, .99, .8, 0, .1, true),
        /** ThrowablePotionItem: speed 0.5, pitch offset -20; PotionEntity.getGravity 0.05. */
        POTION(.5, .05, .99, .8, -20, .1, true),
        /** ExperienceBottleItem: speed 0.7, pitch offset -20; ExperienceBottleEntity.getGravity 0.07. */
        EXPERIENCE_BOTTLE(.7, .07, .99, .8, -20, .1, true);

        /** Launch speed in blocks per tick at full strength (a bow's pull scales it). */
        public final double speed;
        final double gravity, airDrag, waterDrag, roll, drop;
        /** Whether ProjectileEntity.setVelocity(shooter, ...) adds the shooter's velocity. */
        final boolean inherits;

        Kind(double speed, double gravity, double airDrag, double waterDrag, double roll, double drop, boolean inherits) {
            this.speed = speed;
            this.gravity = gravity;
            this.airDrag = airDrag;
            this.waterDrag = waterDrag;
            this.roll = roll;
            this.drop = drop;
            this.inherits = inherits;
        }
    }

    /** Where the target centre is, in ticks after the shot (the caller adds latency and interpolation lag). */
    public interface Mover extends DoubleFunction<Vec> {}

    /** Whether the projectile's start-of-tick point is in water; null means never. */
    public interface Water { boolean at(double x, double y, double z); }

    /**
     * An aim that hits.
     * yaw, pitch: the facing to send. ticks: flight time to the closest approach. path: projectile positions from the
     * launch point to where it meets the target, for the caller to check against blocks. miss: closest approach to
     * the target centre in blocks.
     */
    public record Plan(float yaw, float pitch, int ticks, List<Vec> path, double miss) {}

    private record Flight(int ticks, Vec point, Vec entry, Vec target, double miss, boolean hit, List<Vec> path) {}

    /**
     * Solves the facing that makes a projectile meet a moving target.
     *
     * @param speed launch speed (a bow: pull * 3.0)
     * @param maxTicks flight time the projectile is simulated for
     * @param eye the player's eye position; the projectile starts kind.drop below it
     * @param inherit shooter velocity added when the kind inherits it
     * @param target centre of the target's box, by ticks after the shot
     * @param halfWidth half the box width, halfHeight half its height
     * @param margin how far the vanilla hit test widens the box (ProjectileUtil.getEntityCollision: 0.3)
     * @return the aim, or null when the target cannot be hit within maxTicks
     */
    public static Plan solve(Kind kind, double speed, int maxTicks, Vec eye, Vec inherit, Mover target,
                             double halfWidth, double halfHeight, double margin, Water water) {
        Vec origin = new Vec(eye.x(), eye.y() - kind.drop, eye.z());
        Vec aim = target.apply(origin.minus(target.apply(0)).length() / Math.max(.1, speed));
        double gain = 1, previous = Double.MAX_VALUE;
        Flight best = null;
        float bestYaw = 0, bestPitch = 0;
        for (int i = 0; i < MAX_ITERATIONS; i++) {
            Vec d = aim.minus(origin);
            if (d.length() < 1e-6) return null;
            float yaw = yaw(d), pitch = pitch(d, kind.roll);
            Flight f = fly(kind, speed, maxTicks, origin, launch(kind, yaw, pitch, speed, inherit), target, halfWidth, halfHeight, margin, water, false);
            if (f == null) return null;
            if (best == null || f.miss < best.miss) { best = f; bestYaw = yaw; bestPitch = pitch; }
            if (f.miss < CENTRED) break;
            // A miss that grew means the step overshot: take smaller steps from here on.
            if (f.miss > previous * .98) gain = Math.max(.25, gain * .6);
            previous = f.miss;
            aim = aim.plus(f.target.minus(f.point).times(gain));
        }
        if (best == null || !best.hit) return null;
        // One more flight with the path kept, for the best aim only.
        Flight kept = fly(kind, speed, maxTicks, origin, launch(kind, bestYaw, bestPitch, speed, inherit), target, halfWidth, halfHeight, margin, water, true);
        return new Plan(bestYaw, bestPitch, kept.ticks, kept.path, kept.miss);
    }

    /** Facing yaw of a direction, degrees: ProjectileEntity.setVelocity builds x = -sin(yaw) * cos(pitch), z = cos(yaw) * cos(pitch). */
    static float yaw(Vec d) { return (float) Math.toDegrees(Math.atan2(-d.x(), d.z())); }

    /**
     * Facing pitch, degrees, whose launch direction points along d. ProjectileEntity.setVelocity takes the horizontal
     * part from cos(pitch) and the vertical part from -sin(pitch + roll), so a roll (potions: -20) is solved for, not
     * subtracted: tan(pitch) = (-dy / h - sin(roll)) / cos(roll).
     */
    static float pitch(Vec d, double rollDeg) {
        double h = Math.hypot(d.x(), d.z()), roll = Math.toRadians(rollDeg);
        if (h < 1e-9) return d.y() > 0 ? -90 : 90;
        return (float) Math.toDegrees(Math.atan((-d.y() / h - Math.sin(roll)) / Math.cos(roll)));
    }

    /** Launch velocity as ProjectileEntity.setVelocity(shooter, pitch, yaw, roll, speed, divergence) builds it, without the random divergence. */
    static Vec launch(Kind kind, float yawDeg, float pitchDeg, double speed, Vec inherit) {
        double yaw = Math.toRadians(yawDeg), pitch = Math.toRadians(pitchDeg), roll = Math.toRadians(kind.roll);
        Vec d = new Vec(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch + roll), Math.cos(yaw) * Math.cos(pitch));
        Vec v = d.times(speed / d.length());
        return kind.inherits ? v.plus(inherit) : v;
    }

    /**
     * Flies the projectile in vanilla tick order: the segment from the current to the next position is tested, the
     * position moves, the velocity takes its drag (water if the start point was in water) and then gravity
     * (PersistentProjectileEntity.tick, ThrownEntity.tick). Returns the closest approach of any segment to the
     * target centre at the middle of that tick; null if the projectile never gets near.
     */
    private static Flight fly(Kind kind, double speed, int maxTicks, Vec origin, Vec velocity, Mover target,
                              double hw, double hh, double margin, Water water, boolean keepPath) {
        double x = origin.x(), y = origin.y(), z = origin.z(), vx = velocity.x(), vy = velocity.y(), vz = velocity.z();
        List<Vec> path = keepPath ? new ArrayList<>() : null;
        if (keepPath) path.add(origin);
        Flight best = null;
        for (int k = 1; k <= maxTicks; k++) {
            double nx = x + vx, ny = y + vy, nz = z + vz;
            Vec a = new Vec(x, y, z), b = new Vec(nx, ny, nz), c = target.apply(k - .5);
            double[] near = closest(a, b, c);
            double miss = Math.sqrt(near[3]);
            Vec entry = entry(a, b, c, hw + margin, hh + margin);
            boolean hit = entry != null;
            // A pass that hits beats one that does not; among equals the nearest to the centre wins.
            if (best == null || (hit && !best.hit) || (hit == best.hit && miss < best.miss)) {
                best = new Flight(k, new Vec(near[0], near[1], near[2]), entry, c, miss, hit, null);
            }
            if (keepPath) path.add(b);
            // Past the box: the steps that hit have all been seen, aim at the one nearest the centre.
            if (best.hit && !hit) break;
            double drag = water != null && water.at(x, y, z) ? kind.waterDrag : kind.airDrag;
            x = nx; y = ny; z = nz;
            vx *= drag; vy = vy * drag - kind.gravity; vz *= drag;
            // Falling far below the target with no way back up: nothing more to find.
            if (vy < 0 && y < c.y() - 48) break;
        }
        if (best == null) return null;
        if (keepPath) {
            // End the path at the point the solver meant, so a block check does not run into the target's own box.
            Vec end = best.hit ? best.entry : best.point;
            while (path.size() > best.ticks) path.remove(path.size() - 1);
            path.add(end);
            return new Flight(best.ticks, best.point, best.entry, best.target, best.miss, best.hit, path);
        }
        return best;
    }

    /** Point on segment a-b nearest to c, then the squared distance, as {x, y, z, d2}. */
    private static double[] closest(Vec a, Vec b, Vec c) {
        Vec ab = b.minus(a);
        double len2 = ab.x() * ab.x() + ab.y() * ab.y() + ab.z() * ab.z();
        double t = len2 < 1e-12 ? 0 : Math.max(0, Math.min(1, ((c.x() - a.x()) * ab.x() + (c.y() - a.y()) * ab.y() + (c.z() - a.z()) * ab.z()) / len2));
        double px = a.x() + ab.x() * t, py = a.y() + ab.y() * t, pz = a.z() + ab.z() * t;
        double dx = c.x() - px, dy = c.y() - py, dz = c.z() - pz;
        return new double[]{px, py, pz, dx * dx + dy * dy + dz * dz};
    }

    /** Where segment a-b first enters the box of the given half extents around c (slab test), or null if it never does. */
    static Vec entry(Vec a, Vec b, Vec c, double halfX, double halfY) {
        double t0 = 0, t1 = 1;
        double[] from = {a.x(), a.y(), a.z()}, to = {b.x(), b.y(), b.z()}, mid = {c.x(), c.y(), c.z()}, half = {halfX, halfY, halfX};
        for (int i = 0; i < 3; i++) {
            double d = to[i] - from[i], lo = mid[i] - half[i], hi = mid[i] + half[i];
            if (Math.abs(d) < 1e-12) {
                if (from[i] < lo || from[i] > hi) return null;
                continue;
            }
            double ta = (lo - from[i]) / d, tb = (hi - from[i]) / d;
            if (ta > tb) { double s = ta; ta = tb; tb = s; }
            t0 = Math.max(t0, ta);
            t1 = Math.min(t1, tb);
            if (t0 > t1) return null;
        }
        return new Vec(from[0] + (to[0] - from[0]) * t0, from[1] + (to[1] - from[1]) * t0, from[2] + (to[2] - from[2]) * t0);
    }
}
