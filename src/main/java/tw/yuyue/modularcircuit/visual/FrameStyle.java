package tw.yuyue.modularcircuit.visual;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import tw.yuyue.modularcircuit.api.Setting;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * Per-feature frame shape and color, shared by every Painter drawing for that feature (its layer).
 * Shapes tell features apart when colors repeat; the legend and solo mode read the same registry.
 */
public final class FrameStyle {
    public enum Frame { FULL, DASHED, CORNERS, FILL, INSET }

    private static final Map<String, FrameStyle> BY_LAYER = new ConcurrentHashMap<>();
    private static final String[] PALETTE = {"#FF5C5C", "#FFB347", "#FFE55C", "#7CFF6B", "#45E0FF", "#6F8CFF",
            "#C77DFF", "#FF7AD9", "#FFFFFF", "#A0F0C8", "#FFCF99", "#9AD0FF"};
    /** Layer shown at full strength while every other layer is dimmed, or null. */
    static volatile String solo;

    final String layer;
    final Setting<String> frame, mode, color;
    final Setting<Boolean> glow;
    /** 2.1: line width in percent of the default (Painter); the unified scale multiplies it (OverlayStyle.width). */
    final Setting<Integer> width;
    volatile long drawn;
    volatile int lastRgb = 0xFFFFFF;

    private FrameStyle(String layer, String initialFrame, boolean framed) {
        this.layer = layer;
        frame = framed ? choice("frame", initialFrame, "full", "dashed", "corners", "fill", "inset") : null;
        mode = choice("color_mode", layer.equals("mining_trace") ? "rainbow" : "original", "original", "custom", "rainbow");
        glow = bool("glow", switch (layer) { case "light_overlay", "fluid_view", "mining_trace" -> true; default -> false; });
        color = Setting.color("frame_color", PALETTE[Math.floorMod(layer.hashCode(), PALETTE.length)]);
        width = integer("line_width", 100, 25, 800);
        BY_LAYER.put(layer, this);
    }

    /** Box-drawing features get frame, color mode and color. Line-only features get the color settings only. */
    public static FrameStyle create(String layer) {
        String initial = switch (layer) {
            case "qc", "gravity_preview" -> "dashed";
            case "marker", "structure_scan" -> "corners";
            case "signal_path", "piston_preview", "mining_trace" -> "inset";
            case "explosion_preview" -> "fill";
            default -> "full";
        };
        boolean framed = switch (layer) {
            case "light_overlay", "sculk_view", "fluid_view", "trajectories" -> false;
            default -> true;
        };
        return new FrameStyle(layer, initial, framed);
    }

    /** Null for overlays that only draw text. */
    static FrameStyle forOverlay(String id) {
        return switch (id) {
            case "compass", "delay", "signal", "comparator", "tick_priority" -> null;
            default -> create(id);
        };
    }

    public List<Setting<?>> settings() { return frame == null ? List.of(mode, color, glow, width) : List.of(frame, mode, color, glow, width); }

    /** Line width in percent after the unified appearance scale. */
    int widthNow() { return OverlayStyle.width(width.get()); }

    boolean glows() { var g = OverlayStyle.glow(); return g != null ? g : glow.get(); }
    /** Color mode after the unified appearance override. */
    private String modeNow() { var m = OverlayStyle.colorMode(); return m != null ? m : mode.get(); }
    private String colorNow() { return OverlayStyle.colorMode() != null ? OverlayStyle.color() : color.get(); }

    /** Brighter core for glowing frames: a third of the way toward white. */
    static int core(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return (r + (255 - r) / 3) << 16 | (g + (255 - g) / 3) << 8 | (b + (255 - b) / 3);
    }

    static FrameStyle of(String layer) { return layer == null || layer.isEmpty() ? null : BY_LAYER.get(layer); }

    Frame frame() {
        if (frame == null) return Frame.FULL;
        var forced = OverlayStyle.frame();
        return switch (forced != null ? forced : frame.get()) {
            case "dashed" -> Frame.DASHED;
            case "corners" -> Frame.CORNERS;
            case "fill" -> Frame.FILL;
            case "inset" -> Frame.INSET;
            default -> Frame.FULL;
        };
    }

    /** The color actually drawn. Phase spreads the rainbow over space so neighbors differ. */
    int tint(int rgb, double phase) {
        lastRgb = rgb;
        return switch (modeNow()) {
            case "custom" -> parse(colorNow(), rgb);
            case "rainbow" -> rainbow(phase);
            default -> rgb;
        };
    }

    /** Hue cycles every two seconds and brightness pulses, so a rainbow frame reads as flashing. */
    static int rainbow(double phase) {
        long now = System.currentTimeMillis();
        float hue = (float) ((now % 2000) / 2000.0 + phase * .03) % 1f;
        if (hue < 0) hue += 1;
        float value = .72f + .28f * (float) Math.sin(now / 140.0);
        float h = hue * 6, f = h - (int) h, q = value * (1 - f), t = value * f;
        float r, g, b;
        switch ((int) h % 6) {
            case 0 -> { r = value; g = t; b = 0; }
            case 1 -> { r = q; g = value; b = 0; }
            case 2 -> { r = 0; g = value; b = t; }
            case 3 -> { r = 0; g = q; b = value; }
            case 4 -> { r = t; g = 0; b = value; }
            default -> { r = value; g = 0; b = q; }
        }
        return (Math.round(r * 255) << 16) | (Math.round(g * 255) << 8) | Math.round(b * 255);
    }

    static int parse(String hex, int fallback) {
        try { return Integer.parseInt(hex.substring(1, 7), 16); } catch (RuntimeException e) { return fallback; }
    }

    /** Color for the legend swatch. */
    int sample() {
        return switch (modeNow()) {
            case "custom" -> parse(colorNow(), lastRgb);
            case "rainbow" -> rainbow(0);
            default -> lastRgb;
        };
    }

    static float dim(String layer) {
        var s = solo;
        return s == null || s.equals(layer) ? 1f : .2f;
    }

    /** Layers that drew something during the last few frames, in a stable order. */
    static List<FrameStyle> active() {
        long now = System.currentTimeMillis();
        var out = new ArrayList<FrameStyle>();
        for (var s : BY_LAYER.values()) if (now - s.drawn < 400) out.add(s);
        out.sort(Comparator.comparing(s -> s.layer));
        return out;
    }
}
