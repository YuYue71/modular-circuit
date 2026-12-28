package tw.yuyue.modularcircuit.visual;

import java.util.List;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * Unified appearance (1.6 UX pass). While enabled, its choices override the per-feature appearance
 * settings of every world overlay, so one place restyles everything. "follow" keeps each feature's own value.
 * Read on the render thread by Visuals.Overlay, CircuitViews, PistonPreview and FrameStyle; written by the
 * settings screen on the same thread, so plain static access is safe.
 */
public final class OverlayStyle implements ToggleFeature {
    private static OverlayStyle active;
    private final Setting<Integer> opacity = integer("opacity_scale", 100, 10, 200);
    private final Setting<Integer> background = integer("background_scale", 100, 0, 200);
    private final Setting<String> xray = choice("xray", "follow", "follow", "on", "off");
    private final Setting<String> frame = choice("frame", "follow", "follow", "full", "dashed", "corners", "fill", "inset");
    private final Setting<String> mode = choice("color_mode", "follow", "follow", "original", "custom", "rainbow");
    private final Setting<String> color = Setting.color("frame_color", "#E2C28A");
    /** Overrides every feature's RGB effect; follow keeps each one's own. */
    private final Setting<String> effect = choice("rgb_effect", "follow", "follow", "flash", "smooth", "breathe", "strobe", "wave", "jump");
    /** Multiplies every feature's own RGB speed. */
    private final Setting<Integer> speed = integer("rgb_speed_scale", 100, 10, 500);
    private final Setting<String> glow = choice("glow", "follow", "follow", "on", "off");
    /** 2.1: multiplies every feature's own line width. */
    private final Setting<Integer> width = integer("line_width_scale", 100, 25, 800);

    public String id() { return "overlay_style"; }
    public String category() { return "visual"; }
    public List<Setting<?>> settings() { return List.of(opacity, background, xray, frame, mode, color, effect, speed, glow, width); }
    public void onEnable() { active = this; }
    public void onDisable() { if (active == this) active = null; }

    /** Overlay text and line opacity in percent, scaled and clamped to the valid 10-100 range. */
    static int opacity(int own) {
        var s = active;
        return s == null ? own : Math.max(10, Math.min(100, own * s.opacity.get() / 100));
    }
    static int background(int own) {
        var s = active;
        return s == null ? own : Math.max(0, Math.min(100, own * s.background.get() / 100));
    }
    static boolean xray(boolean own) {
        var s = active;
        return s == null || s.xray.get().equals("follow") ? own : s.xray.get().equals("on");
    }
    /** Frame shape id, or null to keep the feature's own. */
    static String frame() {
        var s = active;
        return s == null || s.frame.get().equals("follow") ? null : s.frame.get();
    }
    static String colorMode() {
        var s = active;
        return s == null || s.mode.get().equals("follow") ? null : s.mode.get();
    }
    static String color() { var s = active; return s == null ? null : s.color.get(); }
    /** RGB effect id, or null to keep the feature's own. */
    static String rgbEffect() {
        var s = active;
        return s == null || s.effect.get().equals("follow") ? null : s.effect.get();
    }
    /** RGB speed in percent: the feature's own times the scale, kept within 10-2500. */
    static int rgbSpeed(int own) {
        var s = active;
        return s == null ? own : Math.max(10, Math.min(2500, own * s.speed.get() / 100));
    }
    /** Line width in percent: the feature's own (100 for drawings without a style) times the scale, kept within 25-1600. */
    static int width(int own) {
        var s = active;
        return s == null ? own : Math.max(25, Math.min(1600, own * s.width.get() / 100));
    }
    static Boolean glow() {
        var s = active;
        return s == null || s.glow.get().equals("follow") ? null : s.glow.get().equals("on");
    }
}
