package tw.yuyue.modularcircuit.gui.theme;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;
import tw.yuyue.modularcircuit.core.FeatureManager;

/**
 * Plain dark theme (1.6 UX pass, pared down in 2.2 after players found it looked machine made): dark surfaces,
 * square corners, text with the vanilla drop shadow, and grey or white for every control state. Colour is kept
 * for content only: vanilla yellow marks what needs attention (the key being captured, a sounding key, a notice),
 * vanilla green and red mean good and bad. All helpers draw in GUI coordinates on the render thread.
 * The player sets three things in the General tab (FeatureManager.uiSettings): brightness raises every surface and
 * edge, so the interface does not sink into a dark world; the accent colours the control marks (MARK); rainbow makes
 * the hue flow across the screen (flow): frames become gradients and every mark takes the hue where it sits.
 * refresh() reads them once a frame, so surfaces, MARK and the flow phase are mutable statics.
 * Depends on: Blur for the backdrop, FeatureManager for the settings. Used by: every Themed screen, the theme mixins,
 * the Ui widgets and the quick panels.
 */
public final class Theme {
    private Theme() {}

    // Fixed colours. ACCENT is the content highlight (vanilla yellow, formatting code e); controls never use it.
    // ON_LIGHT is dark text on a light fill (a primary button, a ticked box), drawn without a shadow.
    public static final int TEXT = 0xFFE6E8EE, MUTED = 0xFF9CA2AF, FAINT = 0xFF676D7B,
            ACCENT = 0xFFFFFF55, SUCCESS = 0xFF55FF55, DANGER = 0xFFFF5555, ON_LIGHT = 0xFF17212B;

    // Surfaces and edges at brightness 0: near black with a faint blue cast. lift() raises them by the setting.
    private static final int BASE_BG = 0xFF050609, BASE_SURFACE = 0xFF07080D, BASE_RAISED = 0xFF0F1118,
            BASE_HOVER = 0xFF171A23, BASE_SELECTED = 0xFF13161E, BASE_BORDER = 0xFF222631, BASE_EDGE = 0xFF353A48,
            BASE_EDGE_HOVER = 0xFF4A5061, BASE_PANEL = 0xFF0A0C11;
    /** Most each channel is raised, at brightness 100: the panel turns mid grey and muted text still reads on it. */
    private static final int MAX_LIFT = 0x48;
    /**
     * The surfaces of this frame (render thread only; set by refresh()). PANEL is the quick panel and glass fill;
     * EDGE and EDGE_HOVER are control borders at rest and under the cursor, lighter than any fill.
     */
    public static int BG, SURFACE, RAISED, HOVER, SELECTED, BORDER, EDGE, EDGE_HOVER, PANEL;
    /** Control mark of this frame: the accent setting or the rainbow hue. ON_MARK is a tick or text drawn on it. */
    public static int MARK = TEXT, ON_MARK = ON_LIGHT;
    private static int lifted = -1;
    private static FeatureManager source;
    static { palette(FeatureManager.UI_BRIGHTNESS * MAX_LIFT / 100); }

    /** Lets refresh() read the interface settings; called once when the client starts (ClickGui.register). */
    public static void bind(FeatureManager manager) { source = manager; refresh(); }

    /**
     * Reads brightness, accent and rainbow. Call once a frame before drawing: backdrop() does for the screens, the
     * quick panels do for the HUD. Without a manager (unit tests) the defaults stay.
     */
    public static void refresh() {
        var m = source;
        if (m == null) return;
        int offset = Math.max(0, Math.min(100, m.uiBrightness())) * MAX_LIFT / 100;
        if (offset != lifted) palette(offset);
        flowing = m.uiRainbow();
        phase = Util.getMeasuringTimeMs() % FLOW_PERIOD / (float) FLOW_PERIOD;
        // In rainbow mode MARK is the hue at the top left, for the few marks drawn without a place.
        MARK = flowing ? flow(0, 0) : hex(m.uiAccent(), TEXT);
        // Rainbow hues are all light (saturation 0.6, full value), so a dark tick reads on every one; picking by
        // each hue's brightness made ticks flick between black and white as the colours flowed past.
        ON_MARK = flowing ? ON_LIGHT : on(MARK);
    }

    /** Text or a tick drawn on a fill: dark on a light fill, white on a dark one. */
    public static int on(int fill) {
        int r = fill >> 16 & 255, g = fill >> 8 & 255, b = fill & 255;
        return r * 299 + g * 587 + b * 114 > 150_000 ? ON_LIGHT : 0xFFFFFFFF;
    }

    private static void palette(int offset) {
        lifted = offset;
        BG = lift(BASE_BG); SURFACE = lift(BASE_SURFACE); RAISED = lift(BASE_RAISED); HOVER = lift(BASE_HOVER);
        SELECTED = lift(BASE_SELECTED); BORDER = lift(BASE_BORDER); EDGE = lift(BASE_EDGE);
        EDGE_HOVER = lift(BASE_EDGE_HOVER); PANEL = lift(BASE_PANEL);
    }

    /** A dark colour raised by this frame's brightness, alpha kept; screens use it for their own dark fills. */
    public static int lift(int argb) {
        int d = lifted;
        return argb & 0xFF000000 | Math.min(255, (argb >> 16 & 255) + d) << 16 | Math.min(255, (argb >> 8 & 255) + d) << 8
                | Math.min(255, (argb & 255) + d);
    }

    // ---- rainbow flow (2.2) --------------------------------------------------------------------------------

    /** GUI pixels for one turn of the hue along the flow, and milliseconds for one turn at a fixed point. */
    private static final float FLOW_SPAN = 320;
    private static final long FLOW_PERIOD = 4000;
    /** Longest gradient piece: the hue moves about 18 degrees over it, so straight RGB blending stays clean. */
    private static final int PIECE = 16;
    private static boolean flowing;
    private static float phase;

    /** Whether rainbow mode is on this frame. */
    public static boolean flowing() { return flowing; }

    /**
     * Rainbow hue at a GUI point this frame. The bands run diagonally and move down and to the right; saturation is
     * softened so text drawn on or beside them still reads. Opaque ARGB.
     */
    public static int flow(float x, float y) {
        float h = phase - (x + y * .5f) / FLOW_SPAN;
        h -= (float) Math.floor(h);
        return 0xFF000000 | MathHelper.hsvToRgb(h, .6f, 1f);
    }

    /** The mark colour for something drawn at x, y: the hue there in rainbow mode, the accent otherwise. */
    public static int markAt(int x, int y) { return flowing ? flow(x, y) : MARK; }

    /**
     * Frame of a panel or control in its rest colour; in rainbow mode a flowing gradient that keeps the rest colour's
     * alpha, so a faint or translucent frame stays so. One flush per frame drawn (the gradient goes straight into
     * the GUI buffer).
     */
    public static void frame(DrawContext ctx, int x, int y, int w, int h, int color) {
        if (!flowing || w <= 0 || h <= 0) { outline(ctx, x, y, w, h, color); return; }
        int a = color >>> 24;
        Matrix4f m = ctx.getMatrices().peek().getPositionMatrix();
        VertexConsumer b = ctx.getVertexConsumers().getBuffer(RenderLayer.getGui());
        across(b, m, x, y, x + w, y + 1, a);
        across(b, m, x, y + h - 1, x + w, y + h, a);
        down(b, m, x, y + 1, x + 1, y + h - 1, a);
        down(b, m, x + w - 1, y + 1, x + w, y + h - 1, a);
        ctx.draw();
    }

    /** A filled bar in color; in rainbow mode a left-to-right flowing gradient with color's alpha. */
    public static void bar(DrawContext ctx, int x1, int y1, int x2, int y2, int color) {
        if (!flowing || x2 <= x1 || y2 <= y1) { ctx.fill(x1, y1, x2, y2, color); return; }
        across(ctx.getVertexConsumers().getBuffer(RenderLayer.getGui()), ctx.getMatrices().peek().getPositionMatrix(), x1, y1, x2, y2, color >>> 24);
        ctx.draw();
    }

    /** Horizontal gradient pieces from x1 to x2, the hue taken at each piece's ends on the top edge. */
    private static void across(VertexConsumer b, Matrix4f m, int x1, int y1, int x2, int y2, int a) {
        for (int s = x1; s < x2; s += PIECE) {
            int e = Math.min(x2, s + PIECE), c1 = alpha(flow(s, y1), a), c2 = alpha(flow(e, y1), a);
            b.vertex(m, s, y1, 0).color(c1).next();
            b.vertex(m, s, y2, 0).color(c1).next();
            b.vertex(m, e, y2, 0).color(c2).next();
            b.vertex(m, e, y1, 0).color(c2).next();
        }
    }

    /** Vertical gradient pieces from y1 to y2, the hue taken at each piece's ends on the left edge. */
    private static void down(VertexConsumer b, Matrix4f m, int x1, int y1, int x2, int y2, int a) {
        for (int s = y1; s < y2; s += PIECE) {
            int e = Math.min(y2, s + PIECE), c1 = alpha(flow(x1, s), a), c2 = alpha(flow(x1, e), a);
            b.vertex(m, x1, s, 0).color(c1).next();
            b.vertex(m, x1, e, 0).color(c2).next();
            b.vertex(m, x2, e, 0).color(c2).next();
            b.vertex(m, x2, s, 0).color(c1).next();
        }
    }

    /** The colour a third of the way to white: a mark under the cursor. */
    public static int brighter(int argb) {
        return argb & 0xFF000000 | (argb >> 16 & 255) + (255 - (argb >> 16 & 255)) / 3 << 16
                | (argb >> 8 & 255) + (255 - (argb >> 8 & 255)) / 3 << 8 | (argb & 255) + (255 - (argb & 255)) / 3;
    }

    /** "#RRGGBB" (an alpha pair after it is ignored) as opaque ARGB, or fallback. */
    private static int hex(String text, int fallback) {
        try { return 0xFF000000 | Integer.parseInt(text.substring(1, 7), 16); }
        catch (RuntimeException e) { return fallback; }
    }

    /** Same color with a new alpha, 0-255. */
    public static int alpha(int argb, int a) { return (a & 255) << 24 | argb & 0xFFFFFF; }

    /** Whether the last backdrop blurred the world; glass panels read it to pick their opacity. */
    private static boolean blurred;

    /**
     * Backdrop behind a themed screen. Blurred: the world is blurred and tinted. Not blurred (switched off,
     * failed, or a shader pack): only a light tint, so the world stays visible and the near-opaque panel
     * stands apart from it instead of everything sinking into one dark layer. Without a world: a dark gradient
     * that is lighter than the panel. The tint takes the brightness too, so a dark world is lifted a little rather
     * than pushed further down. Reads the interface settings first (refresh).
     */
    public static void backdrop(DrawContext ctx, int width, int height, float delta) {
        refresh();
        ctx.draw();
        blurred = Blur.apply(delta);
        if (blurred) ctx.fillGradient(0, 0, width, height, lift(0x70050609), lift(0xA0050609));
        else if (MinecraftClient.getInstance().world != null) ctx.fillGradient(0, 0, width, height, lift(0x38050609), lift(0x60050609));
        else ctx.fillGradient(0, 0, width, height, lift(0xFF0D0F15), lift(0xFF161922));
    }

    /** Filled rectangle with square corners. */
    public static void box(DrawContext ctx, int x, int y, int w, int h, int color) {
        ctx.fill(x, y, x + w, y + h, color);
    }

    /** 1 px square outline, inside the box. */
    public static void outline(DrawContext ctx, int x, int y, int w, int h, int color) {
        ctx.fill(x, y, x + w, y + 1, color);
        ctx.fill(x, y + h - 1, x + w, y + h, color);
        ctx.fill(x, y + 1, x + 1, y + h - 1, color);
        ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    /**
     * Panel: translucent over a blurred world, nearly opaque with a clearer edge otherwise, so the panel
     * keeps its own layer when there is no blur to separate it from the scene. Brighter settings make the blurred
     * panel more opaque too, or a dark world would show through and darken it again.
     */
    public static void glass(DrawContext ctx, int x, int y, int w, int h) {
        box(ctx, x, y, w, h, blurred ? alpha(SURFACE, 0x98 + lifted) : alpha(PANEL, 0xEC));
        frame(ctx, x, y, w, h, blurred ? alpha(EDGE, 0xC0) : EDGE);
    }

    /** Control background with a thin border; the border takes the mark when hovered or selected. */
    public static void control(DrawContext ctx, int x, int y, int w, int h, boolean hovered, boolean active, boolean selected) {
        int fill = !active ? alpha(lift(0xFF1B1E27), 0x70) : hovered ? alpha(lift(0xFF272B36), 0xF0) : alpha(lift(0xFF1B1E27), 0xE8);
        box(ctx, x, y, w, h, fill);
        int edge = !active ? alpha(EDGE, 0x80) : hovered ? MARK : selected ? alpha(MARK, 0x90) : EDGE;
        // Rainbow: every active control edge flows, fainter at rest; a disabled one stays grey.
        if (flowing && active) frame(ctx, x, y, w, h, hovered || selected ? 0xFF000000 : 0xB0000000);
        else outline(ctx, x, y, w, h, edge);
    }

    /**
     * 10 x 10 check box at x, y: an empty dark box when off, a box in the mark colour with a tick when on. Replaces
     * the 1.6 pill switch, which read as a phone control on a pixel font.
     */
    public static void check(DrawContext ctx, int x, int y, boolean on, boolean hovered, boolean active) {
        if (on) {
            int mark = markAt(x, y);
            box(ctx, x, y, 10, 10, !active ? alpha(MUTED, 0x80) : hovered ? brighter(mark) : mark);
            icon(ctx, Icon.TICK, x + 1, y + 1, active ? ON_MARK : ON_LIGHT);
        } else {
            box(ctx, x, y, 10, 10, !active ? alpha(RAISED, 0x80) : hovered ? lift(0xFF2C303B) : lift(0xFF1F222B));
            if (flowing && active) frame(ctx, x, y, 10, 10, hovered ? 0xFF000000 : 0xB0000000);
            else outline(ctx, x, y, 10, 10, !active ? alpha(EDGE, 0x80) : hovered ? MARK : EDGE_HOVER);
        }
    }

    public static TextRenderer font() { return MinecraftClient.getInstance().textRenderer; }

    /** Text with the vanilla drop shadow, like the rest of the game. */
    public static void text(DrawContext ctx, Text text, int x, int y, int color) { ctx.drawText(font(), text, x, y, color, true); }
    public static void text(DrawContext ctx, String text, int x, int y, int color) { ctx.drawText(font(), text, x, y, color, true); }
    /** Text without a shadow, for dark text on a light fill, where a shadow only smears it. */
    public static void flat(DrawContext ctx, String text, int x, int y, int color) { ctx.drawText(font(), text, x, y, color, false); }

    /** Text trimmed with an ellipsis to fit width. Returns the drawn string. */
    public static String fit(String text, int width) {
        var font = font();
        if (font.getWidth(text) <= width) return text;
        return font.trimToWidth(text, Math.max(0, width - font.getWidth("..."))) + "...";
    }

    public static void centered(DrawContext ctx, String text, int cx, int y, int color) { centered(ctx, text, cx, y, color, true); }
    /** Centered text; shadow false for dark text on a light fill. */
    public static void centered(DrawContext ctx, String text, int cx, int y, int color, boolean shadow) {
        ctx.drawText(font(), text, cx - font().getWidth(text) / 2, y, color, shadow);
    }

    /** Themed tooltip box near the cursor, kept inside the screen. */
    public static void tooltip(DrawContext ctx, List<Text> lines, int mx, int my, int width, int height) {
        if (lines.isEmpty()) return;
        var font = font();
        List<OrderedText> wrapped = new ArrayList<>();
        // Wrap narrower than the screen and keep a margin: glyph fallback for CJK text can draw a few pixels
        // wider than measured, which pushed the last characters past the right edge.
        for (Text line : lines) wrapped.addAll(font.wrapLines(line, Math.max(80, Math.min(240, width - 48))));
        int w = 0;
        for (var line : wrapped) w = Math.max(w, font.getWidth(line));
        w += 6;
        int h = wrapped.size() * 10 + 6;
        int x = Math.min(mx + 10, width - w - 12), y = Math.min(my + 12, height - h - 4);
        if (x < 4) x = 4;
        if (y < 4) y = 4;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, 0, 400);
        box(ctx, x - 4, y - 3, w + 8, h, alpha(BG, 0xF2));
        frame(ctx, x - 4, y - 3, w + 8, h, EDGE);
        for (int i = 0; i < wrapped.size(); i++) ctx.drawText(font, wrapped.get(i), x, y + i * 10, i == 0 ? TEXT : MUTED, true);
        ctx.getMatrices().pop();
    }

    // ---- 9x9 pixel icons, independent of resource-pack glyph coverage ------------------------------------

    public enum Icon {
        GEAR(0b000111000, 0b010111010, 0b001111100, 0b111101111, 0b111000111, 0b111101111, 0b001111100, 0b010111010, 0b000111000),
        SEARCH(0b001111000, 0b010000100, 0b100000010, 0b100000010, 0b100000010, 0b010000100, 0b001111100, 0b000000110, 0b000000011),
        RESET(0b000111100, 0b001000010, 0b110000001, 0b111000001, 0b000000001, 0b000000001, 0b100000010, 0b010000100, 0b001111000),
        HELP(0b001111100, 0b010000010, 0b000000010, 0b000000100, 0b000011000, 0b000010000, 0b000000000, 0b000010000, 0b000010000),
        RIGHT(0b000100000, 0b000110000, 0b000111000, 0b000111100, 0b000111110, 0b000111100, 0b000111000, 0b000110000, 0b000100000),
        DOWN(0b000000000, 0b000000000, 0b111111111, 0b011111110, 0b001111100, 0b000111000, 0b000010000, 0b000000000, 0b000000000),
        CHECK(0b000000000, 0b000000001, 0b000000011, 0b000000110, 0b100001100, 0b110011000, 0b011110000, 0b001100000, 0b000000000),
        CLOSE(0b100000001, 0b010000010, 0b001000100, 0b000101000, 0b000010000, 0b000101000, 0b001000100, 0b010000010, 0b100000001),
        UP(0b000010000, 0b000111000, 0b001111100, 0b011111110, 0b000111000, 0b000111000, 0b000111000, 0b000000000, 0b000000000),
        DOWN_ARROW(0b000000000, 0b000111000, 0b000111000, 0b000111000, 0b011111110, 0b001111100, 0b000111000, 0b000010000, 0b000000000),
        PLUS(0b000010000, 0b000010000, 0b000010000, 0b000010000, 0b111111111, 0b000010000, 0b000010000, 0b000010000, 0b000010000),
        FOLDER(0b000000000, 0b111100000, 0b100011111, 0b100000001, 0b111111111, 0b100000001, 0b100000001, 0b100000001, 0b111111111),
        /** Push pin: pins a feature to the quick panel (2.2). */
        PIN(0b001111100, 0b000111000, 0b000111000, 0b001111100, 0b011111110, 0b000010000, 0b000010000, 0b000010000, 0b000000000),
        /** Tick inside the 8 x 8 inner area of a check box (2.2): drawn one pixel in from the box corner. */
        TICK(0b000000000, 0b000000110, 0b000001100, 0b100011000, 0b110110000, 0b011100000, 0b001000000, 0b000000000, 0b000000000);

        final int[] rows;
        Icon(int... rows) { this.rows = rows; }
    }

    public static void icon(DrawContext ctx, Icon icon, int x, int y, int color) {
        for (int r = 0; r < 9; r++) {
            int bits = icon.rows[r];
            int start = -1;
            for (int c = 0; c <= 9; c++) {
                boolean on = c < 9 && (bits >> (8 - c) & 1) != 0;
                if (on && start < 0) start = c;
                if (!on && start >= 0) { ctx.fill(x + start, y + r, x + c, y + r + 1, color); start = -1; }
            }
        }
    }
}
