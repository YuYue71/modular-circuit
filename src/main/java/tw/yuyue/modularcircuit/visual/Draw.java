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
}
