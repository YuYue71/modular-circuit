package tw.yuyue.origo.calculator;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import tw.yuyue.origo.calculator.PearlCannon.Vec;
import tw.yuyue.origo.calculator.PearlFtl.Cannon;

/**
 * Pearl cannon physics and TNT search of the pearl cannon calculator, written from the game's own code (Minecraft
 * 1.20.4: Explosion.collectBlocksAndDamageEntities, TntEntity.explode, ThrownEntity.tick, ProjectileUtil.getCollision
 * and EnderPearlEntity.onCollision). What it offers follows Pearl Calculator RS (PCRS, https://pcrs.lolicon.best/):
 * standard cannons (red and blue TNT, aimed on the plane) and vector cannons (a third, vertical TNT, aimed in 3D), a
 * tick range and a largest distance for the results, the Y-plane intercept, and for a trace the closest approach and
 * the face the pearl enters the target block by. No PCRS code is used (its source is not published), only what its
 * pages and files show.
 *
 * The game as modelled here:
 * - a TNT explodes 0.98 x 0.0625 above its feet (getBodyY(0.0625)) with power 4, so it reaches 8 blocks. It pushes a
 *   pearl whose feet are within reach along the line from the explosion to the pearl's eyes (0.85 x 0.25 above its
 *   feet), by 1 - distance / 8, both square roots in double as the game takes them. Exposure is taken as full:
 *   blocks between a TNT and the pearl are not modelled.
 * - every TNT of one group explodes in the same tick at the same spot, so a group pushes its count times one push.
 * - each tick the pearl moves p += v, then v = v x 0.99F and v.y -= 0.03F, the float constants widened to double as
 *   the game does.
 * - when the move of a tick would cross a block, the pearl hits it and the player lands where the pearl stood before
 *   that move (the teleport uses the pearl's position, which the move has not changed yet). So the position after t
 *   ticks is the landing when the pearl hits something in tick t + 1, and with the Y-plane intercept the landing is
 *   the last position above the plane on the way down.
 * Frame: the TNT corners are relative to the pearl's x and z with an absolute y, as PearlCalculatorCore and PCRS keep
 * them. The pushes depend only on differences, so the cannon Y shift moves only where the pearl starts.
 *
 * Risk: searches run on the client thread. Each tick tries every count in the box that can land within the largest
 * distance (wide when one TNT moves the landing less than a block, as in a long shot at an early tick) through a
 * closed form, and only candidates that land close enough (or, with the intercept, each distinct one once) are flown
 * tick by tick. Results are capped at MAX_RESULTS and the candidates tried at MAX_TRIES. Pure math, no game classes.
 * Depends on: PearlCannon.Vec, PearlFtl (cannon, directions, corner choice).
 */
final class PearlSolver {
    private PearlSolver() {}

    /** Drag and gravity of a thrown entity in air: the game's float constants, widened to double. */
    static final double DRAG = 0.99F, GRAVITY = 0.03F;
    /** Explosion height above the TNT's feet, the pearl's eye height, and the reach of a power 4 explosion. */
    static final double EXPLOSION_Y = 0.98F * 0.0625, EYE = 0.85F * 0.25F, REACH = 4.0F * 2.0F;
    /** Most results one search keeps, so a loose distance cannot fill memory. */
    static final int MAX_RESULTS = 20000;
    /**
     * Most candidates one search tries. A thin box (pushes nearly in one line) holds many counts that miss, so this
     * bounds the time where MAX_RESULTS would not.
     */
    static final long MAX_TRIES = 4_000_000;
    private static final Vec ZERO = new Vec(0, 0, 0);

    /** The pearl at one tick of a trace: tick 0 is right after the explosions; motion is the next move. */
    record State(int tick, Vec position, Vec motion) {}

    /**
     * What a search looks for: the target (y is NaN when none was given), the Y-plane intercept, the tick range and
     * the largest distance. A vector cannon and the intercept need a y; the caller checks that.
     */
    record Query(double x, double y, double z, boolean intercept, int tickMin, int tickMax, double maxDistance) {
        boolean hasY() { return !Double.isNaN(y); }
    }

    /** One TNT choice that lands close enough: the landing tick, the counts, the distance and the pearl there. */
    record Result(int tick, int red, int blue, int vertical, double distance, Vec position, Vec motion) {
        int total() { return red + blue + vertical; }
    }

    /** A search: the firing side and its yaw, the results in search order, and whether a cap cut it short. */
    record Search(int direction, double angle, List<Result> results, boolean capped) {}

    // ---- the game's physics -----------------------------------------------------------------------------------

    /** The push one TNT (its feet at tnt) gives a pearl (its feet at pearl), as the explosion code with full exposure. */
    static Vec push(Vec pearl, Vec tnt) {
        double cx = tnt.x(), cy = tnt.y() + EXPLOSION_Y, cz = tnt.z();
        double dx = pearl.x() - cx, dy = pearl.y() - cy, dz = pearl.z() - cz;
        double reach = Math.sqrt(dx * dx + dy * dy + dz * dz) / REACH;
        if (reach > 1) return ZERO;
        double ey = pearl.y() + EYE - cy;
        double length = Math.sqrt(dx * dx + ey * ey + dz * dz);
        if (length == 0) return ZERO;
        double strength = 1.0 - reach;
        // The game normalizes first and scales after; the same order keeps the same rounding.
        return new Vec(dx / length * strength, ey / length * strength, dz / length * strength);
    }

    /** The pearl's motion after one tick of flight: drag, then gravity. */
    static Vec drag(Vec v) {
        Vec d = v.times(DRAG);
        return new Vec(d.x(), d.y() - GRAVITY, d.z());
    }

    /** Where the pearl starts: the cannon's start with the cannon Y shift applied. */
    static Vec start(Cannon c) {
        Vec s = c.start();
        return new Vec(s.x(), s.y() + c.shift(), s.z());
    }

    /**
     * The pushes of one TNT of each group for a firing side: {red, blue, vertical}. The pearl is taken in the
     * corners' frame, at its offset and own height; vertical is zero for a standard cannon.
     */
    static Vec[] pushes(Cannon c, int direction) {
        Vec at = c.offsetInside() ? new Vec(c.offsetX, c.pearl.y(), c.offsetZ) : new Vec(0, c.pearl.y(), 0);
        int[] corners = PearlFtl.corners(c, direction);
        return new Vec[] {push(at, c.corner(corners[0])), push(at, c.corner(corners[1])), c.vector ? push(at, c.vertical) : ZERO};
    }

    /** The launch motion for the given counts: the cannon's own motion plus each group's pushes. */
    static Vec launch(Cannon c, Vec[] p, int red, int blue, int vertical) {
        return c.motion.add(p[0].times(red)).add(p[1].times(blue)).add(p[2].times(vertical));
    }

    /** The pearl from tick 0 to the given tick, moved tick by tick as the game moves it. */
    static List<State> fly(Vec start, Vec motion, int ticks) {
        var out = new ArrayList<State>(ticks + 1);
        Vec p = start, v = motion;
        out.add(new State(0, p, v));
        for (int t = 1; t <= ticks; t++) {
            p = p.add(v);
            v = drag(v);
            out.add(new State(t, p, v));
        }
        return out;
    }

    /** The state after the given ticks without keeping the path. */
    static State at(Vec start, Vec motion, int ticks) {
        Vec p = start, v = motion;
        for (int t = 0; t < ticks; t++) {
            p = p.add(v);
            v = drag(v);
        }
        return new State(ticks, p, v);
    }

    /** A trace of the cannon fired to a side with the given counts. */
    static List<State> trace(Cannon c, int red, int blue, int vertical, int direction, int ticks) {
        return fly(start(c), launch(c, pushes(c, direction), red, blue, vertical), ticks);
    }

    /**
     * The landing on the plane at y: the last state above it before the pearl moves below it on the way down,
     * flying at most maxTicks ticks; null when it never comes down through the plane in that time.
     */
    static State intercept(Vec start, Vec motion, double y, int maxTicks) {
        Vec p = start, v = motion;
        for (int t = 0; t <= maxTicks; t++) {
            Vec next = p.add(v);
            if (v.y() < 0 && p.y() >= y && next.y() < y) return new State(t, p, v);
            p = next;
            v = drag(v);
        }
        return null;
    }

    // ---- search -----------------------------------------------------------------------------------------------

    /**
     * Sums of the closed form: after t ticks from a start with motion v0 the pearl is at
     * start + span[t] v0 + (0, fall[t], 0). Built with the same factors as the flight, for the screening only.
     */
    private record Table(double[] span, double[] fall) {}

    private static Table table(int ticks) {
        double[] span = new double[ticks + 1], fall = new double[ticks + 1];
        double e = 1, w = 0;
        for (int t = 0; t < ticks; t++) {
            span[t + 1] = span[t] + e;
            fall[t + 1] = fall[t] + w;
            e *= DRAG;
            w = w * DRAG - GRAVITY;
        }
        return new Table(span, fall);
    }

    private static double flat(Vec a, double x, double z) { double dx = a.x() - x, dz = a.z() - z; return Math.sqrt(dx * dx + dz * dz); }

    private static double full(Vec a, double x, double y, double z) {
        double dx = a.x() - x, dy = a.y() - y, dz = a.z() - z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Clip before spending search budget. A non-positive maximum means unlimited. */
    private record Range(int low, int center, int high) {
        static Range around(int count, int margin, int limit) {
            int lo = Math.max(0, count - margin);
            int hi = Math.min(limit > 0 ? limit : Integer.MAX_VALUE, count + margin);
            return new Range(lo, Math.max(lo, Math.min(hi, count)), hi);
        }

        int first(int radius) { return Math.max(low, center - radius); }
        int last(int radius) { return Math.min(high, center + radius); }
        int extent() { return Math.max(center - low, high - center); }
    }

    /** One tick's feasible counts, expanded together so late ticks also get a first pass. */
    private record Window(int tick, Range red, Range blue, Range vertical) {
        int extent() { return Math.max(red.extent(), Math.max(blue.extent(), vertical.extent())); }
    }

    /**
     * Every TNT choice that lands within the largest distance of the target, at a landing tick in the range and
     * within the cannon's limits. For each tick the counts are solved in real numbers (x and z for a standard
     * cannon, x, y and z for a vector one) and every whole count around them tried that the moves at that tick can
     * bring within the distance (the rows of the inverse of the moves bound each count). With the intercept the box
     * is the same estimate, taken at the tick, so a landing far from it in time can be missed. The distance is on the
     * plane for a standard cannon and with the intercept, in 3D for a vector cannon. Null when the target is
     * straight above or below the pearl, or the groups cannot reach it at all (pushes in one line).
     */
    static Search search(Cannon c, Query q) {
        Vec start = start(c);
        if (q.x() == start.x() && q.z() == start.z()) return null;
        double angle = PearlFtl.angle(start.x(), start.z(), q.x(), q.z());
        int direction = PearlFtl.direction(angle);
        Vec[] p = pushes(c, direction);
        Vec r = p[0], b = p[1], u = p[2];
        boolean vector = c.vector;
        double ty = q.hasY() ? q.y() : start.y();
        double det = vector ? r.x() * (b.y() * u.z() - b.z() * u.y()) - b.x() * (r.y() * u.z() - r.z() * u.y()) + u.x() * (r.y() * b.z() - r.z() * b.y())
                : r.x() * b.z() - r.z() * b.x();
        if (!(Math.abs(det) > 1e-12)) return null;
        int last = q.tickMax() + (q.intercept() ? 1 : 0);
        Table tb = table(last);
        // How far each count may stray from the real solution per block of distance at one unit of span: the length
        // of its row of the inverse of the moves (the cross product of the other two pushes over the determinant).
        double reachR, reachB, reachU = 0;
        if (vector) {
            reachR = cross(b, u) / Math.abs(det);
            reachB = cross(u, r) / Math.abs(det);
            reachU = cross(r, b) / Math.abs(det);
        } else {
            reachR = Math.hypot(b.x(), b.z()) / Math.abs(det);
            reachB = Math.hypot(r.x(), r.z()) / Math.abs(det);
        }
        var out = new ArrayList<Result>();
        Set<Long> tried = new HashSet<>();
        var windows = new ArrayList<Window>();
        int extent = 0;
        long tries = 0;
        for (int t = Math.max(1, q.intercept() ? 1 : q.tickMin()); t <= last; t++) {
            double s = tb.span()[t];
            // What the groups must add per unit of span to bring the pearl to the target at tick t.
            double wx = (q.x() - start.x()) / s - c.motion.x();
            double wy = (ty - start.y() - tb.fall()[t]) / s - c.motion.y();
            double wz = (q.z() - start.z()) / s - c.motion.z();
            double nr, nb, nu = 0;
            if (vector) {
                nr = (wx * (b.y() * u.z() - b.z() * u.y()) - b.x() * (wy * u.z() - wz * u.y()) + u.x() * (wy * b.z() - wz * b.y())) / det;
                nb = (r.x() * (wy * u.z() - wz * u.y()) - wx * (r.y() * u.z() - r.z() * u.y()) + u.x() * (r.y() * wz - r.z() * wy)) / det;
                nu = (r.x() * (b.y() * wz - b.z() * wy) - b.x() * (r.y() * wz - r.z() * wy) + wx * (r.y() * b.z() - r.z() * b.y())) / det;
            } else {
                nr = (wx * b.z() - wz * b.x()) / det;
                nb = (r.x() * wz - r.z() * wx) / det;
            }
            // Counts past a million mean the groups cannot reach the target in this many ticks.
            if (!(Math.abs(nr) < 1e6 && Math.abs(nb) < 1e6 && Math.abs(nu) < 1e6)) continue;
            int r0 = (int) Math.rint(nr), b0 = (int) Math.rint(nb), u0 = (int) Math.rint(nu);
            // One more than the bound covers the rounding of the real solution.
            int ar = box(q.maxDistance() * reachR / s), ab = box(q.maxDistance() * reachB / s), au = vector ? box(q.maxDistance() * reachU / s) : 0;
            Range red = Range.around(r0, ar, c.maxTnt), blue = Range.around(b0, ab, c.maxTnt);
            Range vertical = Range.around(u0, au, c.maxVertical);
            if (red.low > red.high || blue.low > blue.high || vertical.low > vertical.high) continue;
            var window = new Window(t, red, blue, vertical);
            windows.add(window);
            extent = Math.max(extent, window.extent());
        }
        // Grow from the closest legal counts. Skip the previous box, including its entire inner vertical run.
        for (int prev = -1, radius = 0; prev < extent; prev = radius, radius = Math.max(1, radius * 2)) {
            for (Window w : windows) {
                if (prev >= w.extent()) continue;
                Range red = w.red, blue = w.blue, vertical = w.vertical;
                for (int cr = red.first(radius); cr <= red.last(radius); cr++) {
                    for (int cb = blue.first(radius); cb <= blue.last(radius); cb++) {
                        boolean inside = Math.abs(cr - red.center) <= prev && Math.abs(cb - blue.center) <= prev;
                        for (int cu = vertical.first(radius); cu <= vertical.last(radius); cu++) {
                            if (inside && cu == vertical.first(prev)) {
                                cu = vertical.last(prev);
                                continue;
                            }
                            if (tries++ >= MAX_TRIES || out.size() >= MAX_RESULTS)
                                return new Search(direction, angle, out, true);
                            Vec m = launch(c, p, cr, cb, cu);
                            Result hit = q.intercept() ? landOnPlane(start, m, q, cr, cb, cu, tried)
                                    : landAt(start, m, q, vector, tb, w.tick, cr, cb, cu);
                            if (hit != null) out.add(hit);
                        }
                    }
                }
            }
        }
        return new Search(direction, angle, out, false);
    }

    /** Half the width of a count's box: the bound plus one, kept under a million (counts beyond never pay off). */
    private static int box(double bound) { return (int) Math.min(1_000_000, Math.ceil(bound) + 1); }

    private static double cross(Vec a, Vec b) {
        double x = a.y() * b.z() - a.z() * b.y(), y = a.z() * b.x() - a.x() * b.z(), z = a.x() * b.y() - a.y() * b.x();
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** A candidate judged at tick t: screened by the closed form, then flown tick by tick when close enough. */
    private static Result landAt(Vec start, Vec m, Query q, boolean vector, Table tb, int t, int cr, int cb, int cu) {
        double s = tb.span()[t];
        Vec guess = new Vec(start.x() + s * m.x(), start.y() + s * m.y() + tb.fall()[t], start.z() + s * m.z());
        double d = vector ? full(guess, q.x(), q.y(), q.z()) : flat(guess, q.x(), q.z());
        // The closed form differs from the flight by rounding only; the margin keeps edge cases for the exact check.
        if (d > q.maxDistance() + 1e-6) return null;
        State end = at(start, m, t);
        double exact = vector ? full(end.position(), q.x(), q.y(), q.z()) : flat(end.position(), q.x(), q.z());
        return exact <= q.maxDistance() ? new Result(t, cr, cb, cu, exact, end.position(), end.motion()) : null;
    }

    /** A candidate with the intercept: each distinct count flown once to where it comes down through the plane. */
    private static Result landOnPlane(Vec start, Vec m, Query q, int cr, int cb, int cu, Set<Long> tried) {
        // Counts stay under two million (a solution under a million, checked by the caller, and a box at most a
        // million wide), so 21 bits each make a unique key.
        long key = ((long) cr << 42) | ((long) cb << 21) | cu;
        if (!tried.add(key)) return null;
        State land = intercept(start, m, q.y(), q.tickMax());
        if (land == null || land.tick() < q.tickMin()) return null;
        double d = flat(land.position(), q.x(), q.z());
        return d <= q.maxDistance() ? new Result(land.tick(), cr, cb, cu, d, land.position(), land.motion()) : null;
    }

    // ---- reading a trace --------------------------------------------------------------------------------------

    /** Closest approach: the tick whose move passes nearest, the nearest point on it, and its distance. */
    record Approach(int tick, Vec point, double distance) {}

    /**
     * The closest the path comes to the target, along its straight moves between ticks (a fast pearl jumps many
     * blocks a tick, so the ticks alone would miss it). On the plane when flat, else in 3D.
     */
    static Approach closest(List<State> path, Vec target, boolean flat) {
        Approach best = null;
        for (int k = 0; k < path.size(); k++) {
            Vec a = path.get(k).position();
            Vec d = k + 1 < path.size() ? path.get(k + 1).position().minus(a) : ZERO;
            Vec to = target.minus(a);
            double dd = flat ? d.x() * d.x() + d.z() * d.z() : d.x() * d.x() + d.y() * d.y() + d.z() * d.z();
            double dot = flat ? to.x() * d.x() + to.z() * d.z() : to.x() * d.x() + to.y() * d.y() + to.z() * d.z();
            double s = dd == 0 ? 0 : Math.max(0, Math.min(1, dot / dd));
            Vec point = a.add(d.times(s));
            double dist = flat ? Math.sqrt(point.flat2(target)) : point.distance(target);
            if (best == null || dist < best.distance()) best = new Approach(k, point, dist);
        }
        return best;
    }

    /** Where the path first enters a block: the move's tick, the point on the face, the face, the descent angle. */
    record Entry(int tick, Vec point, String face, double descent) {}

    /**
     * The first move that enters the block cell at (bx, by, bz) from outside it, and the face it crosses: "top",
     * "bottom", "north", "south", "east" or "west". The descent is the angle below the horizon of that move, in
     * degrees (negative when rising). Null when no move enters the cell.
     */
    static Entry enter(List<State> path, int bx, int by, int bz) {
        for (int k = 0; k + 1 < path.size(); k++) {
            Vec a = path.get(k).position(), d = path.get(k + 1).position().minus(a);
            double near = 0, far = 1;
            int axis = -1;
            double[] from = {a.x(), a.y(), a.z()}, step = {d.x(), d.y(), d.z()}, low = {bx, by, bz};
            boolean miss = false;
            for (int i = 0; i < 3 && !miss; i++) {
                if (step[i] == 0) {
                    miss = from[i] < low[i] || from[i] > low[i] + 1;
                    continue;
                }
                double t1 = (low[i] - from[i]) / step[i], t2 = (low[i] + 1 - from[i]) / step[i];
                double in = Math.min(t1, t2), out = Math.max(t1, t2);
                if (in > near) { near = in; axis = i; }
                far = Math.min(far, out);
                miss = near > far;
            }
            // axis < 0: the move starts inside the cell, so it does not enter it here.
            if (miss || axis < 0) continue;
            String face = switch (axis) {
                case 0 -> d.x() > 0 ? "west" : "east";
                case 1 -> d.y() > 0 ? "bottom" : "top";
                default -> d.z() > 0 ? "north" : "south";
            };
            Vec v = path.get(k).motion();
            double descent = Math.toDegrees(Math.atan2(-v.y(), Math.hypot(v.x(), v.z())));
            return new Entry(k, a.add(d.times(near)), face, descent);
        }
        return null;
    }

    /** The highest point of the path: its state. */
    static State peak(List<State> path) {
        State best = path.get(0);
        for (State s : path) if (s.position().y() > best.position().y()) best = s;
        return best;
    }
}
