package tw.yuyue.origo.gui;

import java.util.*;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.core.FeatureManager;
import tw.yuyue.origo.gui.ClickGuiPanel.*;
import tw.yuyue.origo.gui.theme.Theme;
import tw.yuyue.origo.gui.theme.Ui.*;

/**
 * The quick panels of the 2.2 ClickGUI together: up to FeatureManager.PANELS panels, each drawn only while it has
 * pinned features (panel 1 alone, with a hint, when none has any). QuickPanel draws them as a HUD element (nothing
 * reacts, the camera keeps turning); ClickGuiScreen draws them while the cursor key is held and forwards the mouse
 * here. Panels may overlap: the one drawn last is on top and gets the pointer first.
 *
 * One gesture at a time over all panels: it belongs to the button that started it and to what it started on, a
 * second button is ignored until the first is released, and a click acts only when released with the same button on
 * the same row (or the same [Details] button). Left click switches a toggle or runs the feature (a tool screen opens
 * after the panels close); right click folds the row's block in or out; dragging a row moves its pin within its
 * panel or into another panel that is not full; dragging a header moves that panel and clicking it folds it.
 * Sliders keep the press until release, as in the settings screen.
 *
 * Depends on: FeatureManager (pins, enabled, trigger, panel places), ClickGuiPanel, OrigoScreen.reveal
 * (Details), Theme. Used by: ClickGui, ClickGuiScreen. Render thread only.
 */
final class ClickGuiPanels {
    private final FeatureManager manager;
    private final ClickGuiPanel[] panels = new ClickGuiPanel[FeatureManager.PANELS];
    /** Panels drawn this frame, in drawing order. */
    private final List<ClickGuiPanel> shown = new ArrayList<>();

    // ---- pointer state, only while ClickGuiScreen is open -----------------------------------------------------
    private enum Target { HEAD, FEATURE, DETAILS, NODE }
    /** Button of the gesture in progress, or -1. */
    private int button = -1;
    private Target target;
    private ClickGuiPanel owner, dropPanel;
    private Item pressed;
    private Node node;
    private boolean moved;
    private double grabX, grabY, pressX, pressY;
    /** Insertion index among dropPanel's feature rows while a row is dragged, or -1. */
    private int drop = -1;
    private double dragX, dragY;

    /** Closes the panels' screen; set by ClickGuiScreen while it is open. */
    Runnable closeScreen = () -> {};

    ClickGuiPanels(FeatureManager manager, IntSupplier width, IntSupplier opacity, IntFunction<String> names) {
        this.manager = manager;
        for (int i = 0; i < panels.length; i++) {
            int index = i;
            panels[i] = new ClickGuiPanel(manager, i, width, opacity, () -> names.apply(index));
        }
    }

    ClickGuiPanel panel(int index) { return panels[index]; }

    /** Whether any panel holds a pinned feature (with none, layout still shows the first one, empty). */
    boolean anyUsed() {
        for (ClickGuiPanel p : panels) if (p.used()) return true;
        return false;
    }

    /** Lays every panel out and picks the ones drawn; a rebuilt panel ends a gesture on its old items. */
    void layout(int sw, int sh) {
        shown.clear();
        for (ClickGuiPanel p : panels) {
            if (p.layout(sw, sh) && button >= 0 && (p == owner || p == dropPanel)) cancel();
            if (p.used()) shown.add(p);
        }
        if (shown.isEmpty()) shown.add(panels[0]);
    }

    /** Draws the panels; interactive adds hover marks, drag marks and the tooltip, above every panel. */
    void render(DrawContext ctx, int mx, int my, boolean interactive) {
        // The HUD and the cursor screen draw without a backdrop, so the interface settings are read here.
        Theme.refresh();
        List<Text> tip = null;
        for (ClickGuiPanel p : shown) {
            p.busy = button >= 0;
            p.dragged = moved && target == Target.FEATURE && p == owner ? pressed : null;
            p.drop = p == dropPanel ? drop : -1;
            var t = p.render(ctx, mx, my, interactive);
            // The topmost panel under the pointer owns the tooltip.
            if (interactive && p == top(mx, my)) tip = t;
        }
        if (tip != null) {
            var window = MinecraftClient.getInstance().getWindow();
            Theme.tooltip(ctx, tip, mx, my, window.getScaledWidth(), window.getScaledHeight());
        }
    }

    /** The topmost drawn panel under the pointer, or null. */
    private ClickGuiPanel top(double mx, double my) {
        for (int i = shown.size() - 1; i >= 0; i--) if (shown.get(i).over(mx, my)) return shown.get(i);
        return null;
    }

    // ---- pointer ------------------------------------------------------------------------------------------

    /** Mouse press from ClickGuiScreen. Returns whether a panel took it. */
    boolean press(double mx, double my, int b) {
        if (button >= 0) return true; // one gesture at a time: a second button waits for the first
        ClickGuiPanel p = top(mx, my);
        if (p == null) return false;
        pressX = mx;
        pressY = my;
        moved = false;
        drop = -1;
        dropPanel = null;
        if (p.onHead(mx, my)) {
            if (b == 0) {
                start(b, Target.HEAD, p, null);
                grabX = mx - p.x;
                grabY = my - p.y;
            }
            return true;
        }
        Item item = p.itemAt(mx, my);
        if (item instanceof SettingItem setting) {
            for (Node n : setting.row.nodes) {
                if (n.enabled && n.click(mx, my, b)) {
                    start(b, Target.NODE, p, item);
                    node = n;
                    return true;
                }
                // The panel has no color field: a left click on the swatch opens the full editor instead.
                if (n instanceof Swatch && b == 0 && n.over(mx, my)) {
                    start(b, Target.DETAILS, p, item);
                    return true;
                }
            }
            setting.row.click(mx, my, b); // right click resets the setting
            return true;
        }
        if (item instanceof FeatureItem) start(b, Target.FEATURE, p, item);
        else if (item instanceof DetailsItem && p.onDetails(item, mx, my)) start(b, Target.DETAILS, p, item);
        return true;
    }

    private void start(int b, Target t, ClickGuiPanel p, Item item) {
        button = b;
        target = t;
        owner = p;
        pressed = item;
    }

    void drag(double mx, double my, int b, int sw, int sh) {
        if (b != button) return;
        switch (target) {
            case HEAD -> {
                if (Math.abs(mx - pressX) + Math.abs(my - pressY) > 2) moved = true;
                if (moved) {
                    int nx = (int) Math.round(mx - grabX), ny = (int) Math.round(my - grabY);
                    manager.setPanel(owner.index, Math.max(0, Math.min(nx, sw - owner.w)),
                            Math.max(0, Math.min(ny, sh - ClickGuiPanel.HEAD)), manager.panelCollapsed(owner.index));
                }
            }
            case NODE -> node.drag(mx, my);
            case FEATURE -> {
                if (b != 0 || !moved && Math.abs(my - pressY) <= 4 && Math.abs(mx - pressX) <= 4) return;
                moved = true;
                dragX = mx;
                dragY = my;
                updateDrop(mx, my, false);
            }
            default -> {}
        }
    }

    /** Tick rather than mouse movement drives scrolling, including while the pointer is stationary. */
    void tickDrag() {
        if (moved && target == Target.FEATURE) updateDrop(dragX, dragY, true);
    }

    /** Only a visible body accepts a row. A full panel can still reorder its own pins. */
    private void updateDrop(double mx, double my, boolean scroll) {
        ClickGuiPanel p = top(mx, my);
        if (p != null && (!p.acceptsDrop(mx, my)
                || (p != owner && manager.pinCount(p.index) >= FeatureManager.PANEL_SIZE))) p = null;
        if (scroll && p != null) p.edgeScroll(my);
        dropPanel = p;
        drop = p == null ? -1 : p.gapAt(my);
    }

    void release(double mx, double my, int b) {
        if (b != button) return;
        // The pointer or panel can move after the last drag event.
        if (moved && target == Target.FEATURE) updateDrop(mx, my, false);
        Target t = target;
        ClickGuiPanel p = owner, to = dropPanel;
        Item item = pressed;
        Node n = node;
        boolean dragged = moved;
        int gap = drop;
        clear();
        switch (t) {
            case HEAD -> {
                if (!dragged) manager.setPanel(p.index, manager.panelX(p.index), manager.panelY(p.index), !manager.panelCollapsed(p.index));
            }
            case NODE -> n.release();
            case FEATURE -> {
                if (dragged) { if (to != null && gap >= 0) reorder(p, (FeatureItem) item, to, gap); }
                else if (top(mx, my) == p && p.itemAt(mx, my) == item) {
                    if (b == 0) act(item.feature);
                    else if (b == 1) p.toggleOpen(item.feature);
                }
            }
            case DETAILS -> {
                boolean same = top(mx, my) == p && p.itemAt(mx, my) == item
                        && (!(item instanceof DetailsItem) || p.onDetails(item, mx, my)); // else the swatch of a color row
                if (same && b == 0) openDetails(item.feature);
            }
        }
    }

    /** Moves the dragged pin to the gap before feature row `gap` of panel `to` (past the last row: its end). */
    private void reorder(ClickGuiPanel from, FeatureItem row, ClickGuiPanel to, int gap) {
        var rows = to.features();
        int at = rows.indexOf(row);
        if (to == from && (gap == at || gap == at + 1)) return;
        // Place among all of the panel's pins (unknown ids stay where they are): before the pin of the row at the gap.
        var pins = manager.pins(to.index);
        String id = row.feature.id();
        int index = gap >= rows.size() ? pins.size() : pins.indexOf(rows.get(gap).feature.id());
        if (to == from && pins.indexOf(id) < index) index--;
        manager.movePin(id, to.index, index);
    }

    private void clear() {
        button = -1;
        target = null;
        owner = null;
        dropPanel = null;
        pressed = null;
        node = null;
        moved = false;
        drop = -1;
    }

    /** Ends any gesture without acting (focus lost, the screen closing); a held slider is let go. */
    void cancel() {
        if (node != null) node.release();
        clear();
    }

    /** The cursor screen closed: no gesture survives, and the HUD copies show the plain rows again. */
    void closed() {
        cancel();
        for (ClickGuiPanel p : panels) p.closeBlock();
    }

    /** Wheel: Shift adjusts the slider or choice under the pointer, as in the settings screen; else it scrolls. */
    boolean scroll(double mx, double my, double amount, boolean shift) {
        ClickGuiPanel p = top(mx, my);
        if (p == null || amount == 0) return false;
        if (shift && p.itemAt(mx, my) instanceof SettingItem setting) {
            for (Node n : setting.row.nodes) if (n.over(mx, my) && n.scroll(amount)) return true;
        }
        p.scrollBy(-(int) Math.round(amount * ClickGuiPanel.ROW));
        return true;
    }

    // ---- actions ------------------------------------------------------------------------------------------

    /**
     * A row click: a toggle switches (also with the master switch off, as in the settings screen); an action runs
     * through FeatureManager.trigger, after the panels' screen closed so a tool screen opens on the game and not on
     * the panels.
     */
    private void act(Feature f) {
        if (f instanceof ToggleFeature) { manager.setEnabled(f, !manager.enabled(f)); return; }
        closeScreen.run();
        manager.trigger(f);
    }

    /** Opens the full settings screen on the feature's tab with its block open. */
    private void openDetails(Feature f) {
        closeScreen.run();
        MinecraftClient.getInstance().setScreen(OrigoScreen.reveal(manager, f));
    }
}
