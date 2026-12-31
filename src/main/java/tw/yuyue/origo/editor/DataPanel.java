package tw.yuyue.origo.editor;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.EditBoxWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.nbt.*;
import net.minecraft.nbt.visitor.NbtTextFormatter;
import net.minecraft.text.Text;
import net.minecraft.text.Texts;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.origo.editor.DataSchema.Shape;
import tw.yuyue.origo.gui.theme.Theme;
import tw.yuyue.origo.gui.theme.Ui.*;

/**
 * The entity and item data editors' panel: the title, what is shown, a list tab (DataList: the tag as rows with
 * folding and search) and a raw text tab with the whole tag, and Apply, Discard and Copy at the foot. What it shows
 * and what an edit does come from a Subject (EntityDataSession, ItemDataSession); the panel only draws and forwards
 * input. The block data editor's BlockDataPanel has its own header, rows and footer around the same DataList.
 * Read only (Subject.editable false): the list shows only keys the tag has, the raw text can be selected and copied
 * but not changed, and the foot has Copy alone.
 * Height: the panel shrinks to its rows within the room it is given, or takes the height the player dragged its
 * bottom edge to (user decision: the panels can be pulled longer to show more at once; PanelPlace keeps it).
 * Bars (the entity editor): tabs under the title for what is shown and buttons under the heading for what to do with
 * it, from the subject; the subject can also put rows of its own in the list's place (the players to choose from).
 * The foot line shows the last result, else on the HUD the cursor key, else the subject's quiet hint (the item
 * editor's lock, user decision: easy to come across, not loud).
 * Widgets are positioned every frame, and the pointer acts on the positions of the last frame drawn.
 * Depends on: DataList, DataSchema, Theme and Ui, vanilla EditBoxWidget, StringNbtReader and NbtTextFormatter.
 * Used by: EntityDataEditor (HUD and cursor layer), ItemDataEditor (inside container screens). Render thread only.
 */
final class DataPanel {
    static final int ROW = DataList.ROW, PAD = DataList.PAD, BUTTON_H = 13;
    /** The strip along the bottom edge that resizes the panel. */
    static final int GRIP = 3;

    /** What the panel shows and edits: the tag edits of DataList.Target and the panel's own parts. Client thread. */
    interface Subject extends DataList.Target {
        /** Moves whenever anything shown changes: a new target, a read, an edit. */
        int version();
        /** The target's identity; another one forgets folds, fields and the scroll position. */
        @Nullable Object target();
        /** The line under the title: what is shown, with a lock mark and the count of edits. */
        String heading();
        /** What follows the heading, quieter, at the right end of its line, as far as it fits; empty for nothing. */
        default String detail() { return ""; }
        /** The color the shown thing is outlined with in the world, as a strip before the heading; 0 for none. */
        default int mark() { return 0; }
        /** Info rows above the tag: where the data comes from, read only, loading. */
        List<Text> notes();
        /** The tag shown: the live tag with the edits on top; null while there is none. */
        @Nullable NbtCompound shown();
        /** What the shown tag can hold; EMPTY when nothing is known. */
        default Shape shape() { return Shape.EMPTY; }
        /** The raw text read back: replaces every edit with what turns the live tag into this one; an error or null. */
        @Nullable Text replace(NbtCompound whole);
        boolean dirty();
        void discard();
        Text applyLabel();
        /** The last result or problem for the foot line; null for none. */
        @Nullable Text note();
        boolean noteBad();
        /** A quiet line for the foot while there is no note; null for none. */
        default @Nullable Text hint() { return null; }
        /** What Copy puts on the clipboard; null when there is nothing. */
        @Nullable String copyText();
        /** Copy happened: the subject words the note. */
        void copied(String text);
        /** What the panel can follow, a strip of tabs under the title; asked for once, when the panel is made. */
        default List<Choice> views() { return List.of(); }
        /** What to do with the shown thing, buttons under the heading; asked for once, as above. */
        default List<Choice> actions() { return List.of(); }
        /** Puts the subject's own rows in the tag's place; false to list the tag. */
        default boolean rows(DataList list) { return false; }
    }

    /** One tab or button of a bar: lit while on, faint while it cannot be used. */
    record Choice(Text label, Text tip, BooleanSupplier on, BooleanSupplier enabled, Runnable run) {}

    /** A choice and the button made for it. */
    private record Bar(Choice choice, Button button) {}

    private enum Tab { LIST, RAW }

    private final Subject s;
    private final String title;
    private final IntSupplier opacity;
    private final BooleanSupplier names;
    /** The HUD hint for the cursor key; null where the panel is always interactive (container screens). */
    private final @Nullable Supplier<String> key;
    private final MinecraftClient client = MinecraftClient.getInstance();
    private final DataList list;

    int x, y, w, h;
    private int bodyTop, bodyH, footTop;
    private Tab tab = Tab.LIST;

    private final Button listTab, rawTab, apply, discard, copy, format;
    private final DataList.ValueField search;
    /** The tabs, then the actions; both empty for a subject without them. */
    private final List<List<Bar>> bars = new ArrayList<>();

    private int builtVersion = -1;
    private String builtQuery = "";
    private boolean builtNames, builtEditable, builtApplying;
    private @Nullable Object builtTarget;

    private final EditBoxWidget raw;
    private boolean rawEdited, syncing;
    private int rawVersion = -1, copyVersion = -1;
    private @Nullable Text rawError;

    private final List<Node> active = new ArrayList<>();
    private @Nullable Object focus;

    /**
     * kind: "entity" or "item", for the title (mc.feature.<kind>_data_editor.name) and the copy button's wording
     * (mc.ui.data.<kind>.copy); live: the editor's Send at once setting; key: the cursor key for the HUD hint, or null
     * where the panel always takes the mouse.
     */
    DataPanel(Subject subject, String kind, IntSupplier opacity, BooleanSupplier names, BooleanSupplier live, @Nullable Supplier<String> key) {
        this.s = subject;
        this.title = "mc.feature." + kind + "_data_editor.name";
        this.opacity = opacity;
        this.names = names;
        this.key = key;
        list = new DataList(subject, new DataList.Host() {
            @Override public @Nullable Object focus() { return focus; }
            @Override public void focus(@Nullable Object widget) { DataPanel.this.focus(widget); }
        }, names, live);
        listTab = (Button) new Button(b("tab_list"), null, () -> tab(Tab.LIST)).style(Style.TAB).selected(() -> tab == Tab.LIST).size(0, ROW);
        rawTab = (Button) new Button(b("tab_raw"), null, () -> tab(Tab.RAW)).style(Style.TAB).selected(() -> tab == Tab.RAW).size(0, ROW);
        apply = (Button) new Button(s::applyLabel, null, s::apply).style(Style.PRIMARY).size(0, BUTTON_H);
        discard = (Button) new Button(b("discard"), null, this::discard).size(0, BUTTON_H);
        copy = (Button) new Button(t(kind + ".copy"), null, this::copy).size(0, BUTTON_H);
        format = (Button) new Button(b("format"), null, this::format).size(0, ROW);
        discard.tip(b("discard_tip"));
        copy.tip(t(kind + ".copy_tip"));
        for (var choices : List.of(subject.views(), subject.actions())) {
            var style = bars.isEmpty() ? Style.TAB : Style.NORMAL;
            var bar = new ArrayList<Bar>();
            for (var c : choices) {
                var button = (Button) new Button(c.label, null, c.run).style(style).selected(c.on).size(0, BUTTON_H);
                button.tip(c.tip);
                bar.add(new Bar(c, button));
            }
            bars.add(bar);
        }
        search = list.new ValueField("#search", 64);
        search.widget.setPlaceholder(b("search"));
        raw = new EditBoxWidget(client.textRenderer, 0, 0, 200, 100, Text.empty(), Text.empty());
        raw.setChangeListener(this::rawChanged);
    }

    /** The block editor's wording, shared where it means the same. */
    static Text b(String key, Object... args) { return DataList.b(key, args); }

    static Text t(String key, Object... args) { return DataList.t(key, args); }

    boolean typing() { return focus != null; }

    // ---- layout -----------------------------------------------------------------------------------------------

    /**
     * Places the panel at (px, py), pw wide and at most ph tall; the list part shrinks to its rows, unless chosen (the
     * height the player dragged it to, 0 for none) sets the panel's height, still within ph.
     */
    void layout(int px, int py, int pw, int ph, int chosen) {
        if (s.version() != builtVersion || !query().equals(builtQuery) || names.getAsBoolean() != builtNames
                || s.editable() != builtEditable || list.stale) build();
        // A new subject must forget queued actions before the list can send one.
        list.sendWaiting();
        w = pw;
        x = px;
        y = py;
        int head = ROW + 3 + ROW + ROW + 4;
        for (var bar : bars) if (!bar.isEmpty()) head += BUTTON_H + 2;
        // The 2 between the body and the foot counts too, so a pulled height comes back as the panel's own.
        int foot = 2 + BUTTON_H + 3 + ROW + 2;
        int room = Math.max(ROW * 3, (chosen > 0 ? Math.min(chosen, ph) : ph) - head - foot);
        // The panel's own height ends on a whole row; a pulled one follows the pointer.
        if (chosen <= 0) room -= room % ROW;
        bodyH = tab == Tab.RAW || chosen > 0 ? room : Math.min(room, Math.max(ROW, list.contentHeight()));
        bodyTop = y + head;
        footTop = bodyTop + bodyH + 2;
        h = head + bodyH + foot;
    }

    private String query() { return search.widget.getText().trim().toLowerCase(Locale.ROOT); }

    private void build() {
        builtVersion = s.version();
        builtQuery = query();
        builtNames = names.getAsBoolean();
        builtEditable = s.editable();
        if (!Objects.equals(builtTarget, s.target())) {
            builtTarget = s.target();
            // Search belongs to the panel. A text selection or unfinished edit belongs to the old target.
            if (focus != search.widget) focus(null);
            list.forget();
            rawEdited = false;
            rawError = null;
            rawVersion = -1;
        }
        if (builtApplying && !s.applying() && !s.dirty()) {
            // The server may have kept some keys. Show the readback even if raw text still had focus.
            if (focus == raw) focus(null);
            rawEdited = false;
            rawError = null;
            rawVersion = -1;
        }
        builtApplying = s.applying();
        list.begin(builtQuery);
        for (Text note : s.notes()) {
            var color = note.getStyle().getColor();
            list.info(note, color == null ? Theme.MUTED : 0xFF000000 | color.getRgb());
        }
        var tag = s.rows(list) ? null : s.shown();
        if (tag != null) {
            if (tag.isEmpty() && !builtEditable) list.info(b("empty"), Theme.MUTED);
            list.tag(tag, s.shape());
        }
        list.end();
    }

    // ---- drawing ----------------------------------------------------------------------------------------------

    /** Draws the panel; interactive adds hover marks and the tooltip, and records the nodes the pointer can use. */
    void render(DrawContext ctx, int mx, int my, boolean interactive) {
        Theme.refresh();
        if (!interactive) { mx = Integer.MIN_VALUE; my = Integer.MIN_VALUE; }
        active.clear();
        int alpha = 0xFF * opacity.getAsInt() / 100;
        Theme.box(ctx, x, y, w, h, Theme.alpha(Theme.PANEL, alpha));
        Theme.frame(ctx, x, y, w, h, Theme.alpha(Theme.EDGE, Math.min(255, alpha + 0x20)));
        List<Text> tip = header(ctx, mx, my, interactive);
        var bodyTip = tab == Tab.LIST ? list.draw(ctx, x, bodyTop, w, bodyH, mx, my, interactive) : raw(ctx, mx, my);
        if (bodyTip != null) tip = bodyTip;
        var footTip = footer(ctx, mx, my, interactive);
        if (footTip != null) tip = footTip;
        if (interactive) {
            drawGrip(ctx, x, y, w, h, grip(mx, my));
            if (grip(mx, my)) tip = List.of(b("resize_tip"));
        }
        if (interactive && tip != null && !tip.isEmpty()) {
            var window = client.getWindow();
            Theme.tooltip(ctx, tip, mx, my, window.getScaledWidth(), window.getScaledHeight());
        }
    }

    /** The resize handle: two short lines at the middle of the bottom edge, brighter under the pointer. */
    static void drawGrip(DrawContext ctx, int x, int y, int w, int h, boolean hover) {
        int color = hover ? Theme.TEXT : Theme.FAINT;
        Theme.box(ctx, x + w / 2 - 7, y + h - 4, 14, 1, color);
        Theme.box(ctx, x + w / 2 - 7, y + h - 2, 14, 1, color);
    }

    private @Nullable List<Text> header(DrawContext ctx, int mx, int my, boolean interactive) {
        int cy0 = y + 2;
        Theme.text(ctx, Theme.fit(Text.translatable(title).getString(), w - 2 * PAD), x + PAD, cy0 + 2, Theme.markAt(x + PAD, cy0));
        int line = cy0 + ROW + 3;
        line = bar(ctx, bars.get(0), 0, line, mx, my, interactive);
        heading(ctx, line);
        line = bar(ctx, bars.get(1), 2, line + ROW, mx, my, interactive);
        int tw = Math.max(Theme.font().getWidth(b("tab_list").getString()), Theme.font().getWidth(b("tab_raw").getString())) + 8;
        DataList.place(listTab, x + PAD, line + 1, tw);
        DataList.place(rawTab, x + PAD + tw, line + 1, tw);
        draw(ctx, listTab, mx, my, interactive);
        draw(ctx, rawTab, mx, my, interactive);
        int rest = x + PAD + 2 * tw + 4;
        if (tab == Tab.LIST) {
            DataList.place(search.node, rest, line + 1, x + w - PAD - rest);
            draw(ctx, search.node, mx, my, interactive);
        } else if (s.editable()) {
            int fw = Theme.font().getWidth(b("format").getString()) + 10;
            DataList.place(format, x + w - PAD - fw, line + 1, fw);
            format.enabled = rawError == null && rawEdited;
            draw(ctx, format, mx, my, interactive);
        }
        Theme.bar(ctx, x + 1, bodyTop - 2, x + w - 1, bodyTop - 1, Theme.alpha(Theme.EDGE, 0xC0));
        return DataList.hovered(active, mx, my);
    }

    /** One bar over the panel's width, its buttons gap apart; returns where the next line starts. */
    private int bar(DrawContext ctx, List<Bar> bar, int gap, int line, int mx, int my, boolean interactive) {
        if (bar.isEmpty()) return line;
        int room = w - 2 * PAD + gap, n = bar.size();
        for (int i = 0; i < n; i++) {
            var b = bar.get(i);
            // Ends from the whole width, so the last one meets the panel's edge whatever the remainder.
            int from = room * i / n, to = room * (i + 1) / n - gap;
            b.button.enabled = b.choice.enabled.getAsBoolean();
            DataList.place(b.button, x + PAD + from, line, to - from);
            draw(ctx, b.button, mx, my, interactive);
        }
        return line + BUTTON_H + 2;
    }

    /** What is shown: its outline's color, its name, and quieter at the right the rest, whole or not at all. */
    private void heading(DrawContext ctx, int line) {
        int left = x + PAD, right = x + w - PAD, mark = s.mark();
        if (mark != 0) {
            Theme.box(ctx, left, line + 1, 2, ROW - 3, mark);
            left += 5;
        }
        String text = Theme.fit(s.heading(), right - left), detail = s.detail();
        Theme.text(ctx, text, left, line + 2, s.target() != null ? Theme.TEXT : Theme.MUTED);
        int from = right - Theme.font().getWidth(detail);
        if (!detail.isEmpty() && from >= left + Theme.font().getWidth(text) + 6) Theme.text(ctx, detail, from, line + 2, Theme.MUTED);
    }

    private @Nullable List<Text> raw(DrawContext ctx, int mx, int my) {
        if (!rawEdited && focus != raw && rawVersion != s.version()) {
            rawVersion = s.version();
            syncing = true;
            raw.setText(rawText());
            syncing = false;
            rawError = null;
        }
        int bh = bodyH - ROW;
        if (raw.getWidth() != w - 2 * PAD || raw.getHeight() != bh) {
            raw.setWidth(w - 2 * PAD);
            raw.setHeight(bh);
        }
        raw.setX(x + PAD);
        raw.setY(bodyTop);
        raw.render(ctx, mx, my, 0);
        Text status = rawError != null ? rawError : rawEdited ? b("raw_ok") : !s.editable() ? b("raw_read_only") : t("raw_hint");
        Theme.text(ctx, Theme.fit(status.getString(), w - 2 * PAD), x + PAD, bodyTop + bh + 2, rawError != null ? Theme.DANGER : Theme.MUTED);
        return rawError != null && my >= bodyTop + bh && my < bodyTop + bodyH && mx >= x && mx < x + w ? List.of(rawError) : null;
    }

    private @Nullable List<Text> footer(DrawContext ctx, int mx, int my, boolean interactive) {
        // Do not serialize large tags or build /give strings every frame.
        if (copyVersion != s.version()) {
            copy.enabled = s.copyText() != null;
            copyVersion = s.version();
        }
        if (s.editable() || s.applying() || s.dirty()) {
            int bw = (w - 2 * PAD - 4) / 3;
            apply.enabled = s.canApply() && list.bad.isEmpty() && !(tab == Tab.RAW && rawError != null);
            // Nothing to apply: a grey button like the others, so the filled one means there is something to send.
            apply.style(apply.enabled ? Style.PRIMARY : Style.NORMAL);
            discard.enabled = s.dirty() && !s.applying();
            DataList.place(apply, x + PAD, footTop, bw);
            DataList.place(discard, x + PAD + bw + 2, footTop, bw);
            DataList.place(copy, x + PAD + 2 * (bw + 2), footTop, w - 2 * PAD - 2 * (bw + 2));
            draw(ctx, apply, mx, my, interactive);
            draw(ctx, discard, mx, my, interactive);
        } else DataList.place(copy, x + PAD, footTop, w - 2 * PAD);
        draw(ctx, copy, mx, my, interactive);
        Text line;
        int color = Theme.MUTED;
        var note = s.note();
        var hint = s.hint();
        if (note != null) { line = note; if (s.noteBad()) color = Theme.DANGER; }
        else if (!interactive && key != null) {
            String k = key.get();
            line = k == null || k.isBlank() ? b("hint_unbound") : b("hint_key", k.replace(",", " + "));
        } else if (hint != null) { line = hint; color = Theme.FAINT; }
        else line = Text.empty();
        int ly = footTop + BUTTON_H + 3;
        Theme.text(ctx, Theme.fit(line.getString(), w - 2 * PAD), x + PAD, ly, color);
        var nodeTip = DataList.hovered(active, mx, my);
        if (nodeTip != null) return nodeTip;
        boolean onLine = mx >= x && mx < x + w && my >= ly && my < ly + ROW - 2;
        return onLine && note != null ? List.of(note) : onLine && hint != null ? List.of(hint) : null;
    }

    private void draw(DrawContext ctx, Node n, int mx, int my, boolean interactive) {
        n.render(ctx, mx, my, 0);
        if (interactive) active.add(n);
    }

    // ---- pointer and keys -------------------------------------------------------------------------------------

    boolean over(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }

    /** Whether the pointer is on the title row, which moves the panel (PanelPlace). */
    boolean head(double mx, double my) { return over(mx, my) && my < y + ROW + 3; }

    /** Whether the pointer is on the bottom edge, which resizes the panel (PanelPlace). */
    boolean grip(double mx, double my) { return mx >= x && mx < x + w && my >= y + h - GRIP && my < y + h + 2; }

    /** A mouse press; true when the panel took it. A press outside lets go of the keyboard. */
    boolean press(double mx, double my, int button) {
        if (!over(mx, my)) { focus(null); return false; }
        if (tab == Tab.RAW && raw.isMouseOver(mx, my)) {
            focus(raw);
            raw.mouseClicked(mx, my, button);
            return true;
        }
        if (tab == Tab.LIST && list.press(mx, my, button)) return true;
        for (int i = active.size() - 1; i >= 0; i--) {
            var n = active.get(i);
            if (!n.over(mx, my) || !n.enabled) continue;
            if (n instanceof Field f) focus(f.widget);
            else focus(null);
            n.click(mx, my, button);
            return true;
        }
        focus(null);
        return true;
    }

    void drag(double mx, double my, int button) {
        if (focus == raw) raw.mouseDragged(mx, my, button, 0, 0);
    }

    void release(double mx, double my, int button) {
        if (focus == raw) raw.mouseReleased(mx, my, button);
    }

    boolean scroll(double mx, double my, double amount) {
        if (!over(mx, my) || amount == 0) return false;
        if (tab == Tab.RAW) { raw.mouseScrolled(mx, my, 0, amount); return true; }
        list.scroll(mx, my, amount, net.minecraft.client.gui.screen.Screen.hasShiftDown());
        return true;
    }

    /** Keys go to the field with the keyboard (DataList words Enter and Tab for its own); Escape is left to the screen. */
    boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) return false;
        if (focus instanceof TextFieldWidget f) {
            if (list.owns(f)) { list.key(f, keyCode, scanCode, modifiers); return true; }
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER || keyCode == GLFW.GLFW_KEY_TAB) { focus(null); return true; }
            f.keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        if (focus instanceof EditBoxWidget box) {
            // Read only: moving, selecting and copying still work; nothing that changes the text gets through.
            if (s.editable() || reading(keyCode)) box.keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        return false;
    }

    static boolean reading(int keyCode) {
        return Screen.isCopy(keyCode) || Screen.isSelectAll(keyCode) || switch (keyCode) {
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN, GLFW.GLFW_KEY_HOME,
                    GLFW.GLFW_KEY_END, GLFW.GLFW_KEY_PAGE_UP, GLFW.GLFW_KEY_PAGE_DOWN -> true;
            default -> false;
        };
    }

    boolean charTyped(char c, int modifiers) {
        // The panel keeps every character while it has the keyboard, so none reaches the screen behind it.
        if (focus instanceof TextFieldWidget f) f.charTyped(c, modifiers);
        else if (focus instanceof EditBoxWidget box) { if (s.editable()) box.charTyped(c, modifiers); }
        else return false;
        return true;
    }

    private void focus(@Nullable Object widget) {
        if (focus == widget) return;
        if (focus instanceof TextFieldWidget f) f.setFocused(false);
        if (focus instanceof EditBoxWidget box) box.setFocused(false);
        list.left(focus);
        focus = widget;
        if (widget instanceof TextFieldWidget f) f.setFocused(true);
        if (widget instanceof EditBoxWidget box) box.setFocused(true);
        builtVersion = -1;
    }

    /** The screen closed or the target went: nothing keeps the keyboard. */
    void closed() { focus(null); }

    // ---- actions ----------------------------------------------------------------------------------------------

    private void tab(Tab to) {
        if (tab == to) return;
        tab = to;
        focus(null);
        rawEdited = false;
        rawError = null;
        rawVersion = -1;
    }

    private void discard() {
        s.discard();
        rawEdited = false;
        rawError = null;
        rawVersion = -1;
    }

    private void copy() {
        String text = s.copyText();
        if (text == null) return;
        client.keyboard.setClipboard(text);
        s.copied(text);
    }

    private String rawText() {
        var tag = s.shown();
        return tag == null ? "" : new NbtTextFormatter("  ", 0).apply(tag).getString();
    }

    private void format() {
        if (rawError != null) return;
        rawEdited = false;
        rawVersion = -1;
    }

    private void rawChanged(String text) {
        if (syncing || !s.editable() || !Objects.equals(builtTarget, s.target())) return;
        rawEdited = true;
        try {
            rawError = s.replace(StringNbtReader.parse(text.trim()));
        } catch (CommandSyntaxException e) {
            rawError = error(text.trim(), e);
        }
    }

    /** "Line 3, column 7: <message>" from a parse error's position in the raw text. */
    static Text error(String text, CommandSyntaxException e) {
        int at = Math.max(0, Math.min(text.length(), e.getCursor()));
        int line = 1, col = 1;
        for (int i = 0; i < at; i++) { if (text.charAt(i) == '\n') { line++; col = 1; } else col++; }
        return b("raw_error", line, col, Texts.toText(e.getRawMessage()));
    }
}
