package tw.yuyue.modularcircuit.gui.theme;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

/**
 * Minimal dark theme with frosted glass panels (1.6 UX pass). Palette follows the project's web template:
 * dark blue-grey surfaces, one warm accent, soft borders. All helpers draw in GUI coordinates on the render thread.
 * Depends on: Blur for the backdrop. Used by: every Themed screen, ThemedWidgetMixin and the Ui widgets.
 */
public final class Theme {
    private Theme() {}

    // Near-black palette with a faint blue cast: surfaces stay translucent so the blurred world shows through.
    public static final int BG = 0xFF050609, SURFACE = 0xFF07080D, RAISED = 0xFF0F1118, HOVER = 0xFF171A23,
            SELECTED = 0xFF13161E, BORDER = 0xFF222631, TEXT = 0xFFE6E8EE, MUTED = 0xFF9CA2AF, FAINT = 0xFF676D7B,
            ACCENT = 0xFFE2C28A, SUCCESS = 0xFF7FC9B3, DANGER = 0xFFFFAFA4, ON_ACCENT = 0xFF17212B;

    /** Same color with a new alpha, 0-255. */
    public static int alpha(int argb, int a) { return (a & 255) << 24 | argb & 0xFFFFFF; }

    /** Whether the last backdrop blurred the world; glass panels read it to pick their opacity. */
    private static boolean blurred;

    /**
     * Backdrop behind a themed screen. Blurred: the world is blurred and tinted. Not blurred (switched off,
     * failed, or a shader pack): only a light tint, so the world stays visible and the near-opaque panel
     * stands apart from it instead of everything sinking into one dark layer. Without a world: a dark gradient
     * that is lighter than the panel.
     */
    public static void backdrop(DrawContext ctx, int width, int height, float delta) {
        ctx.draw();
        blurred = Blur.apply(delta);
        if (blurred) ctx.fillGradient(0, 0, width, height, 0x70050609, 0xA0050609);
        else if (MinecraftClient.getInstance().world != null) ctx.fillGradient(0, 0, width, height, 0x38050609, 0x60050609);
        else ctx.fillGradient(0, 0, width, height, 0xFF0D0F15, 0xFF161922);
    }

    /** Rounded rectangle with 1 px cut corners. */
    public static void round(DrawContext ctx, int x, int y, int w, int h, int color) {
        if (w <= 2 || h <= 2) { ctx.fill(x, y, x + w, y + h, color); return; }
        ctx.fill(x + 1, y, x + w - 1, y + h, color);
        ctx.fill(x, y + 1, x + 1, y + h - 1, color);
        ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    /** 1 px rounded outline. */
    public static void outline(DrawContext ctx, int x, int y, int w, int h, int color) {
        ctx.fill(x + 1, y, x + w - 1, y + 1, color);
        ctx.fill(x + 1, y + h - 1, x + w - 1, y + h, color);
        ctx.fill(x, y + 1, x + 1, y + h - 1, color);
        ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    /**
     * Glass panel: translucent over a blurred world, nearly opaque with a clearer edge otherwise, so the panel
     * keeps its own layer when there is no blur to separate it from the scene.
     */
    public static void glass(DrawContext ctx, int x, int y, int w, int h) {
        round(ctx, x, y, w, h, blurred ? alpha(SURFACE, 0x98) : alpha(0xFF0A0C11, 0xEC));
        outline(ctx, x, y, w, h, blurred ? alpha(BORDER, 0xA0) : EDGE);
        ctx.fill(x + 2, y + 1, x + w - 2, y + 2, blurred ? 0x10FFFFFF : 0x18FFFFFF);
    }

    /** Control edge at rest and under the cursor: lighter than any fill so controls never melt into the panel. */
    public static final int EDGE = 0xFF353A48, EDGE_HOVER = 0xFF4A5061;

    /** Control background with a thin border; the border turns accent when hovered or selected. */
    public static void control(DrawContext ctx, int x, int y, int w, int h, boolean hovered, boolean active, boolean selected) {
        int fill = !active ? alpha(0xFF1B1E27, 0x70) : hovered ? alpha(0xFF272B36, 0xF0) : alpha(0xFF1B1E27, 0xE8);
        round(ctx, x, y, w, h, fill);
        int edge = !active ? alpha(EDGE, 0x80) : hovered ? alpha(ACCENT, 0xB0) : selected ? alpha(ACCENT, 0x80) : EDGE;
        outline(ctx, x, y, w, h, edge);
    }

    public static TextRenderer font() { return MinecraftClient.getInstance().textRenderer; }

    /** Flat text without the vanilla drop shadow. */
    public static void text(DrawContext ctx, Text text, int x, int y, int color) { ctx.drawText(font(), text, x, y, color, false); }
    public static void text(DrawContext ctx, String text, int x, int y, int color) { ctx.drawText(font(), text, x, y, color, false); }

    /** Text trimmed with an ellipsis to fit width. Returns the drawn string. */
    public static String fit(String text, int width) {
        var font = font();
        if (font.getWidth(text) <= width) return text;
        return font.trimToWidth(text, Math.max(0, width - font.getWidth("..."))) + "...";
    }

    public static void centered(DrawContext ctx, String text, int cx, int y, int color) {
        ctx.drawText(font(), text, cx - font().getWidth(text) / 2, y, color, false);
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
        round(ctx, x - 4, y - 3, w + 8, h, alpha(BG, 0xF2));
        outline(ctx, x - 4, y - 3, w + 8, h, BORDER);
        for (int i = 0; i < wrapped.size(); i++) ctx.drawText(font, wrapped.get(i), x, y + i * 10, i == 0 ? TEXT : MUTED, false);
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
        FOLDER(0b000000000, 0b111100000, 0b100011111, 0b100000001, 0b111111111, 0b100000001, 0b100000001, 0b100000001, 0b111111111);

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
