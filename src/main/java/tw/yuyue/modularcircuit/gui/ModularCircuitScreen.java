package tw.yuyue.modularcircuit.gui;

import fi.dy.masa.malilib.hotkeys.KeybindMulti;
import static tw.yuyue.modularcircuit.gui.SettingRows.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.Collectors;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.core.CheatTier;
import tw.yuyue.modularcircuit.core.FeatureManager;
import tw.yuyue.modularcircuit.gui.theme.*;
import tw.yuyue.modularcircuit.gui.theme.Theme.Icon;
import tw.yuyue.modularcircuit.gui.theme.Ui.*;
import tw.yuyue.modularcircuit.visual.VisualDisplay;

/**
 * Main settings screen. One compact glass panel: a header (title, search, reset page, master switch), a row of
 * text tabs, and one flat scrolling list per tab. The interface switches (frosted background) close the General tab. A feature row shows only its name, its bound key and its
 * switch; clicking the row opens its description, key, settings and children in one quiet block below it.
 * Appearance and advanced settings stay folded inside that block. There is no nested group folding.
 *
 * The visible content is a list of Lines rebuilt only on structural changes (tab, search, expansion).
 * Values are read live from the features, so toggling or editing never rebuilds. Text fields persist
 * between rebuild triggers that do not touch their line.
 * Depends on: FeatureManager (all state), Catalog (placement), SettingRows and theme.Ui widgets.
 * Called by: ModularCircuit (menu key and command) and tool screens returning here.
 * Verify20 reads openPage, OPEN, target, barX, vy, vh and maxScroll by reflection: keep those names.
 * 2.2: feature rows carry a pin for the quick panel (ClickGuiPanel); reveal() opens the screen on one feature.
 */
public final class ModularCircuitScreen extends Screen implements Themed {
    // ---- state kept across openings in one session --------------------------------------------------------
    private static String page = "redstone";
    private static final Set<String> OPEN = new HashSet<>();
    private static final Map<String, Double> SCROLL = new HashMap<>();

    private static final int PAD = 6;
    private SettingRows settingRows;
    private String revealId;

    /** Open Details over the game. Resolve the pin only after init has indexed the current registry. */
    static Screen reveal(FeatureManager manager, Feature f) {
        var screen = new ModularCircuitScreen(null, manager);
        screen.revealId = f.id();
        return screen;
    }

    private final Map<String, List<Feature>> childrenByParent = new HashMap<>();
    private String versionText, pausedText;
    private int titleWidth, runWidth;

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
        // Feature registration is fixed for this screen. Keep values live but index the hierarchy once.
        settingRows = new SettingRows(manager, client.world != null && client.getServer() == null);
        versionText = version();
        pausedText = t("paused").getString();
        titleWidth = textRenderer.getWidth("Modular Circuit");
        runWidth = Math.max(28, textRenderer.getWidth(t("run").getString()) + 10);
        childrenByParent.clear();
        byId.clear();
        for (Feature f : manager.features()) byId.put(f.id(), f);
        for (Feature child : byId.values()) {
            if (!child.parentId().isEmpty())
                childrenByParent.computeIfAbsent(child.parentId(), k -> new ArrayList<>()).add(child);
        }
        conflictCache.clear();
        bindings.clear();
        bindings.add(new Binding(null, t("menuKey"), manager::menuKey, FeatureManager.DEFAULT_MENU, manager::setMenuKey));
        bindings.add(new Binding(null, t("masterKey"), manager::masterKey, FeatureManager.DEFAULT_MASTER, manager::setMasterKey));
        for (Feature f : manager.features())
            bindings.add(new Binding(f, name(f), () -> manager.key(f), f.defaultKey(), v -> manager.setKey(f, v)));
        if (revealId != null) page = SettingRows.revealTab(revealId, byId, OPEN, page);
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
        search.tip(t("search"), t("search_words"));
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
        // Only the first layout jumps to the pin. Resize and returning from a tool keep normal scrolling.
        if (revealId != null) {
            for (Line line : lines) {
                if (line instanceof FeatureLine row && row.f.id().equals(revealId)) {
                    saved = line.top;
                    break;
                }
            }
            revealId = null;
        }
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

    /** Text tab: muted label, bright with a light underline when current. */
    private final class Tab extends Node {
        final String id;
        final String label;
        final int labelWidth;
        Tab(String id) {
            this.id = id;
            label = pageLabel(id).getString();
            labelWidth = textRenderer.getWidth(label);
        }
        boolean current() { return page.equals(id) && query.isBlank(); }
        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            boolean hover = over(mx, my), cur = current();
            Theme.text(ctx, label, x + (w - labelWidth) / 2, y + 3, cur ? Theme.TEXT : hover ? Theme.TEXT : Theme.MUTED);
            if (cur) Theme.bar(ctx, x + 2, y + h - 2, x + w - 2, y + h - 1, Theme.MARK);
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
        return childrenByParent.getOrDefault(f.id(), List.of());
    }

    /** Every word of the query (split at spaces, 2.3) must occur in the text, case ignored. */
    private boolean matches(String text) {
        String hay = text.toLowerCase(Locale.ROOT);
        for (String word : query.strip().toLowerCase(Locale.ROOT).split("\\s+")) if (!hay.contains(word)) return false;
        return true;
    }

    /**
     * Common names players search by, such as xray or freecam (2.3): mc.feature.<id>.aliases of the current language,
     * empty when it has none. Each language lists the English names too, so they work whatever the language.
     */
    private static String aliases(Feature f) {
        String key = "mc.feature." + f.id() + ".aliases";
        return I18n.hasTranslation(key) ? I18n.translate(key) : "";
    }

    /**
     * Settings match by their label only (2.3): internal ids such as xray, shared by twenty "show through blocks"
     * options, buried the feature a player was looking for under them.
     */
    private boolean settingMatch(Feature f, Setting<?> s) { return matches(label(f, s).getString()); }

    private boolean anySettingMatch(Feature f) {
        if (f instanceof VisualDisplay && matches(t("hotbar_fields").getString())) return true;
        return f.settings().stream().anyMatch(s -> !s.id().startsWith("line_") && !s.id().equals("layout") && settingMatch(f, s));
    }

    private boolean selfMatch(Feature f) {
        return matches(name(f).getString() + " " + desc(f).getString() + " " + f.id() + " " + aliases(f));
    }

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
            if (!searching && page.equals("general") || searching && matches(tierWords()))
                tierLines();
            if (!searching && page.equals("general") || searching && matches(interfaceWords()))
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
        settingRows.append(out, f, inner, narrow ? this::matches : null, OPEN, () -> dirty = true);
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

    /**
     * Holder that lets SettingRows show the interface settings (FeatureManager.uiSettings) under the labels
     * mc.feature.interface.*. Never registered, so it has no row, key or pin of its own.
     */
    private record InterfaceLook(List<Setting<?>> settings) implements ActionFeature {
        public String id() { return "interface"; }
        public String category() { return "general"; }
        public boolean listed() { return false; }
        public void execute() {}
    }

    /** Holder that lets SettingRows show the cheat tier locks (FeatureManager.tierSettings) as mc.feature.cheat_tiers.*. */
    private record TierLocks(List<Setting<?>> settings) implements ActionFeature {
        public String id() { return "cheat_tiers"; }
        public String category() { return "general"; }
        public boolean listed() { return false; }
        public void execute() {}
    }

    private String tierWords() {
        var words = new StringBuilder(t("tiers").getString()).append(' ').append(t("tiers_hint").getString());
        for (Setting<?> s : manager.tierSettings()) words.append(' ').append(Text.translatable("mc.feature.cheat_tiers." + s.id()).getString());
        return words.toString();
    }

    /** Cheat tiers (2.3), before the interface section of the General tab: what the tiers mean, then the two locks. */
    private void tierLines() {
        if (!lines.isEmpty()) lines.get(lines.size() - 1).gap += 6;
        lines.add(new HeaderLine(t("tiers")));
        lines.add(new TextLine(t("tiers_hint"), Theme.MUTED, 0, false));
        settingRows.append(lines, new TierLocks(manager.tierSettings()), 0, null, OPEN, () -> dirty = true);
    }

    /** Everything the interface section answers to in a search. */
    private String interfaceWords() {
        var words = new StringBuilder(t("interface").getString()).append(' ').append(t("blur").getString());
        for (Setting<?> s : manager.uiSettings()) words.append(' ').append(Text.translatable("mc.feature.interface." + s.id()).getString());
        return words.toString();
    }

    /**
     * Screen-wide settings that belong to no feature, listed at the end of the General tab: the frosted backdrop,
     * then brightness, accent colour and rainbow (2.2) as ordinary setting rows.
     */
    private void interfaceLines() {
        if (!lines.isEmpty()) lines.get(lines.size() - 1).gap += 6;
        lines.add(new HeaderLine(t("interface")));
        lines.add(new SwitchLine(t("blur"), t("blur_hint"), manager::uiBlur, () -> { manager.setUiBlur(!manager.uiBlur()); Blur.enabled = manager.uiBlur(); }));
        settingRows.append(lines, new InterfaceLook(manager.uiSettings()), 0, null, OPEN, () -> dirty = true);
    }

    private double maxScroll() { return Math.max(0, contentHeight - vh); }

    // ======================================================================================================
    // Lines
    // ======================================================================================================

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
            for (int i = 0; i < wrapped.size(); i++) ctx.drawText(textRenderer, wrapped.get(i), x + 6, y + 3 + i * 10, color, true);
        }
    }

    /**
     * Pins a feature to one of the quick panels (2.2 ClickGUI) through the pin menu. Drawn in the mark colour while
     * pinned and faintly while its row is hovered, so unpinned rows stay quiet. Hold features and the panel itself
     * have none.
     */
    private final class Pin extends Node {
        final FeatureLine line;
        Pin(FeatureLine line) {
            this.line = line;
            tip(() -> {
                int panel = manager.panelOf(line.f);
                return List.of(panel < 0 ? Text.translatable("mc.gui.quick.pin")
                        : Text.translatable("mc.gui.quick.pinned", ClickGui.panelTitle(panel)));
            });
        }
        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            boolean pinned = manager.pinned(line.f);
            if (!pinned && !line.hovered && (pinMenu == null || pinMenu.f != line.f)) return;
            Theme.icon(ctx, Icon.PIN, x + 1, y + 1, pinned ? Theme.markAt(x, y) : over(mx, my) ? Theme.TEXT : Theme.FAINT);
        }
        @Override public boolean click(double mx, double my, int button) {
            if (button != 0 || !over(mx, my)) return false;
            pinMenu = new PinMenu(line.f, x, y + h);
            return true;
        }
    }

    /** The open pin menu, or null. It takes the next click, inside (choose) or outside (close). */
    private PinMenu pinMenu;

    /**
     * The quick panels as a small menu under a pin: each with its name and fill (a full panel cannot be chosen, the
     * current one is checked), and Unpin when the feature is pinned. Choosing moves the feature to the end of that
     * panel (FeatureManager.setPinned).
     */
    private final class PinMenu {
        static final int ENTRY = 12, WIDTH = 150;
        final Feature f;
        final int ax, ay;
        int x, y, h;
        PinMenu(Feature f, int ax, int ay) { this.f = f; this.ax = ax; this.ay = ay; }

        private int entries() { return FeatureManager.PANELS + (manager.pinned(f) ? 1 : 0); }

        /** Right-aligned under the pin, flipped above it near the bottom of the screen. */
        private void layout() {
            h = entries() * ENTRY + 4;
            x = Math.max(2, Math.min(ax + 11 - WIDTH, width - WIDTH - 2));
            y = ay + h + 2 > height ? Math.max(2, ay - 13 - h) : ay + 1;
        }

        private int entryAt(double mx, double my) {
            if (mx < x || mx >= x + WIDTH || my < y + 2 || my >= y + h - 2) return -1;
            return (int) ((my - y - 2) / ENTRY);
        }

        /** Whether entry i can be chosen: Unpin always, a panel unless it is full and not this feature's own. */
        private boolean enabled(int i) {
            if (i >= FeatureManager.PANELS) return true;
            return manager.panelOf(f) == i || manager.pinCount(i) < FeatureManager.PANEL_SIZE;
        }

        void render(DrawContext ctx, int mx, int my) {
            layout();
            ctx.getMatrices().push();
            ctx.getMatrices().translate(0, 0, 300);
            Theme.box(ctx, x, y, WIDTH, h, Theme.SURFACE);
            Theme.frame(ctx, x, y, WIDTH, h, Theme.BORDER);
            int current = manager.panelOf(f), hover = entryAt(mx, my);
            for (int i = 0; i < entries(); i++) {
                int ey = y + 2 + i * ENTRY;
                boolean on = enabled(i);
                if (i == hover && on) Theme.box(ctx, x + 2, ey, WIDTH - 4, ENTRY, Theme.HOVER);
                int color = !on ? Theme.FAINT : Theme.TEXT;
                if (i < FeatureManager.PANELS) {
                    if (i == current) Theme.icon(ctx, Icon.CHECK, x + 4, ey + 1, Theme.markAt(x + 4, ey + 1));
                    String count = manager.pinCount(i) + "/" + FeatureManager.PANEL_SIZE;
                    int cw = textRenderer.getWidth(count);
                    Theme.text(ctx, Theme.fit(ClickGui.panelTitle(i), WIDTH - 30 - cw), x + 16, ey + 2, color);
                    Theme.text(ctx, count, x + WIDTH - 6 - cw, ey + 2, Theme.FAINT);
                } else Theme.text(ctx, t("quick.unpin").getString(), x + 16, ey + 2, Theme.DANGER);
            }
            ctx.getMatrices().pop();
        }

        /** A click: inside on an available entry chooses it; anywhere, the menu closes. */
        void click(double mx, double my, int button) {
            int i = entryAt(mx, my);
            if (button != 0 || i < 0 || i >= entries() || !enabled(i)) return;
            manager.setPinned(f, i >= FeatureManager.PANELS ? -1 : i);
        }
    }

    private final class FeatureLine extends Line {
        final Feature f;
        final Node main, pin;
        final String openKey, caption;
        /** Short tier tag drawn after the title (2.3); null for vanilla assist, which needs no mark. */
        final CheatTier tier;
        private String cachedKey, shortcut, title, tag;
        private boolean cachedLock;
        private int cachedSpace, shortcutWidth, titlePixels;
        /** Set by paint, read by the Pin drawn after it. */
        boolean hovered;

        FeatureLine(Feature f, int depth) {
            openKey = "f:" + f.id();
            caption = name(f).getString();
            this.f = f; this.depth = depth;
            var level = manager.tier(f);
            tier = level == CheatTier.VANILLA ? null : level;
            if (f instanceof ToggleFeature) {
                main = new Switch(() -> manager.enabled(f), () -> manager.setEnabled(f, !manager.enabled(f)));
                main.tip(() -> List.of(!manager.unlocked(f) ? t("tier_locked_hint")
                        : manager.enabled(f) ? t(manager.active(f) ? "state_running" : "state_waiting") : t("state_off")));
            } else if (f instanceof ActionFeature) {
                main = new Button(t("run"), null, () -> manager.trigger(f)).tip(() -> List.of(!manager.master() ? t("paused")
                        : !manager.unlocked(f) ? t("tier_locked_hint") : f.requiresWorld() && client.world == null ? t("world") : t("open_hint")));
            } else {
                main = null;
            }
            if (main != null) nodes.add(main);
            pin = FeatureManager.pinnable(f) ? new Pin(this) : null;
            if (pin != null) nodes.add(pin);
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
                right(main, x + w - 4, y, runWidth, 12);
                main.enabled = manager.master() && manager.unlocked(f) && (!f.requiresWorld() || client.world != null);
            }
            if (pin != null) right(pin, main == null ? x + w - 4 : main.x - 4, y, 11, 11);
        }
        /** Right end of the title and shortcut text: left of the pin, else left of the control. */
        private int edge(int x, int w) { return pin != null ? pin.x - 4 : main == null ? x + w - 4 : main.x - 6; }
        @Override void paint(DrawContext ctx, int x, int y, int w, int mx, int my) {
            boolean hover = mx >= x && mx < x + w && my >= y && my < y + height;
            hovered = hover;
            boolean open = OPEN.contains(openKey);
            if (open || hover) Theme.box(ctx, x, y, w, height, open && !hover ? Theme.alpha(Theme.RAISED, 0x70) : Theme.alpha(Theme.HOVER, 0x90));
            boolean on = f instanceof ToggleFeature && manager.enabled(f);
            String key = manager.key(f);
            int space = edge(x, w) - x;
            // Scrolling changes absolute positions, not available width. Rebinding may change both labels.
            boolean locked = !manager.unlocked(f);
            if (!key.equals(cachedKey) || space != cachedSpace || locked != cachedLock) {
                cachedKey = key;
                cachedSpace = space;
                cachedLock = locked;
                tag = tier == null ? "" : (locked ? t("tier_locked") : Text.translatable("mc.tier.short." + tier.name().toLowerCase(Locale.ROOT))).getString();
                shortcut = key.isBlank() ? "" : Theme.fit(key.replace(",", "+"), Math.min(90, w / 4));
                shortcutWidth = textRenderer.getWidth(shortcut);
                if (space - shortcutWidth <= 48) shortcut = "";
                int limit = space - (shortcut.isEmpty() ? 0 : shortcutWidth + 8) - (tag.isEmpty() ? 0 : textRenderer.getWidth(tag) + 8);
                title = Theme.fit(caption, limit - 12);
                titlePixels = textRenderer.getWidth(title);
            }
            if (!shortcut.isEmpty()) Theme.text(ctx, shortcut, x + space - shortcutWidth, y + 4, Theme.FAINT);
            Theme.text(ctx, title, x + 6, y + 4, cachedLock ? Theme.FAINT : on || open || hover ? Theme.TEXT : Theme.MUTED);
            boolean dotted = modifiedDeep(f);
            if (dotted) dot(ctx, x + 9 + titlePixels, y + 7);
            // The tier tag follows the title (and the modified dot), faint so it reads as a note, not a control.
            if (!tag.isEmpty()) Theme.text(ctx, tag, x + 6 + titlePixels + (dotted ? 10 : 6), y + 4, cachedLock ? Theme.DANGER : Theme.FAINT);
        }
        @Override List<Text> tip(int mx, int my) {
            Node first = pin != null ? pin : main;
            if (first != null && mx > first.x - 4) return null;
            if (tier == null) return List.of(name(f), desc(f), t("row_hint"));
            return List.of(name(f), desc(f), t("tier_row", Text.translatable("mc.tier." + tier.name().toLowerCase(Locale.ROOT))), t("row_hint"));
        }
        @Override boolean click(double mx, double my, int button) {
            if (button == 0) { toggle(); return true; }
            return false;
        }
    }

    // All writes in this screen invalidate conflicts immediately, including right-click reset.
    // Returning from a command editor calls init(), which also rebuilds the binding list.
    private final Map<Binding, String> conflictCache = new IdentityHashMap<>();

    private void writeBinding(Binding b, String value) {
        b.write.accept(value);
        conflictCache.clear();
    }

    private Button keyButton(Binding b) {
        var button = new Button(() -> {
            String value = b.value.get();
            Text key = value.isBlank() ? t("unbound") : Text.literal(value.replace(",", " + "));
            return conflicts(b).isEmpty() ? key : Text.literal("! " + key.getString()).withColor(Theme.DANGER);
        }, null, () -> { recording = b; chord.clear(); }).secondary(() -> { writeBinding(b, ""); dirty = true; });
        button.tip(() -> {
            String used = conflicts(b);
            return used.isEmpty() ? List.of(t("key_hint")) : List.of(t("conflict", used), t("key_hint"));
        });
        return button;
    }

    private String conflicts(Binding bind) {
        return conflictCache.computeIfAbsent(bind, this::findConflicts);
    }

    private String findConflicts(Binding bind) {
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

    /** Paints the block background behind an expanded feature's lines. */
    private void blockBackground(DrawContext ctx, Line line, int y) {
        int x = cx + (line.depth - 1) * 8;
        Theme.box(ctx, x, y, cw - 8 - (line.depth - 1) * 8, line.height + line.gap, Theme.alpha(Theme.RAISED, 0x70));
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
            if (hover) Theme.box(ctx, x, y, w, height, Theme.alpha(Theme.HOVER, 0x90));
            String shown = Theme.fit(b.label.getString(), key.x - x - 16);
            Theme.text(ctx, shown, x + 6, y + 4, Theme.TEXT);
            if (bindingChanged(b)) dot(ctx, x + 9 + textRenderer.getWidth(shown), y + 7);
        }
        @Override List<Text> tip(int mx, int my) { return mx < key.x ? List.of(b.label, t("key_reset_hint")) : null; }
        @Override boolean click(double mx, double my, int button) {
            if (button != 1) return false;
            writeBinding(b, b.initial);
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
            // Muted like the setting rows that follow it in the interface section.
            Theme.text(ctx, Theme.fit(label.getString(), toggle.x - x - 12), x + 6, y + 4, Theme.MUTED);
        }
        @Override List<Text> tip(int mx, int my) { return List.of(label, hint); }
    }

    // ======================================================================================================
    // Actions
    // ======================================================================================================

    private void resetGroup(Feature owner) {
        conflictCache.clear();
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
            Theme.box(ctx, x, y, w, h, Theme.SURFACE);
            Theme.frame(ctx, x, y, w, h, Theme.BORDER);
            for (int i = 0; i < wrapped.size(); i++) ctx.drawText(textRenderer, wrapped.get(i), x + 10, y + 10 + i * 10, Theme.TEXT, true);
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
        int realX = mx, realY = my;
        if (modal != null || recording != null || pinMenu != null) { mx = -1; my = -1; }
        long now = Util.getMeasuringTimeNano();
        double dt = Math.min(.1, (now - lastFrame) / 1e9);
        lastFrame = now;
        target = Math.max(0, Math.min(maxScroll(), target));
        scroll += (target - scroll) * (1 - Math.exp(-dt * 20));
        if (Math.abs(target - scroll) < .25) scroll = target;

        // Panel and header.
        Theme.glass(ctx, px, py, pw, ph);
        Theme.text(ctx, "Modular Circuit", px + PAD + 4, py + 9, Theme.TEXT);
        if (!manager.master()) Theme.text(ctx, pausedText, px + PAD + 10 + titleWidth, py + 9, Theme.DANGER);
        else Theme.text(ctx, versionText, px + PAD + 10 + titleWidth, py + 9, Theme.FAINT);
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
            ctx.fill(barX(), thumbY, barX() + bw, thumbY + thumbH, hover ? Theme.markAt(barX(), thumbY) : Theme.alpha(Theme.MUTED, 0xA0));
        }

        for (Node n : chrome) {
            n.render(ctx, mx, my, delta);
            if (tooltip == null && n.over(mx, my) && n.tip != null) tooltip = n.tip.get();
        }
        // Toast: a small box at the bottom of the panel, only while a message is fresh.
        if (toast != null && Util.getMeasuringTimeMs() < toastUntil) {
            String text = Theme.fit(toast.getString(), pw - 40);
            int tw = textRenderer.getWidth(text) + 12;
            int tx = px + (pw - tw) / 2, ty = py + ph - 20;
            Theme.box(ctx, tx, ty, tw, 14, Theme.alpha(Theme.BG, 0xF0));
            Theme.frame(ctx, tx, ty, tw, 14, Theme.BORDER);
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
                ctx.drawText(textRenderer, wrapped.get(i), (width - textRenderer.getWidth(wrapped.get(i))) / 2, height / 2 + 14 + i * 10, Theme.MUTED, true);
            ctx.getMatrices().pop();
        } else if (pinMenu != null) {
            pinMenu.render(ctx, realX, realY);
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
        if (pinMenu != null) {
            pinMenu.click(mx, my, button);
            pinMenu = null;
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
        pinMenu = null; // its anchor would scroll away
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
        if (pinMenu != null && key == GLFW.GLFW_KEY_ESCAPE) { pinMenu = null; return true; }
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
        writeBinding(recording, keys);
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
        if (pinMenu != null) { pinMenu = null; return; }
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
