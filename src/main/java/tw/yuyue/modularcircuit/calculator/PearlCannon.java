package tw.yuyue.modularcircuit.calculator;

import java.util.ArrayList;
import java.util.List;

/**
 * Ender pearl cannon model for the pearl cannon calculator (2.3): where a pearl launched by two TNT stacks flies,
 * and how many TNT each stack needs to land near a target.
 *
 * Ported from Pearl Calculator, part of the Pearl Canon project of DichuuCraft
 * (https://github.com/DichuuCraft/pearl-calculator, src/lib/pearl.js and src/calculators), written by Hadron67
 * (hadroncfy) and published under the MIT license (package.json). Its notice:
 *
 *   Copyright (c) Hadron67 (hadroncfy)
 *
 *   Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
 *   documentation files (the "Software"), to deal in the Software without restriction, including without limitation
 *   the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and
 *   to permit persons to whom the Software is furnished to do so, subject to the following conditions:
 *
 *   The above copyright notice and this permission notice shall be included in all copies or substantial portions
 *   of the Software.
 *
 *   THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
 *   THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 *   AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF
 *   CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS
 *   IN THE SOFTWARE.
 *
 * The model, as in the original: a pearl moves r(n+1) = r(n) + v(n), v(n+1) = K v(n) + G with K = 0.99 and
 * G = (0, -0.03, 0), which has the closed forms velocity() and position(). A TNT explodes TNT_HEIGHT above its
 * position with power 4 (reach 8) and pushes the pearl along the line from the explosion to the pearl's eyes
 * (EYE above it) by n x (1 - distance / 8), the distance taken to the pearl itself. The configured pearl is stepped
 * one tick before the explosions, as the original does. Only two changes, both where the original's JavaScript
 * would print nonsense: chunk numbers floor negative coordinates (JavaScript's >> truncated them toward zero), and
 * a TNT amount that is not a finite count under MAX_TNT counts as no solution instead of wrapping around.
 * Exposure (TNT behind blocks), the pearl's own collisions and the vanilla velocity limits are not modelled, as in
 * the original. Pure math, no game classes; callers keep tick counts within reason (the screen caps them).
 */
final class PearlCannon {
    private PearlCannon() {}

    static final double K = .99, G = -.03, EYE = .25 * .85, POWER = 4, TNT_HEIGHT = .98 / 16;
    /** More TNT than any cannon holds: a solution above it means the stacks cannot reach the target. */
    static final double MAX_TNT = 1e6;

    record Vec(double x, double y, double z) {
        Vec add(Vec v) { return new Vec(x + v.x, y + v.y, z + v.z); }
        Vec minus(Vec v) { return new Vec(x - v.x, y - v.y, z - v.z); }
        Vec times(double a) { return new Vec(a * x, a * y, a * z); }
        double distance(Vec v) { return Math.sqrt(distance2(v)); }
        double distance2(Vec v) { double dx = x - v.x, dy = y - v.y, dz = z - v.z; return dx * dx + dy * dy + dz * dz; }
        /** Squared distance on the horizontal plane. */
        double flat2(Vec v) { double dx = x - v.x, dz = z - v.z; return dx * dx + dz * dz; }
        Vec unitTo(Vec v) { return v.minus(this).times(1 / distance(v)); }
    }

    private static final Vec GRAVITY = new Vec(0, G, 0);

    /** Velocity after the given ticks: (v0 - a) K^t + a, with a = G / (1 - K) the terminal velocity. */
    static Vec velocity(Vec v0, double ticks) {
        Vec a = GRAVITY.times(1 / (1 - K));
        return v0.minus(a).times(Math.pow(K, ticks)).add(a);
    }

    /** Position after the given ticks: r0 + (v0 + G / (K - 1)) (1 - K^t) / (1 - K) + G t / (1 - K). */
    static Vec position(Vec r0, Vec v0, double ticks) {
        return r0.add(v0.add(GRAVITY.times(1 / (K - 1))).times((1 - Math.pow(K, ticks)) / (1 - K)))
                .add(GRAVITY.times(ticks / (1 - K)));
    }

    record Pearl(Vec r, Vec v) {
        Pearl step() { return new Pearl(position(r, v, 1), velocity(v, 1)); }
    }

    /** Two TNT stacks and the pearl they launch; TNT positions are where the TNT entities stand. */
    record Launcher(Pearl pearl, Vec tnt1, Vec tnt2) {
        Launcher {
            tnt1 = tnt1.add(new Vec(0, TNT_HEIGHT, 0));
            tnt2 = tnt2.add(new Vec(0, TNT_HEIGHT, 0));
        }

        private Vec eyes() { return pearl.r.add(new Vec(0, EYE, 0)); }

        /** Push of one TNT of a stack: towards the pearl's eyes, weaker with the distance to the pearl. */
        private Vec unit(Vec tnt) { return tnt.unitTo(eyes()).times(1 - pearl.r.distance(tnt) / (POWER * 2)); }

        /** The pearl's velocity right after n1 and n2 TNT explode. */
        Vec launch(double n1, double n2) { return unit(tnt1).times(n1).add(unit(tnt2).times(n2)).add(pearl.v); }

        /** The launch velocity that puts the pearl at dest after the given ticks. */
        Vec solve(Vec dest, int ticks) {
            Vec r = dest.minus(pearl.r).minus(GRAVITY.times(ticks / (1 - K)));
            return r.times((1 - K) / (1 - Math.pow(K, ticks))).add(GRAVITY.times(1 / (1 - K)));
        }

        /** TNT amounts (not rounded) giving velocity v on the horizontal plane: a 2 x 2 linear solve. */
        double[] amounts(Vec v) {
            Vec need = v.minus(pearl.v), a = unit(tnt1), b = unit(tnt2);
            double m = a.x * b.z - a.z * b.x;
            return new double[] {(need.x * b.z - need.z * b.x) / m, (a.x * need.z - a.z * need.x) / m};
        }
    }

    /** One tick of a trajectory: velocity and position at that tick, and the chunk it is in. */
    record Step(int tick, Vec velocity, Vec position, int chunkX, int chunkZ) {}

    /** Trajectory mode: ticks 0 to the given count after n1 and n2 TNT launch the configured pearl. */
    static List<Step> trajectory(Pearl configured, Vec tnt1, Vec tnt2, double n1, double n2, int ticks) {
        Pearl pearl = configured.step();
        Vec v0 = new Launcher(pearl, tnt1, tnt2).launch(n1, n2);
        var out = new ArrayList<Step>(ticks + 1);
        for (int i = 0; i <= ticks; i++) {
            Vec pos = position(pearl.r, v0, i);
            out.add(new Step(i, velocity(v0, i), pos, (int) Math.floor(pos.x) >> 4, (int) Math.floor(pos.z) >> 4));
        }
        return out;
    }

    /**
     * One flight time of the TNT amount mode. When solved, n1 and n2 are the best of the four roundings and pos and
     * error (horizontal distance to the target) are where those amounts land; otherwise raw holds the amounts the
     * solve gave (negative, or no finite count) and pos is null.
     */
    record Aim(int tick, Vec velocity, int n1, int n2, Vec pos, double error, double[] raw) {
        boolean solved() { return pos != null; }
    }

    /** TNT amount mode: for each flight time 1 to maxTicks, the TNT that lands the pearl nearest to (x, z). */
    static List<Aim> amounts(Pearl configured, Vec tnt1, Vec tnt2, double x, double z, int maxTicks) {
        Pearl pearl = configured.step();
        var launcher = new Launcher(pearl, tnt1, tnt2);
        Vec target = new Vec(x, 0, z); // y unused: the amounts solve the horizontal plane only
        var out = new ArrayList<Aim>(maxTicks);
        for (int i = 1; i <= maxTicks; i++) {
            Vec velocity = launcher.solve(target, i);
            double[] raw = launcher.amounts(velocity);
            if (!(raw[0] >= 0 && raw[1] >= 0 && raw[0] < MAX_TNT && raw[1] < MAX_TNT)) {
                out.add(new Aim(i, velocity, 0, 0, null, Double.NaN, raw));
                continue;
            }
            int a = (int) raw[0], b = (int) raw[1];
            int[][] options = {{a, b}, {a + 1, b}, {a, b + 1}, {a + 1, b + 1}};
            int best = 0;
            double bestError = 0;
            Vec bestPos = null, bestVelocity = velocity;
            for (int j = 0; j < options.length; j++) {
                Vec v = launcher.launch(options[j][0], options[j][1]);
                Vec landed = position(pearl.r, v, i);
                double d = landed.flat2(target);
                if (j == 0 || d < bestError) { best = j; bestError = d; bestPos = landed; bestVelocity = v; }
            }
            out.add(new Aim(i, bestVelocity, options[best][0], options[best][1], bestPos, Math.sqrt(bestError), raw));
        }
        return out;
    }
}
