package tw.yuyue.modularcircuit.visual;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.math.Vec3d;

/**
 * The drawn start of a predicted projectile path in first person (Predictions.Trajectories). A projectile starts
 * 0.1 below the camera (ProjectileEntity's owner constructor), so the true path begins at the near plane and, seen
 * from the eyes, draws a bar from the bottom edge of the screen into the crosshair. The drawn line starts at the held
 * item instead and eases into the true path over its first LENGTH blocks; points past that are the path itself.
 * Depends on: Vec3d only. Pure geometry, no rendering, any thread.
 */
final class LeadLine {
    private LeadLine() {}

    /** Path length, in blocks, over which the drawn line joins the simulated path. */
    static final double LENGTH = 4;
    /** Longest drawn piece inside the eased part, so the curve stays smooth where a tick covers 3 blocks. */
    private static final double PIECE = .25;

    /**
     * The polyline to draw for the simulated points (one per tick, the first the launch point). lead is the offset
     * from the launch point to where the line should start, or null to draw the points unchanged.
     * Boundary: never changes the simulated points themselves, so the hit marker stays where the path ends.
     */
    static List<Vec3d> drawn(List<double[]> points, Vec3d lead) {
        var out = new ArrayList<Vec3d>(points.size() + 32);
        if (points.isEmpty()) return out;
        Vec3d prev = vec(points.get(0));
        out.add(lead == null ? prev : prev.add(lead));
        double walked = 0;
        for (int i = 1; i < points.size(); i++) {
            Vec3d next = vec(points.get(i));
            double length = next.distanceTo(prev);
            if (lead != null && walked < LENGTH) {
                int pieces = Math.max(1, Math.min(32, (int) Math.ceil(length / PIECE)));
                for (int k = 1; k <= pieces; k++) {
                    double t = (double) k / pieces;
                    out.add(prev.lerp(next, t).add(lead.multiply(weight(walked + length * t))));
                }
            } else out.add(next);
            walked += length;
            prev = next;
        }
        return out;
    }

    /** Share of the lead still applied after walked blocks: 1 at the start, 0 from LENGTH on, smooth at both ends. */
    static double weight(double walked) {
        double x = Math.max(0, Math.min(1, 1 - walked / LENGTH));
        return x * x * (3 - 2 * x);
    }

    private static Vec3d vec(double[] q) { return new Vec3d(q[0], q[1], q[2]); }
}
