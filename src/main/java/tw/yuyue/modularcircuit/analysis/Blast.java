package tw.yuyue.modularcircuit.analysis;

import java.util.*;

/**
 * Vanilla explosion rays: 16 per edge of a cube, step 0.3, strength power * (0.7..1.3).
 * certain uses the weakest roll, possible the strongest, so the real result lies between them.
 */
public final class Blast {
    private Blast() {}

    /** Blast resistance at a block, or a negative value for air. */
    public interface Resistance { float at(int x, int y, int z); }

    public record Result(Set<Long> certain, Set<Long> possible) {}

    public static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
    public static int x(long key) { return (int) (key >> 38); }
    public static int y(long key) { return (int) (key << 52 >> 52); }
    public static int z(long key) { return (int) (key << 26 >> 38); }

    public static Result compute(double cx, double cy, double cz, float power, Resistance world, int cap) {
        var certain = new HashSet<Long>();
        var possible = new HashSet<Long>();
        ray(cx, cy, cz, power * .7f, world, certain, cap);
        ray(cx, cy, cz, power * 1.3f, world, possible, cap);
        possible.removeAll(certain);
        return new Result(certain, possible);
    }

    private static void ray(double cx, double cy, double cz, float strength, Resistance world, Set<Long> out, int cap) {
        for (int i = 0; i < 16; i++) for (int j = 0; j < 16; j++) for (int k = 0; k < 16; k++) {
            if (i != 0 && i != 15 && j != 0 && j != 15 && k != 0 && k != 15) continue;
            double dx = i / 15.0 * 2 - 1, dy = j / 15.0 * 2 - 1, dz = k / 15.0 * 2 - 1;
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            dx = dx / len * .3; dy = dy / len * .3; dz = dz / len * .3;
            float h = strength;
            double x = cx, y = cy, z = cz;
            while (h > 0) {
                int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
                float r = world.at(bx, by, bz);
                if (r >= 0) h -= (r + .3f) * .3f;
                if (h > 0 && r >= 0) {
                    out.add(key(bx, by, bz));
                    if (out.size() >= cap) return;
                }
                x += dx; y += dy; z += dz;
                h -= .22500001f;
            }
        }
    }
}
