package tw.yuyue.origo.flight;

import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * The layout of the flight HUD, drawn with HudPen from the numbers in Data: two square cut panels of a light grid, low
 * at the left and the right, turned in toward the middle so they stand in depth like projected screens (user request
 * 2026-12-31, after a first design wound round the view, whose many curves looked messy). No curves anywhere: lines,
 * cells and cut corners.
 * - Left, the speed: the number, Mach and blocks per second, a graph of the last seconds, and the firework hold as a row
 *   of cells with the state.
 * - Right, the altitude: the number, climb and height over the ground, an artificial horizon, and at its foot the scale
 *   of the speed's stages with the next one to reach.
 * - First person has the world's real horizon as faint straight lines in the middle besides, and a mark where the
 *   flight goes. Third person has the panels alone, smaller and clearer, so nothing stands round the player (user
 *   report 2026-12-31: a HUD there blocked the view).
 * - Round the rest of the view, along its edges only (user request 2026-12-31: with the panels alone it looked empty):
 *   at the top the compass (it and the stages changed places on user request 2026-12-31), at the left how fast the
 *   speed grows or falls with the way flown, at the right a ladder of heights with the ground on it, and a straight
 *   cockpit frame joining them. Third person has them smaller and fainter, and of the frame only its corners. Without
 *   room for the compass at the top (compassOnTop) the heading takes the stages' place in the panel.
 * Shared: the start (the panels unfold and their numbers decode from HudPen's runes), the sonic boom (hexagons bursting
 * out, a banner and a glitch), and the hyperspace jump (a hexagon whose sides close as it charges).
 *
 * Coordinates: units of the HUD's own size, y down; FlightHud supplies the size and the sway.
 * Knows nothing of the game but JOML, so it can be drawn and checked outside it. One thread only.
 * Depends on: HudPen. Used by: FlightHud.
 */
final class HudLayout {
    private HudLayout() {}

    /** Samples of the speed graph, and the seconds between two. */
    static final int HISTORY = 25;
    static final float SAMPLE_S = 0.4f;

    /** Everything a layout shows, in the frame's own numbers. */
    static final class Data {
        /** Screen size in GUI pixels, HUD units to GUI pixels, seconds for the animations. */
        float sw, sh, size, time;
        /** The start, 0 (off) to 1 (fully up). */
        float boot;
        double kmh, bps, mach, altitude, climb;
        /** Blocks over the ground, NaN when unknown. */
        double ground = Double.NaN;
        float heading;
        /** Accent color, 0 to 1 each. */
        int accent = 0x7DFFE3;
        /** Seconds since the state last changed; its name decodes anew. */
        float stateAge = 9.0f;
        /** Bank, right wing down positive, and pitch, nose up positive, in degrees. */
        float roll, pitch;
        /** The speed over the last seconds, oldest first, on a log scale; how many are in, and the time to the next, 0 to 1. */
        final float[] past = new float[HISTORY];
        int pastCount;
        float pastNext;
        boolean showKmh, showMach, showBps, showAltitude, showHorizon, showLadder;
        /** Firework: the hold bar 0 to 1, the speed over vanilla's firework speed, and the state with its color. */
        float hold;
        double multiple;
        String state = "GLIDE";
        int stateColor = 0x94A3B8;
        boolean pitchLocked;
        /** Seconds since the sonic boom and since the jump's flash, -1 for none; the jump's charge 0 to 1. */
        float boom = -1.0f, hyper = -1.0f, charge;
        long jumpMach;
        /** The instruments along the edges; the stages of the speed (Mach) and of the height (Y). */
        boolean showEdge;
        final Scale speeds = new Scale(), heights = new Scale();
        /** Durability left of the worn elytra, 0 to 1, or NaN without one; the rockets carried. */
        float wings = Float.NaN;
        int rockets;
        /** Growth of the speed in percent a second, and the blocks flown since the flight began. */
        float gain;
        double trip;
        /** GUI pixels the game's own displays take at the top: boss bars in the middle, effect icons at the right. */
        float topMiddle, topRight;
        /** Whether the scoreboard stands at the right edge, where the ladder of heights would be. */
        boolean sidebar;
        /** The HUD's sway in units. */
        float swayX, swayY;
        /** Direction to clip space: the frame's view and projection, camera at the origin. */
        final Matrix4f view = new Matrix4f();
        /** Vertical projection scale, 1 / tan(half the FOV). */
        float focal = 1.0f;
        /** The screen pass's fisheye on this frame (FlightView.fisheye()), so marks in the world follow its bend. */
        float bend;
        float cameraYaw;
        /** Flight direction, all 0 for none. */
        float dirX, dirY, dirZ;
        /** The player's middle from the camera, and whether it is in front of it. */
        float px, py, pz;
    }

    /** Named steps, each as long as the others however far apart their values are. */
    static final class Scale {
        private static final int MOST = 10;
        final double[] at = new double[MOST];
        final String[] name = new String[MOST];
        /** Whether the way up to a step counts by the logarithm. */
        private final boolean[] log = new boolean[MOST];
        int count;

        void clear() { count = 0; }

        /** Adds a step over the last one; one that is not over it is left out. */
        void add(double value, String label, boolean byLog) {
            if (count == MOST || !Double.isFinite(value) || count > 0 && value <= at[count - 1]) return;
            at[count] = value;
            name[count] = label;
            log[count++] = byLog && count > 1 && at[count - 2] > 0.0;
        }

        /** Where a value lies, in steps: 0 at the first, count - 1 at the last and past it. */
        float place(double v) {
            if (count < 2 || !(v > at[0])) return 0.0f;
            for (int i = 1; i < count; i++) if (v < at[i])
                return i - 1 + (float) (log[i] ? Math.log(v / at[i - 1]) / Math.log(at[i] / at[i - 1])
                        : (v - at[i - 1]) / (at[i] - at[i - 1]));
            return count - 1;
        }
    }

    /** The speed's stages: standing, Mach 1, every tenfold of it, and the hyperspace jump, or 10,000 without one (0). */
    static void speedStages(Scale s, double jump) {
        s.clear();
        s.add(0.0, "0", false);
        s.add(1.0, "1", false);
        double last = jump > 0.0 ? jump : 10_000.0;
        for (double m = 10.0; m < last * 0.6; m *= 10.0) s.add(m, compact(m), true);
        s.add(last, jump > 0.0 ? "JUMP" : compact(last), true);
    }

    private static final int WHITE = 0xF4FAFF, MUTED = 0xBFD0E0, RISE = 0x5EEAB0, SINK = 0xFFB066, DARK = 0x050E1A;
    /** What the accent is mixed with for the quieter second color. */
    private static final int VIOLET = 0xA878FF;
    /** Half the panels' width and height, the cut of their corners, and the side of a grid cell. */
    private static final float HALF_W = 68.0f, HALF_H = 38.0f, CUT = 9.0f, CELL = 9.5f;
    /** How much a panel recedes for each unit toward the middle of the screen, and for each unit up. */
    private static final float TURN = 0.0030f, LEAN = 0.0014f;
    /** GUI pixels kept clear from the middle of the screen: the hotbar with its offhand slot. */
    private static final float BESIDE = 126.0f;
    /** Third person: the hexagon's radius range round the player, in units. */
    private static final float RING_MIN = 40.0f, RING_MAX = 96.0f;
    static final float BOOM_S = 1.1f, HYPER_S = 1.9f;

    private static final Vector4f V = new Vector4f();
    private static final float[] AT = new float[2];

    /** The accent's partner, drawn toward violet. */
    private static int second(Data d) {
        int out = 0;
        for (int shift = 16; shift >= 0; shift -= 8)
            out |= Math.round((d.accent >> shift & 255) * 0.25f + (VIOLET >> shift & 255) * 0.75f) << shift;
        return out;
    }

    // ---------------------------------------------------------------- the two views

    static void firstPerson(HudPen pen, Data d) {
        boolean hyper = d.hyper >= 0.0f;
        // The horizon belongs to the world, not to the HUD, so it takes no sway.
        if (d.showHorizon && d.showLadder) ladder(pen, d, ease(d.boot) * (hyper ? 0.35f : 1.0f));
        if (d.showEdge) edges(pen, d, 1.0f, 1.0f, true);
        panels(pen, d, 1.0f, 0.48f);
        moments(pen, d, d.sw * 0.5f, d.sh * 0.5f, 74.0f);
    }

    static void thirdPerson(HudPen pen, Data d) {
        if (d.showEdge) edges(pen, d, 0.88f, 0.86f, false);
        panels(pen, d, 0.84f, 0.38f);
        boolean seen = toScreen(d, d.px, d.py, d.pz, 1.0f);
        // Round the player, as large as it is with its wings out, or in the middle when it is off the screen.
        float ring = !seen ? RING_MIN
                : clamp(1.9f * d.focal * d.sh * 0.5f / Math.max(0.5f, V.w) / d.size, RING_MIN, RING_MAX);
        moments(pen, d, seen ? clamp(AT[0], 0.0f, d.sw) : d.sw * 0.5f, seen ? clamp(AT[1], 0.0f, d.sh) : d.sh * 0.5f, ring + 8.0f);
    }

    /** What happens for a moment only: the jump's charge at (x, y), and the banners over the middle of the screen. */
    private static void moments(HudPen pen, Data d, float x, float y, float ring) {
        pen.save();
        pen.move(x, y);
        pen.scale(d.size);
        if (d.charge > 0.01f && d.hyper < 0.0f) charge(pen, d, ring);
        pen.restore();
        pen.save();
        pen.move(d.sw * 0.5f, d.sh * 0.5f);
        pen.scale(d.size);
        pen.move(d.swayX, d.swayY);
        boom(pen, d, 0.0f, -104.0f);
        pen.restore();
    }

    // ---------------------------------------------------------------- along the edges

    /** The side columns' half height, their distance from the screen's edge, and half the compass's width. */
    private static final float SIDE_H = 44.0f, SIDE_X = 36.0f, TOP_W = 112.0f;

    /** The instruments round the view: share is their size to the panels' of first person, light their opacity. */
    private static void edges(HudPen pen, Data d, float share, float light, boolean whole) {
        float up = ease(d.boot), in = smooth(0.35f, 1.0f, up) * light, size = d.size * share;
        // Between the top corners and the panels, a little over the middle.
        float sideY = d.sh * 0.43f;
        frame(pen, d, size, sideY, up * light, whole);
        if (compassOnTop(d)) {
            pen.save();
            pen.move(d.sw * 0.5f, 7.0f + d.topMiddle);
            pen.scale(size);
            pen.move(d.swayX * 0.8f, d.swayY * 0.8f);
            compass(pen, d, in);
            pen.restore();
        }
        for (int s = -1; s <= 1; s += 2) {
            if (s > 0 && (!d.showAltitude || d.sidebar || d.heights.count < 2)) continue;
            pen.save();
            pen.move(d.sw * 0.5f + s * (d.sw * 0.5f - SIDE_X * size), sideY);
            pen.scale(size);
            pen.move(d.swayX, d.swayY);
            pen.tilt(-s * TURN * 1.6f, 0.0f);
            if (s < 0) thrust(pen, d, in, up);
            else heights(pen, d, in);
            pen.restore();
        }
    }

    /**
     * The cockpit frame: from the compass a straight line falls to each upper corner, which is cut, and runs down the
     * edge past the side column to the panel. whole false leaves just the corners.
     */
    private static void frame(HudPen pen, Data d, float size, float sideY, float a, boolean whole) {
        float x = 9.0f * size, top = Math.max(20.0f * size, Math.max(d.topMiddle, d.topRight) + 5.0f), cut = 26.0f * size;
        float inner = d.sw * 0.5f - (TOP_W + 12.0f) * size, w = size * 0.9f;
        // It hangs nearer than the panels, so it sways more.
        float sx = d.swayX * size * 1.25f, sy = d.swayY * size * 1.25f;
        for (int s = -1; s <= 1; s += 2) {
            pen.save();
            pen.move(d.sw * 0.5f + sx, sy);
            pen.widen(s);
            float edge = d.sw * 0.5f - x, corner = edge - cut * 1.5f;
            pen.line(corner, top, edge, top + cut, w * 2.2f, d.accent, 0.85f * a);
            pen.line(corner, top, corner - 16.0f * size, top, w * 2.2f, d.accent, 0.85f * a);
            pen.line(edge, top + cut, edge, top + cut + 12.0f * size, w * 2.2f, d.accent, 0.85f * a);
            pen.line(corner + 3.0f * size, top + 7.0f * size, edge - 6.0f * size, top + cut - 1.0f * size, w * 0.8f, d.accent, 0.40f * a);
            if (whole) {
                float from = d.sw * 0.5f - inner, bottom = sideY + (SIDE_H + 27.0f) * size;
                if (corner - 20.0f * size > from) pen.line(from, 9.0f * size + d.topMiddle, corner - 16.0f * size, top, w, d.accent, 0.42f * a);
                pen.line(edge, top + cut + 12.0f * size, edge, bottom, w, d.accent, 0.42f * a);
                pen.line(edge, bottom, edge - 10.0f * size, bottom + 10.0f * size, w * 2.0f, d.accent, 0.75f * a);
            }
            pen.restore();
        }
    }

    /** Whether the compass is up at the top: not without the edge instruments, nor under a pile of boss bars. */
    private static boolean compassOnTop(Data d) { return d.showEdge && d.showHorizon && d.topMiddle < d.sh * 0.2f; }

    /** The heading at the top edge: ticks, wind letters and degrees sliding past a fixed mark, with the number under it. */
    private static void compass(HudPen pen, Data d, float in) {
        // A dark strip with cut lower corners keeps it readable on a bright sky.
        pen.fill(-TOP_W - 8.0f, 0.0f, TOP_W + 8.0f, 0.0f, TOP_W - 4.0f, 25.0f, -TOP_W + 4.0f, 25.0f, DARK, 0.40f * in, 0.22f * in, true);
        float[] p = pen.big(4);
        p[0] = -TOP_W - 8.0f; p[1] = 0.0f; p[2] = -TOP_W + 4.0f; p[3] = 25.0f; p[4] = TOP_W - 4.0f; p[5] = 25.0f; p[6] = TOP_W + 8.0f; p[7] = 0.0f;
        pen.stroke(p, 4, 0.9f, d.accent, 0.55f * in, null, false);
        float y = 14.0f, reach = TOP_W - 4.0f, unit = 1.5f, span = reach / unit;
        pen.line(-reach, y, reach, y, 0.7f, d.accent, 0.45f * in);
        for (int k = (int) Math.ceil((d.heading - span) / 5.0f) * 5; k <= d.heading + span; k += 5) {
            float x = (k - d.heading) * unit, a = in * (1.0f - smooth(0.80f, 1.0f, Math.abs(x) / reach));
            if (a < 0.01f) continue;
            int deg = Math.floorMod(k, 360);
            boolean wind = deg % 45 == 0, named = deg % 15 == 0;
            pen.line(x, y, x, y - (wind ? 4.4f : named ? 3.2f : 1.8f), wind ? 1.2f : 0.8f, wind ? WHITE : d.accent, a * (named ? 0.95f : 0.55f));
            if (wind) pen.text(WINDS[deg / 45], x, 2.4f, 6.0f, HudPen.CENTER, WHITE, a);
            else if (named) pen.text(degrees(deg), x, 4.6f, 3.8f, HudPen.CENTER, MUTED, a * 0.85f);
        }
        // The mark is a solid wedge from below, joined to the number.
        pen.fill(0.0f, y - 0.6f, 0.0f, y - 0.6f, 3.0f, y + 3.4f, -3.0f, y + 3.4f, WHITE, in, in, false);
        pen.text(degrees(Math.floorMod(Math.round(d.heading), 360)), 0.0f, 18.4f, 5.4f, HudPen.CENTER, WHITE, in, 0.5f);
    }

    /** Percent a second at the thrust gauge's three marks either way. */
    private static final int[] GAINS = {10, 30, 100};

    /** Where a growth of the speed stands on the gauge, -1 to 1: its marks come out about evenly spaced. */
    private static float gainAt(float percent) {
        return Math.signum(percent) * Math.min(1.0f, (float) (Math.log1p(Math.abs(percent) / 5.0) / Math.log1p(100.0 / 5.0)));
    }

    /**
     * How the speed changes, at the left edge (user request 2026-12-31: the durability and rocket columns before it were
     * of little use): cells climb from the middle as the speed grows and sink as it falls, in percent a second, so it
     * moves at any speed. Below, the way flown; in its place a warning once the wings or the rockets run low.
     */
    private static void thrust(HudPen pen, Data d, float in, float up) {
        plate(pen, d, -1, in);
        float at = gainAt(d.gain) * up, half = SIDE_H - 8.0f, mid = -7.0f, left = -14.0f, right = 1.0f;
        int cells = 9;
        float step = half / cells;
        for (int way = -1; way <= 1; way += 2) for (int i = 0; i < cells; i++) {
            float lit = clamp(at * way * cells - i, 0.0f, 1.0f), a = in * (0.13f + 0.75f * lit);
            float y0 = mid - way * (i * step + 1.6f), y1 = mid - way * ((i + 1) * step + 0.2f);
            pen.fill(left, y0, right, y0, right, y1, left, y1, lit > 0.0f ? way > 0 ? RISE : SINK : d.accent, a, a, false);
        }
        pen.line(left - 2.0f, mid, right + 4.0f, mid, 1.2f, WHITE, in);
        pen.text("0", right + 6.0f, mid - 2.3f, 4.6f, HudPen.LEFT, WHITE, in);
        for (int g : GAINS) for (int way = -1; way <= 1; way += 2) {
            float y = mid - way * gainAt(g) * half;
            pen.line(right + 1.5f, y, right + 4.5f, y, 1.0f, d.accent, 0.9f * in);
            pen.text(String.valueOf(g), right + 6.0f, y - 2.0f, 4.0f, HudPen.LEFT, MUTED, in * 0.95f);
        }
        pen.text("ACCEL", PLATE_W - 4.0f, -SIDE_H - 11.0f, 5.0f, HudPen.RIGHT, d.accent, in);
        int now = Math.round(clamp(d.gain, -999.0f, 999.0f));
        pen.text((now > 0 ? "+" : "") + now + "%/S", 0.0f, SIDE_H - 5.5f, 5.4f, HudPen.CENTER, now > 0 ? RISE : now < 0 ? SINK : WHITE, in);
        int wings = Float.isNaN(d.wings) ? 100 : (int) Math.ceil(d.wings * 100.0f);
        boolean worn = wings <= 10, dry = d.rockets <= 5;
        String foot = worn ? "WING " + wings + "%" : dry ? "FUEL " + d.rockets : way(d.trip);
        // The warning breathes; it does not blink hard.
        float a = worn || dry ? 0.75f + 0.25f * (float) Math.sin(d.time * 5.0f) : 1.0f;
        pen.text(foot, 0.0f, SIDE_H + 5.0f, 5.0f, HudPen.CENTER, worn || dry ? 0xFF6B6B : MUTED, in * a);
    }

    /** A distance flown: meters, then kilometers. */
    private static String way(double blocks) {
        return blocks < 1_000.0 ? Math.round(blocks) + " M" : blocks < 99_950.0 ? Math.round(blocks / 100.0) / 10.0 + " KM" : grouped(blocks / 1_000.0) + " KM";
    }

    /** Half the side plates' width, and how far they reach over and under the instrument on them. */
    private static final float PLATE_W = 21.0f, PLATE_TOP = 15.0f, PLATE_FOOT = 16.5f;

    /** A side instrument's plate, cut like the panels: the outer corner on top, the inner one below. side as in frame. */
    private static void plate(HudPen pen, Data d, int side, float in) {
        float o = side * PLATE_W, i = -o, t = -SIDE_H - PLATE_TOP, b = SIDE_H + PLATE_FOOT, c = 7.0f, m = side * c, a = 0.40f * in;
        pen.fill(i, t, o - m, t, o - m, b, i, b - c, DARK, a, a, true);
        pen.fill(o - m, t, o, t + c, o, b, o - m, b, DARK, a, a, true);
        pen.fill(i, b - c, i, b - c, o - m, b, i + m, b, DARK, a, a, true);
        float[] p = pen.big(7);
        p[0] = i; p[1] = t; p[2] = o - m; p[3] = t; p[4] = o; p[5] = t + c; p[6] = o; p[7] = b;
        p[8] = i + m; p[9] = b; p[10] = i; p[11] = b - c; p[12] = i; p[13] = t;
        pen.stroke(p, 7, 0.8f, d.accent, 0.55f * in, null, true);
        pen.line(o - m, t, o, t + c, 1.8f, d.accent, 0.95f * in);
        pen.line(i + m, b, i, b - c, 1.8f, d.accent, 0.95f * in);
    }

    /** The heights as a ladder at the right edge: its named steps, the ground lit from below, and a mark at the player. */
    private static void heights(HudPen pen, Data d, float in) {
        Scale s = d.heights;
        int steps = s.count - 1;
        float step = SIDE_H * 2.0f / steps, x = 12.0f, y = SIDE_H - s.place(d.altitude) * step;
        plate(pen, d, 1, in);
        pen.line(x, -SIDE_H, x, SIDE_H, 1.0f, d.accent, 0.8f * in);
        if (!Double.isNaN(d.ground)) {
            float g = SIDE_H - s.place(d.altitude - d.ground) * step;
            pen.fill(x - 6.0f, g, x, g, x, SIDE_H, x - 6.0f, SIDE_H, RISE, 0.45f * in, 0.10f * in, false);
            pen.line(x - 6.0f, g, x, g, 1.0f, RISE, 0.9f * in);
        }
        for (int i = 0; i <= steps; i++) {
            float at = SIDE_H - i * step;
            pen.line(x - 5.0f, at, x, at, 1.0f, d.accent, 0.95f * in);
            pen.text(s.name[i], x - 8.0f, at - 2.4f, 4.8f, HudPen.RIGHT, d.altitude >= s.at[i] ? WHITE : MUTED, in);
            for (int k = 1; k < 4 && i < steps; k++) pen.line(x - 2.6f, at - step * k / 4.0f, x, at - step * k / 4.0f, 0.7f, d.accent, 0.5f * in);
        }
        // A solid wedge on the plate's edge pointing at the scale.
        pen.fill(x + 1.0f, y, x + 1.0f, y, x + 7.0f, y + 3.4f, x + 7.0f, y - 3.4f, WHITE, in, in, false);
        pen.line(x - 7.0f, y, x + 1.0f, y, 1.2f, WHITE, in);
        pen.text("ALT", -PLATE_W + 5.0f, -SIDE_H - 12.0f, 5.0f, HudPen.LEFT, d.accent, in);
    }

    // ---------------------------------------------------------------- panels

    private static void panels(HudPen pen, Data d, float share, float shade) {
        float up = ease(d.boot);
        // The outer edge, being nearer, comes out wider than the panel's half; beside the hotbar and on the screen.
        float room = (d.sw * 0.5f - BESIDE - 3.0f) / (HALF_W * 2.12f);
        float size = Math.min(d.size * share, Math.max(0.34f, room));
        float x = Math.max(d.sw * 0.30f, BESIDE + HALF_W * 0.86f * size);
        x = Math.min(x, d.sw * 0.5f - 3.0f - HALF_W * 1.26f * size);
        for (int s = -1; s <= 1; s += 2) {
            if (s > 0 && !d.showAltitude && !d.showHorizon) continue;
            pen.save();
            pen.move(d.sw * 0.5f + s * x, d.sh - 5.0f - HALF_H * 1.40f * size);
            pen.scale(size);
            pen.move(d.swayX, d.swayY);
            pen.tilt(-s * TURN, -LEAN);
            // It unfolds from its inner edge.
            pen.move(-s * HALF_W * (1.0f - up), 0.0f);
            pen.widen(Math.max(0.02f, up));
            float in = smooth(0.35f, 1.0f, up);
            frame(pen, d, s, shade, up);
            if (s < 0) speedPanel(pen, d, in);
            else altitudePanel(pen, d, in);
            pen.restore();
        }
    }

    /**
     * A panel's body: a dark pane with two corners cut (the outer one on top, the inner one below), a grid a little
     * behind it that shifts as the HUD sways, a rim, and heavier angles at the corners. side is -1 left, 1 right.
     */
    private static void frame(HudPen pen, Data d, int side, float shade, float up) {
        float w = HALF_W, h = HALF_H, c = CUT, o = side * w, i = -side * w;
        // The pane in three parts, for the cuts.
        pen.fill(i, -h, o - side * c, -h, o - side * c, h, i, h - c, DARK, shade, shade, true);
        pen.fill(o - side * c, -h, o, -h + c, o, h, o - side * c, h, DARK, shade, shade, true);
        pen.fill(i, h - c, i, h - c, o - side * c, h, i + side * c, h, DARK, shade, shade, true);
        // Light coming up from its foot.
        pen.fill(i, h - 26.0f, o, h - 26.0f, o, h, i + side * c, h, d.accent, 0.0f, 0.13f * up, false);

        pen.save();
        pen.move(-d.swayX * 0.35f, -d.swayY * 0.35f);
        for (float x = -w + CELL; x < w - 1.0f; x += CELL) pen.line(x, -h + 13.0f, x, h - 1.0f, 0.5f, d.accent, 0.13f);
        for (float y = -h + 13.0f; y < h - 1.0f; y += CELL) pen.line(-w + 1.0f, y, w - 1.0f, y, 0.5f, d.accent, 0.13f);
        pen.restore();

        float[] p = pen.big(7);
        p[0] = i; p[1] = -h; p[2] = o - side * c; p[3] = -h; p[4] = o; p[5] = -h + c; p[6] = o; p[7] = h;
        p[8] = i + side * c; p[9] = h; p[10] = i; p[11] = h - c; p[12] = i; p[13] = -h;
        pen.stroke(p, 7, 0.9f, d.accent, 0.62f, null, true);
        corner(pen, i, -h, side * 13.0f, 9.0f, d.accent);
        corner(pen, o, h, -side * 13.0f, -9.0f, d.accent);
        pen.line(o - side * c, -h, o, -h + c, 2.0f, d.accent, 0.95f);
        pen.line(i + side * c, h, i, h - c, 2.0f, d.accent, 0.95f);
    }

    /** A heavier angle at a corner, with arms dx and dy long. */
    private static void corner(HudPen pen, float x, float y, float dx, float dy, int rgb) {
        float[] p = pen.big(3);
        p[0] = x + dx; p[1] = y; p[2] = x; p[3] = y; p[4] = x; p[5] = y + dy;
        pen.stroke(p, 3, 2.0f, rgb, 0.95f, null, false);
    }

    /** The title bar: a small square, the name, the reading in the HUD's own digits, and a line under it. */
    private static void title(HudPen pen, Data d, String name, double reading, float in) {
        float y = -HALF_H + 4.2f, x = -HALF_W + 6.0f;
        pen.fill(x, y + 0.6f, x + 3.6f, y + 0.6f, x + 3.6f, y + 4.2f, x, y + 4.2f, d.accent, in, in, false);
        pen.text(name, x + 7.0f, y, 5.0f, HudPen.LEFT, d.accent, in, 0.6f);
        pen.text(HudPen.runes(Math.round(reading)), HALF_W - 12.0f, y, 4.6f, HudPen.RIGHT, second(d), in * 0.85f, 0.6f);
        pen.line(-HALF_W + 4.0f, -HALF_H + 13.0f, HALF_W - 4.0f, -HALF_H + 13.0f, 0.8f, d.accent, 0.6f * in);
    }

    /** A square for a small instrument, by its middle and half its sides. */
    private static void box(HudPen pen, Data d, float x, float y, float w, float h, float in) {
        pen.fill(x - w, y - h, x + w, y - h, x + w, y + h, x - w, y + h, DARK, 0.30f * in, 0.30f * in, true);
        float[] p = pen.big(5);
        p[0] = x - w; p[1] = y - h; p[2] = x + w; p[3] = y - h; p[4] = x + w; p[5] = y + h; p[6] = x - w; p[7] = y + h;
        p[8] = x - w; p[9] = y - h;
        pen.stroke(p, 5, 0.8f, d.accent, 0.55f * in, null, true);
    }

    /** Text no wider than room: a longer one shrinks, around the same middle line. */
    private static void fit(HudPen pen, String s, float x, float y, float height, float room, float in) {
        float h = Math.min(height, height * room / Math.max(room, HudPen.width(s, height, 0.0f)));
        pen.text(s, x, y + (height - h) * 0.5f, h, HudPen.LEFT, WHITE, in);
    }

    /** Left edge of a panel's contents, and the middle and half sides of its small instrument at the right. */
    private static final float X = -HALF_W + 6.0f, BOX_X = 43.0f, BOX_Y = -5.5f, BOX_W = 19.0f, BOX_H = 15.5f;

    private static void speedPanel(HudPen pen, Data d, float in) {
        double v = d.showKmh ? d.kmh : d.showBps ? d.bps : d.mach;
        title(pen, d, d.showKmh ? "SPEED KM/H" : d.showBps ? "SPEED B/S" : d.showMach ? "SPEED MACH" : "SPEED", v, in);
        if (d.showKmh || d.showBps || d.showMach)
            fit(pen, d.showKmh || d.showBps ? grouped(v) : mach(v), X, -20.5f, 14.0f, 79.0f, in);
        float line = -1.0f;
        if (d.showMach && (d.showKmh || d.showBps)) {
            pen.text("MACH " + mach(d.mach), X, line, 6.4f, HudPen.LEFT, d.accent, in);
            line += 9.6f;
        }
        if (d.showBps && d.showKmh) pen.text(grouped(d.bps) + " B/S", X, line, 5.0f, HudPen.LEFT, MUTED, in * 0.95f);
        graph(pen, d, in);

        // The state with the speed over vanilla's firework speed, and the hold as cells.
        float before = pen.reveal;
        boolean hyper = d.hyper >= 0.0f;
        pen.reveal = Math.min(before, 0.05f + d.stateAge / 0.4f);
        pen.text(hyper ? "HYPERSPACE" : d.state, X, 18.0f, 6.0f, HudPen.LEFT, hyper ? 0xCFEBFF : d.stateColor, in, 0.6f);
        pen.reveal = before;
        if (d.multiple >= 0.05) pen.text(times(d.multiple), HALF_W - 6.0f, 18.0f, 6.0f, HudPen.RIGHT,
                d.multiple > 1.05 ? WHITE : MUTED, in);
        int cells = 20;
        float step = (HALF_W * 2.0f - 18.0f) / cells;
        for (int i = 0; i < cells; i++) {
            float x = X + i * step, lit = clamp(d.hold * cells - i, 0.0f, 1.0f), skew = 1.6f;
            pen.fill(x + skew, 27.5f, x + step - 1.5f + skew, 27.5f, x + step - 1.5f, 33.0f, x, 33.0f,
                    lit > 0.0f ? d.stateColor : d.accent, in * (0.14f + 0.80f * lit), in * (0.14f + 0.62f * lit), false);
        }
    }

    /** The speed over the last seconds as a broken line, scaled to what it holds, over a lit foot. */
    private static void graph(HudPen pen, Data d, float in) {
        box(pen, d, BOX_X, BOX_Y, BOX_W, BOX_H, in);
        if (d.pastCount < 2) return;
        float low = Float.MAX_VALUE, high = -Float.MAX_VALUE;
        for (int i = HISTORY - d.pastCount; i < HISTORY; i++) {
            low = Math.min(low, d.past[i]);
            high = Math.max(high, d.past[i]);
        }
        // A steady speed stays a flat line rather than showing its noise.
        float span = Math.max(0.35f, high - low), mid = (low + high) * 0.5f, step = (BOX_W * 2.0f - 3.0f) / (HISTORY - 2);
        int n = 0;
        float[] p = pen.big(HISTORY);
        for (int i = HISTORY - d.pastCount; i < HISTORY; i++) {
            float x = BOX_X + BOX_W - 1.5f - (HISTORY - 2 - i + d.pastNext) * step;
            if (i == HISTORY - 1) x = BOX_X + BOX_W - 1.5f;
            if (x < BOX_X - BOX_W + 1.0f) continue;
            p[n * 2] = x;
            p[n++ * 2 + 1] = BOX_Y - (d.past[i] - mid) / span * (BOX_H * 2.0f - 7.0f);
        }
        float foot = BOX_Y + BOX_H - 0.8f;
        for (int i = 0; i + 1 < n; i++) pen.fill(p[i * 2], p[i * 2 + 1], p[i * 2 + 2], p[i * 2 + 3], p[i * 2 + 2], foot,
                p[i * 2], foot, d.accent, 0.38f * in, 0.05f * in, false);
        if (n > 1) pen.stroke(p, n, 1.1f, d.accent, in, null, false);
    }

    private static void altitudePanel(HudPen pen, Data d, float in) {
        title(pen, d, d.showAltitude ? "ALTITUDE" : "ATTITUDE", d.showAltitude ? d.altitude : d.heading, in);
        if (d.showAltitude) {
            fit(pen, grouped(d.altitude), X, -20.5f, 14.0f, d.showHorizon ? 79.0f : 120.0f, in);
            boolean rising = d.climb >= 0.5, sinking = d.climb <= -0.5;
            int rgb = rising ? RISE : sinking ? SINK : MUTED;
            if (rising || sinking) arrow(pen, X + 2.6f, 1.0f, rising ? -1 : 1, rgb, in);
            pen.text(grouped(Math.abs(d.climb)) + " B/S", rising || sinking ? X + 8.5f : X, -2.2f, 6.4f, HudPen.LEFT, rgb, in);
            if (!Double.isNaN(d.ground))
                pen.text("GND " + grouped(d.ground), X, 6.6f, 5.0f, HudPen.LEFT, MUTED, in * 0.95f);
        }
        if (d.showHorizon) {
            horizon(pen, d, in);
            if (!compassOnTop(d)) headingStrip(pen, d, in);
        }
        if (d.showMach && d.speeds.count > 1 && (compassOnTop(d) || !d.showHorizon)) stages(pen, d, in);
        if (d.pitchLocked) pen.text("LOCK", HALF_W - 6.0f, 12.4f, 5.0f, HudPen.RIGHT, 0xFFD54A, in);
    }

    /** The speed's stages at the panel's foot: cells from standing to the jump, lit up to the speed now, and the next one. */
    private static void stages(HudPen pen, Data d, float in) {
        Scale s = d.speeds;
        int steps = s.count - 1, each = 25 / steps;
        float at = s.place(d.mach), wide = HALF_W * 2.0f - 20.0f, step = wide / steps, cell = step / each, y = 28.0f, h = 4.6f;
        int next = Math.min(steps, (int) at + 1);
        String goal = at >= steps ? d.charge > 0.0f && d.hyper < 0.0f ? "CHARGING JUMP" : "ALL STAGES PASSED"
                : "NEXT " + (next < steps || s.name[next].charAt(0) != 'J' ? "MACH " : "") + s.name[next];
        pen.text(goal, X, 14.4f, 5.0f, HudPen.LEFT, d.accent, in, 0.4f);
        for (int i = 0; i < steps * each; i++) {
            float x = X + 2.0f + i * cell, lit = clamp(at * each - i, 0.0f, 1.0f), skew = 1.2f;
            pen.fill(x + skew, y, x + cell - 1.2f + skew, y, x + cell - 1.2f, y + h, x, y + h, d.accent,
                    in * (0.16f + 0.79f * lit), in * (0.16f + 0.60f * lit), false);
        }
        for (int i = 0; i <= steps; i++) {
            boolean passed = at >= i;
            float x = X + 2.0f + i * step;
            pen.line(x, y - 1.2f, x, y + h + 1.2f, 0.9f, passed ? WHITE : d.accent, in * (passed ? 0.95f : 0.6f));
            pen.text(s.name[i], i == steps ? x + 3.0f : x, y - 6.4f, 4.4f, i == 0 ? HudPen.LEFT : i == steps ? HudPen.RIGHT : HudPen.CENTER,
                    passed ? WHITE : MUTED, in * (passed ? 1.0f : 0.9f));
        }
    }

    /** The artificial horizon: a line that rolls and slides in its square, lit below, with a fixed mark for the wings. */
    private static void horizon(HudPen pen, Data d, float in) {
        box(pen, d, BOX_X, BOX_Y, BOX_W, BOX_H, in);
        double roll = Math.toRadians(-d.roll);
        float co = (float) Math.cos(roll), si = (float) Math.sin(roll);
        // 30 degrees of pitch reach the square's edge; past that the line waits there.
        float slide = clamp(d.pitch / 30.0f, -0.92f, 0.92f) * BOX_H;
        // "Below" is the normal (-si, co): the square's corners cut by the line, walked round once.
        float[] cx = {-BOX_W, BOX_W, BOX_W, -BOX_W}, cy = {-BOX_H, -BOX_H, BOX_H, BOX_H};
        float[] gx = new float[6], gy = new float[6], ends = new float[4];
        int n = 0, cuts = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            float a = -si * cx[i] + co * cy[i] - slide, b = -si * cx[j] + co * cy[j] - slide;
            if (a >= 0.0f) { gx[n] = cx[i]; gy[n++] = cy[i]; }
            if (a >= 0.0f != b >= 0.0f) {
                float t = a / (a - b);
                gx[n] = cx[i] + (cx[j] - cx[i]) * t;
                gy[n] = cy[i] + (cy[j] - cy[i]) * t;
                if (cuts < 2) { ends[cuts * 2] = gx[n]; ends[cuts++ * 2 + 1] = gy[n]; }
                n++;
            }
        }
        for (int i = 1; i + 1 < n; i++) pen.fill(BOX_X + gx[0], BOX_Y + gy[0], BOX_X + gx[i], BOX_Y + gy[i], BOX_X + gx[i + 1],
                BOX_Y + gy[i + 1], BOX_X + gx[0], BOX_Y + gy[0], d.accent, 0.20f * in, 0.20f * in, false);
        if (cuts == 2) pen.line(BOX_X + ends[0], BOX_Y + ends[1], BOX_X + ends[2], BOX_Y + ends[3], 1.1f, d.accent, in);
        for (int s = -1; s <= 1; s += 2) pen.line(BOX_X + s * 4.0f, BOX_Y, BOX_X + s * 11.0f, BOX_Y, 1.4f, WHITE, in);
        pen.fill(BOX_X - 0.9f, BOX_Y - 0.9f, BOX_X + 0.9f, BOX_Y - 0.9f, BOX_X + 0.9f, BOX_Y + 0.9f, BOX_X - 0.9f, BOX_Y + 0.9f,
                WHITE, in, in, false);
    }

    private static final String[] WINDS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    /** The heading as a strip at the panel's foot, while the compass has no place at the top: ticks and wind letters sliding past a fixed mark. */
    private static void headingStrip(HudPen pen, Data d, float in) {
        float y = 33.0f, reach = 58.0f, unit = 1.05f, span = reach / unit;
        pen.text("HDG " + degrees(Math.floorMod(Math.round(d.heading), 360)), X, 14.4f, 5.4f, HudPen.LEFT, WHITE, in);
        for (int k = (int) Math.ceil((d.heading - span) / 15.0f) * 15; k <= d.heading + span; k += 15) {
            float x = (k - d.heading) * unit, a = in * (1.0f - smooth(0.72f, 1.0f, Math.abs(x) / reach));
            if (a < 0.01f) continue;
            int deg = Math.floorMod(k, 360);
            boolean wind = deg % 45 == 0;
            pen.line(x, y, x, y - (wind ? 3.2f : 2.0f), wind ? 1.1f : 0.8f, d.accent, a * (wind ? 0.95f : 0.6f));
            if (wind) pen.text(WINDS[deg / 45], x, y - 9.0f, 4.8f, HudPen.CENTER, WHITE, a * 0.95f);
        }
        float[] p = pen.big(3);
        p[0] = -2.4f; p[1] = y + 3.0f; p[2] = 0.0f; p[3] = y + 0.6f; p[4] = 2.4f; p[5] = y + 3.0f;
        pen.stroke(p, 3, 1.1f, WHITE, in, null, false);
    }

    /** A small arrowhead up (-1) or down (1). */
    private static void arrow(HudPen pen, float x, float y, int way, int rgb, float alpha) {
        float[] p = pen.big(3);
        p[0] = x - 2.6f; p[1] = y - way * 1.6f; p[2] = x; p[3] = y + way * 1.8f; p[4] = x + 2.6f; p[5] = y - way * 1.6f;
        pen.stroke(p, 3, 1.2f, rgb, alpha, null, false);
    }

    // ---------------------------------------------------------------- the horizon in the world

    /**
     * The pitch ladder at its true angles: every line is a direction in the world put through the frame's own view, so
     * the long one lies on the horizon and all of them roll and slide with it. A small ring marks the flight.
     */
    private static void ladder(HudPen pen, Data d, float alpha) {
        double yaw = Math.toRadians(d.cameraYaw);
        for (int e = -80; e <= 80; e += 10) {
            if (!toScreen(d, yaw, Math.toRadians(e), 0.0)) continue;
            float x = AT[0], y = AT[1];
            if (!toScreen(d, yaw, Math.toRadians(e), Math.toRadians(1.0) / Math.max(0.2, Math.cos(Math.toRadians(e))))) continue;
            float ux = AT[0] - x, uy = AT[1] - y, len = (float) Math.hypot(ux, uy);
            if (len < 1e-4f) continue;
            float off = (float) Math.hypot(x - d.sw * 0.5f, y - d.sh * 0.5f) / d.size;
            float a = alpha * (1.0f - smooth(58.0f, 98.0f, off)) * (e == 0 ? 0.70f : 0.42f);
            if (a < 0.01f) continue;
            pen.save();
            pen.move(x, y);
            pen.turn((float) Math.atan2(uy, ux));
            pen.scale(d.size);
            float in = 26.0f, out = e == 0 ? 104.0f : 52.0f;
            for (int s = -1; s <= 1; s += 2) {
                if (e >= 0) pen.line(s * in, 0.0f, s * out, 0.0f, e == 0 ? 1.1f : 0.9f, d.accent, a);
                // Below the horizon the lines are dashed.
                else for (int k = 0; k < 3; k++) {
                    float x0 = in + k * 9.5f;
                    pen.line(s * x0, 0.0f, s * (x0 + 6.5f), 0.0f, 0.9f, d.accent, a);
                }
                if (e != 0) {
                    // The ends point to the horizon.
                    pen.line(s * out, 0.0f, s * out, e > 0 ? 4.0f : -4.0f, 0.9f, d.accent, a);
                    pen.text(String.valueOf(Math.abs(e)), s * (out + 4.0f), -2.4f, 4.8f, s < 0 ? HudPen.RIGHT : HudPen.LEFT,
                            d.accent, a);
                }
            }
            pen.restore();
        }
        if (d.dirX == 0.0f && d.dirY == 0.0f && d.dirZ == 0.0f || !toScreen(d, d.dirX, d.dirY, d.dirZ, 0.0f)) return;
        float ox = (AT[0] - d.sw * 0.5f) / d.size, oy = (AT[1] - d.sh * 0.5f) / d.size, off = (float) Math.hypot(ox, oy);
        float a = alpha * 0.85f * (1.0f - smooth(96.0f, 150.0f, off));
        pen.save();
        pen.move(AT[0], AT[1]);
        pen.scale(d.size);
        // A small diamond with wings.
        float[] p = pen.big(5);
        p[0] = 0.0f; p[1] = -4.2f; p[2] = 4.2f; p[3] = 0.0f; p[4] = 0.0f; p[5] = 4.2f; p[6] = -4.2f; p[7] = 0.0f; p[8] = 0.0f; p[9] = -4.2f;
        pen.stroke(p, 5, 1.0f, WHITE, a, null, true);
        pen.line(-5.0f, 0.0f, -10.0f, 0.0f, 1.0f, WHITE, a);
        pen.line(5.0f, 0.0f, 10.0f, 0.0f, 1.0f, WHITE, a);
        pen.restore();
    }

    // ---------------------------------------------------------------- moments

    /** A hexagon standing on a corner. */
    private static void hexagon(HudPen pen, float r, float width, int rgb, float alpha) {
        float[] p = pen.big(7);
        for (int i = 0; i < 7; i++) {
            double a = Math.toRadians(i * 60.0 - 90.0);
            p[i * 2] = r * (float) Math.cos(a);
            p[i * 2 + 1] = r * (float) Math.sin(a);
        }
        pen.stroke(p, 7, width, rgb, alpha, null, true);
    }

    /** The hyperspace jump's charge: a hexagon whose six sides fill one after another, inside a faint whole one. */
    private static void charge(HudPen pen, Data d, float r) {
        float c = clamp(d.charge, 0.0f, 1.0f), pulse = 0.75f + 0.25f * (float) Math.sin(d.time * (5.0f + 14.0f * c));
        float in = smooth(0.0f, 0.12f, c);
        hexagon(pen, r + 5.0f, 0.7f, VIOLET, 0.6f * in);
        for (int i = 0; i < 6; i++) {
            float fill = clamp(c * 6.0f - i, 0.0f, 1.0f);
            if (fill <= 0.0f) break;
            double a = Math.toRadians(i * 60.0 - 90.0), b = Math.toRadians(i * 60.0 - 30.0);
            float x0 = r * (float) Math.cos(a), y0 = r * (float) Math.sin(a), x1 = r * (float) Math.cos(b), y1 = r * (float) Math.sin(b);
            // A gap at every corner keeps the sides apart as cells.
            float from = 0.05f, to = from + 0.90f * fill;
            pen.line(x0 + (x1 - x0) * from, y0 + (y1 - y0) * from, x0 + (x1 - x0) * to, y0 + (y1 - y0) * to, 2.4f, 0x9FD8FF, in * pulse);
        }
        pen.text(c >= 0.995f ? "JUMP" : "CHARGE " + (int) (c * 100.0f) + "%", 0.0f, -r - 18.0f, 6.0f, HudPen.CENTER, 0xCFEBFF,
                in * (0.6f + 0.4f * pulse), 0.8f);
    }

    /** The sonic boom's hexagons and banner and the jump's banner, opening out as they fade. */
    private static void boom(HudPen pen, Data d, float x, float y) {
        if (d.boom >= 0.0f && d.boom < BOOM_S) {
            float t = d.boom / BOOM_S, out = 1.0f - (1.0f - t) * (1.0f - t) * (1.0f - t), a = (1.0f - t) * (1.0f - t);
            hexagon(pen, 14.0f + 250.0f * out, 2.2f, WHITE, a * 0.8f);
            hexagon(pen, 10.0f + 205.0f * out, 1.0f, d.accent, a * 0.7f);
            banner(pen, "MACH 1", "SOUND BARRIER", x, y, t, out);
        }
        if (d.hyper >= 0.0f && d.hyper < HYPER_S) {
            float t = d.hyper / HYPER_S, out = 1.0f - (1.0f - t) * (1.0f - t) * (1.0f - t);
            banner(pen, "HYPERSPACE", "MACH " + grouped(d.jumpMach), x, y, t, out);
        }
    }

    private static void banner(HudPen pen, String big, String small, float x, float y, float t, float out) {
        float a = Math.min(1.0f, t / 0.06f) * (1.0f - smooth(0.55f, 1.0f, t));
        pen.text(big, x, y - 8.0f, 16.0f, HudPen.CENTER, WHITE, a, 2.0f + 9.0f * out);
        pen.text(small, x, y + 14.0f, 6.0f, HudPen.CENTER, 0xBFE6FF, a * 0.9f, 1.0f + 3.0f * out);
    }

    // ---------------------------------------------------------------- numbers

    /** Puts (x, y, z) from the camera, a direction with w 0 or a point with w 1, into AT in GUI pixels; false behind it. */
    private static boolean toScreen(Data d, float x, float y, float z, float w) {
        d.view.transform(V.set(x, y, z, w));
        if (!(V.w > 0.02f)) return false;
        float dx = 0.5f * V.x / V.w * d.sw, dy = -0.5f * V.y / V.w * d.sh, bend = Math.min(d.bend, 0.67f);
        if (bend > 0.001f) {
            // The inverse of fisheye() in FlightGl's screen pass, which looks up where a shown point came from.
            double rim = 0.5 * Math.hypot(d.sw, d.sh), power = bend * 0.85 * (Math.PI * 0.5), r = Math.hypot(dx, dy) / rim;
            if (r > 1e-5) {
                float s = (float) (Math.atan(r * Math.tan(power)) / power / r);
                dx *= s;
                dy *= s;
            }
        }
        AT[0] = d.sw * 0.5f + dx;
        AT[1] = d.sh * 0.5f + dy;
        return true;
    }

    /** A direction by the game's yaw, an elevation and a turn to the right of it, all in radians. */
    private static boolean toScreen(Data d, double yaw, double elevation, double right) {
        double c = Math.cos(elevation), y = yaw + right;
        return toScreen(d, (float) (-Math.sin(y) * c), (float) Math.sin(elevation), (float) (Math.cos(y) * c), 0.0f);
    }

    private static float clamp(float v, float low, float high) { return Math.max(low, Math.min(high, v)); }
    static float smooth(float a, float b, float x) {
        float t = clamp((x - a) / (b - a), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }
    private static float ease(float x) {
        float t = 1.0f - clamp(x, 0.0f, 1.0f);
        return 1.0f - t * t * t;
    }

    /** A whole number with thousands commas; numbers a long cannot hold read as its largest. */
    static String grouped(double v) {
        long n = Math.round(v);
        StringBuilder s = new StringBuilder(Long.toString(n));
        int stop = n < 0 ? 1 : 0;
        for (int i = s.length() - 3; i > stop; i -= 3) s.insert(i, ',');
        return s.toString();
    }

    /** A short number: 750, 1.5K, 20K, 3M. */
    static String compact(double v) {
        String unit = "";
        if (v >= 999_999_999.5) { v /= 1e9; unit = "B"; }
        else if (v >= 999_999.5) { v /= 1e6; unit = "M"; }
        else if (v >= 999.5) { v /= 1e3; unit = "K"; }
        long tenths = Math.round(v * 10.0);
        return (tenths % 10 == 0 || v >= 100.0 ? Long.toString(Math.round(v)) : tenths / 10 + "." + tenths % 10) + unit;
    }

    /** Mach with two decimals below 10, one below 100, then whole. */
    static String mach(double m) {
        if (m >= 99.95) return grouped(m);
        long n = Math.round(m * (m >= 9.995 ? 10.0 : 100.0));
        if (m >= 9.995) return n / 10 + "." + n % 10;
        return n / 100 + "." + (n % 100 < 10 ? "0" : "") + n % 100;
    }

    private static String times(double v) { return "X" + (v >= 99.95 ? compact(v) : mach(v)); }

    private static String degrees(int deg) { return (deg < 10 ? "00" : deg < 100 ? "0" : "") + deg; }
}
