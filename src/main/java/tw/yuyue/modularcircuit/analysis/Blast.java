package tw.yuyue.modularcircuit.analysis;

import java.util.*;

/**
 * Vanilla 1.20.4 explosion rays, mirrored from Explosion.collectBlocksAndDamageEntities with the same
 * float and double arithmetic: 16x16x16 grid, only the cube surface (index 0 or 15 on some axis), direction
 * (float)i/15f*2f-1f normalized, step d*(double)0.3f, per-ray strength power*(0.7f+nextFloat()*0.6f),
 * decay 0.22500001f per step plus (resistance+0.3f)*0.3f inside a block, World.isInBuildLimit ends a ray.
 * "certain" uses the weakest roll (nextFloat() = 0), "possible" the strongest (just below 1), so the real
 * result of one explosion (one random roll per ray) lies between them. Pure logic, no Minecraft classes.
 */
public final class Blast {
    private Blast() {}

    /** Weakest ray strength factor: 0.7F + 0.0F * 0.6F. */
    static final float LOW_ROLL = 0.7F;
    /** Strongest ray strength factor: Random.nextFloat() is at most 1 - 2^-24. */
    static final float HIGH_ROLL = 0.7F + Math.nextDown(1.0F) * 0.6F;
    private static final float STEP = 0.3F, DECAY = 0.22500001F;

    /**
     * What a ray sees at a block. at() mirrors ExplosionBehavior.getBlastResistance (including entity
     * overrides such as TntMinecartEntity.getEffectiveExplosionResistance) and returns a negative value
     * where the behavior returns no resistance (air without fluid). inLimit mirrors World.isInBuildLimit,
     * destroys mirrors ExplosionBehavior.canDestroyBlock (TntMinecartEntity.canExplosionDestroyBlock for rails).
     */
    public interface Resistance {
        float at(int x, int y, int z);
        default boolean inLimit(int x, int y, int z) { return true; }
        default boolean destroys(int x, int y, int z, float strength) { return true; }
    }

    /** truncated is true when a set stopped growing at the cap, so the sets are incomplete. */
    public record Result(Set<Long> certain, Set<Long> possible, boolean truncated) {
        public Result(Set<Long> certain, Set<Long> possible) { this(certain, possible, false); }
    }

    public static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
    public static int x(long key) { return (int) (key >> 38); }
    public static int y(long key) { return (int) (key << 52 >> 52); }
    public static int z(long key) { return (int) (key << 26 >> 38); }

    public static Result compute(double cx, double cy, double cz, float power, Resistance world, int cap) {
        return compute(cx, cy, cz, power, power, world, cap);
    }

    /**
     * lowPower bounds the certain set and highPower the possible set. They differ only for sources whose
     * power is itself random, such as a TNT minecart (4 + random * 1.5 * speed).
     */
    public static Result compute(double cx, double cy, double cz, float lowPower, float highPower, Resistance world, int cap) {
        var certain = new HashSet<Long>();
        var possible = new HashSet<Long>();
        boolean cut = ray(cx, cy, cz, lowPower * LOW_ROLL, world, certain, cap);
        cut |= ray(cx, cy, cz, highPower * HIGH_ROLL, world, possible, cap);
        possible.removeAll(certain);
        return new Result(certain, possible, cut);
    }

    /** Returns true when the cap stopped the walk early. */
    private static boolean ray(double cx, double cy, double cz, float strength, Resistance world, Set<Long> out, int cap) {
        for (int i = 0; i < 16; i++) for (int j = 0; j < 16; j++) for (int k = 0; k < 16; k++) {
            if (i != 0 && i != 15 && j != 0 && j != 15 && k != 0 && k != 15) continue;
            double dx = (double) ((float) i / 15.0F * 2.0F - 1.0F);
            double dy = (double) ((float) j / 15.0F * 2.0F - 1.0F);
            double dz = (double) ((float) k / 15.0F * 2.0F - 1.0F);
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            dx /= len; dy /= len; dz /= len;
            float h = strength;
            double x = cx, y = cy, z = cz;
            for (; h > 0.0F; h -= DECAY) {
                int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
                if (!world.inLimit(bx, by, bz)) break;
                float r = world.at(bx, by, bz);
                if (r >= 0) h -= (r + 0.3F) * 0.3F;
                // Vanilla also lists air here, but affectWorld skips it, so only real blocks are kept.
                if (h > 0.0F && r >= 0 && world.destroys(bx, by, bz, h)) {
                    out.add(key(bx, by, bz));
                    if (out.size() >= cap) return true;
                }
                x += dx * (double) STEP; y += dy * (double) STEP; z += dz * (double) STEP;
            }
        }
        return false;
    }
}
