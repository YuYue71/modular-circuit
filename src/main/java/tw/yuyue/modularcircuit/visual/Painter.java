package tw.yuyue.modularcircuit.visual;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.render.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import java.util.ArrayList;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/** Render-thread only. LAST no longer has world consumers, so flush our own batches before returning. */
final class Painter implements AutoCloseable {
    private static final VertexConsumerProvider.Immediate TEXT =
        VertexConsumerProvider.immediate(new BufferBuilder(32768));
    private static final BufferBuilder SHAPES = new BufferBuilder(32768);
    private static final Direction[] SIDES = Direction.values();
    private static final float HALF_PI = (float) (Math.PI / 2);
    private final TextRenderer font = MinecraftClient.getInstance().textRenderer;
    private final Camera camera;
    private final Matrix4f view;
    private final boolean xray;
    private record Label(Matrix4f matrix, float x, float y, String text, int color) {}
    private final ArrayList<Label> labels = new ArrayList<>();
    private int alpha;
    private final int backgroundAlpha;
    private final ShaderProgram shader = RenderSystem.getShader();
    private final boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
    private final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
    private boolean shapes;
    String layer = "";

    Painter(WorldRenderContext context, boolean xray, int opacity, int background) {
        camera = context.camera();
        view = context.matrixStack().peek().getPositionMatrix();
        this.xray = xray;
        alpha = 255 * opacity / 100;
        backgroundAlpha = 255 * background / 100;
    }

    private Matrix4f center(BlockPos pos, double height) {
        Vec3d eye = camera.getPos();
        return new Matrix4f(view).translate((float) (pos.getX() + .5 - eye.x),
            (float) (pos.getY() + height - eye.y), (float) (pos.getZ() + .5 - eye.z));
    }

    private Matrix4f plane(BlockPos pos, Direction side, float distance) {
        return plane(center(pos, .5), side, distance);
    }

    private Matrix4f plane(Matrix4f m, Direction side, float distance) {
        switch (side) {
            case UP -> m.rotateX(-HALF_PI);
            case DOWN -> m.rotateX(HALF_PI);
            default -> m.rotateY((float) Math.toRadians(-side.asRotation()));
        }
        return m.translate(0, 0, distance);
    }

    void face(BlockPos pos, Direction side, String text, int rgb) {
        float scale = Math.min(.044f, .82f / Math.max(1, font.getWidth(text)));
        write(plane(pos, side, .508f), scale, text, rgb);
    }

    void label(BlockPos pos, double height, int line, String text, int rgb) {
        label(pos, height, line, text, rgb, false);
    }

    void label(BlockPos pos, double height, int line, String text, int rgb, boolean focused) {
        // In this renderer the camera looks along local +Z. Turn the text face toward the eye.
        Matrix4f m = center(pos, height);
        if (focused) {
            // Move the whole label toward the eye together with its scale to preserve screen size.
            double distance = camera.getPos().distanceTo(Vec3d.ofCenter(pos));
            float factor = (float) (1 - Math.min(.45, .85 / Math.max(1, distance)));
            m.scaleLocal(factor, factor, factor);
        }
        m.rotate(camera.getRotation()).rotateY(2 * HALF_PI)
                .translate(0, line * .194f, 0);
        if (VisualDisplay.full()) write(m, .016f, text, rgb);
        else VisualDisplay.collect(pos,m,.016f,text,rgb,alpha,backgroundAlpha,xray,layer);
    }

    void entityLabel(Vec3d anchor, int row, String text, int rgb) {
        var eye=camera.getPos();
        var m=new Matrix4f(view).translate((float)(anchor.x-eye.x),(float)(anchor.y-eye.y),(float)(anchor.z-eye.z))
                .rotate(camera.getRotation()).rotateY(2*HALF_PI).translate(0,row*.215f,0);
        // Entity labels stay on their interpolated anchors, independent of block HUD placement.
        write(m,.018f,text,rgb);
    }

    private void write(Matrix4f m, float scale, String text, int rgb) {
        write(m,scale,text,rgb,alpha,backgroundAlpha);
    }

    void write(Matrix4f m,float scale,String text,int rgb,int opacity,int backgroundAlpha) {
        m.scale(scale, -scale, -scale);
        float x = -font.getWidth(text) / 2f, y = -font.fontHeight / 2f;
        // Vanilla submits the backdrop after glyphs, which darkens them without depth testing.
        if (backgroundAlpha > 0) {
            float l = x - 1, r = 1 - x, t = y - 1, b = 1 - y;
            coloredQuad(m, l, t, l, b, r, b, r, t, backgroundAlpha << 24);
        }
        labels.add(new Label(m, x, y, text, (opacity<<24)|(rgb&0xffffff)));
    }

    void shape(BlockPos pos,Direction direction,int rgb,int opacity) {
        alpha=opacity;
        if (direction==null) box(pos,rgb);
        else arrow(pos,direction,rgb);
    }

    void entityBox(Box bounds, int rgb) {
        var center = bounds.getCenter().subtract(camera.getPos());
        float x = (float) bounds.getLengthX() / 2, y = (float) bounds.getLengthY() / 2,
                z = (float) bounds.getLengthZ() / 2;
        for (Direction side : SIDES) {
            var axis = side.getAxis();
            var m = new Matrix4f(view).translate((float) center.x, (float) center.y, (float) center.z);
            plane(m, side, axis == Direction.Axis.X ? x : axis == Direction.Axis.Y ? y : z);
            border(m, axis == Direction.Axis.X ? z : x, axis == Direction.Axis.Y ? z : y, .015f, rgb);
        }
    }

    private void border(Matrix4f m, float w, float h, float thickness, int rgb) {
        for (int i = 0; i < 4; i++) {
            quad(m, -w, h, -w, h-thickness, w-thickness, h-thickness, w-thickness, h, rgb);
            m.rotateZ(HALF_PI);
            float swap = h;
            h = w;
            w = swap;
        }
    }

    void box(BlockPos pos, int rgb) {
        // Range is applied to the source block. A preview can extend beyond it.
        if (xray && !VisualDisplay.allowXray(pos)) {
            VisualDisplay.depthShape(pos,null,rgb,alpha);
            return;
        }
        for (Direction side : SIDES) {
            border(plane(pos, side, .503f), .503f, .503f, .025f, rgb);
        }
    }

    // Put an inward arrow on each parallel surface so a solid receiving block cannot hide its source.
    void arrow(BlockPos target, Direction towardSource, int rgb) {
        if (xray && !VisualDisplay.allowXray(target)) {
            VisualDisplay.depthShape(target,towardSource,rgb,alpha);
            return;
        }
        for (Direction side : SIDES) {
            if (side.getAxis() == towardSource.getAxis()) continue;
            Matrix4f m = plane(target, side, .506f);
            boolean horizontal = side.getAxis().isHorizontal();
            Direction right = horizontal ? side.rotateYCounterclockwise() : Direction.EAST;
            Direction up = horizontal ? Direction.UP : side == Direction.UP ? Direction.NORTH : Direction.SOUTH;
            if (towardSource == up) m.rotateZ(HALF_PI);
            else if (towardSource == up.getOpposite()) m.rotateZ(-HALF_PI);
            else if (towardSource != right) m.rotateZ(2 * HALF_PI);
            quad(m, .28f, -.026f, .7f, -.026f, .7f, .026f, .28f, .026f, rgb);
            quad(m, .12f, 0, .32f, -.112f, .32f, .112f, .12f, 0, rgb);
        }
    }

    private int color(int rgb) {
        return (alpha << 24) | (rgb & 0xffffff);
    }

    private void quad(Matrix4f m, float x1, float y1, float x2, float y2,
                      float x3, float y3, float x4, float y4, int rgb) {
        coloredQuad(m, x1, y1, x2, y2, x3, y3, x4, y4, color(rgb));
    }

    private void coloredQuad(Matrix4f m, float x1, float y1, float x2, float y2,
                             float x3, float y3, float x4, float y4, int argb) {
        if (!shapes) {
            SHAPES.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
            shapes = true;
        }
        SHAPES.vertex(m, x1, y1, 0).color(argb).next();
        SHAPES.vertex(m, x2, y2, 0).color(argb).next();
        SHAPES.vertex(m, x3, y3, 0).color(argb).next();
        SHAPES.vertex(m, x4, y4, 0).color(argb).next();
    }

    @Override
    public void close() {
        try {
            if (xray) RenderSystem.disableDepthTest();
            else RenderSystem.enableDepthTest();
            if (shapes) {
                RenderSystem.depthMask(false);
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.setShader(GameRenderer::getPositionColorProgram);
                BufferRenderer.drawWithGlobalProgram(SHAPES.end());
                RenderSystem.depthMask(true);
            }
            // A font atlas switch can flush TEXT immediately. Queue glyphs only after all backdrops.
            var layer = xray ? TextRenderer.TextLayerType.SEE_THROUGH : TextRenderer.TextLayerType.NORMAL;
            for (Label label : labels)
                font.draw(label.text, label.x, label.y, label.color, false, label.matrix, TEXT, layer,
                        0, LightmapTextureManager.MAX_LIGHT_COORDINATE);
            TEXT.draw();
        } finally {
            RenderSystem.depthMask(true);
            if (depth) RenderSystem.enableDepthTest();
            else RenderSystem.disableDepthTest();
            if (blend) RenderSystem.enableBlend();
            else RenderSystem.disableBlend();
            RenderSystem.setShader(() -> shader);
        }
    }
}
