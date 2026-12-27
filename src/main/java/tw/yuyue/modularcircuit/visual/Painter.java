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
import java.util.HashSet;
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
    /** Box edges this pass drew, snapped (Edge): an edge two touching boxes share is drawn once, not twice side by side. */
    private record Edge(long a, long b, int rgb, int kind) {}
    private final HashSet<Edge> drawnEdges = new HashSet<>();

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

    /** Width factor of the drawing layer: 1 is the default, from its Line width and the unified scale. */
    private double widthFactor() {
        var st = style();
        return (st == null ? OverlayStyle.width(100) : st.widthNow()) / 100.0;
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
    void line(Vec3d from,Vec3d to,int rgb) { line(from,to,rgb,1,false); }

    void line(Vec3d from,Vec3d to,int rgb,double width) { line(from,to,rgb,width,false); }

    /**
     * Width is a multiple of the default screen-constant strip, times the layer's line width (widthFactor). Capped
     * lines (box edges) reach half their width past both ends, so the edges of a corner join without a notch; open
     * lines such as tracers and path segments end flat. A glowing line gets a halo that fades out to nothing, so
     * where halos overlap (corners, crossings) there is no hard edge.
     */
    void line(Vec3d from,Vec3d to,int rgb,double width,boolean capped) {
        line(from.x,from.y,from.z,to.x,to.y,to.z,rgb,width,capped);
    }

    /**
     * line() on world coordinates given as numbers (2.2): the geometry runs in StripGeometry on the scratch buffers
     * below, so a line allocates nothing. Same vertices as the former Vec3d math, bit for bit.
     */
    void line(double fx,double fy,double fz,double tx,double ty,double tz,int rgb,double width,boolean capped) {
        width*=widthFactor();
        var eye=camera.getPos();
        double ax=fx-eye.x, ay=fy-eye.y, az=fz-eye.z, bx=tx-eye.x, by=ty-eye.y, bz=tz-eye.z;
        if(!StripGeometry.normal(ax,ay,az,bx,by,bz,UNIT)) return;
        beginShapes();
        int tint=color(rgb);
        var st=style();
        if (st!=null && st.glows()) {
            // Soft halo first, then a brightened core on top.
            int halo=faded(tint,.42), clear=halo&0xffffff;
            int n=StripGeometry.halo(ax,ay,az,bx,by,bz,UNIT,width*4.5,capped,SCRATCH);
            for (int i=0;i<n;i++) vertex(SCRATCH,i,StripGeometry.HALO_SOLID[i]?halo:clear);
            tint=(tint&0xff000000)|FrameStyle.core(tint&0xffffff);
        }
        StripGeometry.strip(ax,ay,az,bx,by,bz,UNIT,width,capped,SCRATCH);
        for (int i=0;i<StripGeometry.STRIP;i++) vertex(SCRATCH,i,tint);
    }

    /**
     * Scratch for StripGeometry: the side normal and up to 24 halo vertices. Static like the batches above, and safe
     * for the same reason: Painter runs on the render thread only and a line finishes before the next one starts.
     */
    private static final double[] UNIT = new double[3], SCRATCH = new double[72];

    /**
     * Width of a strip that matches a 1 px GL line: the default strip is about 2.8 px wide at 1080p and 70 degrees
     * of field of view (2 x 0.0016 rad), so a third of it. Wider hairlines and inset marks become strips of this times
     * the width factor, because Minecraft's core profile GL context draws no line wider than 1 px.
     */
    private static final double HAIR = 1 / 2.8;

    /**
     * A hairline-like strip from a to b (camera-relative) for width factor k; nothing when the two are in line with the
     * eye. Capped for the edges of a frame, so its corners join.
     */
    private void thin(double ax, double ay, double az, double bx, double by, double bz, int argb, double k, boolean capped) {
        if (!StripGeometry.normal(ax, ay, az, bx, by, bz, UNIT)) return;
        beginShapes();
        StripGeometry.strip(ax, ay, az, bx, by, bz, UNIT, k * HAIR, capped, SCRATCH);
        for (int i = 0; i < StripGeometry.STRIP; i++) vertex(SCRATCH, i, argb);
    }

    private static int faded(int argb,double k) {
        return ((int)((argb>>>24)*k)<<24)|(argb&0xffffff);
    }

    private boolean glowing() { var st=style(); return st!=null && st.glows(); }

    private void vertex(double x,double y,double z,int tint) {
        SHAPES.vertex(view,(float)x,(float)y,(float)z).color(tint).next();
    }

    /** Vertex i of a StripGeometry buffer. */
    private void vertex(double[] buffer,int i,int tint) {
        vertex(buffer[3*i],buffer[3*i+1],buffer[3*i+2],tint);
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
        double lx=bounds.getLengthX(), ly=bounds.getLengthY(), lz=bounds.getLengthZ();
        for(int i=0;i<8;i++) {
            double x=(i&1)==0?bounds.minX:bounds.maxX, y=(i&2)==0?bounds.minY:bounds.maxY, z=(i&4)==0?bounds.minZ:bounds.maxZ;
            if((i&1)==0) edge(x,y,z,lx,0,0,rgb,kind);
            if((i&2)==0) edge(x,y,z,0,ly,0,rgb,kind);
            if((i&4)==0) edge(x,y,z,0,0,lz,rgb,kind);
        }
    }

    /** One box edge from a along d, whole (kind 0), dashed (1) or as two corner pieces (2); numbers only (2.2). */
    private void edge(double ax,double ay,double az,double dx,double dy,double dz,int rgb,int kind) {
        // edges() starts every edge at its lower end, so the edge two touching boxes share has the same a and d.
        double ex=ax+dx, ey=ay+dy, ez=az+dz;
        if (!drawnEdges.add(new Edge(snap(ax,ay,az), snap(ex,ey,ez), rgb, kind))) return;
        double length=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if (kind==0 || length<1e-6) { line(ax,ay,az,ex,ey,ez,rgb,1,true); return; }
        if (kind==1) {
            int n=Math.max(2,(int)Math.round(length/.25));
            for (int i=0;i<n;i++) {
                double s=i/(double)n, t=(i+.55)/n;
                line(ax+dx*s,ay+dy*s,az+dz*s,ax+dx*t,ay+dy*t,az+dz*t,rgb,1.3,false);
            }
            return;
        }
        double piece=Math.min(.3,length*.28)/length, rest=1-piece;
        line(ax,ay,az,ax+dx*piece,ay+dy*piece,az+dz*piece,rgb,1.6,true);
        line(ax+dx*rest,ay+dy*rest,az+dz*rest,ex,ey,ez,rgb,1.6,true);
    }

    /**
     * A point packed to 1/64 block per axis (21 bits each, about 16000 blocks around the origin before wrapping):
     * boxes grown or shrunk by less than 1/128 snap to the same edge. Risk: a wrap only merges two edges that are
     * also 1/64 block apart modulo that span, and then just one of them is skipped for this frame.
     */
    private static long snap(double px, double py, double pz) {
        long x = Math.round(px * 64) & 0x1FFFFF, y = Math.round(py * 64) & 0x1FFFFF, z = Math.round(pz * 64) & 0x1FFFFF;
        return x << 42 | y << 21 | z;
    }

    /** The six faces of a box as corner indices (bit 0 max x, bit 1 max y, bit 2 max z), each wound as before 2.2. */
    private static final int[][] FACES = {{0,1,5,4},{2,6,7,3},{0,2,3,1},{4,5,7,6},{0,4,6,2},{1,3,7,5}};

    /** Translucent faces at a third of the frame alpha. */
    private void fill(Box b,int rgb) {
        int tint=color(rgb), argb=((tint>>>24)*3/10<<24)|(tint&0xffffff);
        var e=camera.getPos();
        double x0=b.minX-e.x,y0=b.minY-e.y,z0=b.minZ-e.z,x1=b.maxX-e.x,y1=b.maxY-e.y,z1=b.maxZ-e.z;
        beginShapes();
        // Corner c of the box: bit 0 picks x1, bit 1 y1, bit 2 z1. FACES lists each face's four corners in order.
        for (int[] face:FACES) for (int c:face)
            vertex((c&1)==0?x0:x1,(c&2)==0?y0:y1,(c&4)==0?z0:z1,argb);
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
            // The frame follows the line width, up to half the face so the four sides never overlap.
            float t = (float) Math.min(.015 * widthFactor(), Math.min(bw, bh) / 2);
            if (glowing()) glowBorder(new Matrix4f(m), bw, bh, t, rgb);
            boost = glowing();
            border(m, bw, bh, t, rgb);
            boost = false;
        }
    }

    /**
     * Two wider faint borders under a quad frame, the halo of the glow. They grow inward only: a halo reaching past the
     * face would stick out of the box and cross the halo of the next face at every edge.
     */
    private void glowBorder(Matrix4f m, float w, float h, float thickness, int rgb) {
        int tint = color(rgb);
        // At the default thickness these are 5 and 2.6 times it; a wide frame keeps the halo's extra width bounded.
        for (float[] layer : new float[][]{{thickness + Math.min(4 * thickness, .1f), .14f}, {thickness + Math.min(1.6f * thickness, .05f), .32f}}) {
            var copy = new Matrix4f(m);
            int argb = faded(tint, layer[1]);
            float ww = w, hh = h, t = Math.min(layer[0], Math.min(w, h));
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
        // The frame follows the line width (25% to 1600% of 0.025), at most a fifth of the face.
        float t = (float) Math.min(.025 * widthFactor(), .2);
        if (glowing()) for (Direction side : SIDES) glowBorder(plane(pos, side, .503f), .503f, .503f, t, rgb);
        boost = glowing();
        for (Direction side : SIDES) {
            border(plane(pos, side, .503f), .503f, .503f, t, rgb);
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
     * A true 1 px aliased line (GL_LINES, no camera-facing strip, no halo), for dense thin guides; with a line width
     * other than 100% a strip of that many pixels instead (thin).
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
        double k = widthFactor();
        if (k != 1) { thin(from.x - eye.x, from.y - eye.y, from.z - eye.z, to.x - eye.x, to.y - eye.y, to.z - eye.z, argb, k, false); return; }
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
        double w = widthFactor();
        for (int n = 0; n < count; n++) {
            long k = keys[n];
            double[] b = InsetBox.bounds(Blast.x(k), Blast.y(k), Blast.z(k), InsetBox.INSET);
            if (w != 1) {
                for (int[] e : InsetBox.EDGES) {
                    double[] from = InsetBox.corner(b, e[0]), to = InsetBox.corner(b, e[1]);
                    thin(from[0] - eye.x, from[1] - eye.y, from[2] - eye.z, to[0] - eye.x, to[1] - eye.y, to[2] - eye.z, edge, w, true);
                }
                continue;
            }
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
