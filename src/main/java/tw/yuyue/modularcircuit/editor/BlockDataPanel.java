package tw.yuyue.modularcircuit.editor;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.gui.widget.EditBoxWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.nbt.*;
import net.minecraft.nbt.visitor.NbtTextFormatter;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.BooleanProperty;
import net.minecraft.state.property.Property;
import net.minecraft.text.Text;
import net.minecraft.text.Texts;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.analysis.BlockDataPlan;
import tw.yuyue.modularcircuit.gui.theme.Theme;
import tw.yuyue.modularcircuit.gui.theme.Theme.Icon;
import tw.yuyue.modularcircuit.gui.theme.Ui.*;

/**
 * The block data editor's panel, docked at one side of the screen: a trainer style list of the block's state
 * properties and block entity tag (name, value, type), a raw text tab with the whole block as F3+I copies it, and
 * the container signal helper. The HUD draws it without input while the crosshair picks the block; the cursor
 * screen (gui.ClickGuiScreen, through BlockDataEditor's CursorLayer) draws the same panel with a free mouse and
 * forwards every event here.
 *
 * Names: a state property's or tag key's name is shown in the game's language where the lang files name it
 * (mc.ui.block_data.key.<raw name>, case as in the game), else as it is; values never are, and the tooltip and the
 * raw text keep the raw names. Search finds a row by either name.
 * Read only (no permission level 2): values show as plain text or fields that cannot be typed in, there is no
 * add, remove or fill, and the raw text can be selected and copied but not changed; the session refuses edits too.
 *
 * Rows are rebuilt from the session whenever its version moves (a new block, a read, an edit). Text fields are kept
 * by their row's path across rebuilds, so the one being typed in keeps its text, cursor and focus; a field nobody
 * types in shows the live value again, which also drops text that did not parse. Value fields edit on every
 * keystroke that parses (numbers keep their tag type, strings are taken as typed); the session decides what counts
 * as an edit. Right click on a row's name takes that row's edit back.
 *
 * Widgets are positioned every frame (Ui nodes), and the pointer acts on the positions of the last frame drawn.
 * Depends on: BlockDataSession, BlockDataPlan (row text and parsing), Theme and Ui, vanilla TextFieldWidget,
 * EditBoxWidget, BlockArgumentParser and StringNbtReader (raw text), NbtTextFormatter (its layout).
 * Used by: BlockDataEditor (HUD and its cursor layer). Render thread only.
 */
final class BlockDataPanel {
    static final int ROW = 12, PAD = 4, INDENT = 8, TYPE_W = 38, BUTTON_H = 13;
    /** Space above the panel: the status effect icons sit at the top right. */
    private static final int TOP = 28;

    private enum Tab { LIST, RAW }

    private final BlockDataSession s;
    private final IntSupplier width, opacity, reach;
    private final BooleanSupplier left, names;
    /** The cursor key as the settings store it, for the HUD hint; blank when unbound. */
    private final Supplier<String> key;
    private final MinecraftClient client = MinecraftClient.getInstance();

    int x, y, w, h;
    private int bodyTop, bodyH, footTop;
    private Tab tab = Tab.LIST;
    private int offset;

    // ---- header and footer ------------------------------------------------------------------------------------
    private final Button crosshair, coordinates, listTab, rawTab, apply, reset, copy, format;
    private final Field search;
    private final ValueField cx, cy, cz;

    // ---- rows -------------------------------------------------------------------------------------------------
    private static final class Row {
        final int depth, parent;
        final Text label;
        /** Text of the type column; null for none. */
        @Nullable Supplier<String> type;
        @Nullable Node control, extra;
        /** The row's text field, for its parse mark; null for other controls. */
        @Nullable ValueField field;
        /** Open-state key of a compound or list row; null for others. */
        @Nullable String fold;
        boolean section, info;
        int color = Theme.TEXT;
        BooleanSupplier marked = () -> false;
        /** What a right click on the name takes back; null for nothing. */
        @Nullable Runnable revert;
        String find = "";
        List<Text> tip = List.of();
        Row(int depth, int parent, Text label) { this.depth = depth; this.parent = parent; this.label = label; }
    }

    private final List<Row> rows = new ArrayList<>();
    private int builtVersion = -1;
    private String builtQuery = "";
    private boolean builtNames;
    private @Nullable BlockPos builtPos, fillerFor;
    /** Opened or closed by the player; everything else uses the default (top-level keys open). */
    private final Map<String, Boolean> open = new HashMap<>();
    /** Text fields of rows, by path, kept across rebuilds; cleared with a new block. */
    private final Map<String, ValueField> fields = new HashMap<>();
    /** Fields whose text does not parse, while they keep the keyboard. */
    private final Set<String> bad = new HashSet<>();
    private final ValueField signalTarget, signalItem;
    private final Button fill;

    // ---- raw text ---------------------------------------------------------------------------------------------
    private EditBoxWidget raw;
    private boolean rawEdited, syncing;
    private int rawVersion = -1;
    private @Nullable Text rawError;

    // ---- pointer ----------------------------------------------------------------------------------------------
    /**
     * Nodes drawn in the last interactive frame, in drawing order; the pointer looks for the last one under it.
     * The list's own nodes are kept apart, so a row scrolled half under the header never takes a click meant for it.
     */
    private final List<Node> active = new ArrayList<>(), body = new ArrayList<>();
    /** The widget with the keyboard: a TextFieldWidget or the raw EditBoxWidget; null when none. */
    private @Nullable Object focus;

    /**
     * A row's text field and what an accepted edit does with its text. Only a real change of the text counts:
     * vanilla's TextFieldWidget.setCursor also calls the listener, and Ui.Field moves the cursor when it resizes the
     * field, which would otherwise read an untouched (even empty) field as typed.
     */
    private final class ValueField {
        final String id;
        final TextFieldWidget widget;
        final Field node;
        Consumer<String> edit = t -> {};
        private String last = "";

        ValueField(String id, int limit) {
            this.id = id;
            widget = new TextFieldWidget(client.textRenderer, 0, 0, 80, ROW, Text.empty());
            widget.setMaxLength(limit);
            widget.setChangedListener(t -> {
                if (syncing || t.equals(last)) return;
                last = t;
                edit.accept(t);
            });
            node = new Field(widget);
        }

        /** Shows the live text unless the player is typing here; text that did not parse goes with it. */
        void show(String text) {
            if (focus == widget) return;
            bad.remove(id);
            if (widget.getText().equals(text)) return;
            syncing = true;
            widget.setText(text);
            widget.setCursorToStart(false);
            last = text;
            syncing = false;
        }

        /** Sets the text as the panel's own doing (no edit). */
        void quiet(String text) {
            syncing = true;
            widget.setText(text);
            last = text;
            syncing = false;
        }
    }

    BlockDataPanel(BlockDataSession session, IntSupplier width, IntSupplier opacity, IntSupplier reach, BooleanSupplier left,
            BooleanSupplier names, Supplier<String> key) {
        this.s = session;
        this.width = width;
        this.opacity = opacity;
        this.reach = reach;
        this.left = left;
        this.names = names;
        this.key = key;
        crosshair = (Button) new Button(t("crosshair"), null, () -> mode(BlockDataSession.Mode.CROSSHAIR))
                .style(Style.GHOST).selected(() -> s.mode == BlockDataSession.Mode.CROSSHAIR).size(0, ROW);
        coordinates = (Button) new Button(t("coordinates"), null, () -> mode(BlockDataSession.Mode.COORDINATES))
                .style(Style.GHOST).selected(() -> s.mode == BlockDataSession.Mode.COORDINATES).size(0, ROW);
        listTab = (Button) new Button(t("tab_list"), null, () -> tab(Tab.LIST)).style(Style.GHOST).selected(() -> tab == Tab.LIST).size(0, ROW);
        rawTab = (Button) new Button(t("tab_raw"), null, () -> tab(Tab.RAW)).style(Style.GHOST).selected(() -> tab == Tab.RAW).size(0, ROW);
        apply = (Button) new Button(() -> s.applying() ? t("sending", s.progress()) : t("apply"), null, s::applyEdits)
                .style(Style.PRIMARY).size(0, BUTTON_H);
        reset = (Button) new Button(() -> s.dirty() ? t("discard") : t("restore"), null, this::reset).size(0, BUTTON_H);
        copy = (Button) new Button(t("copy"), null, this::copy).size(0, BUTTON_H);
        format = (Button) new Button(t("format"), null, this::format).size(0, ROW);
        apply.tip(t("apply_tip"));
        reset.tip(() -> List.of(s.dirty() ? t("discard_tip") : t("restore_tip")));
        copy.tip(t("copy_tip"));
        search = text("#search", 64, t("search")).node;
        cx = coordinate("#x");
        cy = coordinate("#y");
        cz = coordinate("#z");
        signalTarget = text("#signal", 2, Text.literal("0-15"));
        signalItem = text("#filler", 64, Text.literal("minecraft:redstone"));
        signalItem.quiet("minecraft:redstone");
        fill = (Button) new Button(t("signal_fill"), null, this::fill).size(0, ROW);
        fill.tip(t("signal_fill_tip"));
        raw = rawBox(200, 100);
    }

    private static Text t(String key, Object... args) { return Text.translatable("mc.ui.block_data." + key, args); }

    private ValueField text(String id, int limit, Text hint) {
        var f = new ValueField(id, limit);
        f.widget.setPlaceholder(hint);
        return f;
    }

    private ValueField coordinate(String id) {
        var f = text(id, 12, Text.empty());
        f.edit = t -> coordsChanged();
        return f;
    }

    private EditBoxWidget rawBox(int bw, int bh) {
        var box = new EditBoxWidget(client.textRenderer, 0, 0, bw, bh, Text.empty(), Text.empty());
        box.setChangeListener(this::rawChanged);
        return box;
    }

    /** Whether a field or the raw text has the keyboard (the cursor screen: TypingScreen). */
    boolean typing() { return focus != null; }

    // ---- layout -----------------------------------------------------------------------------------------------

    void layout(int sw, int sh) {
        if (s.version != builtVersion || !query().equals(builtQuery) || names.getAsBoolean() != builtNames) build();
        // Never past the middle of the screen, so the crosshair and what it points at stay clear of the panel.
        w = Math.max(150, Math.min(width.getAsInt(), sw / 2 - 14));
        x = left.getAsBoolean() ? 4 : sw - w - 4;
        y = TOP;
        int head = ROW + 3 + ROW + (s.mode == BlockDataSession.Mode.COORDINATES ? ROW + 2 : 0) + ROW + 4;
        int foot = BUTTON_H + 3 + ROW + 2;
        int room = Math.max(ROW * 3, sh - y - 6 - head - foot);
        bodyH = tab == Tab.RAW ? room : Math.min(room, Math.max(ROW, rows.size() * ROW));
        bodyTop = y + head;
        footTop = bodyTop + bodyH + 2;
        h = head + bodyH + 2 + foot;
        offset = Math.max(0, Math.min(offset, rows.size() * ROW - bodyH));
    }

    private String query() { return search.widget.getText().trim().toLowerCase(Locale.ROOT); }

    // ---- rows -------------------------------------------------------------------------------------------------

    private void build() {
        builtVersion = s.version;
        builtQuery = query();
        builtNames = names.getAsBoolean();
        if (!Objects.equals(builtPos, s.pos)) {
            // Another block: its paths mean other values, and the fields of the last one would only pile up.
            builtPos = s.pos;
            fields.values().removeIf(f -> focus != f.widget);
            open.clear();
            bad.clear();
            offset = 0;
        }
        // The helper's filler starts from the item already in the block's first slot, once the tag is known.
        if (s.nbt != null && !Objects.equals(fillerFor, s.pos)) {
            fillerFor = s.pos;
            fillerFromItems();
        }
        rows.clear();
        BlockState st = s.effectiveState();
        if (s.pos == null) {
            info(s.mode == BlockDataSession.Mode.CROSSHAIR ? t("no_target", reach.getAsInt()) : t("no_coordinates"), Theme.MUTED);
            return;
        }
        if (st == null) { info(t("unloaded"), Theme.MUTED); return; }
        if (!s.permitted) info(t("read_only"), Theme.MUTED);
        section(t("section_block"));
        var id = row(1, -1, t("block_id"));
        var idField = field("#block", 64);
        idField.show(Registries.BLOCK.getId(st.getBlock()).toString());
        idField.edit = t -> {
            var ident = Identifier.tryParse(t.trim());
            if (ident != null && Registries.BLOCK.containsId(ident)) { bad.remove("#block"); s.setBlock(Registries.BLOCK.get(ident)); }
            else bad.add("#block");
        };
        id.control = idField.node;
        id.field = idField;
        id.type = () -> "id";
        id.marked = s::touchedBlock;
        id.revert = () -> s.setBlock(s.state == null ? null : s.state.getBlock());
        id.find = "id " + Registries.BLOCK.getId(st.getBlock());
        for (Property<?> p : st.getProperties()) property(p, st);
        section(t("section_data"));
        if (!st.hasBlockEntity()) info(t("no_entity"), Theme.MUTED);
        else if (s.state == null || !s.state.hasBlockEntity()) info(t("entity_after_apply"), Theme.MUTED);
        else if (s.nbt == null) info(s.load == BlockDataSession.Load.NO_ANSWER ? t("no_answer") : t("loading"), Theme.MUTED);
        else {
            var tag = s.effectiveNbt();
            boolean shared = s.source == BlockDataSession.Source.CLIENT;
            if (tag == null || tag.isEmpty()) info(shared ? t("public_none") : t("empty"), Theme.MUTED);
            else {
                if (shared) info(t("public_only"), Theme.MUTED);
                for (String k : new TreeSet<>(tag.getKeys())) node(List.of(k), BlockDataPlan.key(k), k, tag.get(k), 1, -1);
            }
        }
        // What every player is sent never holds a container's items, so the helper would only show a wrong level.
        var container = s.source == BlockDataSession.Source.CLIENT ? null : s.container();
        if (container != null) signal(container);
        if (!builtQuery.isEmpty()) filter(builtQuery);
    }

    private Row row(int depth, int parent, Text label) {
        var r = new Row(depth, parent, label);
        rows.add(r);
        return r;
    }

    private void section(Text label) {
        var r = row(0, -1, label);
        r.section = true;
    }

    private void info(Text text, int color) {
        var r = row(1, -1, text);
        r.info = true;
        r.color = color;
    }

    private ValueField field(String id, int limit) {
        var f = fields.computeIfAbsent(id, k -> new ValueField(k, limit));
        f.widget.setEditable(s.permitted);
        return f;
    }

    /** A state property's or tag key's name for its row: see the class comment. */
    private Text name(String raw) {
        String k = "mc.ui.block_data.key." + raw;
        return names.getAsBoolean() && I18n.hasTranslation(k) ? Text.translatable(k) : Text.literal(raw);
    }

    /** A state property: a check box for true or false, a cycler for the rest; read only, its value as text. */
    private <T extends Comparable<T>> void property(Property<T> p, BlockState st) {
        String name = p.getName();
        var label = name(name);
        var r = row(1, -1, label);
        if (!s.permitted) {
            r.control = new Label(() -> { var e = s.effectiveState(); return Text.literal(e != null && e.contains(p) ? BlockDataSession.name(e, p) : "?"); },
                    () -> Theme.TEXT);
        } else if (p instanceof BooleanProperty b) {
            r.control = new Switch(() -> { var e = s.effectiveState(); return e != null && e.contains(b) && e.get(b); },
                    () -> { var e = s.effectiveState(); if (e != null && e.contains(b)) s.setProp(name, String.valueOf(!e.get(b))); });
        } else {
            r.control = new Cycler(() -> { var e = s.effectiveState(); return Text.literal(e != null && e.contains(p) ? BlockDataSession.name(e, p) : "?"); },
                    dir -> step(p, dir));
        }
        r.type = () -> p instanceof BooleanProperty ? "bool" : p instanceof net.minecraft.state.property.IntProperty ? "int" : "enum";
        r.marked = () -> s.touchedProp(name);
        r.revert = () -> { var live = s.state; if (live != null && live.contains(p)) s.setProp(name, BlockDataSession.name(live, p)); };
        r.find = name + " " + label.getString() + " " + BlockDataSession.name(st, p);
        r.tip = List.of(Text.literal(name), Text.literal(String.join(", ", p.getValues().stream().map(p::name).toList())));
    }

    private <T extends Comparable<T>> void step(Property<T> p, int dir) {
        var e = s.effectiveState();
        if (e == null || !e.contains(p)) return;
        var values = new ArrayList<>(p.getValues());
        int i = Math.floorMod(values.indexOf(e.get(p)) + dir, values.size());
        s.setProp(p.getName(), p.name(values.get(i)));
    }

    /** One tag value and, when it is open, everything under it. */
    private void node(List<Object> path, String id, String label, NbtElement e, int depth, int parent) {
        int index = rows.size();
        boolean key = !label.startsWith("[");
        var shown = key ? name(label) : Text.literal(label);
        var r = row(depth, parent, shown);
        String found = key ? label + " " + shown.getString() : label;
        String top = (String) path.get(0);
        r.marked = () -> s.touchedKey(top);
        // "compound" is the one type name wider than the column.
        r.type = () -> e instanceof NbtCompound ? "{ }" : BlockDataPlan.type(e);
        r.revert = path.size() == 1 ? () -> revertKey(top) : null;
        if (s.permitted) {
            var remove = new Button(Text.empty(), Icon.CLOSE, () -> s.remove(path)).style(Style.GHOST);
            remove.size(11, ROW);
            remove.tip(t("remove"));
            r.extra = remove;
        }
        r.tip = List.of(Text.literal(id));
        if (e instanceof NbtCompound c) {
            r.fold = id;
            r.control = new Label(() -> Text.literal(summary(c)), () -> Theme.MUTED);
            r.find = found;
            if (opened(id, depth)) for (String k : new TreeSet<>(c.getKeys())) node(append(path, k), id + "." + BlockDataPlan.key(k), k, c.get(k), depth + 1, index);
        } else if (e instanceof NbtList l) {
            r.fold = id;
            r.find = found;
            if (l.isEmpty() || !s.permitted) r.control = new Label(() -> Text.literal("[" + l.size() + "]"), () -> Theme.MUTED);
            else {
                var grow = new Button(() -> Text.literal("[" + l.size() + "]  +"), null, () -> s.grow(path)).style(Style.GHOST);
                grow.tip(t("grow"));
                r.control = grow;
            }
            if (opened(id, depth)) for (int i = 0; i < l.size(); i++) node(append(path, i), id + "[" + i + "]", "[" + i + "]", l.get(i), depth + 1, index);
        } else {
            var f = field(id, 32767);
            String text = BlockDataPlan.text(e);
            f.show(text);
            f.edit = typed -> {
                var v = BlockDataPlan.parse(e, typed);
                if (v == null) bad.add(id);
                else { bad.remove(id); s.setValue(path, v); }
            };
            r.control = f.node;
            r.field = f;
            r.find = found + " " + text;
            r.tip = List.of(Text.literal(id), Text.literal(Theme.fit(text, 300)));
        }
    }

    private static List<Object> append(List<Object> path, Object step) {
        var out = new ArrayList<>(path);
        out.add(step);
        return out;
    }

    /** "minecraft:quartz x5" for a stack or anything else with an id; "{3}" otherwise. */
    private static String summary(NbtCompound c) {
        if (c.contains("id", NbtElement.STRING_TYPE)) {
            String count = c.contains("Count") ? " x" + c.getByte("Count") : "";
            return c.getString("id") + count;
        }
        return "{" + c.getSize() + "}";
    }

    private boolean opened(String id, int depth) { return !builtQuery.isEmpty() || open.getOrDefault(id, depth == 1); }

    private void revertKey(String top) {
        var live = s.nbt == null ? null : s.nbt.get(top);
        if (live != null) s.setValue(List.of(top), live);
        else s.remove(List.of(top));
    }

    /** The comparator helper: a target level and a filler item, Fill writes the Items; read only, the level alone. */
    private void signal(BlockDataSession.Container c) {
        section(t("section_signal"));
        if (!s.permitted) {
            var now = row(1, -1, t("signal_current"));
            now.control = new Label(() -> Text.literal(Integer.toString(s.level(c))), () -> Theme.TEXT);
            now.tip = List.of(t(c.slots() > c.room() ? "signal_double" : "signal_slots", c.slots()));
            return;
        }
        var target = row(1, -1, t("signal_target"));
        target.control = signalTarget.node;
        target.type = () -> t("signal_now", s.level(c)).getString();
        target.tip = List.of(t(c.slots() > c.room() ? "signal_double" : "signal_slots", c.slots()));
        var item = row(1, -1, t("signal_item"));
        item.control = signalItem.node;
        item.extra = fill;
        item.tip = List.of(t("signal_item_tip"));
    }

    /** A new block's helper starts from the item already in its first slot. */
    private void fillerFromItems() {
        var tag = s.nbt;
        if (tag == null || focus == signalItem.widget) return;
        var items = tag.getList("Items", NbtElement.COMPOUND_TYPE);
        if (!items.isEmpty()) signalItem.quiet(items.getCompound(0).getString("id"));
    }

    private void fill() {
        int target;
        try { target = Integer.parseInt(signalTarget.widget.getText().trim()); }
        catch (NumberFormatException e) { target = -1; }
        if (target < 0 || target > 15) { s.say(true, "signal_bad_level"); return; }
        s.fill(target, signalItem.widget.getText());
    }

    /** While searching: rows that match, with every row above them in the tree and their section. */
    private void filter(String q) {
        boolean[] keep = new boolean[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            var r = rows.get(i);
            if (r.section || r.info || !r.find.toLowerCase(Locale.ROOT).contains(q)) continue;
            for (int j = i; j >= 0; j = rows.get(j).parent) { if (keep[j]) break; keep[j] = true; }
        }
        // A section stays when anything under it stays.
        int section = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).section) section = i;
            else if (keep[i] && section >= 0) keep[section] = true;
        }
        var kept = new ArrayList<Row>();
        for (int i = 0; i < rows.size(); i++) if (keep[i]) kept.add(rows.get(i));
        rows.clear();
        rows.addAll(kept);
        if (rows.isEmpty()) info(t("no_match"), Theme.MUTED);
    }

    // ---- drawing ----------------------------------------------------------------------------------------------

    /** Draws the panel; interactive adds hover marks and the tooltip, and records the nodes the pointer can use. */
    void render(DrawContext ctx, int mx, int my, boolean interactive) {
        Theme.refresh();
        if (!interactive) { mx = Integer.MIN_VALUE; my = Integer.MIN_VALUE; }
        active.clear();
        body.clear();
        int alpha = 0xFF * opacity.getAsInt() / 100;
        Theme.box(ctx, x, y, w, h, Theme.alpha(Theme.PANEL, alpha));
        Theme.frame(ctx, x, y, w, h, Theme.alpha(Theme.EDGE, Math.min(255, alpha + 0x20)));
        List<Text> tip = header(ctx, mx, my, interactive);
        var bodyTip = tab == Tab.LIST ? list(ctx, mx, my, interactive) : raw(ctx, mx, my, interactive);
        if (bodyTip != null) tip = bodyTip;
        var footTip = footer(ctx, mx, my, interactive);
        if (footTip != null) tip = footTip;
        if (interactive && tip != null && !tip.isEmpty()) {
            var window = client.getWindow();
            Theme.tooltip(ctx, tip, mx, my, window.getScaledWidth(), window.getScaledHeight());
        }
    }

    private @Nullable List<Text> header(DrawContext ctx, int mx, int my, boolean interactive) {
        int cy0 = y + 2;
        Theme.text(ctx, Theme.fit(Text.translatable("mc.feature.block_data_editor.name").getString(), w / 2), x + PAD, cy0 + 2, Theme.markAt(x + PAD, cy0));
        int bw = Math.max(Theme.font().getWidth(t("crosshair").getString()), Theme.font().getWidth(t("coordinates").getString())) + 8;
        place(coordinates, x + w - PAD - bw, cy0, bw);
        place(crosshair, x + w - PAD - 2 * bw - 2, cy0, bw);
        draw(ctx, crosshair, mx, my, interactive);
        draw(ctx, coordinates, mx, my, interactive);
        int line = cy0 + ROW + 3;
        Theme.text(ctx, Theme.fit(target(), w - 2 * PAD), x + PAD, line + 2, s.pinned() && s.pos != null ? Theme.TEXT : Theme.MUTED);
        line += ROW;
        if (s.mode == BlockDataSession.Mode.COORDINATES) {
            int fw = (w - 2 * PAD - 3 * 10) / 3;
            int fx = x + PAD;
            for (var pair : List.of(Map.entry("X", cx), Map.entry("Y", cy), Map.entry("Z", cz))) {
                Theme.text(ctx, pair.getKey(), fx, line + 3, Theme.MUTED);
                place(pair.getValue().node, fx + 9, line + 1, fw);
                draw(ctx, pair.getValue().node, mx, my, interactive);
                fx += fw + 10;
            }
            line += ROW + 2;
        }
        int tw = Math.max(Theme.font().getWidth(t("tab_list").getString()), Theme.font().getWidth(t("tab_raw").getString())) + 8;
        place(listTab, x + PAD, line + 1, tw);
        place(rawTab, x + PAD + tw + 2, line + 1, tw);
        draw(ctx, listTab, mx, my, interactive);
        draw(ctx, rawTab, mx, my, interactive);
        int rest = x + PAD + 2 * tw + 6;
        if (tab == Tab.LIST) {
            place(search, rest, line + 1, x + w - PAD - rest);
            draw(ctx, search, mx, my, interactive);
        } else {
            int fw = Theme.font().getWidth(t("format").getString()) + 10;
            place(format, x + w - PAD - fw, line + 1, fw);
            format.enabled = rawError == null && rawEdited;
            draw(ctx, format, mx, my, interactive);
        }
        Theme.bar(ctx, x + 1, bodyTop - 2, x + w - 1, bodyTop - 1, Theme.alpha(Theme.EDGE, 0xC0));
        return hovered(mx, my);
    }

    /** "minecraft:chest  12 64 -30", with a lock mark while the block stays put, and the count of edits. */
    private String target() {
        if (s.pos == null) return "-";
        var st = s.state;
        String block = st == null ? "?" : Registries.BLOCK.getId(st.getBlock()).toString();
        String out = block + "  " + s.pos.getX() + " " + s.pos.getY() + " " + s.pos.getZ();
        if (s.mode == BlockDataSession.Mode.CROSSHAIR && s.pinned()) out += "  " + t("pinned").getString();
        if (s.dirty()) out += "  " + t("changed", s.changes()).getString();
        return out;
    }

    private @Nullable List<Text> list(DrawContext ctx, int mx, int my, boolean interactive) {
        List<Text> tip = null;
        boolean inBody = mx >= x && mx < x + w && my >= bodyTop && my < bodyTop + bodyH;
        ctx.enableScissor(x + 1, bodyTop, x + w - 1, bodyTop + bodyH);
        int labelEnd = x + PAD + (int) ((w - 2 * PAD) * 0.38);
        int typeX = x + w - PAD - 11 - TYPE_W;
        for (int i = 0; i < rows.size(); i++) {
            var r = rows.get(i);
            int ry = bodyTop + i * ROW - offset;
            if (ry + ROW <= bodyTop || ry >= bodyTop + bodyH) continue;
            boolean over = inBody && my >= ry && my < ry + ROW;
            if (r.section) {
                Theme.text(ctx, Theme.fit(r.label.getString(), w - 2 * PAD), x + PAD, ry + 2, Theme.markAt(x + PAD, ry));
                continue;
            }
            if (r.info) {
                Theme.text(ctx, Theme.fit(r.label.getString(), w - 2 * PAD - r.depth * INDENT), x + PAD + r.depth * INDENT, ry + 2, r.color);
                if (over) tip = List.of(r.label);
                continue;
            }
            if (over) Theme.box(ctx, x + 1, ry, w - 2, ROW, Theme.HOVER);
            int lx = x + PAD + (r.depth - 1) * INDENT;
            if (r.fold != null) {
                Theme.icon(ctx, opened(r.fold, r.depth) ? Icon.DOWN : Icon.RIGHT, lx, ry + 1, Theme.MUTED);
                lx += 10;
            }
            boolean marked = r.marked.getAsBoolean();
            int ctrlX = Math.max(labelEnd, lx + 24);
            Theme.text(ctx, Theme.fit(r.label.getString(), ctrlX - lx - 3), lx, ry + 2, marked ? Theme.markAt(lx, ry) : r.color);
            if (r.control != null) {
                place(r.control, ctrlX, ry, r.control instanceof Switch ? 18 : Math.max(10, typeX - 2 - ctrlX));
                drawBody(ctx, r.control, mx, my, interactive);
                if (r.field != null && bad.contains(r.field.id)) Theme.frame(ctx, r.control.x, r.control.y, r.control.w, r.control.h, Theme.DANGER);
            }
            if (r.extra == fill) {
                place(fill, typeX, ry, TYPE_W + 11);
                drawBody(ctx, fill, mx, my, interactive);
            } else {
                if (r.type != null) {
                    String type = Theme.fit(r.type.get(), TYPE_W);
                    Theme.text(ctx, type, typeX + TYPE_W - Theme.font().getWidth(type), ry + 2, Theme.FAINT);
                }
                if (r.extra != null && interactive && !s.applying()) {
                    place(r.extra, x + w - PAD - 11, ry, 11);
                    // The remove mark shows only on the row under the pointer, so the list stays quiet.
                    if (over) r.extra.render(ctx, mx, my, 0);
                    body.add(r.extra);
                }
            }
            if (over && tip == null) tip = r.tip.isEmpty() ? null : r.tip;
        }
        ctx.disableScissor();
        if (rows.size() * ROW > bodyH) {
            int track = bodyH, thumb = Math.max(8, track * bodyH / (rows.size() * ROW));
            int ty = bodyTop + (track - thumb) * offset / Math.max(1, rows.size() * ROW - bodyH);
            Theme.box(ctx, x + w - 3, ty, 2, thumb, Theme.alpha(Theme.EDGE_HOVER, 0xC0));
        }
        var nodeTip = inBody ? hovered(body, mx, my) : null;
        return nodeTip != null ? nodeTip : tip;
    }

    private @Nullable List<Text> raw(DrawContext ctx, int mx, int my, boolean interactive) {
        if (!rawEdited && focus != raw && rawVersion != s.version) {
            rawVersion = s.version;
            syncing = true;
            raw.setText(rawText());
            syncing = false;
            rawError = null;
        }
        int statusH = ROW;
        int bh = bodyH - statusH;
        if (raw.getWidth() != w - 2 * PAD || raw.getHeight() != bh) {
            raw.setWidth(w - 2 * PAD);
            raw.setHeight(bh);
        }
        raw.setX(x + PAD);
        raw.setY(bodyTop);
        raw.render(ctx, mx, my, 0);
        Text status = rawError != null ? rawError : rawEdited ? t("raw_ok") : !s.permitted ? t("raw_read_only")
                : t(s.tagReady() || s.state == null || !s.state.hasBlockEntity() ? "raw_hint" : "raw_no_tag");
        Theme.text(ctx, Theme.fit(status.getString(), w - 2 * PAD), x + PAD, bodyTop + bh + 2, rawError != null ? Theme.DANGER : Theme.MUTED);
        return rawError != null && my >= bodyTop + bh && my < bodyTop + bodyH && mx >= x && mx < x + w ? List.of(rawError) : null;
    }

    private @Nullable List<Text> footer(DrawContext ctx, int mx, int my, boolean interactive) {
        int bw = (w - 2 * PAD - 4) / 3;
        apply.enabled = s.canApply() && bad.isEmpty() && !(tab == Tab.RAW && rawError != null);
        reset.enabled = s.dirty() ? !s.applying() : s.canRestore();
        copy.enabled = s.effectiveState() != null && s.pos != null;
        place(apply, x + PAD, footTop, bw);
        place(reset, x + PAD + bw + 2, footTop, bw);
        place(copy, x + PAD + 2 * (bw + 2), footTop, w - 2 * PAD - 2 * (bw + 2));
        draw(ctx, apply, mx, my, interactive);
        draw(ctx, reset, mx, my, interactive);
        draw(ctx, copy, mx, my, interactive);
        Text line;
        int color = Theme.MUTED;
        if (s.note != null) { line = s.note; if (s.noteBad) color = Theme.DANGER; }
        else if (!interactive) {
            String k = key.get();
            line = k == null || k.isBlank() ? t("hint_unbound") : t("hint_key", k.replace(",", " + "));
        } else line = Text.empty();
        Theme.text(ctx, Theme.fit(line.getString(), w - 2 * PAD), x + PAD, footTop + BUTTON_H + 3, color);
        var nodeTip = hovered(mx, my);
        if (nodeTip != null) return nodeTip;
        int ly = footTop + BUTTON_H + 3;
        return s.note != null && mx >= x && mx < x + w && my >= ly && my < ly + ROW ? List.of(s.note) : null;
    }

    private void place(Node n, int nx, int ny, int nw) {
        n.x = nx;
        n.y = ny;
        n.w = nw;
        if (n.h <= 0) n.h = ROW;
    }

    /** Draws a node and, in an interactive frame, keeps it for the pointer. */
    private void draw(DrawContext ctx, Node n, int mx, int my, boolean interactive) {
        n.render(ctx, mx, my, 0);
        if (interactive) active.add(n);
    }

    private void drawBody(DrawContext ctx, Node n, int mx, int my, boolean interactive) {
        n.render(ctx, mx, my, 0);
        if (interactive) body.add(n);
    }

    /** Tooltip of the topmost node under the pointer among those drawn so far. */
    private @Nullable List<Text> hovered(int mx, int my) { return hovered(active, mx, my); }

    private static @Nullable List<Text> hovered(List<Node> nodes, int mx, int my) {
        for (int i = nodes.size() - 1; i >= 0; i--) {
            var n = nodes.get(i);
            if (n.tip != null && n.over(mx, my)) return n.tip.get();
        }
        return null;
    }

    // ---- pointer and keys -------------------------------------------------------------------------------------

    boolean over(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }

    /** Mouse press from the cursor screen; true when the panel took it. */
    boolean press(double mx, double my, int button) {
        if (!over(mx, my)) { focus(null); return false; }
        if (tab == Tab.RAW && raw.isMouseOver(mx, my)) {
            focus(raw);
            raw.mouseClicked(mx, my, button);
            return true;
        }
        boolean inBody = tab == Tab.LIST && my >= bodyTop && my < bodyTop + bodyH;
        var nodes = inBody ? body : active;
        for (int i = nodes.size() - 1; i >= 0; i--) {
            var n = nodes.get(i);
            if (!n.over(mx, my) || !n.enabled) continue;
            if (n instanceof Field f) focus(f.widget);
            else focus(null);
            n.click(mx, my, button);
            return true;
        }
        focus(null);
        if (inBody) {
            int i = (int) ((my - bodyTop + offset) / ROW);
            if (i >= 0 && i < rows.size()) {
                var r = rows.get(i);
                if (button == 1 && r.revert != null && r.marked.getAsBoolean()) r.revert.run();
                else if (button == 0 && r.fold != null) {
                    open.put(r.fold, !opened(r.fold, r.depth));
                    builtVersion = -1;
                }
            }
        }
        return true;
    }

    void drag(double mx, double my, int button) {
        if (focus == raw) raw.mouseDragged(mx, my, button, 0, 0);
    }

    void release(double mx, double my, int button) {
        if (focus == raw) raw.mouseReleased(mx, my, button);
    }

    /** Wheel: the list scrolls, the raw text scrolls itself, Shift over a cycler steps it. */
    boolean scroll(double mx, double my, double amount, boolean shift) {
        if (!over(mx, my) || amount == 0) return false;
        if (tab == Tab.RAW) { raw.mouseScrolled(mx, my, 0, amount); return true; }
        if (shift) for (var n : body) if (n instanceof Cycler && n.over(mx, my) && n.scroll(amount)) return true;
        offset = Math.max(0, Math.min(offset - (int) Math.round(amount * ROW * 2), Math.max(0, rows.size() * ROW - bodyH)));
        return true;
    }

    /** Keys go to the field with the keyboard; Enter and Tab let it go. Escape is left to the screen (it closes). */
    boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) return false;
        if (focus instanceof TextFieldWidget f) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER || keyCode == GLFW.GLFW_KEY_TAB) { focus(null); return true; }
            f.keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        if (focus instanceof EditBoxWidget box) {
            // Read only: moving, selecting and copying still work; nothing that changes the text gets through.
            if (s.permitted || reading(keyCode)) box.keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        return false;
    }

    private static boolean reading(int keyCode) {
        return Screen.isCopy(keyCode) || Screen.isSelectAll(keyCode) || switch (keyCode) {
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN, GLFW.GLFW_KEY_HOME,
                    GLFW.GLFW_KEY_END, GLFW.GLFW_KEY_PAGE_UP, GLFW.GLFW_KEY_PAGE_DOWN -> true;
            default -> false;
        };
    }

    boolean charTyped(char c, int modifiers) {
        if (focus instanceof TextFieldWidget f) return f.charTyped(c, modifiers);
        if (focus instanceof EditBoxWidget box) return !s.permitted || box.charTyped(c, modifiers);
        return false;
    }

    /** Gives the keyboard to a widget (null: to nobody); a field let go shows the live value again. */
    private void focus(@Nullable Object widget) {
        if (focus == widget) return;
        if (focus instanceof TextFieldWidget f) f.setFocused(false);
        if (focus instanceof EditBoxWidget box) box.setFocused(false);
        focus = widget;
        if (widget instanceof TextFieldWidget f) f.setFocused(true);
        if (widget instanceof EditBoxWidget box) box.setFocused(true);
        builtVersion = -1;
    }

    /** The screen closed: nothing keeps the keyboard. */
    void closed() { focus(null); }

    // ---- actions ----------------------------------------------------------------------------------------------

    private void mode(BlockDataSession.Mode m) {
        if (s.mode == m || s.applying()) return;
        if (m == BlockDataSession.Mode.COORDINATES) {
            // Start from the block shown, or from the player's feet.
            BlockPos from = s.pos;
            if (from == null && client.player != null) from = client.player.getBlockPos();
            if (from != null) {
                cx.quiet(Integer.toString(from.getX()));
                cy.quiet(Integer.toString(from.getY()));
                cz.quiet(Integer.toString(from.getZ()));
            }
            s.mode = m;
            coordsChanged();
        } else s.mode = m;
        s.version++;
    }

    private void coordsChanged() {
        try {
            s.coords = new BlockPos(Integer.parseInt(cx.widget.getText().trim()), Integer.parseInt(cy.widget.getText().trim()),
                    Integer.parseInt(cz.widget.getText().trim()));
        } catch (NumberFormatException e) {
            s.coords = null;
        }
    }

    private void tab(Tab to) {
        if (tab == to) return;
        tab = to;
        focus(null);
        rawEdited = false;
        rawError = null;
        rawVersion = -1;
    }

    private void reset() {
        if (s.dirty()) {
            s.discardEdits();
            rawEdited = false;
            rawError = null;
            rawVersion = -1;
        } else s.restore();
    }

    private void copy() {
        String command = s.command();
        if (command == null) return;
        client.keyboard.setClipboard(command);
        // The chat line takes LIMIT characters without the slash; longer commands only fit a command block.
        s.say(false, command.length() - 1 > BlockDataPlan.LIMIT ? "copied_long"
                : s.source == BlockDataSession.Source.CLIENT ? "copied_public" : "copied", command.length());
    }

    // ---- raw text ---------------------------------------------------------------------------------------------

    /** The block as F3+I writes it: the state, then the tag laid out one key per line. */
    private String rawText() {
        var st = s.effectiveState();
        if (st == null) return "";
        String head = BlockArgumentParser.stringifyBlockState(st);
        var tag = s.tagReady() ? s.effectiveNbt() : null;
        return tag == null ? head : head + "\n" + new NbtTextFormatter("  ", 0).apply(tag).getString();
    }

    private void format() {
        if (rawError != null) return;
        rawEdited = false;
        rawVersion = -1;
    }

    private void rawChanged(String text) {
        if (syncing) return;
        rawEdited = true;
        if (s.state == null) return;
        try {
            var parsed = parseRaw(text);
            rawError = null;
            s.replace(parsed.state(), s.tagReady() ? parsed.nbt() : null);
        } catch (CommandSyntaxException e) {
            rawError = error(text, e);
        }
    }

    record Parsed(BlockState state, @Nullable NbtCompound nbt) {}

    /**
     * Reads the raw text: a block state, optionally followed by a tag on the same or the next lines. A pasted F3+I
     * command is taken as it is: a leading "/setblock x y z" is skipped (the coordinates stay the shown block's),
     * and so is a trailing mode word. Without a tag the block entity is left as it is; "{}" empties it.
     */
    static Parsed parseRaw(String text) throws CommandSyntaxException {
        var reader = new StringReader(text);
        reader.skipWhitespace();
        if (reader.canRead() && reader.peek() == '/') reader.skip();
        int mark = reader.getCursor();
        if (reader.readUnquotedString().equals("setblock")) {
            for (int i = 0; i < 3; i++) {
                reader.skipWhitespace();
                while (reader.canRead() && !Character.isWhitespace(reader.peek())) reader.skip();
            }
            reader.skipWhitespace();
        } else reader.setCursor(mark);
        var block = BlockArgumentParser.block(Registries.BLOCK.getReadOnlyWrapper(), reader, false);
        reader.skipWhitespace();
        NbtCompound tag = null;
        if (reader.canRead() && reader.peek() == '{') {
            tag = new StringNbtReader(reader).parseCompound();
            reader.skipWhitespace();
        }
        if (reader.canRead()) {
            String rest = reader.getRemaining().trim();
            if (!rest.equals("replace") && !rest.equals("destroy") && !rest.equals("keep")) throw StringNbtReader.TRAILING.createWithContext(reader);
        }
        return new Parsed(block.blockState(), tag);
    }

    /** "Line 3, column 7: <message>" from a parse error's position in the raw text. */
    private static Text error(String text, CommandSyntaxException e) {
        int at = Math.max(0, Math.min(text.length(), e.getCursor()));
        int line = 1, col = 1;
        for (int i = 0; i < at; i++) { if (text.charAt(i) == '\n') { line++; col = 1; } else col++; }
        return t("raw_error", line, col, Texts.toText(e.getRawMessage()));
    }
}
