package tw.yuyue.modularcircuit.visual;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import tw.yuyue.modularcircuit.api.Setting;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * Per-feature frame shape and color, shared by every Painter drawing for that feature (its layer).
 * Shapes tell features apart when colors repeat; the legend and solo mode read the same registry.
 * The RGB color mode has an effect and a speed of its own per feature (rainbow); Visual style (OverlayStyle) can
 * override the effect and scale the speed for all of them.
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
    /** How the RGB colors change, and how fast in percent of the base pace (rainbow). Only read in RGB mode. */
    final Setting<String> effect;
    final Setting<Integer> speed;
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
        // The default keeps the look RGB had before it had effects.
        effect = choice("rgb_effect", "flash", "flash", "smooth", "breathe", "strobe", "wave", "jump");
        speed = integer("rgb_speed", 100, 10, 500);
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
            case "light_overlay", "sculk_view", "fluid_view", "trajectories", "biome_view" -> false;
            default -> true;
        };
        return new FrameStyle(layer, initial, framed);
    }

    /** Null for overlays that only draw text. */
    static FrameStyle forOverlay(String id) {
        return switch (id) {
            case "compass", "tick_priority" -> null;
            default -> create(id);
        };
    }

    public List<Setting<?>> settings() {
        return frame == null ? List.of(mode, color, effect, speed, glow, width)
                : List.of(frame, mode, color, effect, speed, glow, width);
    }

    /** Line width in percent after the unified appearance scale. */
    int widthNow() { return OverlayStyle.width(width.get()); }

    boolean glows() { var g = OverlayStyle.glow(); return g != null ? g : glow.get(); }
    /** Color mode after the unified appearance override. */
    private String modeNow() { var m = OverlayStyle.colorMode(); return m != null ? m : mode.get(); }
    private String colorNow() { return OverlayStyle.colorMode() != null ? OverlayStyle.color() : color.get(); }
    /** RGB effect and speed after the unified appearance override and scale. */
    private String effectNow() { var e = OverlayStyle.rgbEffect(); return e != null ? e : effect.get(); }
    private int speedNow() { return OverlayStyle.rgbSpeed(speed.get()); }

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
            case "rainbow" -> rainbow(phase, effectNow(), speedNow(), System.currentTimeMillis());
            default -> rgb;
        };
    }

    /**
     * The RGB color at time now (ms). Phase is x + y + z of the shape in blocks: it spreads the colors over space so
     * neighbors differ. Speed is in percent of the base pace and shortens or stretches every period of the effect.
     * flash: the hue goes round every two seconds and the brightness pulses quickly (the look before effects);
     * smooth: the same round at full brightness; breathe: a slower round while the brightness fades out and in;
     * strobe: one new color per beat for everything, lit for half the beat and nearly dark for the rest;
     * wave: tighter colors over space with a bright band rolling through them; jump: steps through seven colors.
     */
    static int rainbow(double phase, String effect, int speed, long now) {
        // Risk: the scaled clock is the wall clock times the speed, so changing the speed jumps the colors once.
        double t = now * (speed / 100.0);
        double hue, value;
        switch (effect) {
            case "smooth" -> { hue = cycle(t, 2000) + phase * .03; value = 1; }
            case "breathe" -> { hue = cycle(t, 6000) + phase * .03; value = .12 + .88 * (.5 - .5 * Math.cos(2 * Math.PI * cycle(t, 2400))); }
            case "strobe" -> { hue = Math.floor(t / 500) * .618034 + phase * .01; value = cycle(t, 500) < .5 ? 1 : .1; }
            case "wave" -> { hue = cycle(t, 2000) + phase * .12; value = .45 + .55 * (.5 + .5 * Math.sin(2 * Math.PI * (cycle(t, 1500) - phase / 10))); }
            case "jump" -> { hue = Math.floor(t / 400 + phase * .21) / 7; value = 1; }
            default -> { hue = cycle(t, 2000) + phase * .03; value = .72 + .28 * Math.sin(t / 140.0); }
        }
        return hsv(hue, (float) value);
    }

    /** Where t is within its period, 0 to 1. t is a scaled clock, never negative. */
    private static double cycle(double t, double period) { return t % period / period; }

    /** Full saturation color of hue (any real number, wrapped into 0-1) at brightness value. */
    private static int hsv(double hueTurns, float value) {
        float hue = (float) (hueTurns - Math.floor(hueTurns));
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
            case "rainbow" -> rainbow(0, effectNow(), speedNow(), System.currentTimeMillis());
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
