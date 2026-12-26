package tw.yuyue.modularcircuit.visual;

import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/** Minimal public drawing entry for features outside the visual package. */
public final class Draw {
    private Draw() {}

    public static void outlines(WorldRenderContext ctx, List<Box> boxes, int rgb, boolean xray, String layer) {
        if (boxes.isEmpty()) return;
        try (var p = new Painter(ctx, xray, 95, 0)) {
            p.layer = layer;
            for (var box : boxes) p.outline(box, rgb);
        }
    }

    public static void label(WorldRenderContext ctx, Vec3d at, String text, int rgb) {
        try (var p = new Painter(ctx, true, 95, 47)) { p.entityLabel(at, 0, text, rgb); }
    }

    /** Three great circles of a sphere, such as the reach of a distance-limited entity selector (2.0). */
    public static void sphere(WorldRenderContext ctx, Vec3d center, double radius, int rgb, boolean xray, String layer) {
        if (!(radius > 0)) return;
        int steps = 48;
        try (var p = new Painter(ctx, xray, 95, 0)) {
            p.layer = layer;
            for (int plane = 0; plane < 3; plane++) {
                Vec3d previous = null;
                for (int i = 0; i <= steps; i++) {
                    double a = i * 2 * Math.PI / steps, c = Math.cos(a) * radius, s = Math.sin(a) * radius;
                    var v = center.add(plane == 0 ? new Vec3d(c, s, 0) : plane == 1 ? new Vec3d(c, 0, s) : new Vec3d(0, c, s));
                    if (previous != null) p.line(previous, v, rgb);
                    previous = v;
                }
            }
        }
    }
}
