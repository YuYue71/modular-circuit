package tw.yuyue.origo.gui;

import java.util.*;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.core.FeatureManager;
import tw.yuyue.origo.gui.theme.Theme;
import tw.yuyue.origo.gui.theme.Theme.Icon;
import tw.yuyue.origo.gui.theme.Ui.*;
import tw.yuyue.origo.visual.VisualDisplay;

/**
 * One quick panel of the 2.2 ClickGUI (there are FeatureManager.PANELS of them): the features pinned to it
 * (FeatureManager.pins(index)), one row each, under a header with its name that drags the panel and folds it.
 * ClickGuiPanels owns the pointer gesture and draws the panels; this class keeps the panel's content and answers
 * where things are.
 *
 * Content is one column of items at fixed offsets (feature rows, the open feature's common settings from
 * SettingRows, its [Details] button), scrolled by pixels and clipped to the body. Drawing, hit testing, the drop
 * line and the reorder all read the same item bounds. Items are rebuilt only when the pins, the open row, the
 * language, the width, the world kind or the shared range policy change, so a frame only lays out and draws.
 *
 * Depends on: FeatureManager (pins, enabled, panel place), SettingRows (the shared setting controls), Theme.
 * Used by: ClickGuiPanels. Render thread only.
 */
final class ClickGuiPanel {
    static final int HEAD = 13, ROW = 12, BLOCK = 15, MARGIN = 4, PAD = 2;

    private final FeatureManager manager;
    final int index;
    private final IntSupplier width, opacity;
    /** The name the player gave this panel, blank for the default "Quick panel N". */
    private final Supplier<String> name;

    /** One entry of the content column; top is its offset from the content top. */
    abstract static class Item {
        final Feature feature;
        int top, height;
        Item(Feature feature, int height) { this.feature = feature; this.height = height; }
    }

    /** A pinned feature: the name already fitted to the row, the description kept for the tooltip. */
    static final class FeatureItem extends Item {
        final String name;
        final boolean toggle;
        final List<Text> description;
        FeatureItem(Feature feature, String name) {
            super(feature, ROW);
            this.name = name;
            toggle = feature instanceof ToggleFeature;
            description = List.of(Text.translatable("mc.feature." + feature.id() + ".description"));
        }
    }

    /** A common setting of the open feature: a SettingRows row, which owns its controls; stacked already decided. */
    static final class SettingItem extends Item {
        final SettingRows.Row row;
        SettingItem(Feature feature, SettingRows.Row row) { super(feature, row.height); this.row = row; }
    }

    /** The [Details] button closing the open feature's block. */
    static final class DetailsItem extends Item {
        DetailsItem(Feature feature) { super(feature, BLOCK); }
    }

    private List<Item> items = List.of();
    private List<FeatureItem> features = List.of();
    private int content;

    // ---- what the items were built from ----------------------------------------------------------------------
    private List<String> builtPins = List.of();
    private String builtLanguage = "", builtOpen, builtName = "";
    /** FeatureManager.gates when the rows were built: a change of what add-ons withhold builds them again. */
    private int builtGates = -1;
    private int builtWidth = -1;
    private boolean builtRemote, builtManaged;
    private SettingRows editor;
    private Map<String, Feature> byId;
    private String title = "", empty = "", details = "";

    /** Laid out by layout() each frame: the panel box, the visible body and its scroll offset in pixels. */
    int x, y, w, h;
    private int bodyTop, view, scroll;
    /** The feature whose block is folded out (its id), or null; reveal scrolls it into view at the next layout. */
    private String open;
    private boolean reveal;

    // ---- gesture marks, set by ClickGuiPanels before each render ------------------------------------------------
    /** A gesture runs (no hover marks), the dragged row of this panel, and the drop gap shown here (or -1). */
    boolean busy;
    Item dragged;
    int drop = -1;

    ClickGuiPanel(FeatureManager manager, int index, IntSupplier width, IntSupplier opacity, Supplier<String> name) {
        this.manager = manager;
        this.index = index;
        this.width = width;
        this.opacity = opacity;
        this.name = name;
    }

    // ---- model --------------------------------------------------------------------------------------------

    /** Rebuilds the items when anything they were built from changed. Returns whether it did. */
    private boolean refresh() {
        var client = MinecraftClient.getInstance();
        var pins = manager.pins(index);
        String language = client.getLanguageManager().getLanguage(), custom = name.get();
        int wanted = width.getAsInt();
        // Locked settings depend on the world kind and on the shared range controls (see SettingRows).
        boolean remote = client.world != null && client.getServer() == null, managed = VisualDisplay.managesRange();
        if (open != null && !pins.contains(open)) open = null;
        int gates = manager.gates();
        if (pins.equals(builtPins) && language.equals(builtLanguage) && wanted == builtWidth && Objects.equals(open, builtOpen)
                && remote == builtRemote && managed == builtManaged && custom.equals(builtName) && gates == builtGates) return false;
        if (byId == null) {
            byId = new HashMap<>();
            for (Feature f : manager.features()) byId.put(f.id(), f);
        }
        if (editor == null || !language.equals(builtLanguage) || remote != builtRemote || managed != builtManaged)
            editor = new SettingRows(manager, remote);
        builtPins = List.copyOf(pins);
        builtLanguage = language;
        builtWidth = wanted;
        builtOpen = open;
        builtRemote = remote;
        builtManaged = managed;
        builtName = custom;
        builtGates = gates;
        String named = custom.isBlank() ? Text.translatable("mc.gui.quick.title_n", index + 1).getString() : custom;
        title = Theme.fit(named, wanted - 2 * MARGIN - 12);
        empty = Text.translatable("mc.gui.quick.empty").getString();
        details = Text.translatable("mc.gui.quick.details").getString();
        var list = new ArrayList<Item>();
        var rows = new ArrayList<FeatureItem>();
        int textWidth = wanted - 2 * MARGIN - 22;
        for (String id : builtPins) {
            Feature f = byId.get(id);
            // A withheld pin, or one of a feature that is not installed (an add-on removed), stays pinned but shows no row.
            if (f == null || !FeatureManager.pinnable(f) || manager.withheld(f)) continue;
            var row = new FeatureItem(f, Theme.fit(Text.translatable("mc.feature." + id + ".name").getString(), textWidth));
            list.add(row);
            rows.add(row);
            if (!id.equals(open)) continue;
            // A narrow panel puts a row's controls under its caption, so the height is known before the offsets.
            for (SettingRows.Row setting : editor.common(f)) {
                setting.stack(wanted - 2);
                list.add(new SettingItem(f, setting));
            }
            list.add(new DetailsItem(f));
        }
        int top = 0;
        for (Item item : list) { item.top = top; top += item.height; }
        items = list;
        features = rows;
        content = top;
        return true;
    }

    /**
     * Places the panel for a screen of sw x sh GUI pixels: the stored corner clamped on screen, or by default side
     * by side from the left (a new row of panels a little lower when the width runs out). When what the panel shows
     * would run off the bottom it is drawn higher, without moving the stored corner, and a body taller than the
     * screen scrolls. Returns whether the items were rebuilt, so a gesture on old items can end.
     */
    boolean layout(int sw, int sh) {
        boolean rebuilt = refresh();
        w = Math.min(builtWidth, sw - 2);
        int px = manager.panelX(index), py = manager.panelY(index);
        if (px < 0 || py < 0) {
            int columns = Math.max(1, (sw - 4) / (w + 4));
            px = 4 + index % columns * (w + 4);
            py = sh / 4 + index / columns * 2 * HEAD;
        }
        x = Math.max(0, Math.min(px, sw - w));
        boolean folded = manager.panelCollapsed(index);
        int inner = items.isEmpty() ? ROW : content;
        int body = folded ? 0 : inner + 2 * PAD;
        y = Math.max(0, Math.min(py, sh - HEAD - body));
        body = Math.min(body, sh - y - HEAD);
        h = HEAD + body;
        bodyTop = y + HEAD + PAD;
        view = Math.max(0, body - 2 * PAD);
        if (reveal && open != null) {
            // Keep the open row and as much of its block as fits; the row itself wins when both do not.
            int rowTop = -1, end = 0;
            for (Item item : items) {
                if (!item.feature.id().equals(open)) continue;
                if (rowTop < 0) rowTop = item.top;
                end = item.top + item.height;
            }
            if (rowTop >= 0) scroll = Math.min(Math.max(scroll, end - view), rowTop);
        }
        reveal = false;
        scroll = Math.max(0, Math.min(scroll, content - view));
        return rebuilt;
    }

    /** Whether the panel has rows to show (pinned features that exist now). */
    boolean used() { return !features.isEmpty(); }
    List<FeatureItem> features() { return features; }

    // ---- geometry -----------------------------------------------------------------------------------------

    /** Screen y of an item for this frame's scroll. */
    int top(Item item) { return bodyTop + item.top - scroll; }

    boolean over(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    boolean onHead(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + HEAD; }

    private boolean inBody(double mx, double my) {
        return mx >= x && mx < x + w && my >= bodyTop && my < bodyTop + view;
    }

    /** The item under the pointer, inside the visible body, or null. */
    Item itemAt(double mx, double my) {
        if (manager.panelCollapsed(index) || !inBody(mx, my)) return null;
        for (Item item : items) {
            int iy = top(item);
            if (my >= iy && my < iy + item.height) return item;
        }
        return null;
    }

    /** Whether the pointer is on the drawn [Details] button of this item, not only on its row. */
    boolean onDetails(Item item, double mx, double my) {
        int iy = top(item);
        return item instanceof DetailsItem && inBody(mx, my) && mx >= x + MARGIN && mx < x + w - MARGIN && my >= iy + 1 && my < iy + BLOCK - 1;
    }

    /** Insertion index for a dragged row: the number of feature rows whose middle is above the pointer. */
    int gapAt(double my) {
        int gap = 0;
        for (FeatureItem row : features) if (top(row) + ROW / 2.0 < my) gap++;
        return gap;
    }

    /** Scrolls by pixels, within the content. */
    void scrollBy(int pixels) { scroll = Math.max(0, Math.min(content - view, scroll + pixels)); }

    /** A header or folded panel has no visible insertion point. */
    boolean acceptsDrop(double mx, double my) {
        return !manager.panelCollapsed(index) && inBody(mx, my);
    }

    /** Scroll the receiving panel inside its edges, leaving a neutral band even in short views. */
    void edgeScroll(double my) {
        int edge = Math.min(ROW, view / 3);
        if (my < bodyTop + edge) scrollBy(-3);
        else if (my >= bodyTop + view - edge) scrollBy(3);
    }

    /** Folds the feature's block out, or in when it is already out. */
    void toggleOpen(Feature f) {
        open = f.id().equals(open) ? null : f.id();
        reveal = true;
    }

    void closeBlock() { open = null; }

    // ---- drawing ------------------------------------------------------------------------------------------

    /**
     * Draws the panel; interactive adds hover marks and the drop line of a row drag. Returns the tooltip under the
     * pointer, for ClickGuiPanels to draw above every panel, or null.
     */
    List<Text> render(DrawContext ctx, int mx, int my, boolean interactive) {
        if (!interactive) { mx = Integer.MIN_VALUE; my = Integer.MIN_VALUE; }
        int alpha = 0xFF * opacity.getAsInt() / 100;
        boolean folded = manager.panelCollapsed(index);
        Theme.box(ctx, x, y, w, h, Theme.alpha(Theme.PANEL, alpha));
        Theme.frame(ctx, x, y, w, h, Theme.alpha(drop >= 0 ? Theme.MARK : Theme.EDGE, Math.min(255, alpha + 0x20)));
        boolean onTitle = !busy && onHead(mx, my);
        int mark = Theme.markAt(x + MARGIN, y + 3);
        Theme.text(ctx, title, x + MARGIN, y + 3, onTitle ? Theme.brighter(mark) : mark);
        Theme.icon(ctx, folded ? Icon.RIGHT : Icon.DOWN, x + w - MARGIN - 9, y + 2, onTitle ? Theme.TEXT : Theme.MUTED);
        if (folded || view <= 0) return null;
        // A hairline under the header keeps the name apart from the rows now that it has no colour of its own.
        Theme.bar(ctx, x + 1, y + HEAD - 1, x + w - 1, y + HEAD, Theme.alpha(Theme.EDGE, Math.min(255, alpha + 0x20)));
        if (items.isEmpty()) {
            Theme.text(ctx, Theme.fit(empty, w - 2 * MARGIN), x + MARGIN, bodyTop + 2, Theme.FAINT);
            return null;
        }
        // Hover marks only while no gesture runs, so a drag does not light up the rows it passes.
        boolean free = !busy && inBody(mx, my);
        List<Text> tip = null;
        ctx.enableScissor(x + 1, bodyTop, x + w - 1, bodyTop + view);
        for (Item item : items) {
            int iy = top(item);
            if (iy + item.height <= bodyTop || iy >= bodyTop + view) continue;
            boolean over = free && my >= iy && my < iy + item.height;
            if (item instanceof FeatureItem row) {
                boolean on = row.toggle && manager.enabled(row.feature), isOpen = row.feature.id().equals(open);
                if (dragged == row) Theme.box(ctx, x + 1, iy, w - 2, ROW, Theme.SELECTED);
                else if (over) Theme.box(ctx, x + 1, iy, w - 2, ROW, Theme.HOVER);
                else if (isOpen) Theme.box(ctx, x + 1, iy, w - 2, ROW, Theme.alpha(Theme.RAISED, 0xC0));
                Theme.text(ctx, row.name, x + MARGIN, iy + 2, on || isOpen ? Theme.TEXT : Theme.MUTED);
                int right = x + w - MARGIN;
                // The row toggles on a click anywhere, so its check box shows the state without a hover mark.
                if (row.toggle) Theme.check(ctx, right - 10, iy + 1, on, false, true);
                else Theme.icon(ctx, Icon.RIGHT, right - 9, iy + 2, Theme.MUTED);
                if (over) tip = row.description;
            } else if (item instanceof SettingItem setting) {
                ctx.fill(x + 1, iy, x + w - 1, iy + item.height, Theme.alpha(Theme.RAISED, 0xA0));
                var row = setting.row;
                row.layout(x + 1, iy, w - 2);
                row.paint(ctx, x + 1, iy, w - 2, mx, my);
                for (Node n : row.nodes) n.render(ctx, mx, my, 0);
                if (over) {
                    for (Node n : row.nodes) if (n.tip != null && n.over(mx, my)) tip = n.tip.get();
                    if (tip == null) tip = row.tip(mx, my);
                }
            } else {
                ctx.fill(x + 1, iy, x + w - 1, iy + item.height, Theme.alpha(Theme.RAISED, 0xA0));
                Theme.control(ctx, x + MARGIN, iy + 1, w - 2 * MARGIN, BLOCK - 2, !busy && onDetails(item, mx, my), true, false);
                Theme.centered(ctx, details, x + w / 2, iy + 4, Theme.TEXT);
            }
        }
        if (drop >= 0) {
            // The gap before feature row `drop`, or after everything when it is past the last row.
            int lineY = drop < features.size() ? top(features.get(drop)) : bodyTop + content - scroll;
            lineY = Math.max(bodyTop + 1, Math.min(lineY, bodyTop + view));
            Theme.bar(ctx, x + 2, lineY - 1, x + w - 2, lineY, Theme.MARK);
        }
        ctx.disableScissor();
        if (content > view) {
            // Scroll position: a thin bar on the right edge.
            int barH = Math.max(6, view * view / content);
            int barY = bodyTop + (view - barH) * scroll / Math.max(1, content - view);
            ctx.fill(x + w - 2, barY, x + w - 1, barY + barH, Theme.alpha(Theme.MUTED, 0x90));
        }
        return tip;
    }
}
