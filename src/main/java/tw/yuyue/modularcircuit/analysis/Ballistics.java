package tw.yuyue.modularcircuit.analysis;

import java.util.ArrayList;
import java.util.List;

/**
 * Projectile model following the vanilla tick order: move, then drag, then gravity.
 * Pure math so it can be tested without a world. Collision is supplied by the caller.
 */
public final class Ballistics {
    private Ballistics() {}

    public record Kind(double speed, double gravity, double airDrag, double waterDrag, double pitchOffset) {}
    public static final Kind ARROW = new Kind(3.0, .05, .99, .6, 0);
    public static final Kind CROSSBOW = new Kind(3.15, .05, .99, .6, 0);
    public static final Kind TRIDENT = new Kind(2.5, .05, .99, .99, 0);
    public static final Kind THROWN = new Kind(1.5, .03, .99, .8, 0);
    public static final Kind POTION = new Kind(.5, .05, .99, .8, -20);
    public static final Kind EXPERIENCE = new Kind(.7, .07, .99, .8, -20);

    /** Returns the hit point, or null to keep flying. inWater marks the segment start. */
    public interface World {
        double[] hit(double x0, double y0, double z0, double x1, double y1, double z1);
        boolean water(double x, double y, double z);
    }

    public record Path(List<double[]> points, double[] hit) {}

    /** Bow pull from use ticks, as BowItem.getPullProgress. */
    public static double pull(int useTicks) {
        double f = useTicks / 20.0;
        f = (f * f + f * 2) / 3;
        return Math.min(1, f);
    }

    /** Launch vector from yaw and pitch in degrees, as ProjectileEntity.setVelocity without divergence. */
    public static double[] launch(double yaw, double pitch, double speed) {
        double p = Math.toRadians(pitch), y = Math.toRadians(yaw);
        double x = -Math.sin(y) * Math.cos(p), up = -Math.sin(p), z = Math.cos(y) * Math.cos(p);
        double len = Math.sqrt(x * x + up * up + z * z);
        return new double[]{x / len * speed, up / len * speed, z / len * speed};
    }

    public static Path simulate(double[] start, double[] velocity, Kind kind, World world, int steps) {
        var points = new ArrayList<double[]>();
        double x = start[0], y = start[1], z = start[2];
        double vx = velocity[0], vy = velocity[1], vz = velocity[2];
        points.add(new double[]{x, y, z});
        for (int i = 0; i < steps; i++) {
            double nx = x + vx, ny = y + vy, nz = z + vz;
            double[] hit = world.hit(x, y, z, nx, ny, nz);
            if (hit != null) {
                points.add(hit);
                return new Path(points, hit);
            }
            boolean water = world.water(x, y, z);
            x = nx; y = ny; z = nz;
            points.add(new double[]{x, y, z});
            double drag = water ? kind.waterDrag : kind.airDrag;
            vx *= drag; vy *= drag; vz *= drag;
            vy -= kind.gravity;
            if (y < -128) break;
        }
        return new Path(points, null);
    }
}
