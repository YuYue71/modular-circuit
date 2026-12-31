package tw.yuyue.origo.flight;

import net.minecraft.util.math.MathHelper;

/**
 * Trail color by Mach number (user decisions 2026-12-30, in place of the star scale that ran on to light speed):
 * wind white up to Mach 1, then red at Mach 6, orange at 30, yellow at 246, white at 1 399, blue at 3 731 and from
 * 8 228 (user request 2026-12-30, was 10 959) the top trail the top_trail setting picks: the rainbow or the blue
 * lightning. Each color is reached at its number and blended with the next in between (user: the changes are
 * gradients), on the logarithm of the Mach number, so a band changes as evenly as the speed multiplies.
 *
 * Below Mach 6 (user: whiter, close to the color of wind): the pass's own color mixed WIND of the way to white, so
 * the core and the edges still differ a little, and the turn to red eases in (the square of the blend), so most of
 * the way to Mach 6 stays pale. Mach 1 to 6 is not in the user's table; it makes the first change a gradient too.
 * The named colors are vivid (user: higher saturation): near-pure hues, and the passes' whitening of hot cores
 * and vapor is cut to CORE_WHITEN of what it asks. Fresh trail is white hot (user request 2026-12-30: more to see
 * in the colors): a point laid just now goes HEAT of the rest of the way to white and cools to its color over
 * HEAT_MS, so the trail leaves the player white and glows into its color behind, as hot gas cools. The light at
 * a flyer's head (head()) takes no heat, so it shows the speed's own color.
 * The rainbow (user: not a fast cycle, another way of showing it): the spectrum laid along the trail, red at the
 * player to violet at the tail by the age of each point, so it stays put on the trail; the whole spectrum only
 * drifts once per RAINBOW_DRIFT_MS.
 * The lightning (user request 2026-12-30): an electric blue that crackles, each stretch of the trail flashing toward
 * white on its own every FLICKER_MS; FlightFx draws the jagged arcs on top (lightningLevel says how strongly).
 * Mach is the speed over the Mach 1 setting (FlightConfig.machSpeedBlocksPerSec).
 * Depends on: FlightConfig. Render thread only (scratch arrays).
 */
final class StarColor {
    private StarColor() {}

    /** Mach numbers at which each stop's color is reached. */
    private static final double[] MACH = {1, 6, 30, 246, 1399, 3731, 8228};
    /** Colors of the stops, in step with MACH: null for the wind (first) and the top trail (last). */
    private static final float[][] STOPS = {
            null,
            {1.00f, 0.08f, 0.03f},
            {1.00f, 0.45f, 0.02f},
            {1.00f, 0.88f, 0.06f},
            {1.00f, 1.00f, 1.00f},
            {0.18f, 0.40f, 1.00f},
            null,
    };
    /** How far the pass's own color goes to white for the wind below Mach 6 (effect lab tuning 2026-12-30). */
    private static final float WIND = 0.88f;
    /** Share of a pass's whitening the named colors and the rainbow take, to keep them saturated. */
    private static final float CORE_WHITEN = 0.74f;
    /** How white hot a point laid just now is, and the milliseconds it takes to cool to its color. */
    private static final float HEAT = 0.55f, HEAT_MS = 250.0f;
    /** Age over which the rainbow runs from red to violet; the trails live about a second. */
    private static final float RAINBOW_LENGTH_MS = 1000.0f;
    /** Hue of violet, the rainbow's tail end, on the 0 to 1 hue circle. */
    private static final float RAINBOW_SPAN = 0.80f;
    /** Milliseconds for the whole rainbow to drift once round the hue circle. */
    private static final long RAINBOW_DRIFT_MS = 3600L;
    private static final float[] FROM = new float[3], TO = new float[3];
    /**
     * The lightning's resting blue and the light blue it flashes to: a deep blue, so the additive passes stay short
     * of white and FlightFx's white arcs stand out (user report 2026-12-30: the blue trail buried them).
     */
    private static final float[] BOLT_BLUE = {0.08f, 0.22f, 0.90f}, BOLT_FLASH = {0.50f, 0.72f, 1.00f};
    /** Milliseconds a flicker frame lasts, and the stretch of trail (by the time it was laid) that flashes as one. */
    private static final long FLICKER_MS = 34L, FLICKER_STRETCH_MS = 40L;
    /** A stretch flashes when its hash is past FLASH_FROM, so about two thirds of them do in a frame. */
    private static final float FLASH_FROM = 0.35f;
    /** Share of the way from the lightning's start, LIGHTNING_FROM of the top stop, over which the arcs fade in. */
    private static final double LIGHTNING_FROM = 0.76;
    /** The white stop's place, the share of its Mach number the star glow fades in from, and how blue it gets. */
    private static final int WHITE = 4;
    private static final double WHITE_FROM = 0.6;
    private static final float STAR_BLUE = 0.6f;

    /**
     * Writes the trail color of a speed into out (r, g, b). (r, g, b) is the pass's own color, the base of the wind
     * below Mach 6; whiten (0 none, 1 white) is the pass's whitening for hot cores and vapor; timeMs is when the
     * point was laid and nowMs the frame's time, which place it on the rainbow.
     */
    static void rgb(double speedBps, long timeMs, long nowMs, float whiten, float r, float g, float b, float[] out) {
        double mach = speedBps / Math.max(1.0, FlightConfig.get().machSpeedBlocksPerSec);
        // Written so a NaN speed is wind too.
        if (!(mach > MACH[0])) {
            wind(r, g, b, out);
            return;
        }
        int last = MACH.length - 1;
        if (mach >= MACH[last]) {
            top(timeMs, nowMs, whiten, out);
            return;
        }
        int i = 0;
        while (mach >= MACH[i + 1]) i++;
        float f = (float) (Math.log(mach / MACH[i]) / Math.log(MACH[i + 1] / MACH[i]));
        if (i == 0) f *= f;
        stop(i, timeMs, nowMs, whiten, r, g, b, FROM);
        stop(i + 1, timeMs, nowMs, whiten, r, g, b, TO);
        for (int c = 0; c < 3; c++) out[c] = MathHelper.lerp(f, FROM[c], TO[c]);
    }

    /** The color of stop i: the wind, a named one, or the rainbow. */
    private static void stop(int i, long timeMs, long nowMs, float whiten, float r, float g, float b, float[] out) {
        if (STOPS[i] == null) {
            if (i == 0) wind(r, g, b, out);
            else top(timeMs, nowMs, whiten, out);
            return;
        }
        for (int c = 0; c < 3; c++) out[c] = MathHelper.lerp(white(whiten, timeMs, nowMs), STOPS[i][c], 1.0f);
    }

    /** Set by head() while it works, so white() leaves out the heat. Render thread only. */
    private static boolean cool;

    /**
     * The color of the light at a flyer's head (the plume head, the plasma, the Mach diamonds, the first person plasma
     * glow): rgb seen now, without the heat of fresh trail (user report 2026-12-30: the head stayed near white at any
     * speed, since it is always fresh), so it follows the speed's color.
     */
    static void head(double speedBps, long nowMs, float whiten, float r, float g, float b, float[] out) {
        cool = true;
        rgb(speedBps, nowMs, nowMs, whiten, r, g, b, out);
        cool = false;
    }

    /** The whitening of a named color, the rainbow or the lightning: the pass's, cut to CORE_WHITEN, plus the heat. */
    private static float white(float whiten, long timeMs, long nowMs) {
        float heat = cool ? 0.0f : HEAT * MathHelper.clamp(1.0f - (nowMs - timeMs) / HEAT_MS, 0.0f, 1.0f);
        return 1.0f - (1.0f - whiten * CORE_WHITEN) * (1.0f - heat);
    }

    private static void wind(float r, float g, float b, float[] out) {
        set(out, MathHelper.lerp(WIND, r, 1.0f), MathHelper.lerp(WIND, g, 1.0f), MathHelper.lerp(WIND, b, 1.0f));
    }

    /** The top trail of the top_trail setting: the rainbow or the lightning. */
    private static void top(long timeMs, long nowMs, float whiten, float[] out) {
        if (FlightConfig.get().lightningTrail) lightning(timeMs, nowMs, whiten, out);
        else rainbow(timeMs, nowMs, whiten, out);
    }

    /**
     * How strongly the lightning's arcs show at a speed, 0 to 1: 0 unless trail_color is on and top_trail is the
     * lightning, rising from LIGHTNING_FROM of the top stop to 1 at it.
     */
    static float lightningLevel(double speedBps) {
        FlightConfig cfg = FlightConfig.get();
        if (!cfg.trailColor || !cfg.lightningTrail) return 0.0f;
        double mach = speedBps / Math.max(1.0, cfg.machSpeedBlocksPerSec);
        double top = MACH[MACH.length - 1];
        // Written so a NaN speed gives 0.
        if (!(mach > top * LIGHTNING_FROM)) return 0.0f;
        return (float) Math.min(1.0, (mach - top * LIGHTNING_FROM) / (top * (1.0 - LIGHTNING_FROM)));
    }

    /** How far a speed is into the white and past it, 0 to 1, for the star glow; 0 without trail_color. */
    static float whiteLevel(double speedBps) {
        FlightConfig cfg = FlightConfig.get();
        double mach = speedBps / Math.max(1.0, cfg.machSpeedBlocksPerSec);
        double from = MACH[WHITE] * WHITE_FROM;
        // Written so a NaN speed gives 0.
        if (!cfg.trailColor || !(mach > from)) return 0.0f;
        return (float) Math.min(1.0, Math.log(mach / from) / -Math.log(WHITE_FROM));
    }

    /** How long the star glow's points are, in halves of its body: twice at the white, longer with the log of the speed. */
    static float starReach(double speedBps) {
        double mach = speedBps / Math.max(1.0, FlightConfig.get().machSpeedBlocksPerSec);
        double tens = mach > MACH[WHITE] ? Math.log10(mach / MACH[WHITE]) : 0.0;
        return (float) Math.min(9.0, 2.2 + 2.4 * tens);
    }

    /**
     * The star glow's color: white, turning to a pale blue as the trail turns blue, and staying there: the lightning's
     * flashes and the rainbow's drift, on a light this large, would flicker.
     */
    static void star(double speedBps, float[] out) {
        double mach = speedBps / Math.max(1.0, FlightConfig.get().machSpeedBlocksPerSec);
        double way = mach > MACH[WHITE] ? Math.log(mach / MACH[WHITE]) / Math.log(MACH[WHITE + 1] / MACH[WHITE]) : 0.0;
        float t = STAR_BLUE * (float) Math.min(1.0, way);
        for (int c = 0; c < 3; c++) out[c] = MathHelper.lerp(t, STOPS[WHITE][c], STOPS[WHITE + 1][c]);
    }

    /** The lightning for a point laid at timeMs, seen at nowMs: electric blue, its stretch flashing in some frames. */
    private static void lightning(long timeMs, long nowMs, float whiten, float[] out) {
        float h = hash01(Math.floorDiv(timeMs, FLICKER_STRETCH_MS), Math.floorDiv(nowMs, FLICKER_MS));
        float flash = h > FLASH_FROM ? (h - FLASH_FROM) / (1.0f - FLASH_FROM) : 0.0f;
        for (int c = 0; c < 3; c++)
            out[c] = MathHelper.lerp(white(whiten, timeMs, nowMs), MathHelper.lerp(flash, BOLT_BLUE[c], BOLT_FLASH[c]), 1.0f);
    }

    /** A steady pseudo-random number in [0, 1) for two keys (splitmix64's finalizer), the same every frame. */
    static float hash01(long a, long b) {
        long z = a * 0x9E3779B97F4A7C15L + b * 0xC2B2AE3D27D4EB4FL + 0x165667B19E3779F9L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= z >>> 31;
        return (z >>> 40) / (float) (1L << 24);
    }

    /** The rainbow for a point laid at timeMs, seen at nowMs: its hue by age, red to violet, plus the slow drift. */
    private static void rainbow(long timeMs, long nowMs, float whiten, float[] out) {
        float age = MathHelper.clamp((nowMs - timeMs) / RAINBOW_LENGTH_MS, 0.0f, 1.0f);
        float hue = age * RAINBOW_SPAN + Math.floorMod(nowMs, RAINBOW_DRIFT_MS) / (float) RAINBOW_DRIFT_MS;
        float h = (hue - (float) Math.floor(hue)) * 6.0f;
        int sector = Math.min(5, (int) h);
        float x = h - sector;
        switch (sector) {
            case 0 -> set(out, 1.0f, x, 0.0f);
            case 1 -> set(out, 1.0f - x, 1.0f, 0.0f);
            case 2 -> set(out, 0.0f, 1.0f, x);
            case 3 -> set(out, 0.0f, 1.0f - x, 1.0f);
            case 4 -> set(out, x, 0.0f, 1.0f);
            default -> set(out, 1.0f, 0.0f, 1.0f - x);
        }
        for (int c = 0; c < 3; c++) out[c] = MathHelper.lerp(white(whiten, timeMs, nowMs), out[c], 1.0f);
    }

    private static void set(float[] out, float r, float g, float b) {
        out[0] = r;
        out[1] = g;
        out[2] = b;
    }
}
