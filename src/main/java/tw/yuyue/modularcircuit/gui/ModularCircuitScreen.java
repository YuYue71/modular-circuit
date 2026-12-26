package tw.yuyue.modularcircuit.gui;

import fi.dy.masa.malilib.hotkeys.KeybindMulti;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.*;
import java.util.stream.Collectors;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.core.FeatureManager;
import tw.yuyue.modularcircuit.gui.theme.*;
import tw.yuyue.modularcircuit.gui.theme.Theme.Icon;
import tw.yuyue.modularcircuit.gui.theme.Ui.*;
import tw.yuyue.modularcircuit.visual.VisualDisplay;
import tw.yuyue.modularcircuit.visual.Visuals;

/**
 * Main settings screen. One compact glass panel: a header (title, search, reset page, master switch), a row of
 * text tabs, and one flat scrolling list per tab. The interface switches (frosted background) close the General tab. A feature row shows only its name, its bound key and its
 * switch; clicking the row opens its description, key, settings and children in one quiet block below it.
 * Appearance and advanced settings stay folded inside that block. There is no nested group folding.
 *
 * The visible content is a list of Lines rebuilt only on structural changes (tab, search, expansion).
 * Values are read live from the features, so toggling or editing never rebuilds. Text fields persist
 * between rebuild triggers that do not touch their line.
 * Depends on: FeatureManager (all state), Catalog (placement), theme.Ui widgets.
 * Called by: ModularCircuit (menu key and command) and tool screens returning here.
 * Verify20 reads openPage, OPEN, target, barX, vy, vh and maxScroll by reflection: keep those names.
 */
public final class ModularCircuitScreen extends Screen implements Themed {
    // ---- state kept across openings in one session --------------------------------------------------------
    private static String page = "redstone";
    private static final Set<String> OPEN = new HashSet<>();
    private static final Map<String, Double> SCROLL = new HashMap<>();

    private static final int ROW = 16, PAD = 6;

    private record Binding(Feature feature, Text label, Supplier<String> value, String initial, Consumer<String> write) {}

    private final Screen parent;
    private final FeatureManager manager;
    private final Map<String, Feature> byId = new LinkedHashMap<>();
    private final List<Line> lines = new ArrayList<>();
    private final List<Node> chrome = new ArrayList<>();
    private final List<Binding> bindings = new ArrayList<>();
    private final Set<String> chord = new LinkedHashSet<>();
    private Binding recording;
    private Field search;
    private String query = "";
    private boolean dirty;
    // Layout in GUI pixels, computed in init.
    private int px, py, pw, ph, cx, cw, vy, vh;
    private double scroll, target;
    private long lastFrame;
    private int contentHeight;
    private boolean draggingBar;
    private double barGrab;
    private Node pressed;
    private Field focused;
    private Modal modal;
    private Text toast;
    private long toastUntil;

    public ModularCircuitScreen(Screen parent, FeatureManager manager) {
        super(Text.literal("Modular Circuit"));
        this.parent = parent;
        this.manager = manager;
    }

    private static Text t(String key, Object... args) { return Text.translatable("mc.gui." + key, args); }
    private static Text name(Feature f) { return Text.translatable("mc.feature." + f.id() + ".name"); }
    private static Text desc(Feature f) { return Text.translatable("mc.feature." + f.id() + ".description"); }

    // ======================================================================================================
    // Layout and rebuild
    // ======================================================================================================

    @Override protected void init() {
        Blur.enabled = manager.uiBlur();
        byId.clear();
        for (Feature f : manager.features()) byId.put(f.id(), f);
        bindings.clear();
        bindings.add(new Binding(null, t("menuKey"), manager::menuKey, FeatureManager.DEFAULT_MENU, manager::setMenuKey));
        bindings.add(new Binding(null, t("masterKey"), manager::masterKey, FeatureManager.DEFAULT_MASTER, manager::setMasterKey));
        for (Feature f : manager.features())
            bindings.add(new Binding(f, name(f), () -> manager.key(f), f.defaultKey(), v -> manager.setKey(f, v)));
        if (!pages().contains(page)) page = Catalog.CATEGORIES.get(0);

        // A narrow centered panel reads cleaner than one stretched across a wide window.
        pw = Math.min(width - 16, 420);
        ph = Math.min(height - 16, 320);
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        cx = px + PAD + 2;
        cw = pw - 2 * PAD - 4;
        vy = py + 44;
        vh = ph - 44 - PAD;

        chrome.clear();
        var field = new TextFieldWidget(textRenderer, 0, 0, 100, 10, t("search"));
        field.setMaxLength(128);
        field.setText(query);
        field.setPlaceholder(Text.literal(t("search_hint").getString()).withColor(Theme.FAINT));
        field.setChangedListener(value -> { query = value; dirty = true; target = 0; });
        search = new Field(field);
        int right = px + pw - PAD;
        var master = new Switch(manager::master, () -> manager.setMaster(!manager.master()));
        master.tip(() -> List.of(t("master"), t("master_hint")));
        place(master, right - 18, py + 8, 18, 10);
        place(new Button((Text) null, Icon.RESET, this::confirmResetPage).style(Style.GHOST).tip(t("resetPage_hint")),
                right - 18 - 18, py + 7, 12, 12);
        int searchW = Math.min(130, pw / 3);
        place(search, right - 40 - searchW, py + 7, searchW, 12);
        // Text tabs; the key list sits on the right. Padding shrinks so long labels (English) still fit.
        int labels = 0;
        for (String id : pages()) labels += textRenderer.getWidth(pageLabel(id).getString());
        int pad = Math.max(4, Math.min(12, (right - cx - 12 - labels) / pages().size()));
        int x = cx;
        for (String id : Catalog.CATEGORIES) x = tab(id, x, pad);
        int ux = right;
        for (String id : List.of("keys")) {
            int w = textRenderer.getWidth(pageLabel(id).getString()) + pad;
            ux -= w;
            tabAt(id, ux, w);
        }
        double saved = SCROLL.getOrDefault(page, 0.0);
        rebuild();
        scroll = target = Math.min(saved, maxScroll());
        lastFrame = Util.getMeasuringTimeNano();
    }

    private int tab(String id, int x, int pad) {
        int w = textRenderer.getWidth(pageLabel(id).getString()) + pad;
        tabAt(id, x, w);
        return x + w;
    }

    private void tabAt(String id, int x, int w) {
        place(new Tab(id), x, py + 26, w, 14);
    }

    /** Text tab: muted label, bright with an accent underline when current. */
    private final class Tab extends Node {
        final String id;
        Tab(String id) { this.id = id; }
        boolean current() { return page.equals(id) && query.isBlank(); }
        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            boolean hover = over(mx, my), cur = current();
            String label = pageLabel(id).getString();
            Theme.text(ctx, label, x + (w - textRenderer.getWidth(label)) / 2, y + 3, cur ? Theme.TEXT : hover ? Theme.TEXT : Theme.MUTED);
            if (cur) ctx.fill(x + 2, y + h - 2, x + w - 2, y + h - 1, Theme.ACCENT);
        }
        @Override public boolean click(double mx, double my, int button) {
            if (button != 0 || !over(mx, my)) return false;
            openPage(id);
            return true;
        }
    }

    private void place(Node n, int x, int y, int w, int h) { n.x = x; n.y = y; n.w = w; n.h = h; chrome.add(n); }

    private List<String> pages() {
        var out = new ArrayList<>(Catalog.CATEGORIES);
        out.add("keys");
        return out;
    }

    private Text pageLabel(String id) {
        if (id.equals("keys")) return t("page." + id);
        return Text.translatable("mc.category." + id);
    }

    private void openPage(String id) {
        SCROLL.put(page, target);
        page = id;
        query = "";
        search.widget.setText("");
        search.widget.setFocused(false);
        if (focused == search) focused = null;
        dirty = true;
        target = scroll = SCROLL.getOrDefault(id, 0.0);
    }

    private String categoryOf(Feature f) { return Catalog.category(f, byId); }

    /** Top-level listed features of a tab, in catalog order. */
    private List<Feature> topLevel(String category) {
        var out = new ArrayList<Feature>();
        for (Feature f : byId.values())
            if (f.listed() && f.parentId().isEmpty() && categoryOf(f).equals(category)) out.add(f);
        out.sort(Comparator.comparingInt(Catalog::order));
        return out;
    }

    private List<Feature> children(Feature f) {
        var out = new ArrayList<Feature>();
        for (Feature c : byId.values()) if (f.id().equals(c.parentId())) out.add(c);
        return out;
    }

    private boolean matches(String text) {
        return text.toLowerCase(Locale.ROOT).contains(query.strip().toLowerCase(Locale.ROOT));
    }

    private boolean settingMatch(Feature f, Setting<?> s) { return matches(label(f, s).getString() + " " + s.id()); }

    private boolean anySettingMatch(Feature f) {
        if (f instanceof VisualDisplay && matches(t("hotbar_fields").getString())) return true;
        return f.settings().stream().anyMatch(s -> !s.id().startsWith("line_") && !s.id().equals("layout") && settingMatch(f, s));
    }

    private boolean selfMatch(Feature f) { return matches(name(f).getString() + " " + desc(f).getString() + " " + f.id()); }

    /** Whether f or anything under it matches the search; settings only when the query is not blank. */
    private boolean deepMatch(Feature f) {
        if (query.isBlank() || selfMatch(f) || anySettingMatch(f)) return true;
        for (Feature c : children(f)) if (selfMatch(c) || anySettingMatch(c)) return true;
        return false;
    }

    private boolean modifiedDeep(Feature f) {
        if (manager.modified(f)) return true;
        for (Feature c : children(f)) if (manager.modified(c)) return true;
        return false;
    }

    private void rebuild() {
        dirty = false;
        lines.clear();
        boolean searching = !query.isBlank();
        if (!searching && page.equals("keys")) keysPage();
        else {
            var all = new ArrayList<>(searching ? Catalog.CATEGORIES : List.of(page));
            if (searching) for (Feature f : byId.values()) if (!all.contains(categoryOf(f))) all.add(categoryOf(f));
            for (String category : all) listCategory(category, searching);
            if (!searching && page.equals("general") || searching && matches(t("interface").getString() + " " + t("blur").getString()))
                interfaceLines();
            if (lines.isEmpty()) lines.add(new TextLine(t(searching ? "no_results" : "empty"), Theme.MUTED, 0, false));
        }
        int y = 0;
        for (Line line : lines) { line.top = y; y += line.height + line.gap; }
        contentHeight = y + 2;
        target = Math.min(target, maxScroll());
    }

    private void listCategory(String category, boolean header) {
        var shown = new ArrayList<Line>();
        int lastRun = Integer.MIN_VALUE;
        for (Feature f : topLevel(category)) {
            if (!deepMatch(f)) continue;
            int run = Catalog.run(f);
            // A small gap between runs of related features replaces group headers.
            if (!shown.isEmpty() && run != lastRun && !header) shown.get(shown.size() - 1).gap += 6;
            lastRun = run;
            featureLines(shown, f, 0);
        }
        if (shown.isEmpty()) return;
        if (header) lines.add(new HeaderLine(Text.translatable("mc.category." + category)));
        lines.addAll(shown);
    }

    /** A feature row and, when expanded, its description, key, settings and children in one block. */
    private void featureLines(List<Line> out, Feature f, int depth) {
        out.add(new FeatureLine(f, depth));
        boolean searching = !query.isBlank();
        boolean narrow = searching && !selfMatch(f);
        boolean open = OPEN.contains("f:" + f.id()) || searching && (anySettingMatch(f)
                || children(f).stream().anyMatch(c -> selfMatch(c) || anySettingMatch(c)));
        if (!open) return;
        int inner = depth + 1;
        int start = out.size();
        out.add(new TextLine(desc(f), Theme.FAINT, inner, true));
        out.add(new KeyModeLine(f, inner));
        if (f instanceof SettingsScreenProvider custom)
            out.add(new ActionLine(custom.settingsScreenLabel() != null ? custom.settingsScreenLabel() : t("custom_settings"), t("open"),
                    () -> client.setScreen(custom.settingsScreen(this)), inner));
        settingLines(out, f, inner, narrow);
        if (f instanceof VisualDisplay display) layoutLines(out, display, inner, narrow);
        for (Feature c : children(f)) {
            if (narrow && !selfMatch(c) && !anySettingMatch(c)) continue;
            featureLines(out, c, inner);
        }
        out.add(new FooterLine(f, inner));
        // Lines of one block touch so their backgrounds read as one card; the last one leaves a gap.
        for (int i = start; i < out.size(); i++) { out.get(i).block = true; out.get(i).gap = 0; }
        out.get(out.size() - 1).gap = 4;
        if (start > 0) out.get(start - 1).gap = 0;
    }

    private static final List<String> SECTION_ORDER = List.of("general", "route", "timing", "appearance", "advanced");

    private void settingLines(List<Line> out, Feature f, int depth, boolean narrow) {
        var bySection = new LinkedHashMap<String, List<Setting<?>>>();
        for (Setting<?> s : f.settings()) {
            if (f instanceof VisualDisplay && (s.id().startsWith("hud_") || s.id().startsWith("line_") || s.id().equals("layout"))) continue;
            if (narrow && !settingMatch(f, s)) continue;
            bySection.computeIfAbsent(Catalog.section(f, s), k -> new ArrayList<>()).add(s);
        }
        var sections = new ArrayList<>(bySection.keySet());
        sections.sort(Comparator.comparingInt(k -> SECTION_ORDER.contains(k) ? SECTION_ORDER.indexOf(k) : 2));
        for (String section : sections) {
            // Basic settings show directly; every other section is folded behind one quiet line.
            boolean collapsible = !section.equals("general");
            String key = "s:" + f.id() + ":" + section;
            boolean open = !collapsible || OPEN.contains(key) || narrow;
            if (collapsible) out.add(new SectionLine(section, key, open, bySection.get(section).size(), depth));
            if (open) for (Setting<?> s : bySection.get(section)) out.add(new SettingLine(f, s, depth));
        }
    }

    private void layoutLines(List<Line> out, VisualDisplay display, int depth, boolean narrow) {
        if (narrow && !matches(t("hotbar_fields").getString())) return;
        String key = "s:" + display.id() + ":layout";
        boolean open = OPEN.contains(key) || narrow;
        out.add(new SectionLine("layout", key, open, display.order().size(), depth));
        if (!open) return;
        out.add(new ActionLine(t("layout_hint"), t("layout_reset"), () -> { display.resetLayout(); dirty = true; }, depth));
        for (String id : display.order()) out.add(new LayoutLine(display, id, depth));
    }

    private void keysPage() {
        lines.add(new TextLine(t("keys_hint"), Theme.FAINT, 0, false));
        lines.add(new HeaderLine(t("general_keys")));
        for (Binding b : bindings) if (b.feature == null) lines.add(new KeyLine(b));
        for (String category : Catalog.CATEGORIES) {
            var rows = new ArrayList<Line>();
            var sorted = new ArrayList<Binding>();
            for (Binding b : bindings) if (b.feature != null && categoryOf(b.feature).equals(category)) sorted.add(b);
            sorted.sort(Comparator.comparingInt(b -> Catalog.order(b.feature.parentId().isEmpty() ? b.feature : byId.getOrDefault(b.feature.parentId(), b.feature))));
            for (Binding b : sorted) rows.add(new KeyLine(b));
            if (rows.isEmpty()) continue;
            lines.add(new HeaderLine(Text.translatable("mc.category." + category)));
            lines.addAll(rows);
        }
    }

    /** Screen-wide switches that belong to no feature, listed at the end of the General tab. */
    private void interfaceLines() {
        if (!lines.isEmpty()) lines.get(lines.size() - 1).gap += 6;
        lines.add(new HeaderLine(t("interface")));
        lines.add(new SwitchLine(t("blur"), t("blur_hint"), manager::uiBlur, () -> { manager.setUiBlur(!manager.uiBlur()); Blur.enabled = manager.uiBlur(); }));
    }

    private double maxScroll() { return Math.max(0, contentHeight - vh); }

    // ======================================================================================================
    // Lines
    // ======================================================================================================

    private abstract class Line {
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
    private static int right(Node n, int right, int y, int w, int h) {
        n.x = right - w; n.y = y + (ROW - h) / 2; n.w = w; n.h = h;
        return n.x - 4;
    }

    private final class HeaderLine extends Line {
        final Text text;
        HeaderLine(Text text) { this.text = text; height = 14; gap = 2; }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            Theme.text(ctx, text.getString(), x + 4, y + 5, Theme.FAINT);
        }
    }

    private final class TextLine extends Line {
        final Text text;
        final int color;
        TextLine(Text text, int color, int depth, boolean block) {
            this.text = text; this.color = color; this.depth = depth; this.block = block;
            int width = Math.max(60, cw - 8 - depth * 8 - 12);
            height = Math.max(12, textRenderer.wrapLines(text, width).size() * 10 + 4);
            gap = block ? 0 : 4;
        }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            var wrapped = textRenderer.wrapLines(text, Math.max(60, w - 12));
            for (int i = 0; i < wrapped.size(); i++) ctx.drawText(textRenderer, wrapped.get(i), x + 6, y + 3 + i * 10, color, false);
        }
    }

    private final class FeatureLine extends Line {
        final Feature f;
        final Node main;
        FeatureLine(Feature f, int depth) {
            this.f = f; this.depth = depth;
            if (f instanceof ToggleFeature) {
                main = new Switch(() -> manager.enabled(f), () -> manager.setEnabled(f, !manager.enabled(f)));
                main.tip(() -> List.of(manager.enabled(f) ? t(manager.active(f) ? "state_running" : "state_waiting") : t("state_off")));
            } else if (f instanceof ActionFeature) {
                main = new Button(t("run"), null, () -> manager.trigger(f)).tip(() -> List.of(!manager.master() ? t("paused")
                        : f.requiresWorld() && client.world == null ? t("world") : t("open_hint")));
            } else {
                main = null;
            }
            if (main != null) nodes.add(main);
        }
        void toggle() {
            if (f instanceof SettingsScreenProvider custom && children(f).isEmpty() && f.settings().isEmpty()) {
                client.setScreen(custom.settingsScreen(ModularCircuitScreen.this));
                return;
            }
            String k = "f:" + f.id();
            if (!OPEN.remove(k)) OPEN.add(k);
            dirty = true;
        }
        @Override void layout(int x, int y, int w) {
            if (main instanceof Switch) right(main, x + w - 4, y, 18, 10);
            else if (main != null) {
                right(main, x + w - 4, y, Math.max(28, textRenderer.getWidth(t("run").getString()) + 10), 12);
                main.enabled = manager.master() && (!f.requiresWorld() || client.world != null);
            }
        }
        private int edge(int x, int w) { return main == null ? x + w - 4 : main.x - 6; }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            boolean hover = mx >= x && mx < x + w && my >= y && my < y + height;
            boolean open = OPEN.contains("f:" + f.id());
            if (open || hover) Theme.round(ctx, x, y, w, height, open && !hover ? Theme.alpha(Theme.RAISED, 0x70) : Theme.alpha(Theme.HOVER, 0x90));
            boolean on = f instanceof ToggleFeature && manager.enabled(f);
            String key = manager.key(f);
            int limit = edge(x, w);
            // Bound key in faint text before the control, like a menu accelerator.
            if (!key.isBlank()) {
                String k = Theme.fit(key.replace(",", "+"), Math.min(90, w / 4));
                int kw = textRenderer.getWidth(k);
                if (limit - kw - 40 > x + 8) { Theme.text(ctx, k, limit - kw, y + 4, Theme.FAINT); limit -= kw + 8; }
            }
            String title = Theme.fit(name(f).getString(), limit - (x + 6) - 6);
            Theme.text(ctx, title, x + 6, y + 4, on || open || hover ? Theme.TEXT : Theme.MUTED);
            if (modifiedDeep(f)) dot(ctx, x + 9 + textRenderer.getWidth(title), y + 7);
        }
        @Override List<Text> tip(int mx, int my) {
            if (main != null && mx > main.x - 4) return null;
            return List.of(name(f), desc(f), t("row_hint"));
        }
        @Override boolean click(double mx, double my, int button) {
            if (button == 0) { toggle(); return true; }
            return false;
        }
    }

    private Button keyButton(Binding b) {
        var button = new Button(() -> {
            String value = b.value.get();
            Text key = value.isBlank() ? t("unbound") : Text.literal(value.replace(",", " + "));
            return conflicts(b).isEmpty() ? key : Text.literal("! " + key.getString()).withColor(Theme.DANGER);
        }, null, () -> { recording = b; chord.clear(); }).secondary(() -> { b.write.accept(""); dirty = true; });
        button.tip(() -> {
            String used = conflicts(b);
            return used.isEmpty() ? List.of(t("key_hint")) : List.of(t("conflict", used), t("key_hint"));
        });
        return button;
    }

    private String conflicts(Binding bind) {
        String value = bind.value.get();
        if (value.isBlank()) return "";
        String used = bindings.stream().filter(o -> o != bind && FeatureManager.sameKeys(value, o.value.get()))
                .map(o -> o.label.getString()).collect(Collectors.joining(", "));
        if (manager.usedByCommand(value))
            used = (used.isEmpty() ? "" : used + ", ") + Text.translatable("mc.feature.command_keys.name").getString();
        return used;
    }

    private boolean bindingChanged(Binding b) {
        return !b.initial.equals(b.value.get()) || b.feature != null && !manager.mode(b.feature).equals(b.feature.triggerModes().get(0));
    }

    private Cycler modeCycler(Feature f) {
        var modes = f.triggerModes();
        var c = new Cycler(() -> t("mode." + manager.mode(f)), step -> {
            int i = modes.indexOf(manager.mode(f));
            manager.setMode(f, modes.get(Math.floorMod(i + step, modes.size())));
        });
        c.tip(() -> List.of(t("mode_hint." + manager.mode(f))));
        c.enabled = modes.size() > 1;
        return c;
    }

    /** Small square marking a value changed from its default. */
    private static void dot(DrawContext ctx, int x, int y) { ctx.fill(x, y, x + 2, y + 2, Theme.alpha(Theme.ACCENT, 0xD0)); }

    /** Paints the block background behind an expanded feature's lines. */
    private void blockBackground(DrawContext ctx, Line line, int y) {
        int x = cx + (line.depth - 1) * 8;
        Theme.round(ctx, x, y, cw - 8 - (line.depth - 1) * 8, line.height + line.gap, Theme.alpha(Theme.RAISED, 0x70));
    }

    private final class KeyModeLine extends Line {
        final Node key, mode;
        KeyModeLine(Feature f, int depth) {
            this.depth = depth;
            Binding b = bindings.stream().filter(x -> x.feature == f).findFirst().orElseThrow();
            key = keyButton(b);
            nodes.add(key);
            var modes = f.triggerModes();
            mode = modes.size() > 1 ? modeCycler(f) : null;
            if (mode != null) nodes.add(mode);
        }
        @Override void layout(int x, int y, int w) {
            int r = x + w - 6;
            if (mode != null) r = right(mode, r, y, 64, 12);
            right(key, r, y, Math.min(110, Math.max(60, w / 4)), 12);
        }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            Theme.text(ctx, Theme.fit(t("trigger").getString(), key.x - x - 10), x + 6, y + 4, Theme.MUTED);
        }
    }

    private final class ActionLine extends Line {
        final Text label, action;
        final Node button;
        ActionLine(Text label, Text action, Runnable run, int depth) {
            this.label = label; this.action = action; this.depth = depth;
            button = new Button(action, null, run);
            nodes.add(button);
        }
        @Override void layout(int x, int y, int w) { right(button, x + w - 6, y, Math.max(44, textRenderer.getWidth(action.getString()) + 12), 12); }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            Theme.text(ctx, Theme.fit(label.getString(), button.x - x - 10), x + 6, y + 4, Theme.MUTED);
        }
    }

    /** Help and reset links at the bottom of an expanded block. */
    private final class FooterLine extends Line {
        final Feature f;
        final Button help, reset;
        FooterLine(Feature f, int depth) {
            this.f = f; this.depth = depth; height = 14;
            help = new Button(t("help_link"), null, () -> client.setScreen(new FeatureHelp(ModularCircuitScreen.this, f, manager.key(f))))
                    .style(Style.GHOST);
            reset = new Button(t("reset_link"), null, () -> confirm(t("reset_feature", name(f)), () -> resetGroup(f))).style(Style.GHOST);
            reset.tip(t("reset"));
            nodes.addAll(List.of(help, reset));
        }
        @Override void layout(int x, int y, int w) {
            int r = x + w - 4;
            r = right(reset, r, y - 1, textRenderer.getWidth(t("reset_link").getString()) + 8, 12);
            right(help, r, y - 1, textRenderer.getWidth(t("help_link").getString()) + 8, 12);
            reset.enabled = modifiedDeep(f);
        }
    }

    private final class SectionLine extends Line {
        final String section, key;
        final boolean open;
        final int count;
        SectionLine(String section, String key, boolean open, int count, int depth) {
            this.section = section; this.key = key; this.open = open; this.count = count; this.depth = depth;
            height = 14;
        }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            boolean hover = mx >= x && mx < x + w && my >= y && my < y + height;
            int color = hover ? Theme.TEXT : Theme.FAINT;
            Theme.icon(ctx, open ? Icon.DOWN : Icon.RIGHT, x + 4, y + 3, color);
            String title = t("section_" + section).getString() + (open ? "" : "  " + count);
            Theme.text(ctx, title, x + 16, y + 3, color);
        }
        @Override boolean click(double mx, double my, int button) {
            if (button != 0) return false;
            if (!OPEN.remove(key)) OPEN.add(key);
            dirty = true;
            return true;
        }
    }

    private Text label(Feature f, Setting<?> s) { return Text.translatable("mc.feature." + f.id() + "." + s.id()); }

    /** Label without a trailing range such as "(0.2-2.5 b/t)", which the slider and tooltip already show. */
    private static String shortLabel(String label) {
        return label.replaceAll("\\s*[(（][^()（）]*\\d[^()（）]*[)）]\\s*$", "");
    }

    private static String number(double v) {
        return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }

    private final class SettingLine extends Line {
        final Feature f;
        final Setting<?> s;
        final List<Node> controls = new ArrayList<>();
        final boolean locked;
        final Text reason;
        Field field;

        SettingLine(Feature f, Setting<?> s, int depth) {
            this.f = f; this.s = s; this.depth = depth;
            boolean unavailable = client.world != null && client.getServer() == null &&
                    (f.id().equals("signal_path") && Set.of("order", "lifetime", "measured", "micro", "local_lifetime").contains(s.id())
                            || f.id().equals("tick_priority") && s.id().equals("queue"));
            boolean managed = Visuals.sharedRange(f) && VisualDisplay.managesRange() && (s.id().equals("pointed") || s.id().equals("radius"));
            locked = unavailable || managed;
            reason = managed ? t("managed_range") : t("local_only");
            if (locked) controls.add(new Label(() -> reason, () -> Theme.FAINT));
            else build();
            nodes.addAll(controls);
        }

        private void set(String value) {
            if (s.parse(value)) manager.changed();
        }

        private void build() {
            switch (s.type()) {
                case BOOLEAN -> controls.add(new Switch(() -> (Boolean) s.get(), () -> set(Boolean.toString(!(Boolean) s.get()))));
                case ENUM -> {
                    var choices = s.choices();
                    controls.add(new Cycler(() -> Text.translatableWithFallback("mc.feature." + f.id() + "." + s.id() + "." + s.text(), s.text()),
                            step -> set(choices.get(Math.floorMod(choices.indexOf(s.text()) + step, choices.size())))));
                }
                case INTEGER, DOUBLE -> {
                    boolean integer = s.type() == Setting.Type.INTEGER;
                    double span = s.max() - s.min();
                    int decimals = integer ? 0 : span <= .5 ? 3 : span <= 10 ? 2 : 1;
                    if (!Double.isNaN(s.min())) {
                        controls.add(new Slider(() -> ((Number) s.get()).doubleValue(), v -> {
                            set(integer ? Long.toString(Math.round(v)) : number(v));
                            syncField();
                        }, s.min(), s.max(), decimals));
                    }
                    controls.add(field(40));
                }
                case COLOR -> {
                    controls.add(new Swatch(s::text));
                    controls.add(field(60));
                }
                default -> controls.add(field(-1));
            }
        }

        private Field field(int width) {
            var widget = new TextFieldWidget(textRenderer, 0, 0, Math.max(20, width), 10, label(f, s));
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

        void syncField() {
            if (field != null && !field.widget.isFocused() && !field.widget.getText().equals(s.text())) field.widget.setText(s.text());
        }

        @Override void layout(int x, int y, int w) {
            int r = x + w - 6;
            syncField();
            for (int i = controls.size() - 1; i >= 0; i--) {
                Node n = controls.get(i);
                int width = n instanceof Switch ? 18 : n instanceof Cycler ? Math.min(110, Math.max(72, w / 4))
                        : n instanceof Slider ? Math.min(90, Math.max(50, w / 5)) : n instanceof Swatch ? 12
                        : n instanceof Label ? Math.min(160, textRenderer.getWidth(reason.getString()) + 4)
                        : n.w > 0 ? n.w : Math.min(180, Math.max(90, w / 3));
                r = right(n, r, y, width, n instanceof Switch ? 10 : 12);
            }
        }

        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            int limit = controls.get(0).x - x - 14;
            String text = shortLabel(label(f, s).getString());
            String shown = Theme.fit(text, limit);
            Theme.text(ctx, shown, x + 6, y + 4, Theme.MUTED);
            // Changed from default: a small accent dot instead of recoloring the whole label.
            if (s.modified()) dot(ctx, x + 9 + textRenderer.getWidth(shown), y + 7);
        }

        @Override List<Text> tip(int mx, int my) {
            if (mx > controls.get(0).x - 4) return null;
            var out = new ArrayList<Text>();
            out.add(label(f, s));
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
            return out;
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
        LayoutLine(VisualDisplay display, String id, int depth) {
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
            up = new Button((Text) null, Icon.UP, () -> { display.move(id, -1); dirty = true; }).style(Style.GHOST).tip(t("move_up"));
            down = new Button((Text) null, Icon.DOWN_ARROW, () -> { display.move(id, 1); dirty = true; }).style(Style.GHOST).tip(t("move_down"));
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

    private final class KeyLine extends Line {
        final Binding b;
        final Node key, mode;
        KeyLine(Binding b) {
            this.b = b;
            key = keyButton(b);
            mode = b.feature == null || b.feature.triggerModes().size() < 2 ? null : modeCycler(b.feature);
            nodes.add(key);
            if (mode != null) nodes.add(mode);
        }
        @Override void layout(int x, int y, int w) {
            int r = x + w - 4;
            if (mode != null) r = right(mode, r, y, 64, 12);
            else r -= 68;
            right(key, r, y, Math.min(110, Math.max(64, w / 4)), 12);
        }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            boolean hover = mx >= x && mx < x + w && my >= y && my < y + height;
            if (hover) Theme.round(ctx, x, y, w, height, Theme.alpha(Theme.HOVER, 0x90));
            String shown = Theme.fit(b.label.getString(), key.x - x - 16);
            Theme.text(ctx, shown, x + 6, y + 4, Theme.TEXT);
            if (bindingChanged(b)) dot(ctx, x + 9 + textRenderer.getWidth(shown), y + 7);
        }
        @Override List<Text> tip(int mx, int my) { return mx < key.x ? List.of(b.label, t("key_reset_hint")) : null; }
        @Override boolean click(double mx, double my, int button) {
            if (button != 1) return false;
            b.write.accept(b.initial);
            if (b.feature != null) manager.setMode(b.feature, b.feature.triggerModes().get(0));
            return true;
        }
    }

    private final class SwitchLine extends Line {
        final Text label, hint;
        final Node toggle;
        SwitchLine(Text label, Text hint, BooleanSupplier get, Runnable flip) {
            this.label = label; this.hint = hint;
            toggle = new Switch(get, flip);
            nodes.add(toggle);
        }
        @Override void layout(int x, int y, int w) { right(toggle, x + w - 4, y, 18, 10); }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            Theme.text(ctx, Theme.fit(label.getString(), toggle.x - x - 12), x + 6, y + 4, Theme.TEXT);
        }
        @Override List<Text> tip(int mx, int my) { return List.of(label, hint); }
    }

    // ======================================================================================================
    // Actions
    // ======================================================================================================

    private void resetGroup(Feature owner) {
        manager.reset(owner);
        for (var f : manager.features()) if (owner.id().equals(f.parentId())) manager.reset(f);
        dirty = true;
    }

    private void confirmResetPage() {
        var targets = new ArrayList<Feature>();
        for (Line line : lines) if (line instanceof FeatureLine fl && fl.depth == 0 && modifiedDeep(fl.f)) targets.add(fl.f);
        if (targets.isEmpty()) { notice(t("nothing_to_reset")); return; }
        confirm(t("warning", targets.size()), () -> targets.forEach(this::resetGroup));
    }

    private void notice(Text text) { toast = text; toastUntil = Util.getMeasuringTimeMs() + 3000; }

    private void confirm(Text message, Runnable yes) { modal = new Modal(message, yes); }

    /** Centered confirmation dialog; blocks all other input while open. */
    private final class Modal {
        final Text message;
        final Button ok, cancel;
        Modal(Text message, Runnable yes) {
            this.message = message;
            ok = new Button(t("confirm_yes"), null, () -> { modal = null; yes.run(); }).style(Style.PRIMARY);
            cancel = new Button(t("cancel"), null, () -> modal = null);
        }
        void render(DrawContext ctx, int mx, int my, float delta) {
            ctx.getMatrices().push();
            ctx.getMatrices().translate(0, 0, 300);
            ctx.fill(0, 0, width, height, 0x80050609);
            int w = Math.min(240, width - 40);
            var wrapped = textRenderer.wrapLines(message, w - 20);
            int h = 36 + wrapped.size() * 10;
            int x = (width - w) / 2, y = (height - h) / 2;
            Theme.round(ctx, x, y, w, h, Theme.SURFACE);
            Theme.outline(ctx, x, y, w, h, Theme.BORDER);
            for (int i = 0; i < wrapped.size(); i++) ctx.drawText(textRenderer, wrapped.get(i), x + 10, y + 10 + i * 10, Theme.TEXT, false);
            cancel.x = x + w - 108; cancel.y = y + h - 20; cancel.w = 48; cancel.h = 12;
            ok.x = x + w - 56; ok.y = y + h - 20; ok.w = 48; ok.h = 12;
            cancel.render(ctx, mx, my, delta);
            ok.render(ctx, mx, my, delta);
            ctx.getMatrices().pop();
        }
    }

    // ======================================================================================================
    // Rendering
    // ======================================================================================================

    @Override public void tick() {
        if (dirty && recording == null) rebuild();
    }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        Theme.backdrop(ctx, width, height, delta);
    }

    private int barX() { return px + pw - PAD + 1; }

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        renderBackground(ctx, mx, my, delta);
        if (modal != null || recording != null) { mx = -1; my = -1; }
        long now = Util.getMeasuringTimeNano();
        double dt = Math.min(.1, (now - lastFrame) / 1e9);
        lastFrame = now;
        target = Math.max(0, Math.min(maxScroll(), target));
        scroll += (target - scroll) * (1 - Math.exp(-dt * 20));
        if (Math.abs(target - scroll) < .25) scroll = target;

        // Panel and header.
        Theme.glass(ctx, px, py, pw, ph);
        Theme.text(ctx, "Modular Circuit", px + PAD + 4, py + 9, Theme.TEXT);
        if (!manager.master()) Theme.text(ctx, t("paused").getString(), px + PAD + 10 + textRenderer.getWidth("Modular Circuit"), py + 9, Theme.DANGER);
        else Theme.text(ctx, version(), px + PAD + 10 + textRenderer.getWidth("Modular Circuit"), py + 9, Theme.FAINT);
        ctx.fill(px + PAD, py + 40, px + pw - PAD, py + 41, Theme.alpha(Theme.BORDER, 0x90));

        // Content list with clipping.
        int lw = cw - 8;
        ctx.enableScissor(cx - 2, vy, cx + cw, vy + vh);
        List<Text> tooltip = null;
        int off = (int) Math.round(scroll);
        boolean inView = my >= vy && my < vy + vh;
        for (Line line : lines) {
            int y = vy + line.top - off;
            if (y + line.height + line.gap < vy || y > vy + vh) continue;
            int indent = line.depth * 8;
            line.lx = cx + indent;
            line.lw = lw - indent;
            if (line.block) blockBackground(ctx, line, y);
            line.layout(line.lx, y, line.lw);
            line.paint(ctx, line.lx, y, line.lw, inView ? mx : -1, inView ? my : -1);
            for (Node n : line.nodes) n.render(ctx, inView ? mx : -1, inView ? my : -1, delta);
            if (inView && tooltip == null && mx >= line.lx && mx < line.lx + line.lw && my >= y && my < y + line.height) {
                for (Node n : line.nodes) if (n.over(mx, my) && n.tip != null) { tooltip = n.tip.get(); break; }
                if (tooltip == null) tooltip = line.tip(mx, my);
            }
        }
        ctx.disableScissor();

        // Scrollbar: a hairline that widens under the cursor.
        if (maxScroll() > 0) {
            boolean hover = draggingBar || mx >= barX() - 3 && mx < barX() + 5 && my >= vy && my < vy + vh;
            int bw = hover ? 3 : 2;
            int thumbH = thumbHeight();
            int thumbY = vy + (int) Math.round((vh - thumbH) * scroll / maxScroll());
            ctx.fill(barX(), vy, barX() + bw, vy + vh, Theme.alpha(Theme.BORDER, 0x70));
            ctx.fill(barX(), thumbY, barX() + bw, thumbY + thumbH, hover ? Theme.ACCENT : Theme.alpha(Theme.MUTED, 0xA0));
        }

        for (Node n : chrome) {
            n.render(ctx, mx, my, delta);
            if (tooltip == null && n.over(mx, my) && n.tip != null) tooltip = n.tip.get();
        }
        // Toast: a small pill at the bottom of the panel, only while a message is fresh.
        if (toast != null && Util.getMeasuringTimeMs() < toastUntil) {
            String text = Theme.fit(toast.getString(), pw - 40);
            int tw = textRenderer.getWidth(text) + 12;
            int tx = px + (pw - tw) / 2, ty = py + ph - 20;
            Theme.round(ctx, tx, ty, tw, 14, Theme.alpha(Theme.BG, 0xF0));
            Theme.outline(ctx, tx, ty, tw, 14, Theme.BORDER);
            Theme.text(ctx, text, tx + 6, ty + 3, Theme.SUCCESS);
        }

        if (modal != null) {
            int rx = (int) client.mouse.getX() * width / Math.max(1, client.getWindow().getWidth());
            int ry = (int) client.mouse.getY() * height / Math.max(1, client.getWindow().getHeight());
            modal.render(ctx, rx, ry, delta);
        } else if (recording != null) {
            ctx.getMatrices().push();
            ctx.getMatrices().translate(0, 0, 300);
            ctx.fill(0, 0, width, height, 0xE0050609);
            Theme.centered(ctx, recording.label.getString(), width / 2, height / 2 - 30, Theme.MUTED);
            String keys = chord.isEmpty() ? t("recording").getString() : String.join(" + ", chord);
            Theme.centered(ctx, keys, width / 2, height / 2 - 10, Theme.ACCENT);
            var wrapped = textRenderer.wrapLines(t("record"), Math.min(320, width - 40));
            for (int i = 0; i < wrapped.size(); i++)
                ctx.drawText(textRenderer, wrapped.get(i), (width - textRenderer.getWidth(wrapped.get(i))) / 2, height / 2 + 14 + i * 10, Theme.MUTED, false);
            ctx.getMatrices().pop();
        } else if (tooltip != null) {
            Theme.tooltip(ctx, tooltip, mx, my, width, height);
        }
    }

    private static String version() {
        return FabricLoader.getInstance().getModContainer("modular_circuit")
                .map(c -> c.getMetadata().getVersion().getFriendlyString().replaceAll("\\+.*", "")).orElse("");
    }

    private int thumbHeight() { return Math.max(14, (int) ((long) vh * vh / Math.max(1, contentHeight))); }

    // ======================================================================================================
    // Input
    // ======================================================================================================

    private List<Node> visibleNodes() {
        var out = new ArrayList<Node>();
        int off = (int) Math.round(scroll);
        for (Line line : lines) {
            int y = vy + line.top - off;
            if (y + line.height < vy || y > vy + vh) continue;
            out.addAll(line.nodes);
        }
        return out;
    }

    private void focus(Field field) {
        if (focused != null && focused != field) focused.widget.setFocused(false);
        focused = field;
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (recording != null) { recording = null; return true; }
        if (modal != null) {
            if (!modal.ok.click(mx, my, button)) modal.cancel.click(mx, my, button);
            return true;
        }
        for (Node n : chrome) {
            if (n.click(mx, my, button)) {
                focus(n instanceof Field f ? f : null);
                pressed = n;
                return true;
            }
        }
        // Scrollbar: drag the thumb, or jump so the thumb centers on the click.
        if (maxScroll() > 0 && button == 0 && mx >= barX() - 3 && mx < barX() + 5 && my >= vy && my < vy + vh) {
            int thumbH = thumbHeight();
            int thumbY = vy + (int) Math.round((vh - thumbH) * scroll / maxScroll());
            if (my < thumbY || my >= thumbY + thumbH) {
                target = scroll = Math.max(0, Math.min(maxScroll(), (my - vy - thumbH / 2.0) / Math.max(1, vh - thumbH) * maxScroll()));
                thumbY = vy + (int) Math.round((vh - thumbH) * scroll / maxScroll());
            }
            draggingBar = true;
            barGrab = my - thumbY;
            return true;
        }
        if (my < vy || my >= vy + vh || mx < cx - 2 || mx >= cx + cw) { focus(null); return super.mouseClicked(mx, my, button); }
        for (Node n : visibleNodes()) {
            if (n.click(mx, my, button)) {
                focus(n instanceof Field f ? f : null);
                pressed = n;
                return true;
            }
        }
        focus(null);
        int off = (int) Math.round(scroll);
        for (Line line : lines) {
            int y = vy + line.top - off;
            if (my >= y && my < y + line.height && mx >= line.lx && mx < line.lx + line.lw) return line.click(mx, my, button);
        }
        return false;
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingBar) {
            int thumbH = thumbHeight();
            double f = (my - barGrab - vy) / Math.max(1, vh - thumbH);
            target = scroll = Math.max(0, Math.min(maxScroll(), f * maxScroll()));
            return true;
        }
        if (pressed != null) { pressed.drag(mx, my); return true; }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        draggingBar = false;
        if (pressed != null) { pressed.release(); pressed = null; }
        return super.mouseReleased(mx, my, button);
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (recording != null || modal != null || vertical == 0) return false;
        // Shift + wheel adjusts the hovered slider or choice; plain wheel always scrolls the list.
        if (hasShiftDown()) for (Node n : visibleNodes()) if (n.over(mx, my) && n.scroll(vertical)) return true;
        target = Math.max(0, Math.min(maxScroll(), target - vertical * 24));
        return true;
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (recording != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) recording = null;
            else if (key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_DELETE) finishRecording("");
            else if (key > 0) {
                String token = KeybindMulti.getStorageStringForKeyCode(key);
                if (token != null && !token.isBlank()) chord.add(token);
            }
            return true;
        }
        if (modal != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) modal = null;
            else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) modal.ok.click(modal.ok.x + 1, modal.ok.y + 1, 0);
            return true;
        }
        if (focused != null && focused.widget.isFocused()) {
            if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                focused.widget.setFocused(false);
                focused = null;
                return true;
            }
            return focused.widget.keyPressed(key, scan, mods) || true;
        }
        if (key == GLFW.GLFW_KEY_F && hasControlDown()) { focusSearch(); return true; }
        if (key == GLFW.GLFW_KEY_PAGE_DOWN) { target = Math.min(maxScroll(), target + vh - 20); return true; }
        if (key == GLFW.GLFW_KEY_PAGE_UP) { target = Math.max(0, target - vh + 20); return true; }
        if (key == GLFW.GLFW_KEY_HOME) { target = 0; return true; }
        if (key == GLFW.GLFW_KEY_END) { target = maxScroll(); return true; }
        return super.keyPressed(key, scan, mods);
    }

    private void focusSearch() {
        search.widget.setFocused(true);
        focus(search);
    }

    @Override public boolean keyReleased(int key, int scan, int mods) {
        if (recording == null) return super.keyReleased(key, scan, mods);
        if (!chord.isEmpty() && chord.contains(KeybindMulti.getStorageStringForKeyCode(key))) finishRecording(String.join(",", chord));
        return true;
    }

    private void finishRecording(String keys) {
        recording.write.accept(keys);
        recording = null;
        dirty = true;
    }

    @Override public boolean charTyped(char c, int mods) {
        if (recording != null || modal != null) return true;
        if (focused != null && focused.widget.isFocused()) return focused.widget.charTyped(c, mods);
        // Typing anywhere starts a search.
        if (!Character.isISOControl(c) && c != ' ') {
            focusSearch();
            return search.widget.charTyped(c, mods);
        }
        return false;
    }

    @Override public void close() {
        if (modal != null) { modal = null; return; }
        if (!query.isBlank()) { search.widget.setText(""); return; }
        client.setScreen(parent);
    }

    @Override public void removed() {
        SCROLL.put(page, target);
        recording = null;
        manager.save();
    }

    @Override public boolean shouldPause() { return false; }
}
