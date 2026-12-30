package tw.yuyue.origo.gui;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.text.Text;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.core.FeatureManager;
import tw.yuyue.origo.core.Tuning;
import tw.yuyue.origo.gui.theme.Theme;
import tw.yuyue.origo.gui.theme.Theme.Icon;
import tw.yuyue.origo.gui.theme.Ui.*;
import tw.yuyue.origo.visual.VisualDisplay;
import tw.yuyue.origo.visual.Visuals;

/**
 * Client-thread setting controls shared by the full screen and the pinned panel.
 * Catalog owns sections, Setting owns validation and FeatureManager schedules persistence.
 * Build once per expansion. Recreate on language/font, world or shared-range policy changes.
 * Hosts own clipping, focus, and routing drag/release to the node that consumed the press.
 */
final class SettingRows {
    static final int ROW = 16;
    /** Height of a panel row whose controls went under the caption (see Row.stack). */
    static final int STACKED = ROW + 12;
    /** Narrowest caption a panel row keeps beside its controls before they move to a second line. */
    private static final int MIN_CAPTION = 36;
    private final FeatureManager manager;
    private final boolean remoteWorld;

    /** Recreate for each world. The title screen and integrated server both allow local settings. */
    SettingRows(FeatureManager manager, boolean remoteWorld) {
        this.manager = manager;
        this.remoteWorld = remoteWorld;
    }

    private static Text t(String key, Object... args) { return Text.translatable("mc.gui." + key, args); }

    /** Position first, then paint the label and render nodes in order. Dispatch node clicks before line clicks. */
    abstract static class Line {
        int top, height = ROW, gap = 0, depth;
        /** Part of an expanded feature block: drawn on the block background. */
        boolean block;
        final List<Node> nodes = new ArrayList<>();
        /** Absolute left and width of the line, after indentation. */
        int lx, lw;
        /** Positions nodes for this frame. */
        void layout(int x, int y, int w) {}
        void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {}
        List<Text> tip(int mx, int my) { return null; }
        boolean click(double mx, double my, int button) { return false; }
    }

    /** Right-to-left placement helper, vertically centered in a ROW. Returns the new right edge. */
    static int right(Node n, int right, int y, int w, int h) {
        n.x = right - w; n.y = y + (ROW - h) / 2; n.w = w; n.h = h;
        return n.x - 4;
    }

    /** Small square marking a value changed from its default. */
    static void dot(DrawContext ctx, int x, int y) { ctx.fill(x, y, x + 2, y + 2, Theme.markAt(x, y)); }

    /** Text scale and height of the tag pill: smaller than a caption, so it reads as a label of it. */
    private static final float PILL_SCALE = .75f;
    private static final int PILL_H = 9;

    /** Width of the tag pill for text, its padding included. */
    static int pillWidth(String text) { return Math.round(Theme.font().getWidth(text) * PILL_SCALE) + 8; }

    /**
     * A small grey capsule with text, its top left at x, y: the add-on tag after a balance value's name (user
     * decision 2026-12-30). The round ends are three stacked fills, which at 9 px reads as an oval.
     */
    static void pill(DrawContext ctx, String text, int x, int y) {
        int w = pillWidth(text), fill = Theme.EDGE;
        ctx.fill(x + 3, y, x + w - 3, y + PILL_H, fill);
        ctx.fill(x + 1, y + 1, x + w - 1, y + PILL_H - 1, fill);
        ctx.fill(x, y + 3, x + w, y + PILL_H - 3, fill);
        var m = ctx.getMatrices();
        m.push();
        m.translate(x + 4, y + 2, 0);
        m.scale(PILL_SCALE, PILL_SCALE, 1);
        ctx.drawText(Theme.font(), text, 0, 0, Theme.MUTED, false);
        m.pop();
    }

    static final class ActionLine extends Line {
        final Text label, action;
        final Node button;
        ActionLine(Text label, Text action, Runnable run, int depth) {
            this.label = label; this.action = action; this.depth = depth;
            button = new Button(action, null, run);
            nodes.add(button);
        }
        @Override void layout(int x, int y, int w) { right(button, x + w - 6, y, Math.max(44, Theme.font().getWidth(action.getString()) + 12), 12); }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            Theme.text(ctx, Theme.fit(label.getString(), button.x - x - 10), x + 6, y + 4, Theme.MUTED);
        }
    }


    /** Expand a pin and all its parents together. A stale or unlisted root leaves the current view intact. */
    static String revealTab(String id, Map<String, Feature> byId, Set<String> expanded, String fallback) {
        Set<String> path = new HashSet<>();
        Feature f = byId.get(id);
        while (f != null && path.add("f:" + f.id())) {
            if (f.parentId().isEmpty()) {
                if (!f.listed()) break;
                expanded.addAll(path);
                return Catalog.category(f, byId);
            }
            f = byId.get(f.parentId());
        }
        return fallback;
    }

    /** The display order editor replaces these raw settings on the full screen. */
    private static boolean layoutSetting(Feature f, Setting<?> s) {
        return f instanceof VisualDisplay && (s.id().startsWith("hud_") || s.id().startsWith("line_") || s.id().equals("layout"));
    }

    /** The pinned panel passes movement keys through, so even numbers must work without typing. */
    private static boolean panelSetting(Feature f, Setting<?> s) {
        if (layoutSetting(f, s) || !Catalog.section(f, s).equals("general")) return false;
        return switch (s.type()) {
            case BOOLEAN, COLOR, ENUM -> true;
            case INTEGER, DOUBLE -> Double.isFinite(s.min()) && Double.isFinite(s.max()) && s.min() < s.max();
            case STRING -> false;
        };
    }

    /** Common controls only. A swatch previews the color; the host can open its picker via Row.setting(). */
    List<Row> common(Feature feature) {
        var rows = new ArrayList<Row>();
        for (Setting<?> s : feature.settings()) {
            if (!panelSetting(feature, s)) continue;
            Row row = new Row(feature, s, 0, true);
            if (!row.locked) rows.add(row);
        }
        return rows;
    }

    /** Append the full editor in declaration order within each section. A null filter means no narrowing. */
    void append(List<Line> out, Feature f, int depth, Predicate<String> filter, Set<String> expanded, Runnable rebuild) {
        settingLines(out, f, depth, filter, expanded, rebuild);
        if (f instanceof VisualDisplay display) layoutLines(out, display, depth, filter, expanded, rebuild);
    }

    private static final List<String> SECTION_ORDER = List.of("general", "route", "timing", "appearance", "advanced");

    /** Keep the catalog order and expand matching sections during search without changing saved folds. */
    private void settingLines(List<Line> out, Feature f, int depth, Predicate<String> filter, Set<String> expanded, Runnable rebuild) {
        boolean narrow = filter != null;
        var bySection = new LinkedHashMap<String, List<Setting<?>>>();
        for (Setting<?> s : f.settings()) {
            if (layoutSetting(f, s)) continue;
            if (narrow && !filter.test(label(f, s).getString() + " " + s.id())) continue;
            bySection.computeIfAbsent(Catalog.section(f, s), k -> new ArrayList<>()).add(s);
        }
        var sections = new ArrayList<>(bySection.keySet());
        sections.sort(Comparator.comparingInt(k -> SECTION_ORDER.contains(k) ? SECTION_ORDER.indexOf(k) : 2));
        for (String section : sections) {
            // Basic settings show directly; every other section is folded behind one quiet line.
            boolean collapsible = !section.equals("general");
            String key = "s:" + f.id() + ":" + section;
            boolean open = !collapsible || expanded.contains(key) || narrow;
            if (collapsible) out.add(new SectionLine(section, key, open, bySection.get(section).size(), depth, expanded, rebuild));
            if (open) for (Setting<?> s : bySection.get(section)) out.add(new Row(f, s, depth, false));
        }
    }

    /** Only the full screen can reorder HUD fields. Rebuild after a reorder or reset. */
    private void layoutLines(List<Line> out, VisualDisplay display, int depth, Predicate<String> filter, Set<String> expanded, Runnable rebuild) {
        boolean narrow = filter != null;
        if (narrow && !filter.test(t("hotbar_fields").getString())) return;
        String key = "s:" + display.id() + ":layout";
        boolean open = expanded.contains(key) || narrow;
        out.add(new SectionLine("layout", key, open, display.order().size(), depth, expanded, rebuild));
        if (!open) return;
        out.add(new ActionLine(t("layout_hint"), t("layout_reset"), () -> { display.resetLayout(); rebuild.run(); }, depth));
        for (String id : display.order()) out.add(new LayoutLine(display, id, depth, rebuild));
    }

    private final class SectionLine extends Line {
        final String key;
        final boolean open;
        final String title;
        final Set<String> expanded;
        final Runnable rebuild;
        SectionLine(String section, String key, boolean open, int count, int depth, Set<String> expanded, Runnable rebuild) {
            this.key = key; this.open = open; this.expanded = expanded; this.rebuild = rebuild; this.depth = depth;
            title = t("section_" + section).getString() + (open ? "" : "  " + count);
            height = 14;
        }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            boolean hover = mx >= x && mx < x + w && my >= y && my < y + height;
            int color = hover ? Theme.TEXT : Theme.FAINT;
            Theme.icon(ctx, open ? Icon.DOWN : Icon.RIGHT, x + 4, y + 3, color);
            Theme.text(ctx, title, x + 16, y + 3, color);
        }
        @Override boolean click(double mx, double my, int button) {
            if (button != 0) return false;
            if (!expanded.remove(key)) expanded.add(key);
            rebuild.run();
            return true;
        }
    }

    static Text label(Feature f, Setting<?> s) { return Text.translatable("mc.feature." + f.id() + "." + s.id()); }

    /** Label without a trailing range such as "(0.2-2.5 b/t)", which the slider and tooltip already show. */
    private static String shortLabel(String label) {
        return label.replaceAll("\\s*[(（][^()（）]*\\d[^()（）]*[)）]\\s*$", "");
    }

    private static String number(double v) {
        return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }

    final class Row extends Line {
        final Feature f;
        final Setting<?> s;
        final boolean locked;
        final Text reason;
        Field field;

        private final String caption;
        private int lastLimit = Integer.MIN_VALUE, captionWidth;
        /** Panel only: the read-only value beside a slider, rebuilt when the value changes. */
        private Label value;
        /** Widest value text, measured at the first layout: rows are also built without a client in tests. */
        private String valueSample;
        private int valueWidth;
        /** Panel only: the controls sit on a second line under the caption; lineY is the caption line of this frame. */
        private boolean stacked;
        private int lineY;
        private double shownValue = Double.NaN;
        private Text valueText;
        private String shown;
        private List<Text> tooltip;

        Setting<?> setting() { return s; }

        private Row(Feature f, Setting<?> s, int depth, boolean panel) {
            caption = shortLabel(label(f, s).getString());
            this.f = f; this.s = s; this.depth = depth;
            boolean unavailable = remoteWorld &&
                    (f.id().equals("signal_path") && Set.of("order", "lifetime", "measured", "micro", "local_lifetime").contains(s.id())
                            || f.id().equals("tick_priority") && s.id().equals("queue"));
            boolean managed = Visuals.sharedRange(f) && VisualDisplay.managesRange() && (s.id().equals("pointed") || s.id().equals("radius"));
            locked = unavailable || managed;
            reason = managed ? t("managed_range") : t("local_only");
            if (locked) nodes.add(new Label(() -> reason, () -> Theme.FAINT));
            else build(panel);
        }

        /** Persist only values accepted by the setting parser. */
        private void set(String value) {
            if (s.parse(value)) manager.changed();
        }

        /** Keep the panel free of Field nodes so it cannot capture movement keys. */
        private void build(boolean panel) {
            switch (s.type()) {
                case BOOLEAN -> nodes.add(new Switch(() -> (Boolean) s.get(), () -> set(Boolean.toString(!(Boolean) s.get()))));
                case ENUM -> {
                    var choices = s.choices();
                    nodes.add(new Cycler(() -> Text.translatableWithFallback("mc.feature." + f.id() + "." + s.id() + "." + s.text(), s.text()),
                            step -> set(choices.get(Math.floorMod(choices.indexOf(s.text()) + step, choices.size())))));
                }
                case INTEGER, DOUBLE -> {
                    boolean integer = s.type() == Setting.Type.INTEGER;
                    double span = s.max() - s.min();
                    double step = s.step();
                    boolean stepped = step > 0 && Double.isFinite(step);
                    // A declared step sets the decimals (0.01: two); else they follow the span.
                    int decimals = stepped ? Math.max(0, (int) Math.ceil(-Math.log10(step) - 1e-9))
                            : integer ? 0 : span <= .5 ? 3 : span <= 10 ? 2 : 1;
                    if (!Double.isNaN(s.min())) {
                        nodes.add(new Slider(() -> ((Number) s.get()).doubleValue(), v -> {
                            set(integer ? Long.toString(Math.round(v)) : number(v));
                            syncField();
                        }, s.min(), s.max(), decimals, stepped ? step : Double.NaN));
                    }
                    if (panel) {
                        // No field on the panel (it must not take the movement keys): the value is shown instead.
                        String low = String.format(Locale.ROOT, "%." + decimals + "f", s.min());
                        String high = String.format(Locale.ROOT, "%." + decimals + "f", s.max());
                        valueSample = low.length() > high.length() ? low : high;
                        value = new Label(this::valueText, () -> Theme.MUTED);
                        nodes.add(value);
                    } else nodes.add(field(40));
                }
                case COLOR -> {
                    nodes.add(new Swatch(s::text));
                    if (!panel) nodes.add(field(60));
                }
                case STRING -> { if (!panel) nodes.add(field(-1)); }
            }
        }

        /** The full editor keeps invalid input visible until focus leaves the field. */
        private Field field(int width) {
            var widget = new TextFieldWidget(Theme.font(), 0, 0, Math.max(20, width), 10, label(f, s));
            widget.setMaxLength(Math.max(4096, s.text().length()));
            widget.setText(s.text());
            widget.setChangedListener(value -> {
                boolean valid = s.parse(value);
                if (valid) manager.changed();
                widget.setEditableColor(valid ? Theme.TEXT : Theme.DANGER);
            });
            field = new Field(widget);
            field.w = width;
            return field;
        }

        private Text valueText() {
            double v = ((Number) s.get()).doubleValue();
            if (valueText == null || v != shownValue) {
                shownValue = v;
                valueText = Text.literal(number(v));
            }
            return valueText;
        }

        /** Do not replace a partial number or color while the user is typing. */
        private void syncField() {
            if (field != null && !field.widget.isFocused() && !field.widget.getText().equals(s.text())) field.widget.setText(s.text());
        }

        /** Measured once, at the first use: unit tests build and lay out rows without a client (6 px a character). */
        private void measureValue() {
            if (value != null && valueWidth == 0)
                valueWidth = (MinecraftClient.getInstance() == null ? 6 * valueSample.length() : Theme.font().getWidth(valueSample)) + 4;
        }

        /** Width of a node on a single-line row w pixels wide. */
        private int width(Node n, int w) {
            return n instanceof Switch ? 18 : n instanceof Cycler ? Math.min(110, Math.max(72, w / 4))
                    : n instanceof Slider ? Math.min(90, Math.max(50, w / 5)) : n instanceof Swatch ? 12
                    : n == value ? valueWidth
                    : n instanceof Label ? Math.min(160, Theme.font().getWidth(reason.getString()) + 4)
                    : n.w > 0 ? n.w : Math.min(180, Math.max(90, w / 3));
        }

        /**
         * Panel only (2.2, panels down to 60 px): for a row w pixels wide, puts the controls on a second line when
         * beside them the caption would get less than MIN_CAPTION. Sets and returns the row height, which the host
         * needs before the first layout. Rows of the full screen never stack.
         */
        int stack(int w) {
            measureValue();
            int controls = 0;
            for (Node n : nodes) controls += width(n, w) + 4;
            stacked = 6 + controls + 10 + MIN_CAPTION > w;
            return height = stacked ? STACKED : ROW;
        }

        @Override void layout(int x, int y, int w) {
            int r = x + w - 6;
            syncField();
            measureValue();
            if (stacked) {
                // Caption line: the caption, and a slider's value at its right. Second line: the control as wide as
                // the row, or a switch or swatch at its own size on the right.
                lineY = y;
                int below = y + ROW - 4;
                for (Node n : nodes) {
                    if (n == value) right(n, r, y, valueWidth, 12);
                    else if (n instanceof Switch) right(n, r, below, 18, 10);
                    else if (n instanceof Swatch) right(n, r, below, 12, 12);
                    else right(n, r, below, w - 12, 12);
                }
                return;
            }
            for (int i = nodes.size() - 1; i >= 0; i--) {
                Node n = nodes.get(i);
                r = right(n, r, y, width(n, w), n instanceof Switch ? 10 : 12);
            }
        }

        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            // The caption ends 4 px before the first control beside it, leaving room for the modified dot.
            int edge = !stacked ? nodes.get(0).x - 4 : value != null ? value.x - 4 : x + w - 6;
            // A balance value an add-on unlocked carries the add-on's name as a pill after the caption, which yields room.
            String tag = s.isBalance() ? Tuning.label() : "";
            int tagWidth = tag.isEmpty() ? 0 : pillWidth(tag) + 7;
            int limit = edge - x - 10 - tagWidth;
            // Labels and widths are stable while scrolling; values and modified flags are live.
            if (lastLimit != limit) {
                shown = Theme.fit(caption, limit);
                captionWidth = Theme.font().getWidth(shown);
                lastLimit = limit;
            }
            Theme.text(ctx, shown, x + 6, y + 4, Theme.MUTED);
            // Changed from default: a small dot in the mark colour instead of recoloring the whole label.
            if (s.modified()) dot(ctx, x + 9 + captionWidth, y + 7);
            if (!tag.isEmpty()) pill(ctx, tag, x + 13 + captionWidth, y + 3);
        }

        @Override List<Text> tip(int mx, int my) {
            // Only the caption explains the setting; the controls answer for themselves.
            if (stacked ? my >= lineY + ROW - 4 || value != null && mx > value.x - 4 : mx > nodes.get(0).x - 4) return null;
            if (tooltip != null) return tooltip;
            var out = new ArrayList<Text>();
            out.add(label(f, s));
            // Optional explanation for a setting whose label alone misleads; the tooltip wraps long lines.
            String hint = "mc.feature." + f.id() + "." + s.id() + ".hint";
            if (I18n.hasTranslation(hint)) out.add(Text.translatable(hint));
            if (locked) out.add(reason);
            // Numbers carry the setting's unit (2.0 timing settings: ms), since range and default are bare values.
            String unit = s.unit().isEmpty() ? "" : " " + s.unit();
            if (!Double.isNaN(s.min())) out.add(t("range", number(s.min()) + unit, number(s.max()) + unit));
            String initial = s.initial().toString();
            out.add(t("default_value", s.type() == Setting.Type.ENUM
                    ? Text.translatableWithFallback("mc.feature." + f.id() + "." + s.id() + "." + initial, initial) : Text.literal(initial + unit)));
            // 2.0 timing settings: milliseconds, with the macro units accepted when typing.
            if ("ms".equals(s.unit())) out.add(t("duration_hint"));
            out.add(t("setting_hint"));
            return tooltip = List.copyOf(out);
        }

        @Override boolean click(double mx, double my, int button) {
            if (button == 1 && !locked) { s.reset(); manager.changed(); syncField(); return true; }
            return false;
        }
    }

    private final class LayoutLine extends Line {
        final VisualDisplay display;
        final String id;
        final Node toggle, row, up, down;
        LayoutLine(VisualDisplay display, String id, int depth, Runnable rebuild) {
            this.display = display; this.id = id; this.depth = depth;
            var field = display.field(id);
            var line = display.row(id);
            toggle = new Switch(() -> display.custom() ? field.get() : true, () -> { field.parse(Boolean.toString(!field.get())); manager.changed(); });
            toggle.tip(t("custom_hint"));
            row = new Cycler(() -> t("line_" + line.get()), step -> {
                var c = line.choices();
                line.parse(c.get(Math.floorMod(c.indexOf(line.get()) + step, c.size())));
                manager.changed();
            });
            row.tip(t("layout_hint"));
            up = new Button((Text) null, Icon.UP, () -> { display.move(id, -1); rebuild.run(); }).style(Style.GHOST).tip(t("move_up"));
            down = new Button((Text) null, Icon.DOWN_ARROW, () -> { display.move(id, 1); rebuild.run(); }).style(Style.GHOST).tip(t("move_down"));
            nodes.addAll(List.of(toggle, row, up, down));
        }
        @Override void layout(int x, int y, int w) {
            int r = x + w - 6;
            int index = display.order().indexOf(id);
            r = right(down, r, y, 12, 12);
            r = right(up, r, y, 12, 12);
            r = right(row, r, y, 64, 12);
            right(toggle, r, y, 18, 10);
            toggle.enabled = display.custom();
            up.enabled = index > 0;
            down.enabled = index < display.order().size() - 1;
        }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            int index = display.order().indexOf(id);
            Theme.text(ctx, Theme.fit((index + 1) + ". " + label(display, display.field(id)).getString(), toggle.x - x - 10),
                    x + 6, y + 4, Theme.MUTED);
        }
    }

}
