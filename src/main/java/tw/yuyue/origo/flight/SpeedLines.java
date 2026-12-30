package tw.yuyue.origo.flight;

import java.util.Random;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Speed lines of the Elytra experience (user decision 2026-12-30): thin streaks around the local player's camera that
 * rush back past it against the flight direction, so on screen they run out toward the edges; the faster the flight,
 * the faster they flow, the more of them there are and the longer they get (user decision 2026-12-30: more and
 * denser with speed), and while the speed climbs they brighten and flow faster still. They swing round in a turn and
 * have depth, unlike lines painted on the screen. While the speed climbs they also flow faster and stretch longer
 * (user request 2026-12-30: more tension). They keep the pale wind white at any speed (user decision 2026-12-30:
 * not the trail color, which they took for one build).
 *
 * How: a fixed pool of COUNT streaks kept as offsets from the camera in world axes; how many are drawn grows with
 * the log of the speed times the strength (counted up to 1.5): at 1.5 about 120 at 250 blocks per second, 190 at
 * 1 000 and all 300 from about 7 000 (effect lab tuning 2026-12-30). Each frame they move back along
 * FlightView's smoothed flight direction at a flow speed that grows with the log of the real speed: at thousands of
 * blocks per second a real flow would cross the pool within a frame and only flicker. Each is drawn along the
 * current direction with its head bright and its tail, ahead of it, fading out. A streak whose tail has passed
 * behind the camera, or that a turn left far off the flight axis or ahead, respawns ahead at random around the axis,
 * outside a clear core of R_MIN so the aim point stays clean, and fades in over 0.3 s instead of popping.
 * The pool is cleared when the lines fade out, so the next flight starts spread along the axis again.
 * Depends on: FlightFx (ribbon emitter), FlightGl.Batch, FlightState.buildRightAxis. Render thread only.
 */
final class SpeedLines {
    private SpeedLines() {}

    private static final int COUNT = 300;
    /** Along the flight axis from the camera, in blocks: respawn range and the line past which a tail is dropped. */
    private static final double AHEAD_MIN = 18, AHEAD_MAX = 60, DROP_BEHIND = -8, DROP_AHEAD = AHEAD_MAX + 12;
    /** Distance from the flight axis, in blocks: the clear core, the spawn ring's outer edge, and the drop line. */
    private static final double R_MIN = 2.6, R_MAX = 8.6, R_DROP = R_MAX * 1.6;
    /** Streak length as a share of the flow speed and its cap in blocks. */
    private static final double LENGTH = 0.18, LENGTH_MAX = 60;

    private static final double[] X = new double[COUNT], Y = new double[COUNT], Z = new double[COUNT];
    private static final float[] WIDTH = new float[COUNT], BRIGHT = new float[COUNT], AGE = new float[COUNT];
    private static final Random RANDOM = new Random();
    private static boolean seeded;
    private static long lastNs = -1L;

    /** Clears the pool; FlightView.reset and a fade-out. */
    static void reset() {
        seeded = false;
        lastNs = -1L;
    }

    /**
     * Moves the pool by the frame time and adds the visible streaks to batch.
     * @param amount strength from FlightView.speedLines(), 0 clears the pool
     * @param dir unit flight direction
     * @param speedBps the local player's speed in blocks per second
     * @param push how hard it speeds up, 0 to 1.5 (FlightView.accelLevel)
     */
    static void emit(FlightGl.Batch batch, Vec3d camPos, float amount, Vec3d dir, double speedBps, float push) {
        long now = System.nanoTime();
        float dt = lastNs < 0L ? 0.0f : (float) MathHelper.clamp((now - lastNs) / 1_000_000_000.0, 0.0, 0.05);
        lastNs = now;
        if (amount <= 0.01f) {
            seeded = false;
            return;
        }
        if (!seeded) {
            for (int i = 0; i < COUNT; i++) spawn(i, dir, true);
            seeded = true;
        }
        double flow = (30.0 + 16.0 * Math.log1p(Math.max(0.0, speedBps) / 40.0)) * (1.0 + 0.45 * push);
        double length = MathHelper.clamp(flow * LENGTH, 2.5, LENGTH_MAX) * (1.0 + 0.5 * push);
        double step = flow * dt;
        // More streaks with the log of the speed, scaled by the strength setting's share of amount.
        double byspeed = 18.0 + 38.0 * Math.log1p(Math.max(0.0, speedBps) / 60.0);
        int shown = MathHelper.clamp((int) Math.round(byspeed * Math.min(1.5f, amount)), 1, COUNT);
        float strength = Math.min(1.6f, amount) * (1.0f + 0.3f * push);
        for (int i = 0; i < COUNT; i++) {
            X[i] -= dir.x * step;
            Y[i] -= dir.y * step;
            Z[i] -= dir.z * step;
            AGE[i] += dt;
            double along = X[i] * dir.x + Y[i] * dir.y + Z[i] * dir.z;
            if (along + length < DROP_BEHIND || along > DROP_AHEAD || radial(i, dir, along) > R_DROP) {
                spawn(i, dir, false);
                along = X[i] * dir.x + Y[i] * dir.y + Z[i] * dir.z;
            }
            if (i >= shown) continue;
            float fadeIn = Math.min(1.0f, AGE[i] / 0.3f);
            // Far streaks dim, so the spawn range never shows as an edge.
            float far = 1.0f - smoothstep((float) (AHEAD_MAX * 0.55), (float) AHEAD_MAX, (float) along);
            float alpha = (0.10f + 0.22f * BRIGHT[i]) * Math.min(1.8f, strength) * fadeIn * far;
            if (alpha < 0.004f) continue;
            float half = WIDTH[i] * (0.75f + 0.25f * strength);
            Vec3d head = new Vec3d(camPos.x + X[i], camPos.y + Y[i], camPos.z + Z[i]);
            Vec3d tail = head.add(dir.multiply(length));
            FlightFx.emitCameraFacingRibbonSegment(batch, camPos, head, tail, half, half * 0.4f,
                    0.92f, 0.96f, 1.0f, Math.min(0.6f, alpha), 0.0f, 0.0f, 1.0f);
        }
    }

    /** Distance of streak i from the flight axis through the camera. */
    private static double radial(int i, Vec3d dir, double along) {
        double rx = X[i] - dir.x * along, ry = Y[i] - dir.y * along, rz = Z[i] - dir.z * along;
        return Math.sqrt(rx * rx + ry * ry + rz * rz);
    }

    /** Puts streak i at a random spot around the axis: anywhere along it when seeding, far ahead otherwise. */
    private static void spawn(int i, Vec3d dir, boolean anywhere) {
        Vec3d right = FlightState.buildRightAxis(dir);
        Vec3d up = dir.crossProduct(right).normalize();
        double angle = RANDOM.nextDouble() * Math.PI * 2.0;
        // sqrt spreads them evenly over the ring's area instead of crowding the inner edge.
        double r = R_MIN + (R_MAX - R_MIN) * Math.sqrt(RANDOM.nextDouble());
        double along = anywhere ? MathHelper.lerp(RANDOM.nextDouble(), -4.0, AHEAD_MAX)
                : MathHelper.lerp(RANDOM.nextDouble(), AHEAD_MIN, AHEAD_MAX);
        double cx = Math.cos(angle) * r, cy = Math.sin(angle) * r;
        X[i] = dir.x * along + right.x * cx + up.x * cy;
        Y[i] = dir.y * along + right.y * cx + up.y * cy;
        Z[i] = dir.z * along + right.z * cx + up.z * cy;
        WIDTH[i] = 0.012f + RANDOM.nextFloat() * 0.03f;
        BRIGHT[i] = RANDOM.nextFloat();
        AGE[i] = anywhere ? 1.0f : 0.0f;
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        float t = MathHelper.clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }
}
