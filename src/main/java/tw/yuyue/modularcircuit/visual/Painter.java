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
import tw.yuyue.modularcircuit.analysis.Blast;

/** Render-thread only. LAST no longer has world consumers, so flush our own batches before returning. */
final class Painter implements AutoCloseable {
    private static final VertexConsumerProvider.Immediate TEXT =
        VertexConsumerProvider.immediate(new BufferBuilder(32768));
    private static final BufferBuilder SHAPES = new BufferBuilder(32768);
    /** One-pixel GL lines, drawn after SHAPES so they stay on top of translucent fills. */
    private static final BufferBuilder LINES = new BufferBuilder(8192);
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
    private boolean shapes, lines;
    String layer = "";
    private String styleLayer;
    private FrameStyle style;
    /** Spatial seed for the rainbow color of the shape being drawn. */
    private double phase;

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
        else VisualDisplay.collect(pos,m,.016f,text,rgb,dimmed(alpha),dimmed(backgroundAlpha),xray,layer);
    }

    /** Text lying flat and facing up at a point, drawn directly without the overlay-controls range filter. */
    void flat(Vec3d at, String text, int rgb, float width) {
        var eye = camera.getPos();
        var m = new Matrix4f(view).translate((float) (at.x - eye.x), (float) (at.y - eye.y), (float) (at.z - eye.z)).rotateX(-HALF_PI);
        write(m, Math.min(.03f, width / Math.max(1, font.getWidth(text))), text, rgb);
    }

    /** Camera-facing text at a point, drawn directly without the overlay-controls range filter. */
    void tag(Vec3d at, String text, int rgb) {
        var eye = camera.getPos();
        write(new Matrix4f(view).translate((float) (at.x - eye.x), (float) (at.y - eye.y), (float) (at.z - eye.z))
                .rotate(camera.getRotation()).rotateY(2 * HALF_PI), .016f, text, rgb);
    }

    void entityLabel(Vec3d anchor, int row, String text, int rgb) {
        var eye=camera.getPos();
        var m=new Matrix4f(view).translate((float)(anchor.x-eye.x),(float)(anchor.y-eye.y),(float)(anchor.z-eye.z))
                .rotate(camera.getRotation()).rotateY(2*HALF_PI).translate(0,row*.215f,0);
        // Entity labels stay on their interpolated anchors, independent of block HUD placement.
        if(VisualDisplay.placeLabel(m,.018f,text)) write(m,.018f,text,rgb);
    }

    /**
     * An entity's label as a stack of lines kept together: texts[0] sits rise world units above the anchor and
     * each next line above it (LabelStack.rises). The whole stack moves as one when it would cover another
     * label, so no line overlaps another (VisualDisplay.placeStack).
     */
    void entityStack(Vec3d anchor, double rise, String[] texts, float[] scales, int rgb) {
        var eye = camera.getPos();
        double[] rises = LabelStack.rises(scales);
        var matrices = new ArrayList<Matrix4f>();
        for (int i = 0; i < texts.length; i++)
            matrices.add(new Matrix4f(view).translate((float) (anchor.x - eye.x), (float) (anchor.y - eye.y), (float) (anchor.z - eye.z))
                    .rotate(camera.getRotation()).rotateY(2 * HALF_PI).translate(0, (float) (rise + rises[i]), 0));
        if (!VisualDisplay.placeStack(matrices, scales, texts)) return;
        for (int i = 0; i < texts.length; i++) write(matrices.get(i), scales[i], texts[i], rgb);
    }

    private void write(Matrix4f m, float scale, String text, int rgb) {
        write(m,scale,text,rgb,dimmed(alpha),dimmed(backgroundAlpha));
    }

    private FrameStyle style() {
        if (!java.util.Objects.equals(styleLayer, layer)) { styleLayer = layer; style = FrameStyle.of(layer); }
        return style;
    }

    private FrameStyle.Frame frame() {
        var st = style();
        return st == null ? FrameStyle.Frame.FULL : st.frame();
    }

    /** Solo mode keeps one layer at full strength and fades the rest. */
    private int dimmed(int a) {
        return style() == null ? a : (int) (a * FrameStyle.dim(layer));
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

    // Build a camera-facing strip in camera-relative coordinates, in the same batch as boxes.
    void line(Vec3d from,Vec3d to,int rgb) { line(from,to,rgb,1); }

    /** Width is a multiple of the default screen-constant strip. */
    void line(Vec3d from,Vec3d to,int rgb,double width) {
        var a=from.subtract(camera.getPos());
        var b=to.subtract(camera.getPos());
        var normal=a.crossProduct(b);
        if(normal.lengthSquared()<1e-16) return;
        var unit=normal.normalize();
        beginShapes();
        int tint=color(rgb);
        var st=style();
        if (st!=null && st.glows()) {
            // Soft halo first: two wider strips that fade out, then a brightened core on top.
            strip(a,b,unit,width*5,faded(tint,.14));
            strip(a,b,unit,width*2.6,faded(tint,.32));
            tint=(tint&0xff000000)|FrameStyle.core(tint&0xffffff);
        }
        strip(a,b,unit,width,tint);
    }

    private void strip(Vec3d a,Vec3d b,Vec3d unit,double width,int tint) {
        var start=unit.multiply(Math.max(.0001,a.length()*.0016*width));
        var end=unit.multiply(Math.max(.0001,b.length()*.0016*width));
        vertex(a.add(start),tint);
        vertex(b.add(end),tint);
        vertex(b.subtract(end),tint);
        vertex(a.subtract(start),tint);
    }

    private static int faded(int argb,double k) {
        return ((int)((argb>>>24)*k)<<24)|(argb&0xffffff);
    }

    private boolean glowing() { var st=style(); return st!=null && st.glows(); }

    private void vertex(Vec3d v,int tint) {
        SHAPES.vertex(view,(float)v.x,(float)v.y,(float)v.z).color(tint).next();
    }

    void outline(Box bounds,int rgb) {
        phase=bounds.minX+bounds.minY+bounds.minZ;
        switch (frame()) {
            case DASHED -> edges(bounds,rgb,1);
            case CORNERS -> edges(bounds,rgb,2);
            case FILL -> { fill(bounds,rgb); edges(bounds,rgb,0); }
            case INSET -> {
                // A one-block frame shrinks to 7/16: between a structure void (6/16) and a head (8/16).
                double k=Math.min(bounds.getLengthX(),Math.min(bounds.getLengthY(),bounds.getLengthZ()))*(9/32.0);
                edges(bounds.contract(k),rgb,0);
            }
            default -> edges(bounds,rgb,0);
        }
    }

    /** 0 draws whole edges, 1 dashes, 2 only the corner thirds. */
    private void edges(Box bounds,int rgb,int kind) {
        for(int i=0;i<8;i++) {
            var a=new Vec3d((i&1)==0?bounds.minX:bounds.maxX,(i&2)==0?bounds.minY:bounds.maxY,
                    (i&4)==0?bounds.minZ:bounds.maxZ);
            if((i&1)==0) edge(a,new Vec3d(bounds.getLengthX(),0,0),rgb,kind);
            if((i&2)==0) edge(a,new Vec3d(0,bounds.getLengthY(),0),rgb,kind);
            if((i&4)==0) edge(a,new Vec3d(0,0,bounds.getLengthZ()),rgb,kind);
        }
    }

    private void edge(Vec3d a,Vec3d d,int rgb,int kind) {
        double length=d.length();
        if (kind==0 || length<1e-6) { line(a,a.add(d),rgb); return; }
        if (kind==1) {
            int n=Math.max(2,(int)Math.round(length/.25));
            for (int i=0;i<n;i++) line(a.add(d.multiply(i/(double)n)),a.add(d.multiply((i+.55)/n)),rgb,1.3);
            return;
        }
        double piece=Math.min(.3,length*.28)/length;
        line(a,a.add(d.multiply(piece)),rgb,1.6);
        line(a.add(d.multiply(1-piece)),a.add(d),rgb,1.6);
    }

    /** Translucent faces at a third of the frame alpha. */
    private void fill(Box b,int rgb) {
        int tint=color(rgb), argb=((tint>>>24)*3/10<<24)|(tint&0xffffff);
        var e=camera.getPos();
        double x0=b.minX-e.x,y0=b.minY-e.y,z0=b.minZ-e.z,x1=b.maxX-e.x,y1=b.maxY-e.y,z1=b.maxZ-e.z;
        beginShapes();
        double[][] faces={
            {x0,y0,z0, x1,y0,z0, x1,y0,z1, x0,y0,z1},{x0,y1,z0, x0,y1,z1, x1,y1,z1, x1,y1,z0},
            {x0,y0,z0, x0,y1,z0, x1,y1,z0, x1,y0,z0},{x0,y0,z1, x1,y0,z1, x1,y1,z1, x0,y1,z1},
            {x0,y0,z0, x0,y0,z1, x0,y1,z1, x0,y1,z0},{x1,y0,z0, x1,y1,z0, x1,y1,z1, x1,y0,z1}};
        for (var f:faces) for (int i=0;i<12;i+=3) vertex(new Vec3d(f[i],f[i+1],f[i+2]),argb);
    }

    void entityBox(Box bounds, int rgb) {
        if (frame() != FrameStyle.Frame.FULL) { outline(bounds, rgb); return; }
        phase = bounds.minX + bounds.minY + bounds.minZ;
        var center = bounds.getCenter().subtract(camera.getPos());
        float x = (float) bounds.getLengthX() / 2, y = (float) bounds.getLengthY() / 2,
                z = (float) bounds.getLengthZ() / 2;
        for (Direction side : SIDES) {
            var axis = side.getAxis();
            var m = new Matrix4f(view).translate((float) center.x, (float) center.y, (float) center.z);
            plane(m, side, axis == Direction.Axis.X ? x : axis == Direction.Axis.Y ? y : z);
            float bw = axis == Direction.Axis.X ? z : x, bh = axis == Direction.Axis.Y ? z : y;
            if (glowing()) glowBorder(new Matrix4f(m), bw, bh, .015f, rgb);
            boost = glowing();
            border(m, bw, bh, .015f, rgb);
            boost = false;
        }
    }

    /** Two wider faint borders under a quad frame, the halo of the glow. */
    private void glowBorder(Matrix4f m, float w, float h, float thickness, int rgb) {
        int tint = color(rgb);
        for (float[] layer : new float[][]{{thickness * 5, .14f}, {thickness * 2.6f, .32f}}) {
            float grow = (layer[0] - thickness) / 2;
            var copy = new Matrix4f(m);
            int argb = faded(tint, layer[1]);
            float ww = w + grow, hh = h + grow, t = layer[0];
            for (int i = 0; i < 4; i++) {
                coloredQuad(copy, -ww, hh, -ww, hh - t, ww - t, hh - t, ww - t, hh, argb);
                copy.rotateZ(HALF_PI);
                float swap = hh; hh = ww; ww = swap;
            }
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
            VisualDisplay.depthShape(pos,null,rgb,alpha,layer);
            return;
        }
        if (frame() != FrameStyle.Frame.FULL) { outline(new Box(pos).expand(.003), rgb); return; }
        phase = pos.getX() + pos.getY() + pos.getZ();
        if (glowing()) for (Direction side : SIDES) glowBorder(plane(pos, side, .503f), .503f, .503f, .025f, rgb);
        boost = glowing();
        for (Direction side : SIDES) {
            border(plane(pos, side, .503f), .503f, .503f, .025f, rgb);
        }
        boost = false;
    }

    // Put an inward arrow on each parallel surface so a solid receiving block cannot hide its source.
    void arrow(BlockPos target, Direction towardSource, int rgb) {
        if (xray && !VisualDisplay.allowXray(target)) {
            VisualDisplay.depthShape(target,towardSource,rgb,alpha,layer);
            return;
        }
        phase = target.getX() + target.getY() + target.getZ();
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

    /**
     * A flat arrow lying on a horizontal surface, the same shaft and head as the block-face arrows
     * of signal paths and piston previews, pointing along a horizontal direction.
     */
    void flatArrow(Vec3d center, Vec3d direction, int rgb) {
        var eye = camera.getPos();
        phase = center.x + center.y + center.z;
        // After rotateX(-90 deg) local +X is east and local +Y is north (-Z).
        var m = new Matrix4f(view).translate((float) (center.x - eye.x), (float) (center.y - eye.y), (float) (center.z - eye.z))
                .rotateX(-HALF_PI).rotateZ((float) Math.atan2(-direction.z, direction.x));
        quad(m, -.34f, -.05f, .1f, -.05f, .1f, .05f, -.34f, .05f, rgb);
        quad(m, .38f, 0, .06f, .18f, .06f, -.18f, .38f, 0, rgb);
    }

    /** Set while drawing the core of a glowing quad frame. */
    private boolean boost;

    private int color(int rgb) {
        var st = style();
        if (st == null) return (alpha << 24) | (rgb & 0xffffff);
        st.drawn = System.currentTimeMillis();
        int tinted = st.tint(rgb, phase) & 0xffffff;
        return ((int) (alpha * FrameStyle.dim(layer)) << 24) | (boost ? FrameStyle.core(tinted) : tinted);
    }

    private void quad(Matrix4f m, float x1, float y1, float x2, float y2,
                      float x3, float y3, float x4, float y4, int rgb) {
        coloredQuad(m, x1, y1, x2, y2, x3, y3, x4, y4, color(rgb));
    }

    /**
     * A true 1 px aliased line (GL_LINES, no camera-facing strip, no halo), for dense thin guides.
     * far runs from 0 (full color, opaque) to 1 (the lightest: pale and mostly transparent), so a caller can
     * encode distance. Depth test and opacity follow the overlay like every other shape.
     */
    void hairline(Vec3d from, Vec3d to, int rgb, double far) {
        var eye = camera.getPos();
        phase = to.x + to.y + to.z;
        int tint = color(rgb);
        double t = Math.max(0, Math.min(1, far));
        // Far lines keep 30% of the alpha and drift 55% toward white, so they read as lighter, not just dimmer.
        int a = (int) ((tint >>> 24) * (1 - .7 * t));
        int r = lighten(tint >> 16 & 255, t), g = lighten(tint >> 8 & 255, t), b = lighten(tint & 255, t);
        int argb = a << 24 | r << 16 | g << 8 | b;
        beginLines();
        LINES.vertex(view, (float) (from.x - eye.x), (float) (from.y - eye.y), (float) (from.z - eye.z)).color(argb).next();
        LINES.vertex(view, (float) (to.x - eye.x), (float) (to.y - eye.y), (float) (to.z - eye.z)).color(argb).next();
    }

    private static int lighten(int channel, double t) { return (int) (channel + (255 - channel) * .55 * t); }

    /**
     * Marks whole blocks given as Blast keys with a frame inset inside each block (InsetBox): twelve 1 px edges,
     * so blocks that touch stay readable one by one. Uses the given color as is (no style tint) so two marker
     * kinds stay distinguishable. The frame lies inside the block, so with depth testing on it is hidden by the
     * block's own faces: it is meant for see-through overlays.
     */
    void insetMarks(long[] keys, int count, int rgb) {
        var eye = camera.getPos();
        int edge = dimmed(alpha) << 24 | (rgb & 0xffffff);
        for (int n = 0; n < count; n++) {
            long k = keys[n];
            double[] b = InsetBox.bounds(Blast.x(k), Blast.y(k), Blast.z(k), InsetBox.INSET);
            beginLines();
            for (int[] e : InsetBox.EDGES) {
                double[] from = InsetBox.corner(b, e[0]), to = InsetBox.corner(b, e[1]);
                LINES.vertex(view, (float) (from[0] - eye.x), (float) (from[1] - eye.y), (float) (from[2] - eye.z)).color(edge).next();
                LINES.vertex(view, (float) (to[0] - eye.x), (float) (to[1] - eye.y), (float) (to[2] - eye.z)).color(edge).next();
            }
        }
    }

    private void beginLines() {
        if (!lines) {
            LINES.begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
            lines = true;
        }
    }

    private void beginShapes() {
        if (!shapes) {
            SHAPES.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
            shapes = true;
        }
    }

    private void coloredQuad(Matrix4f m, float x1, float y1, float x2, float y2,
                             float x3, float y3, float x4, float y4, int argb) {
        beginShapes();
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
            if (lines) {
                // Real 1 px lines without smoothing; the quad batch above is already flushed.
                RenderSystem.depthMask(false);
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.setShader(GameRenderer::getPositionColorProgram);
                RenderSystem.lineWidth(1.0F);
                boolean smooth = GL11.glIsEnabled(GL11.GL_LINE_SMOOTH);
                if (smooth) GL11.glDisable(GL11.GL_LINE_SMOOTH);
                BufferRenderer.drawWithGlobalProgram(LINES.end());
                if (smooth) GL11.glEnable(GL11.GL_LINE_SMOOTH);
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
