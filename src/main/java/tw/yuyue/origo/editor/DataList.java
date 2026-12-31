package tw.yuyue.origo.editor;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.*;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Language;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.origo.analysis.BlockDataPlan;
import tw.yuyue.origo.editor.DataSchema.Kind;
import tw.yuyue.origo.editor.DataSchema.Shape;
import tw.yuyue.origo.editor.DataSchema.Type;
import tw.yuyue.origo.gui.theme.Theme;
import tw.yuyue.origo.gui.theme.Theme.Icon;
import tw.yuyue.origo.gui.theme.Ui.*;
import tw.yuyue.origo.mixin.TextFieldWidgetAccessor;

/**
 * The list of the three data editors' panels (user decision: the block editor lists a tag the same way as the entity
 * editor): rows of name, value and type with folding, search, a scroll position, and the controls a tag key gets
 * from its kind. DataPanel (entity, item) and BlockDataPanel (block) each draw their own header, raw text tab and
 * footer and put their own rows around the tag's (the block's state, readings and signal helper).
 *
 * Every key that can be changed is a row (user decision), from the DataSchema shape the panel passes: a key the tag
 * lacks shows faint with its starting value and comes into being when edited. Controls follow the key's kind: a
 * switch for a flag, a field with "&" codes and a look toolbar for a text component (StyledText), an item row with the
 * stack's icon, "from hand" and clear, a field with suggestions for a registry id, a search to add an effect or an
 * enchantment, a list of mobs to add a passenger, and plain fields for the rest, each with a hint of how its value is
 * written (user decision: shown while typed in and in the tooltip). Keys the schema does not know show after the
 * known ones, as their value's own type.
 * Dropdowns (the add search, an id field's suggestions) show DROP matches at once; the wheel over them moves through
 * the rest (user report: the add search could not show every enchantment).
 * When edits go out (user decision): with "Send at once" on (each editor's setting), a switch, a button, a pick from
 * a list and Enter in a field send every waiting edit; typing alone waits for Enter or Apply. Off, everything waits
 * for Apply. A send asked for while one runs goes out when it ends.
 *
 * Names: a tag key is shown in the game's language where the lang files name it (mc.ui.block_data.key.<raw name>),
 * list elements by what they hold (the slot, the effect, the mob), values never; the tooltip keeps the raw path.
 * Read only (Target.editable false): only keys the tag has show, values are plain text (a switch shows its state, a
 * text its look), and nothing can be added or removed.
 * Text fields are kept by their row's path across rebuilds, so the one being typed in keeps its text, cursor and
 * focus, and a field nobody types in shows the live value again. Positions come from the last frame drawn.
 * Depends on: Theme and Ui, DataSchema, StyledText, BlockDataPlan (row text and parsing), TextFieldWidgetAccessor.
 * Used by: DataPanel, BlockDataPanel. Render thread only.
 */
final class DataList {
    /** INSET: where the text inside a field or button starts, which plain values follow. */
    static final int ROW = 12, PAD = 4, INDENT = 8, TYPE_W = 38, NARROW = 170, INSET = 4;
    /** Rows of a dropdown shown at once. */
    static final int DROP = 8;

    /** The tag a list edits, the part the three sessions share. Client thread. */
    interface Target {
        /** Whether edits are taken now (permission, game mode, target kind, no send running). */
        boolean editable();
        boolean touched(String top);
        /** Sets the value at path, making the compounds above it when they are missing. */
        void set(List<Object> path, NbtElement value);
        void remove(List<Object> path);
        /** Appends a copy of the list's last element. */
        void grow(List<Object> path);
        /** Appends an element to the list at path, making the list when it is missing. */
        void add(List<Object> path, NbtElement element);
        /** The stack "from hand" uses, as a tag; null when the player holds none. */
        default @Nullable NbtCompound held() { return null; }
        /** Puts the held stack into the stack at path; now: sent at once (Send at once is on). */
        default void fill(List<Object> path, boolean now) {}
        /** Empties the stack at path; now as for fill. */
        default void clear(List<Object> path, boolean now) {}
        void revert(String top);
        /**
         * The slots a list at path addresses, {first, past the last}, or null for stacks without slots: the type's,
         * unless the target knows better (a block's own inventory).
         */
        default int @Nullable [] slots(List<Object> path, @Nullable Type t) { return t != null && t.slotted() ? new int[] {t.slotLo(), t.slotHi()} : null; }
        /** Why the value at path cannot be changed although the target takes edits (a player's health on another server); null when it can. */
        default @Nullable Text locked(List<Object> path) { return null; }
        /** Whether the value at path can be taken away. */
        default boolean removable(List<Object> path) { return true; }
        /** What a slot number means in the list at path ("Hotbar 3"); null for the plain number. */
        default @Nullable Text slotName(List<Object> path, int slot) { return null; }
        /**
         * The empty slots of the list at path that get a row of their own (a player's armor and off hand); null for a
         * list without such slots.
         */
        default int @Nullable [] vacant(List<Object> path, @Nullable NbtList list) { return null; }
        /** Puts the held stack into an empty slot of the list at path; now as for fill. */
        default void fillSlot(List<Object> path, int slot, boolean now) {}
        /** Whether passengers can be added here (the entity editor). */
        default boolean rides() { return false; }
        /** Whether passengers can be let off here. */
        default boolean unseats() { return rides(); }
        /** Puts a new mob of this type on the target as a passenger, at once. */
        default void ride(String type) {}
        /** Lets the passenger at this index of Passengers get off, at once. */
        default void dismount(int index) {}
        boolean canApply();
        void apply();
        boolean applying();
        /** A note for the foot line (a list that is full, nothing in hand). */
        default void say(boolean bad, Text text) {}
    }

    /** The panel's keyboard: which widget has it and handing it to another (null: none). */
    interface Host {
        @Nullable Object focus();
        void focus(@Nullable Object widget);
    }

    static final class Row {
        final int depth, parent;
        final Text label;
        @Nullable Supplier<String> type;
        @Nullable Node control, extra;
        /** A control in the type column and the remove strip (the signal helper's Fill). */
        @Nullable Node side;
        @Nullable ValueField field;
        @Nullable String fold;
        /** Whether a fold starts open. */
        boolean opens;
        boolean info, section, absent;
        /** The row's control spans the row from its indent (toolbar, palette, hints, suggestions). */
        boolean wide;
        /** A row of a dropdown, which the wheel moves through. */
        boolean drop;
        int color = Theme.TEXT;
        BooleanSupplier marked = () -> false;
        @Nullable Runnable revert;
        String find = "";
        List<Text> tip = List.of();
        /** A control drawn only as wide as its text (the list grow button); 0 fills the value column. */
        int fit;
        /** A stack's icon at the start of the value column. */
        @Nullable ItemStack item;
        /** Buttons at the end of the value column (from hand, clear). */
        List<Node> tools = List.of();
        Row(int depth, int parent, Text label) { this.depth = depth; this.parent = parent; this.label = label; }
    }

    private final Target target;
    private final Host host;
    private final BooleanSupplier names, live;
    private final MinecraftClient client = MinecraftClient.getInstance();

    final List<Row> rows = new ArrayList<>();
    private final Map<String, Boolean> open = new HashMap<>();
    private final Map<String, ValueField> fields = new HashMap<>();
    /** Fields whose text does not parse, while they keep the keyboard. */
    final Set<String> bad = new HashSet<>();
    private String query = "";
    private int offset, top, height, left, width;
    /** A fold, the add search or a dropdown moved: the panel builds the rows again. */
    boolean stale;
    /** A send asked for while one ran: it goes out when that one ends (see sendWaiting). */
    private boolean sendLater;
    private boolean syncing;

    /** The list an element is being chosen for (an effect, an enchantment, a passenger), by row id; null for none. */
    private @Nullable String adding;
    private List<Object> addingPath = List.of();
    private @Nullable Type addingType;
    final ValueField adder;

    /** The dropdown shown: whose it is (field or list id and the typed text), its first match and the count. */
    private String dropKey = "";
    private int dropStart, dropTotal;

    private final List<Node> body = new ArrayList<>();

    /** A node whose click leaves the keyboard with the field that has it (the text toolbar). */
    interface Keep {}

    /** A text field and what an accepted edit does with its text; only a real change of the text counts. */
    final class ValueField {
        final String id;
        final TextFieldWidget widget;
        final Field node;
        Consumer<String> edit = t -> {};
        /** The look of a text component field; null for plain text. */
        @Nullable StyledText.Base styled;
        /** Whether Enter here sends the waiting edits: a data row's field, not a search or the panel's own. */
        boolean commits;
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
            widget.setRenderTextProvider((shown, first) -> styled == null
                    ? OrderedText.styledForwardsVisitedString(shown, net.minecraft.text.Style.EMPTY)
                    : StyledText.field(widget.getText(), shown, first, styled, Theme.TEXT & 0xFFFFFF));
            node = new Field(widget);
        }

        /** Shows the live text unless the player is typing here; text that did not parse goes with it. */
        void show(String text) {
            if (host.focus() == widget) return;
            bad.remove(id);
            if (widget.getText().equals(text)) return;
            quiet(text);
            widget.setCursorToStart(false);
        }

        /** Sets the text as the panel's own doing (no edit). */
        void quiet(String text) {
            syncing = true;
            widget.setText(text);
            last = text;
            syncing = false;
        }
    }

    DataList(Target target, Host host, BooleanSupplier names, BooleanSupplier live) {
        this.target = target;
        this.host = host;
        this.names = names;
        this.live = live;
        adder = new ValueField("#add", 64);
        adder.widget.setPlaceholder(t("add_search"));
        adder.edit = typed -> stale = true;
    }

    static Text b(String key, Object... args) { return Text.translatable("mc.ui.block_data." + key, args); }

    static Text t(String key, Object... args) { return Text.translatable("mc.ui.data." + key, args); }

    // ---- building ---------------------------------------------------------------------------------------------

    /** Another target: its paths mean other values, so folds, fields, marks, the add search and the scroll go. */
    void forget() {
        fields.values().removeIf(f -> host.focus() != f.widget);
        open.clear();
        bad.clear();
        offset = 0;
        adding = null;
        dropKey = "";
        sendLater = false;
    }

    /** Starts the rows anew; query is the search text (lower case, trimmed), which opens every fold. */
    void begin(String query) {
        rows.clear();
        stale = false;
        this.query = query;
        if (!target.editable()) adding = null;
    }

    /** Ends the rows: a search keeps the matches. */
    void end() { if (!query.isEmpty()) filter(query); }

    Row row(int depth, int parent, Text label) {
        var r = new Row(depth, parent, label);
        rows.add(r);
        return r;
    }

    void info(Text text, int color) { info(text, color, 1); }

    /** A line of text in the list (a note, "loading"); depth indents it. */
    void info(Text text, int color, int depth) {
        var r = row(depth, -1, text);
        r.info = true;
        r.color = color;
    }

    /** A heading (the block editor's sections); kept while searching when anything under it is. */
    void section(Text label) { row(0, -1, label).section = true; }

    /** A data row's field, kept across rebuilds by id; Enter in it sends. */
    ValueField field(String id) { return field(id, 32767); }

    ValueField field(String id, int limit) {
        var f = fields.computeIfAbsent(id, k -> new ValueField(k, limit));
        f.widget.setEditable(target.editable());
        f.styled = null;
        f.commits = true;
        f.widget.setPlaceholder(null);
        return f;
    }

    /** The rows of a tag: see the class comment. */
    void tag(@Nullable NbtCompound tag, Shape shape) { compound(List.of(), "", tag, shape, 1, -1); }

    private boolean focused(String id) {
        var f = fields.get(id);
        return f != null && host.focus() == f.widget;
    }

    /** A key's or state property's name for its row: in the game's language when named so and wanted, else raw. */
    Text name(String raw) {
        String k = "mc.ui.block_data.key." + raw;
        return names.getAsBoolean() && I18n.hasTranslation(k) ? Text.translatable(k) : Text.literal(raw);
    }

    /** As name, for a key that means something else in its list (an attribute's Base is no banner's color). */
    private Text name(List<Object> path, String raw) {
        String own = path.size() >= 3 ? path.get(0) + "." + raw : raw;
        return own.equals(raw) || !I18n.hasTranslation("mc.ui.block_data.key." + own) ? name(raw) : name(own);
    }

    private static String join(String id, String k) { return id.isEmpty() ? BlockDataPlan.key(k) : id + "." + BlockDataPlan.key(k); }

    /**
     * The keys of a compound: the known ones in the schema's order (also the missing ones while editing), then the
     * others it has, sorted. A key whose keys show at its own level (an item's "tag") adds them here.
     */
    private void compound(List<Object> path, String id, @Nullable NbtCompound c, Shape shape, int depth, int parent) {
        var known = new HashSet<String>();
        boolean editable = target.editable();
        for (var f : shape.fields()) {
            known.add(f.name());
            NbtElement value = c == null ? null : c.get(f.name());
            if (f.flatten()) {
                var inner = f.type().shape() == null ? Shape.EMPTY : f.type().shape();
                var sub = value instanceof NbtCompound c2 ? c2 : null;
                if (sub != null || value == null && editable) compound(append(path, f.name()), join(id, f.name()), sub, inner, depth, parent);
                continue;
            }
            if (value == null && (!editable || f.type().kind() == Kind.ANY || target.locked(append(path, f.name())) != null)) continue;
            node(append(path, f.name()), join(id, f.name()), f.name(), null, f.type(), f.fallback(), value, depth, parent, false);
        }
        if (c != null) for (String k : new TreeSet<>(c.getKeys()))
            if (!known.contains(k)) node(append(path, k), join(id, k), k, null, null, null, c.get(k), depth, parent, false);
    }

    /** The kind a value is edited as: the schema's, else one read from the value itself. */
    private static Kind kind(@Nullable Type t, @Nullable NbtElement e) {
        if (t != null && t.kind() != Kind.ANY && fits(t.kind(), e)) return t.kind();
        // Unknown, or a value of another type than the schema says (a mod, an old world): shown as it is.
        if (e instanceof NbtCompound) return Kind.COMPOUND;
        if (e instanceof NbtList) return Kind.LIST;
        return Kind.ANY;
    }

    private static boolean fits(Kind k, @Nullable NbtElement e) {
        if (e == null) return true;
        return switch (k) {
            case BOOL -> e instanceof NbtByte;
            case TEXT, ID, STRING -> e instanceof NbtString;
            case UUID -> e instanceof NbtIntArray a && a.size() == 4;
            case ITEM, COMPOUND -> e instanceof NbtCompound;
            case LIST, RIDERS -> e instanceof NbtList;
            case INTS -> e instanceof NbtIntArray;
            default -> e instanceof AbstractNbtNumber;
        };
    }

    /**
     * One value and, when it is open, everything under it. label: the raw key, or "[i]" for a list element, which
     * shows elementName when it has one; e null: a key the tag lacks, shown with its starting value.
     */
    private void node(List<Object> path, String id, String label, @Nullable Text elementName, @Nullable Type t,
                      @Nullable String fallback, @Nullable NbtElement e, int depth, int parent, boolean fixedElement) {
        int index = rows.size();
        boolean isKey = !label.startsWith("[");
        var shown = elementName != null ? elementName : isKey ? name(path, label) : Text.literal(label);
        var r = row(depth, parent, shown);
        r.absent = e == null;
        String found = (isKey ? label + " " : "") + shown.getString();
        String top = (String) path.get(0);
        Text lock = target.editable() ? target.locked(path) : null;
        boolean editable = target.editable() && lock == null;
        if (lock != null) r.color = Theme.MUTED;
        Kind kind = kind(t, e);
        NbtElement like = e != null ? e : t != null ? DataSchema.fresh(t, fallback) : NbtString.of("");
        r.marked = () -> target.touched(top);
        r.type = () -> typeName(kind, like);
        r.revert = path.size() == 1 ? () -> target.revert(top) : null;
        r.tip = List.of(Text.literal(id));
        if (editable && e != null && !fixedElement && kind != Kind.RIDERS && target.removable(path)) {
            var remove = new Button(Text.empty(), Icon.CLOSE, () -> { target.remove(path); commit(); }).style(Style.GHOST);
            remove.size(11, ROW);
            remove.tip(b("remove"));
            r.extra = remove;
        }
        switch (kind) {
            case BOOL -> {
                boolean on = e instanceof AbstractNbtNumber n ? n.byteValue() != 0 : "1".equals(fallback);
                var sw = new Switch(() -> on, () -> { target.set(path, NbtByte.of(!on)); commit(); });
                sw.enabled = editable;
                r.control = sw;
                r.find = found + " " + on;
            }
            case TEXT -> text(r, path, id, e, found, editable);
            case ITEM -> item(r, path, id, (NbtCompound) e, found, depth, index, editable, fixedElement);
            case COMPOUND -> {
                var c = (NbtCompound) e;
                r.fold = id;
                r.opens = c != null && depth == 1 && c.getSize() <= 8;
                r.control = new Label(() -> Text.literal(c == null ? "{0}" : summary(c)), () -> Theme.MUTED);
                r.find = found;
                if (opened(id, r.opens)) compound(path, id, c, t != null && t.shape() != null ? t.shape() : Shape.EMPTY, depth + 1, index);
            }
            case LIST -> list(r, path, id, t, (NbtList) e, found, depth, index, editable);
            case RIDERS -> riders(r, path, id, t, (NbtList) e, found, depth, index, editable);
            default -> value(r, path, id, kind, t, fallback, e, like, found, editable);
        }
        if (lock != null) {
            var tip = new ArrayList<>(r.tip);
            tip.add(lock);
            r.tip = tip;
        }
    }

    /** Numbers, strings, ids (with suggestions while typed in) and UUIDs, each with a hint of how it is written. */
    private void value(Row r, List<Object> path, String id, Kind kind, @Nullable Type t, @Nullable String fallback,
                       @Nullable NbtElement e, NbtElement like, String found, boolean editable) {
        String text = e == null ? "" : kind == Kind.UUID ? NbtHelper.toUuid(e).toString() : BlockDataPlan.text(e);
        String registry = kind == Kind.ID && t != null ? t.registry() : null;
        Text named = registry != null && e != null ? DataSchema.name(registry, e.asString()) : null;
        // A key of its own meaning (a game mode's number) says more than its type.
        Object last = path.get(path.size() - 1);
        String own = "mc.ui.data.hint.key." + last;
        Text hint = last instanceof String && I18n.hasTranslation(own) ? Text.translatable(own) : hint(kind, like);
        if (editable) {
            var f = field(id);
            if (e == null) f.widget.setPlaceholder(Text.literal(kind == Kind.UUID ? "-" : BlockDataPlan.text(like)).styled(st -> st.withColor(Theme.FAINT & 0xFFFFFF)));
            f.show(text);
            f.edit = typed -> {
                if (typed.isEmpty() && e == null) { bad.remove(id); target.remove(path); return; }
                NbtElement v;
                if (kind == Kind.UUID) {
                    try {
                        v = NbtHelper.fromUuid(java.util.UUID.fromString(typed.trim()));
                    } catch (IllegalArgumentException ex) {
                        v = null;
                    }
                } else v = BlockDataPlan.parse(like, typed);
                if (v == null) bad.add(id);
                else { bad.remove(id); target.set(path, v); }
            };
            r.control = f.node;
            r.field = f;
            if (focused(id)) {
                if (hint != null) note(r, hint);
                if (registry != null) suggestions(r, path, id, registry, f.widget.getText());
            }
        } else r.control = new Label(() -> Text.literal(named == null ? text : named.getString() + "  " + text), () -> Theme.TEXT);
        r.find = found + " " + text + (named == null ? "" : " " + named.getString());
        var tip = new ArrayList<Text>(List.of(Text.literal(id)));
        if (named != null) tip.add(named);
        if (!text.isEmpty()) tip.add(Text.literal(Theme.fit(text, 300)));
        if (hint != null && editable) tip.add(hint);
        r.tip = tip;
    }

    /**
     * How a value of this kind is written, for the line under its field and its tooltip (user decision: a hint for
     * each type instead of more switches); null where there is nothing to type (a compound shown as a field).
     */
    static @Nullable Text hint(Kind kind, NbtElement like) {
        String key = switch (kind) {
            case BYTE -> "byte";
            case SHORT -> "short";
            case INT -> "int";
            case LONG -> "long";
            case FLOAT, DOUBLE -> "decimal";
            case STRING -> "string";
            case ID -> "id";
            case UUID -> "uuid";
            case INTS -> "int_array";
            default -> switch (like.getType()) {
                // A byte the table does not know may be a flag: the hint says how one is written.
                case NbtElement.BYTE_TYPE -> "byte_any";
                case NbtElement.SHORT_TYPE -> "short";
                case NbtElement.INT_TYPE -> "int";
                case NbtElement.LONG_TYPE -> "long";
                case NbtElement.FLOAT_TYPE, NbtElement.DOUBLE_TYPE -> "decimal";
                case NbtElement.STRING_TYPE -> "string";
                case NbtElement.BYTE_ARRAY_TYPE -> "byte_array";
                case NbtElement.INT_ARRAY_TYPE -> "int_array";
                case NbtElement.LONG_ARRAY_TYPE -> "long_array";
                default -> null;
            };
        };
        return key == null ? null : t("hint." + key);
    }

    /** A faint line under the row being typed in. */
    private void note(Row field, Text text) {
        var r = row(field.depth + 1, rows.indexOf(field), Text.empty());
        r.wide = true;
        r.control = new Label(() -> text, () -> Theme.FAINT);
    }

    /** A text component: "&" codes in the field, the look toolbar and a preview under it while it is typed in. */
    private void text(Row r, List<Object> path, String id, @Nullable NbtElement e, String found, boolean editable) {
        var base = base(path);
        String codes = e == null ? "" : StyledText.fromJson(e.asString(), base);
        if (editable) {
            var f = field(id);
            f.styled = base;
            f.show(codes);
            boolean element = path.get(path.size() - 1) instanceof Integer;
            f.edit = typed -> {
                // An empty name goes; an empty lore line stays as an empty line.
                if (typed.isEmpty() && !element) target.remove(path);
                else target.set(path, NbtString.of(StyledText.json(typed, base)));
            };
            r.control = f.node;
            r.field = f;
            if (focused(id)) toolbar(r, f, base);
        } else r.control = new StyledLabel(() -> StyledText.preview(codes, base));
        r.find = found + " " + StyledText.plain(codes);
        r.tip = List.of(Text.literal(id), StyledText.preview(codes, base), t("text_codes"));
    }

    /** Whether a text is an item's name, a lore line or anything else, for the look the game gives it. */
    private static StyledText.Base base(List<Object> path) {
        int n = path.size();
        if (n >= 2 && "Name".equals(path.get(n - 1)) && "display".equals(path.get(n - 2))) return StyledText.Base.NAME;
        if (n >= 2 && path.get(n - 1) instanceof Integer && "Lore".equals(path.get(n - 2))) return StyledText.Base.LORE;
        return StyledText.Base.PLAIN;
    }

    /** A stack: its icon and name, "from hand" and clear; open, its own keys. */
    private void item(Row r, List<Object> path, String id, @Nullable NbtCompound c, String found, int depth, int index,
                      boolean editable, boolean fixedElement) {
        ItemStack stack = c == null || c.isEmpty() ? ItemStack.EMPTY : ItemStack.fromNbt(c);
        r.item = stack;
        Text name = stack.isEmpty() ? t("item_empty") : Text.literal(stack.getName().getString() + (stack.getCount() > 1 ? " x" + stack.getCount() : ""));
        r.control = new Label(() -> name, () -> stack.isEmpty() ? Theme.FAINT : Theme.TEXT);
        r.find = found + " " + name.getString();
        if (editable) {
            var fill = new Button(t("fill"), null, () -> target.fill(path, live.getAsBoolean())).style(Style.GHOST);
            fill.size(Theme.font().getWidth(t("fill").getString()) + 8, ROW);
            fill.tip(t("fill_tip"));
            if (path.get(path.size() - 1) instanceof Integer && !fixedElement) {
                // An element of a list that can shrink (a container's Items): the remove mark empties it. Risk: an
                // emptied entry left in place reads as slot 0 and would wipe the stack there.
                r.tools = List.of(fill);
            } else {
                var clear = new Button(Text.empty(), Icon.CLOSE, () -> target.clear(path, live.getAsBoolean())).style(Style.GHOST);
                clear.size(11, ROW);
                clear.enabled = !stack.isEmpty();
                clear.tip(t("clear_tip"));
                r.tools = List.of(fill, clear);
                // A slot (hand, armor) or a single stack key: clear replaces the remove mark, the slot stays, empty.
                r.extra = null;
            }
        }
        if (c != null && !c.isEmpty()) {
            r.fold = id;
            if (opened(id, false)) compound(path, id, c, DataSchema.item(c), depth + 1, index);
        }
    }

    /** A list: its size and an add button fitting what it holds; open, its elements. */
    private void list(Row r, List<Object> path, String id, @Nullable Type t, @Nullable NbtList l, String found, int depth,
                      int index, boolean editable) {
        r.fold = id;
        r.find = found;
        int[] slots = t == null ? null : target.slots(path, t);
        int[] vacant = target.vacant(path, l);
        // A container's stacks start open: they are what its row is for. A player's many slots start closed.
        r.opens = l != null && depth == 1 && (l.size() <= 8 || slots != null) && vacant == null;
        int size = l == null ? 0 : l.size();
        Type element = t == null ? null : t.element();
        Runnable add = editable ? adder(path, id, t, l, slots) : null;
        if (add == null) r.control = new Label(() -> Text.literal("[" + size + "]"), () -> Theme.MUTED);
        else {
            var grow = new Button(() -> Text.literal("[" + size + "]  +"), null, add).style(Style.GHOST);
            grow.tip(slots != null ? b("grow_slot") : b("grow"));
            r.control = grow;
            r.fit = Theme.font().getWidth("[" + size + "]  +") + 2 * INSET;
        }
        var choosing = addingType;
        if (id.equals(adding) && editable && choosing != null) {
            String registry = DataSchema.chosen(choosing);
            if (registry != null) chooser(r.depth + 1, index, id, registry, present(l), chosen -> target.add(path, DataSchema.element(choosing, chosen)));
        }
        if (!opened(id, r.opens)) return;
        boolean fixed = t != null && t.fixed();
        if (l != null) for (int i = 0; i < l.size(); i++)
            node(append(path, i), id + "[" + i + "]", "[" + i + "]", element(path, t, i, l.get(i)), element, null, l.get(i), depth + 1, index, fixed);
        if (editable && vacant != null) for (int slot : vacant) vacant(path, id, slot, depth + 1, index);
    }

    /** An empty slot of its own: only "from hand" can act on it. */
    private void vacant(List<Object> path, String id, int slot, int depth, int parent) {
        var named = target.slotName(path, slot);
        var r = row(depth, parent, named == null ? t("slot", slot) : named);
        r.absent = true;
        r.control = new Label(() -> t("item_empty"), () -> Theme.FAINT);
        r.find = r.label.getString();
        r.tip = List.of(Text.literal(id));
        var fill = new Button(t("fill"), null, () -> target.fillSlot(path, slot, live.getAsBoolean())).style(Style.GHOST);
        fill.size(Theme.font().getWidth(t("fill").getString()) + 8, ROW);
        fill.tip(t("fill_tip"));
        r.tools = List.of(fill);
    }

    /** The ids already in a list's elements, left out of its add search. */
    private static Set<String> present(@Nullable NbtList l) {
        var out = new HashSet<String>();
        if (l != null) for (var e : l) if (e instanceof NbtCompound c) for (String k : c.getKeys()) if (c.get(k) instanceof NbtString s) out.add(s.asString());
        return out;
    }

    /**
     * An entity's passengers (user decision): each shows the mob it is, gets off with the remove mark, and is edited
     * by aiming at it; + chooses a mob from the ones with a spawn egg to put on. Both act at once, Send at once or not,
     * as they spawn or move entities rather than change this tag.
     */
    private void riders(Row r, List<Object> path, String id, @Nullable Type t, @Nullable NbtList l, String found, int depth,
                        int index, boolean editable) {
        r.fold = id;
        r.find = found;
        r.opens = depth == 1;
        int size = l == null ? 0 : l.size();
        boolean can = editable && target.rides() && t != null, off = editable && target.unseats();
        if (!can) r.control = new Label(() -> Text.literal("[" + size + "]"), () -> Theme.MUTED);
        else {
            var grow = new Button(() -> Text.literal("[" + size + "]  +"), null, () -> {
                adding = id;
                addingPath = path;
                addingType = t;
                adder.quiet("");
                host.focus(adder.widget);
            }).style(Style.GHOST);
            grow.tip(t("ride_tip"));
            r.control = grow;
            r.fit = Theme.font().getWidth("[" + size + "]  +") + 2 * INSET;
        }
        r.tip = List.of(Text.literal(id), t("riders_tip"));
        if (can && id.equals(adding)) chooser(r.depth + 1, index, id, "mob", Set.of(), target::ride);
        if (l == null || !opened(id, r.opens)) return;
        for (int i = 0; i < l.size(); i++) {
            String type = l.get(i) instanceof NbtCompound c ? c.getString("id") : "";
            var named = DataSchema.name("entity_type", type);
            var e = row(depth + 1, index, Text.literal("[" + i + "] " + (named == null ? type : named.getString())));
            e.control = new Label(() -> Text.literal(type), () -> Theme.MUTED);
            e.find = e.label.getString() + " " + type;
            e.tip = List.of(Text.literal(id + "[" + i + "]"), t("rider_tip"));
            if (off) {
                int at = i;
                var let = new Button(Text.empty(), Icon.CLOSE, () -> target.dismount(at)).style(Style.GHOST);
                let.size(11, ROW);
                let.tip(t("dismount"));
                e.extra = let;
            }
        }
    }

    /**
     * What the list's add button does, or null for none: choose an id (effects, enchantments), add an empty line (lore),
     * the held stack (item lists; in a container's first free slot, Shift: every free slot), an empty string, a copy of
     * the last element, or a fixed-size list's starting value.
     */
    private @Nullable Runnable adder(List<Object> path, String id, @Nullable Type t, @Nullable NbtList l, int @Nullable [] slots) {
        Type element = t == null ? null : t.element();
        if (t != null && t.fixed()) {
            if (l != null) return null;
            return () -> { target.set(path, DataSchema.fresh(t, null)); commit(); };
        }
        if (t != null && DataSchema.chosen(t) != null) return () -> {
            adding = id;
            addingPath = path;
            addingType = t;
            adder.quiet("");
            host.focus(adder.widget);
        };
        if (element != null && element.kind() == Kind.TEXT) return () -> { target.add(path, NbtString.of("\"\"")); commit(); };
        if (element != null && element.kind() == Kind.ITEM) return () -> addItem(path, l, slots, Screen.hasShiftDown());
        if (element != null && element.kind() == Kind.STRING) return () -> { target.add(path, NbtString.of("")); commit(); };
        if (l != null && !l.isEmpty()) return () -> { target.grow(path); commit(); };
        if (element != null && element.kind() != Kind.ANY) return () -> { target.add(path, DataSchema.fresh(element, null)); commit(); };
        return null;
    }

    /**
     * What an item list's + does: the held stack, else a copy of the last one (as the block editor always did),
     * added at the end, or in the first free slot (every free one when all) of a list whose stacks name their slot;
     * a note when there is nothing to add.
     */
    void addItem(List<Object> path, @Nullable NbtList l, int @Nullable [] slots, boolean all) {
        var stack = target.held();
        if (stack == null && l != null && !l.isEmpty() && l.get(l.size() - 1) instanceof NbtCompound last) stack = last.copy();
        if (stack == null) { target.say(true, t("fill_none")); return; }
        if (slots == null) {
            var out = stack.copy();
            out.remove("Slot");
            target.add(path, out);
        } else if (!fillSlots(path, l, stack, slots, all)) return;
        commit();
    }

    /**
     * Adds the stack to the first free slot of a list whose stacks name their slot (every free one when all), so no
     * two stacks share a slot (the game keeps only one per slot); false, with a note, when every slot is taken.
     */
    private boolean fillSlots(List<Object> path, @Nullable NbtList l, NbtCompound stack, int[] slots, boolean all) {
        var used = new HashSet<Integer>();
        // The game reads Slot as an unsigned byte.
        if (l != null) for (var e : l) if (e instanceof NbtCompound c && c.contains("Slot", NbtElement.NUMBER_TYPE)) used.add(c.getByte("Slot") & 255);
        int added = 0, first = -1;
        for (int slot = slots[0]; slot < slots[1]; slot++) {
            if (used.contains(slot)) continue;
            var out = stack.copy();
            out.putByte("Slot", (byte) slot);
            target.add(path, out);
            if (first < 0) first = slot;
            added++;
            if (!all) break;
        }
        if (added == 0) { target.say(true, b("slots_full", slots[1] - slots[0])); return false; }
        target.say(false, all ? b("slots_filled", added) : b("slot_added", first));
        return true;
    }

    /** A list element's name: its equipment slot, or the effect, enchantment or attribute it is about. */
    private @Nullable Text element(List<Object> list, @Nullable Type t, int i, NbtElement e) {
        if (t == null) return null;
        if ("hand".equals(t.labels()) && i < 2) return t(i == 0 ? "item.slot_mainhand" : "item.slot_offhand");
        if ("armor".equals(t.labels()) && i < 4) return t(new String[] {"item.slot_feet", "item.slot_legs", "item.slot_chest", "item.slot_head"}[i]);
        if (t.slotted() && e instanceof NbtCompound c && c.contains("Slot", NbtElement.NUMBER_TYPE)) {
            var named = target.slotName(list, c.getByte("Slot") & 255);
            return named != null ? named : t("slot", c.getByte("Slot") & 255);
        }
        var shape = t.element() == null ? null : t.element().shape();
        if (shape == null || !(e instanceof NbtCompound c)) return null;
        for (var f : shape.fields())
            if (f.type().kind() == Kind.ID && c.contains(f.name(), NbtElement.STRING_TYPE)) {
                var named = DataSchema.name(f.type().registry(), c.getString(f.name()));
                if (named != null) return Text.literal("[" + i + "] " + named.getString());
            }
        return null;
    }

    /** Rows under a list: the search for a new element and its matches; picking one adds it at once. */
    private void chooser(int depth, int parent, String id, String registry, Set<String> skip, Consumer<String> pick) {
        var r = row(depth, parent, Text.empty());
        r.wide = true;
        r.control = adder.node;
        r.field = adder;
        matches(depth, parent, id, registry, adder.widget.getText(), skip, chosen -> {
            adding = null;
            pick.accept(chosen);
            commit();
        });
    }

    /**
     * Rows of registry ids matching typed text by id or name, each picking it; ids in skip are left out. DROP of them
     * show at once, from the dropdown's own position, which the wheel moves and a new text or owner starts over.
     */
    private void matches(int depth, int parent, String owner, String registry, String typed, Set<String> skip, Consumer<String> pick) {
        String q = typed.trim().toLowerCase(Locale.ROOT);
        var found = new ArrayList<String[]>();
        for (String id : DataSchema.ids(registry)) {
            if (skip.contains(id)) continue;
            var named = DataSchema.name(registry, id);
            String label = named == null ? id : named.getString() + "  " + id;
            if (q.isEmpty() || label.toLowerCase(Locale.ROOT).contains(q)) found.add(new String[] {id, label});
        }
        String key = owner + "\n" + q;
        if (!key.equals(dropKey)) { dropKey = key; dropStart = 0; }
        dropTotal = found.size();
        dropStart = Math.max(0, Math.min(dropStart, dropTotal - DROP));
        for (int i = dropStart; i < Math.min(dropTotal, dropStart + DROP); i++) {
            String id = found.get(i)[0], label = found.get(i)[1];
            var r = row(depth, parent, Text.empty());
            r.wide = true;
            r.drop = true;
            var choose = new Button(Text.literal(label), null, () -> pick.accept(id)).style(Style.GHOST);
            choose.size(0, ROW);
            r.control = choose;
            r.find = label;
        }
        if (dropTotal == 0) info(b("no_match"), Theme.FAINT, depth);
    }

    /** Suggestions under an id field while it is typed in. */
    private void suggestions(Row field, List<Object> path, String id, String registry, String typed) {
        int parent = rows.indexOf(field);
        // A field that already names an id exactly lists them all, so another can be picked.
        boolean exact = DataSchema.ids(registry).contains(typed.trim());
        matches(field.depth + 1, parent, id, registry, exact ? "" : typed, Set.of(), chosen -> {
            host.focus(null);
            target.set(path, NbtString.of(chosen));
            commit();
        });
    }

    /** The look toolbar and the preview line under a text field that has the keyboard. */
    private void toolbar(Row field, ValueField f, StyledText.Base base) {
        int parent = rows.indexOf(field);
        var tools = row(field.depth + 1, parent, Text.empty());
        tools.wide = true;
        tools.control = new Tools(f, base);
        var colors = row(field.depth + 1, parent, Text.empty());
        colors.wide = true;
        colors.control = new Palette(f);
    }

    private static String typeName(Kind kind, NbtElement like) {
        return switch (kind) {
            case BOOL -> "bool";
            case TEXT -> "text";
            case ITEM -> "item";
            case ID -> "id";
            case UUID -> "uuid";
            case RIDERS -> "list";
            case COMPOUND -> "{ }";
            default -> like instanceof NbtCompound ? "{ }" : BlockDataPlan.type(like);
        };
    }

    private static List<Object> append(List<Object> path, Object step) {
        var out = new ArrayList<>(path);
        out.add(step);
        return out;
    }

    /** "minecraft:quartz x5" for a stack or anything else with an id; "{3}" otherwise. */
    private static String summary(NbtCompound c) {
        if (c.contains("id", NbtElement.STRING_TYPE)) return c.getString("id") + (c.contains("Count") ? " x" + c.getByte("Count") : "");
        return "{" + c.getSize() + "}";
    }

    private boolean opened(String id, boolean byDefault) { return !query.isEmpty() || open.getOrDefault(id, byDefault); }

    /** While searching: rows that match, with every row above them in the tree and their section; info rows go. */
    private void filter(String q) {
        boolean[] keep = new boolean[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            var r = rows.get(i);
            if (r.info || r.section || !r.find.toLowerCase(Locale.ROOT).contains(q)) continue;
            for (int j = i; j >= 0; j = rows.get(j).parent) { if (keep[j]) break; keep[j] = true; }
        }
        // A kept row keeps its helper rows (toolbar, palette, hint, add search, suggestions), which carry no text to
        // match; they come after the row they serve, so one pass in order sees the parent first.
        for (int i = 0; i < rows.size(); i++) {
            var r = rows.get(i);
            if (r.wide && r.parent >= 0 && keep[r.parent]) keep[i] = true;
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
        if (rows.isEmpty()) info(b("no_match"), Theme.MUTED);
    }

    /**
     * Sends every waiting edit now, when Send at once is on: a switch, a button, a pick or Enter (user decision). One
     * asked for while a send runs waits for it (sendWaiting).
     */
    void commit() {
        if (!live.getAsBoolean()) return;
        if (target.applying()) { sendLater = true; return; }
        if (target.canApply() && bad.isEmpty()) target.apply();
    }

    /** Each frame: a send that waited for the last one goes out once that one has ended. */
    void sendWaiting() {
        if (!sendLater || target.applying()) return;
        sendLater = false;
        commit();
    }

    // ---- text toolbar -----------------------------------------------------------------------------------------

    /** B, I, U, S, K and R on the selection of a text field, then the preview of the whole text. */
    private final class Tools extends Node implements Keep {
        private static final String CODES = "lonmkr";
        private static final int CELL = 11;
        final ValueField f;
        final StyledText.Base base;

        Tools(ValueField f, StyledText.Base base) {
            this.f = f;
            this.base = base;
            h = ROW;
            tip(() -> {
                var window = client.getWindow();
                double mx = client.mouse.getX() * window.getScaledWidth() / window.getWidth();
                int i = (int) ((mx - x) / CELL);
                return i >= 0 && i < CODES.length() ? List.of(t("look." + CODES.charAt(i))) : List.of(t("text_codes"));
            });
        }

        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            var text = f.widget.getText();
            var look = StyledText.lookAt(text, f.widget.getCursor());
            for (int i = 0; i < CODES.length(); i++) {
                char c = CODES.charAt(i);
                int cx = x + i * CELL;
                boolean on = look.has(c), hover = over(mx, my) && mx >= cx && mx < cx + CELL;
                if (on || hover) Theme.box(ctx, cx, y, CELL - 1, h, on ? Theme.SELECTED : Theme.HOVER);
                if (c == 'r') Theme.icon(ctx, Icon.RESET, cx + 1, y + 1, Theme.MUTED);
                else {
                    var letter = Text.literal(String.valueOf("BIUSK".charAt(i))).setStyle(switch (c) {
                        case 'l' -> net.minecraft.text.Style.EMPTY.withBold(true);
                        case 'o' -> net.minecraft.text.Style.EMPTY.withItalic(true);
                        case 'n' -> net.minecraft.text.Style.EMPTY.withUnderline(true);
                        case 'm' -> net.minecraft.text.Style.EMPTY.withStrikethrough(true);
                        default -> net.minecraft.text.Style.EMPTY;
                    });
                    ctx.drawText(Theme.font(), letter, cx + (CELL - 1 - Theme.font().getWidth(letter)) / 2, y + 2, on ? Theme.TEXT : Theme.MUTED, true);
                }
            }
            int px = x + CODES.length() * CELL + 4;
            var preview = Theme.font().trimToWidth(StyledText.preview(text, base), Math.max(0, x + w - px));
            ctx.drawText(Theme.font(), Language.getInstance().reorder(preview), px, y + 2, Theme.TEXT, true);
        }

        @Override public boolean click(double mx, double my, int button) {
            int i = (int) ((mx - x) / CELL);
            if (button != 0 || i < 0 || i >= CODES.length()) return true;
            restyle(f, CODES.charAt(i), 0);
            return true;
        }
    }

    /** The 16 colors for the selection of a text field. */
    private final class Palette extends Node implements Keep {
        private static final int CELL = 10;
        final ValueField f;
        final List<Integer> colors = StyledText.palette();

        Palette(ValueField f) {
            this.f = f;
            h = ROW;
            tip(t("look.color"));
        }

        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            for (int i = 0; i < colors.size(); i++) {
                int cx = x + i * CELL;
                boolean hover = over(mx, my) && mx >= cx && mx < cx + CELL;
                Theme.box(ctx, cx + 1, y + 2, CELL - 2, h - 4, 0xFF000000 | colors.get(i));
                Theme.frame(ctx, cx + 1, y + 2, CELL - 2, h - 4, hover ? Theme.TEXT : Theme.BORDER);
            }
        }

        @Override public boolean click(double mx, double my, int button) {
            int i = (int) ((mx - x) / CELL);
            if (button == 0 && i >= 0 && i < colors.size()) restyle(f, 'c', colors.get(i));
            return true;
        }
    }

    /** One toolbar click on the field's selection; the field keeps the keyboard and the selection. */
    private static void restyle(ValueField f, char code, int color) {
        var widget = f.widget;
        int cursor = widget.getCursor(), other = ((TextFieldWidgetAccessor) widget).origo$selectionEnd();
        var edit = StyledText.apply(widget.getText(), cursor, other, code, color);
        widget.setText(edit.text());
        widget.setCursor(edit.to(), false);
        if (edit.from() != edit.to()) widget.setSelectionEnd(edit.from());
    }

    /** A text component drawn with its own look, trimmed to the node. */
    private static final class StyledLabel extends Node {
        final Supplier<Text> text;

        StyledLabel(Supplier<Text> text) { this.text = text; h = ROW; }

        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            var shown = Theme.font().trimToWidth(text.get(), Math.max(0, w));
            ctx.drawText(Theme.font(), Language.getInstance().reorder(shown), x, y + 2, Theme.TEXT, true);
        }
    }

    // ---- drawing ----------------------------------------------------------------------------------------------

    /** Height the rows take. */
    int contentHeight() { return rows.size() * ROW; }

    /**
     * Draws the rows in the box at (x, top), w wide and h tall, scrolled; interactive adds hover marks and records
     * the nodes the pointer can use. Returns the tooltip under the pointer, or null.
     */
    @Nullable List<Text> draw(DrawContext ctx, int x, int top, int w, int h, int mx, int my, boolean interactive) {
        this.left = x;
        this.top = top;
        this.width = w;
        this.height = h;
        offset = Math.max(0, Math.min(offset, contentHeight() - h));
        body.clear();
        List<Text> tip = null;
        boolean inBody = inside(mx, my);
        ctx.enableScissor(x + 1, top, x + w - 1, top + h);
        // A narrow panel (beside a container in a small window) drops the type column; the tooltip keeps the path.
        boolean types = w >= NARROW;
        int labelEnd = x + PAD + (int) ((w - 2 * PAD) * (types ? 0.38 : 0.45));
        // The strip for the remove marks is there only when rows can be removed; read only, the type column ends at
        // the panel's inner edge like the header and the footer.
        int strip = target.editable() ? 11 : 0;
        int typeX = types ? x + w - PAD - strip - TYPE_W : x + w - PAD - strip;
        int firstDrop = -1, drops = 0;
        for (int i = 0; i < rows.size(); i++) {
            var r = rows.get(i);
            if (r.drop) { if (firstDrop < 0) firstDrop = i; drops++; }
            int ry = top + i * ROW - offset;
            if (ry + ROW <= top || ry >= top + h) continue;
            boolean over = inBody && my >= ry && my < ry + ROW;
            if (r.section) {
                String name = Theme.fit(r.label.getString(), w - 2 * PAD);
                Theme.text(ctx, name, x + PAD, ry + 2, Theme.markAt(x + PAD, ry));
                // A line on to the edge, so a heading does not read as one more row.
                int from = x + PAD + Theme.font().getWidth(name) + 5, to = x + w - PAD;
                if (from < to) Theme.box(ctx, from, ry + ROW / 2, to - from, 1, Theme.alpha(Theme.EDGE, 0xA0));
                continue;
            }
            if (r.info) {
                int ix = x + PAD + (r.depth - 1) * INDENT;
                Theme.text(ctx, Theme.fit(r.label.getString(), x + w - PAD - ix), ix, ry + 2, r.color);
                if (over) tip = List.of(r.label);
                continue;
            }
            int lx = x + PAD + (r.depth - 1) * INDENT;
            if (r.wide) {
                if (r.control != null) {
                    // A dropdown leaves room at its right for its own scroll mark.
                    int end = x + w - PAD - strip - (r.drop && dropTotal > DROP ? 4 : 0);
                    place(r.control, lx, ry, Math.max(10, end - lx));
                    r.control.render(ctx, mx, my, 0);
                    if (interactive) body.add(r.control);
                }
                continue;
            }
            if (over) Theme.box(ctx, x + 1, ry, w - 2, ROW, Theme.HOVER);
            if (r.fold != null) {
                Theme.icon(ctx, opened(r.fold, r.opens) ? Icon.DOWN : Icon.RIGHT, lx, ry + 1, Theme.MUTED);
                lx += 10;
            }
            boolean marked = r.marked.getAsBoolean();
            int ctrlX = Math.max(labelEnd, lx + 24);
            int labelColor = marked ? Theme.markAt(lx, ry) : r.absent ? Theme.FAINT : r.color;
            Theme.text(ctx, Theme.fit(r.label.getString(), ctrlX - lx - 3), lx, ry + 2, labelColor);
            int end = typeX - 2;
            // Tools sit at the end of the value column, right to left.
            for (int k = r.tools.size() - 1; k >= 0; k--) {
                var n = r.tools.get(k);
                end -= n.w;
                place(n, end, ry, n.w);
                n.render(ctx, mx, my, 0);
                if (interactive) body.add(n);
                end -= 1;
            }
            int cx = ctrlX;
            if (r.item != null && !r.item.isEmpty()) {
                ctx.getMatrices().push();
                ctx.getMatrices().translate(cx, ry, 0);
                ctx.getMatrices().scale(0.75f, 0.75f, 1);
                ctx.drawItem(r.item, 0, 0);
                ctx.getMatrices().pop();
                cx += 13;
            }
            if (r.control != null) {
                value(r, cx, ry, Math.max(10, end - cx));
                // Quiet fields a pixel apart: a column of values, not a stack of frames.
                if (r.control instanceof Field f) { f.quiet = true; f.h = ROW - 1; }
                r.control.render(ctx, mx, my, 0);
                if (interactive) body.add(r.control);
                if (r.field != null && bad.contains(r.field.id)) Theme.frame(ctx, r.control.x, r.control.y, r.control.w, r.control.h, Theme.DANGER);
            }
            if (r.side != null) {
                place(r.side, typeX, ry, x + w - PAD - typeX);
                r.side.render(ctx, mx, my, 0);
                if (interactive) body.add(r.side);
            } else {
                if (r.type != null && types) {
                    String type = Theme.fit(r.type.get(), TYPE_W);
                    Theme.text(ctx, type, typeX + TYPE_W - Theme.font().getWidth(type), ry + 2, Theme.FAINT);
                }
                if (r.extra != null && interactive && !target.applying()) {
                    place(r.extra, x + w - PAD - 11, ry, 11);
                    // The remove mark shows only on the row under the pointer, so the list stays quiet.
                    if (over) r.extra.render(ctx, mx, my, 0);
                    body.add(r.extra);
                }
            }
            if (over && tip == null) tip = r.tip.isEmpty() ? null : r.tip;
        }
        // The dropdown's own scroll mark, when it holds more than it shows.
        if (firstDrop >= 0 && dropTotal > drops) {
            int dy = top + firstDrop * ROW - offset, dh = drops * ROW;
            int thumb = Math.max(4, dh * drops / dropTotal);
            int ty = dy + (dh - thumb) * dropStart / Math.max(1, dropTotal - drops);
            int bx = x + w - PAD - strip - 3;
            Theme.box(ctx, bx, dy, 2, dh, Theme.alpha(Theme.EDGE, 0x60));
            Theme.box(ctx, bx, ty, 2, thumb, Theme.alpha(Theme.EDGE_HOVER, 0xE0));
        }
        ctx.disableScissor();
        if (contentHeight() > h) {
            int thumb = Math.max(8, h * h / contentHeight());
            int ty = top + (h - thumb) * offset / Math.max(1, contentHeight() - h);
            Theme.box(ctx, x + w - 3, ty, 2, thumb, Theme.alpha(Theme.EDGE_HOVER, 0xC0));
        }
        var nodeTip = inBody ? hovered(body, mx, my) : null;
        return nodeTip != null ? nodeTip : tip;
    }

    /**
     * Puts a row's control in the value column so every kind lines up: boxes (fields, cyclers and the grow button)
     * start at the column's left edge and plain text where the text inside a box starts (INSET); a switch's box sits
     * at the column's left edge too.
     */
    private static void value(Row r, int cx, int ry, int cw) {
        var c = r.control;
        if (c instanceof Switch) { place(c, cx - 8, ry, 18); c.h = ROW; }
        else if (c instanceof Label || c instanceof StyledLabel) place(c, cx + INSET, ry, Math.max(4, cw - INSET));
        else place(c, cx, ry, r.fit > 0 ? Math.min(cw, r.fit) : cw);
    }

    static void place(Node n, int nx, int ny, int nw) {
        n.x = nx;
        n.y = ny;
        n.w = nw;
        if (n.h <= 0) n.h = ROW;
    }

    static @Nullable List<Text> hovered(List<Node> nodes, int mx, int my) {
        for (int i = nodes.size() - 1; i >= 0; i--) {
            var n = nodes.get(i);
            if (n.tip != null && n.over(mx, my)) return n.tip.get();
        }
        return null;
    }

    // ---- pointer and keys -------------------------------------------------------------------------------------

    /** Whether the pointer is over the rows as last drawn. */
    boolean inside(double mx, double my) { return mx >= left && mx < left + width && my >= top && my < top + height; }

    /**
     * A press over the rows: a control takes it (a field takes the keyboard), else a left press opens or closes a
     * fold and a right press on a touched key's name takes its edit back. False when the press is not over the rows.
     */
    boolean press(double mx, double my, int button) {
        if (!inside(mx, my)) return false;
        for (int i = body.size() - 1; i >= 0; i--) {
            var n = body.get(i);
            if (!n.over(mx, my) || !n.enabled) continue;
            if (n instanceof Field f) host.focus(f.widget);
            else if (!(n instanceof Keep)) host.focus(null);
            n.click(mx, my, button);
            return true;
        }
        host.focus(null);
        int i = (int) ((my - top + offset) / ROW);
        if (i >= 0 && i < rows.size()) {
            var r = rows.get(i);
            if (button == 1 && r.revert != null && r.marked.getAsBoolean()) r.revert.run();
            else if (button == 0 && r.fold != null) {
                open.put(r.fold, !opened(r.fold, r.opens));
                stale = true;
            }
        }
        return true;
    }

    /** The wheel over the rows: Shift over a cycler steps it, over a dropdown it moves the dropdown, else the list. */
    boolean scroll(double mx, double my, double amount, boolean shift) {
        if (!inside(mx, my) || amount == 0) return false;
        if (shift) for (var n : body) if (n instanceof Cycler && n.over(mx, my) && n.scroll(amount)) return true;
        int i = (int) ((my - top + offset) / ROW);
        if (i >= 0 && i < rows.size() && rows.get(i).drop && dropTotal > DROP) {
            int moved = Math.max(0, Math.min(dropStart - (int) Math.signum(amount) * 2, dropTotal - DROP));
            if (moved != dropStart) { dropStart = moved; stale = true; }
            return true;
        }
        offset = Math.max(0, Math.min(offset - (int) Math.round(amount * ROW * 2), Math.max(0, contentHeight() - height)));
        return true;
    }

    /** Whether a widget is one of the list's fields (a data row's or the add search). */
    boolean owns(@Nullable Object widget) {
        if (widget == adder.widget) return true;
        for (var f : fields.values()) if (f.widget == widget) return true;
        return false;
    }

    /**
     * A key for one of the list's fields: Enter lets it go and sends the edits (a data field), or picks the first
     * match shown (the add search); Tab only lets it go; anything else goes to the field.
     */
    void key(TextFieldWidget f, int keyCode, int scanCode, int modifiers) {
        boolean enter = keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER;
        if (enter && f == adder.widget) { pickFirst(); return; }
        if (enter || keyCode == GLFW.GLFW_KEY_TAB) {
            boolean commits = false;
            for (var vf : fields.values()) if (vf.widget == f) commits = vf.commits;
            host.focus(null);
            if (enter && commits) commit();
            return;
        }
        f.keyPressed(keyCode, scanCode, modifiers);
    }

    /** Enter in the add search: the first match shown is added, as a click on it would. */
    private void pickFirst() {
        for (var r : rows) if (r.drop && r.control instanceof Button choose && choose.enabled) {
            host.focus(null);
            choose.click(choose.x + 1, choose.y + 1, 0);
            return;
        }
    }

    /** The keyboard moved away from a widget: leaving the add search closes it (a pick was taken before this). */
    void left(@Nullable Object widget) {
        if (widget == adder.widget) adding = null;
        stale = true;
    }
}
