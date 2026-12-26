package tw.yuyue.modularcircuit.gui.theme;

import java.util.List;
import java.util.function.*;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.gui.theme.Theme.Icon;

/**
 * Lightweight themed widgets for scrolling screens (1.6 UX pass). Unlike vanilla widgets they are
 * positioned every frame by their owner, so a list can scroll by pixels without rebuilding.
 * Values are read through suppliers on each frame, so switching a feature never needs a rebuild.
 * Text input wraps a vanilla TextFieldWidget; the owner forwards key and char events to the focused one.
 * Render thread only.
 */
public final class Ui {
    private Ui() {}

    public abstract static class Node {
        public int x, y, w, h;
        public boolean enabled = true;
        /** Tooltip lines, or null. */
        public Supplier<List<Text>> tip;

        public Node size(int w, int h) { this.w = w; this.h = h; return this; }
        public Node tip(Text... lines) { var list = List.of(lines); tip = () -> list; return this; }
        public Node tip(Supplier<List<Text>> lines) { tip = lines; return this; }
        public boolean over(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
        public abstract void render(DrawContext ctx, int mx, int my, float delta);
        /** button 0 is left, 1 is right. Return true to consume. */
        public boolean click(double mx, double my, int button) { return false; }
        public void drag(double mx, double my) {}
        public void release() {}
        public boolean scroll(double amount) { return false; }
    }

    public enum Style { NORMAL, PRIMARY, GHOST, DANGER }

    /** Text and/or icon button. Right click runs secondary when set. */
    public static final class Button extends Node {
        final Supplier<Text> label;
        final Icon icon;
        final Runnable action;
        Style style = Style.NORMAL;
        Runnable secondary;
        BooleanSupplier selected = () -> false;
        IntSupplier iconColor;

        public Button(Text label, Icon icon, Runnable action) { this(() -> label, icon, action); }
        public Button(Supplier<Text> label, Icon icon, Runnable action) {
            this.label = label;
            this.icon = icon;
            this.action = action;
            h = 12;
        }
        public Button style(Style s) { style = s; return this; }
        public Button secondary(Runnable r) { secondary = r; return this; }
        public Button selected(BooleanSupplier s) { selected = s; return this; }
        public Button iconColor(IntSupplier c) { iconColor = c; return this; }

        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            boolean hover = enabled && over(mx, my), sel = selected.getAsBoolean();
            switch (style) {
                case PRIMARY -> {
                    Theme.round(ctx, x, y, w, h, enabled ? (hover ? 0xFFEDD3A4 : Theme.ACCENT) : Theme.alpha(Theme.ACCENT, 0x60));
                }
                case GHOST -> { if (hover || sel) Theme.round(ctx, x, y, w, h, sel ? Theme.SELECTED : Theme.HOVER); }
                case DANGER -> Theme.control(ctx, x, y, w, h, hover, enabled, false);
                default -> Theme.control(ctx, x, y, w, h, hover, enabled, sel);
            }
            int color = !enabled ? Theme.FAINT : style == Style.PRIMARY ? Theme.ON_ACCENT
                    : style == Style.DANGER ? Theme.DANGER : sel ? Theme.ACCENT : hover ? Theme.TEXT : Theme.MUTED;
            if (style == Style.NORMAL && enabled && !sel && !hover) color = Theme.TEXT;
            Text text = label == null ? null : label.get();
            String shown = text == null ? "" : text.getString();
            int textW = shown.isEmpty() ? 0 : Theme.font().getWidth(shown);
            int iconW = icon == null ? 0 : 9;
            int gap = iconW > 0 && textW > 0 ? 4 : 0;
            int avail = w - 8 - iconW - gap;
            if (textW > 0 && textW > avail) { shown = Theme.fit(shown, avail); textW = Theme.font().getWidth(shown); }
            int start = x + (w - iconW - gap - textW) / 2;
            if (icon != null) Theme.icon(ctx, icon, start, y + (h - 9) / 2, iconColor != null && enabled ? iconColor.getAsInt() : color);
            if (!shown.isEmpty()) {
                if (text != null && text.getStyle().getColor() != null && enabled && style != Style.PRIMARY)
                    ctx.drawText(Theme.font(), Text.literal(shown).setStyle(text.getStyle()), start + iconW + gap, y + (h - 8) / 2, color, false);
                else Theme.text(ctx, shown, start + iconW + gap, y + (h - 8) / 2, color);
            }
        }
        @Override public boolean click(double mx, double my, int button) {
            if (!enabled || !over(mx, my)) return false;
            if (button == 1 && secondary != null) { secondary.run(); return true; }
            if (button != 0) return false;
            action.run();
            return true;
        }
    }

    /** On/off switch. */
    public static final class Switch extends Node {
        final BooleanSupplier get;
        final Runnable toggle;
        public Switch(BooleanSupplier get, Runnable toggle) { this.get = get; this.toggle = toggle; w = 18; h = 10; }
        /** Track is 18x10 and centered in the node, so a taller hit area keeps the same look. */
        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            boolean on = get.getAsBoolean(), hover = enabled && over(mx, my);
            int tx = x + (w - 18) / 2, ty = y + (h - 10) / 2;
            int track = !enabled ? Theme.alpha(Theme.RAISED, 0x80) : on ? Theme.alpha(Theme.ACCENT, hover ? 0xFF : 0xD0) : hover ? 0xFF2C303B : 0xFF1F222B;
            Theme.round(ctx, tx, ty, 18, 10, track);
            // Off tracks get the control edge so they read as a switch on dark surfaces; on tracks are already accent.
            if (!on || !enabled) Theme.outline(ctx, tx, ty, 18, 10, !enabled ? Theme.alpha(Theme.EDGE, 0x80) : hover ? Theme.EDGE_HOVER : Theme.EDGE);
            int knob = on ? tx + 10 : tx + 2;
            Theme.round(ctx, knob, ty + 2, 6, 6, !enabled ? Theme.FAINT : on ? Theme.ON_ACCENT : Theme.MUTED);
        }
        @Override public boolean click(double mx, double my, int button) {
            if (!enabled || button != 0 || !over(mx, my)) return false;
            toggle.run();
            return true;
        }
    }

    /** Choice cycler: left click or wheel up goes forward, right click or wheel down goes back. */
    public static final class Cycler extends Node {
        final Supplier<Text> label;
        final IntConsumer step;
        public Cycler(Supplier<Text> label, IntConsumer step) { this.label = label; this.step = step; h = 12; }
        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            boolean hover = enabled && over(mx, my);
            Theme.control(ctx, x, y, w, h, hover, enabled, false);
            int color = enabled ? Theme.TEXT : Theme.FAINT;
            Text text = label.get();
            String shown = Theme.fit(text.getString(), w - 10);
            if (text.getStyle().getColor() != null && enabled)
                ctx.drawText(Theme.font(), Text.literal(shown).setStyle(text.getStyle()), x + (w - Theme.font().getWidth(shown)) / 2, y + (h - 8) / 2, color, false);
            else Theme.text(ctx, shown, x + (w - Theme.font().getWidth(shown)) / 2, y + (h - 8) / 2, color);
        }
        @Override public boolean click(double mx, double my, int button) {
            if (!enabled || !over(mx, my) || button > 1) return false;
            step.accept(button == 0 ? 1 : -1);
            return true;
        }
        @Override public boolean scroll(double amount) {
            if (!enabled || amount == 0) return false;
            step.accept(amount > 0 ? -1 : 1);
            return true;
        }
    }

    /** Horizontal slider over [min, max]; integer when decimals is 0. Drag or click to set. */
    public static final class Slider extends Node {
        final DoubleSupplier get;
        final DoubleConsumer set;
        final double min, max;
        final int decimals;
        boolean dragging;
        public Slider(DoubleSupplier get, DoubleConsumer set, double min, double max, int decimals) {
            this.get = get; this.set = set; this.min = min; this.max = max; this.decimals = decimals;
            h = 12;
        }
        /** Wide ranges map the knob on a log scale so small values stay reachable. */
        private boolean log() { return min >= 0 && max - min > 2000; }
        private double fraction(double v) {
            if (max <= min) return 0;
            if (log()) return Math.log1p(v - min) / Math.log1p(max - min);
            return (v - min) / (max - min);
        }
        private double value(double f) {
            f = Math.max(0, Math.min(1, f));
            double v = log() ? min + Math.expm1(f * Math.log1p(max - min)) : min + f * (max - min);
            double scale = Math.pow(10, decimals);
            v = Math.round(v * scale) / scale;
            return Math.max(min, Math.min(max, v));
        }
        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            boolean hover = enabled && (over(mx, my) || dragging);
            int cy = y + h / 2;
            double f = Math.max(0, Math.min(1, fraction(get.getAsDouble())));
            int knob = x + 3 + (int) Math.round(f * (w - 7));
            ctx.fill(x, cy - 1, x + w, cy + 1, Theme.BORDER);
            if (enabled) ctx.fill(x, cy - 1, Math.max(x + 1, knob), cy + 1, Theme.alpha(Theme.ACCENT, hover ? 0xFF : 0xB0));
            Theme.round(ctx, knob - 2, cy - 4, 5, 8, !enabled ? Theme.FAINT : hover ? 0xFFF3E3C4 : Theme.TEXT);
        }
        @Override public boolean click(double mx, double my, int button) {
            if (!enabled || button != 0 || !over(mx, my)) return false;
            dragging = true;
            drag(mx, my);
            return true;
        }
        @Override public void drag(double mx, double my) {
            if (!dragging) return;
            set.accept(value((mx - x - 3) / Math.max(1, w - 7)));
        }
        @Override public void release() { dragging = false; }
        @Override public boolean scroll(double amount) {
            if (!enabled || amount == 0) return false;
            double unit = decimals == 0 ? Math.max(1, Math.round((max - min) / 100)) : Math.pow(10, -decimals) * Math.max(1, Math.round((max - min) * Math.pow(10, decimals) / 100));
            set.accept(Math.max(min, Math.min(max, get.getAsDouble() + (amount > 0 ? unit : -unit))));
            return true;
        }
    }

    /** Wrapper around a vanilla text field so it can scroll with the list. */
    public static final class Field extends Node {
        public final TextFieldWidget widget;
        public Field(TextFieldWidget widget) { this.widget = widget; h = 12; }
        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            Theme.round(ctx, x, y, w, h, Theme.alpha(Theme.BG, 0xD0));
            Theme.outline(ctx, x, y, w, h, widget.isFocused() ? Theme.alpha(Theme.ACCENT, 0xB0) : over(mx, my) ? Theme.EDGE_HOVER : Theme.EDGE);
            widget.setDrawsBackground(false);
            widget.setX(x + 4);
            widget.setY(y + (h - 8) / 2);
            // A widget made narrower than its row (the settings make them 20 px wide) has its view scrolled to the
            // end by setText: "tour.txt" showed as "xt". Vanilla moves the view only with the cursor, so a resized
            // field nobody is typing in shows its text from the start again.
            if (widget.getWidth() != w - 8 && !widget.isFocused()) {
                widget.setWidth(w - 8);
                widget.setCursorToStart(false);
            }
            widget.setWidth(w - 8);
            widget.setHeight(h - (h - 8) / 2);
            widget.render(ctx, mx, my, delta);
        }
        @Override public boolean click(double mx, double my, int button) {
            if (!over(mx, my)) return false;
            widget.setFocused(true);
            widget.mouseClicked(Math.max(widget.getX(), Math.min(widget.getX() + widget.getWidth() - 1, mx)), widget.getY() + 1, button);
            return true;
        }
    }

    /** Static text, optionally colored, trimmed to its width. */
    public static final class Label extends Node {
        final Supplier<Text> text;
        final IntSupplier color;
        public Label(Supplier<Text> text, IntSupplier color) { this.text = text; this.color = color; h = 12; }
        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            Theme.text(ctx, Theme.fit(text.get().getString(), w), x, y + (h - 8) / 2, color.getAsInt());
        }
    }

    /** Color swatch preview. */
    public static final class Swatch extends Node {
        final Supplier<String> hex;
        public Swatch(Supplier<String> hex) { this.hex = hex; w = 12; h = 12; }
        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            int rgb;
            try { rgb = Integer.parseInt(hex.get().substring(1, 7), 16); } catch (RuntimeException e) { rgb = 0; }
            Theme.round(ctx, x + 2, y + 2, w - 4, h - 4, 0xFF000000 | rgb);
            Theme.outline(ctx, x + 2, y + 2, w - 4, h - 4, Theme.BORDER);
        }
    }
}
