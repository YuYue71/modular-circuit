package tw.yuyue.modularcircuit.visual;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

/**
 * One block's or box's outline for features outside this package (the block and entity data editors mark what they
 * show), drawn by Painter through walls with the shared overlay style's opacity, so typed coordinates behind a
 * wall can be found.
 * Depends on: Painter, OverlayStyle. Render thread only.
 */
public final class BlockOutline {
    private BlockOutline() {}

    public static void draw(WorldRenderContext ctx, BlockPos pos, int rgb) { draw(ctx, new Box(pos), rgb); }

    /** Any box, for example the hitbox of the entity the entity data editor shows. */
    public static void draw(WorldRenderContext ctx, Box box, int rgb) {
        try (var p = new Painter(ctx, OverlayStyle.xray(true), OverlayStyle.opacity(90), OverlayStyle.background(0))) {
            p.outline(box.expand(.02), rgb);
        }
    }
}
