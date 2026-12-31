package tw.yuyue.origo.editor;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PistonBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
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
import tw.yuyue.origo.analysis.BlockDataPlan;
import tw.yuyue.origo.gui.theme.Theme;
import tw.yuyue.origo.gui.theme.Ui.*;
import tw.yuyue.origo.visual.Readings;

/**
 * The block data editor's panel, docked at one side of the screen: the block's state properties, read-only redstone
 * readings, its block entity tag, the container signal helper, a raw text tab with the whole block as F3+I copies it,
 * and Apply, Discard or Restore and Copy at the foot. The HUD draws it without input while the crosshair picks the
 * block; the cursor screen (gui.ClickGuiScreen, through BlockDataEditor's CursorLayer) draws the same panel with a
 * free mouse and forwards every event here.
 * The list is a DataList, as in the entity and item editors (user decision: the block editor lists every key that
 * can be changed, with switches, item rows and the rest): this panel adds its own rows around the tag's (sections,
 * the block id, the properties, the readings, the helper) and keeps its header (crosshair or typed coordinates),
 * raw text and footer.
 *
 * Names: a state property's or tag key's name is shown in the game's language where the lang files name it
 * (mc.ui.block_data.key.<raw name>, case as in the game), else as it is; values never are, and the tooltip and the
 * raw text keep the raw names. Search finds a row by either name.
 * Read only (no permission level 2): values show as plain text, there is no add, remove or fill, and the raw text can
 * be selected and copied but not changed; the session refuses edits too.
 * Send at once (live, the editor's setting, user decision): a property's switch or cycler, the block id's Enter, the
 * helper's Fill and the tag's own switches, buttons, picks and Enter send without Apply.
 * Height: the panel shrinks to its rows within the window, or takes the height the player pulled its bottom edge to.
 *
 * Widgets are positioned every frame (Ui nodes), and the pointer acts on the positions of the last frame drawn.
 * Depends on: BlockDataSession, DataList, BlockDataPlan (copy wording), visual.Readings (redstone readings), Theme
 * and Ui, vanilla EditBoxWidget, BlockArgumentParser and StringNbtReader (raw text), NbtTextFormatter (its layout).
 * Used by: BlockDataEditor (HUD and its cursor layer). Render thread only.
 */
final class BlockDataPanel {
    static final int ROW = DataList.ROW, PAD = DataList.PAD, BUTTON_H = 13;
    /** Space above the panel: the status effect icons sit at the top right. */
    private static final int TOP = 28;

    private enum Tab { LIST, RAW }

    private final BlockDataSession s;
    private final IntSupplier width, opacity, reach;
    private final BooleanSupplier left, names;
    /** The cursor key as the settings store it, for the HUD hint; blank when unbound. */
    private final Supplier<String> key;
    private final MinecraftClient client = MinecraftClient.getInstance();
    private final DataList list;

    int x, y, w, h;
    private int bodyTop, bodyH, footTop;
    private Tab tab = Tab.LIST;

    // ---- header and footer ------------------------------------------------------------------------------------
    private final Button crosshair, coordinates, listTab, rawTab, apply, reset, copy, format;
    private final DataList.ValueField search, cx, cy, cz;

    private int builtVersion = -1;
    private String builtQuery = "";
    private boolean builtNames, builtEditable;
    private @Nullable BlockPos builtPos, fillerFor;
    private final DataList.ValueField signalTarget, signalItem;
    private final Button fill;

    // ---- raw text ---------------------------------------------------------------------------------------------
    private final EditBoxWidget raw;
    private boolean rawEdited, syncing;
    private int rawVersion = -1;
    private @Nullable Text rawError;

    // ---- pointer ----------------------------------------------------------------------------------------------
    /** Header and footer nodes drawn in the last interactive frame; the list keeps its own. */
    private final List<Node> active = new ArrayList<>();
    /** The widget with the keyboard: a TextFieldWidget or the raw EditBoxWidget; null when none. */
    private @Nullable Object focus;

    BlockDataPanel(BlockDataSession session, IntSupplier width, IntSupplier opacity, IntSupplier reach, BooleanSupplier left,
            BooleanSupplier names, BooleanSupplier live, Supplier<String> key) {
        this.s = session;
        this.width = width;
        this.opacity = opacity;
        this.reach = reach;
        this.left = left;
        this.names = names;
        this.key = key;
        list = new DataList(session, new DataList.Host() {
            @Override public @Nullable Object focus() { return focus; }
            @Override public void focus(@Nullable Object widget) { BlockDataPanel.this.focus(widget); }
        }, names, live);
        crosshair = (Button) new Button(t("crosshair"), null, () -> mode(BlockDataSession.Mode.CROSSHAIR))
                .style(Style.TAB).selected(() -> s.mode == BlockDataSession.Mode.CROSSHAIR).size(0, ROW);
        coordinates = (Button) new Button(t("coordinates"), null, () -> mode(BlockDataSession.Mode.COORDINATES))
                .style(Style.TAB).selected(() -> s.mode == BlockDataSession.Mode.COORDINATES).size(0, ROW);
        listTab = (Button) new Button(t("tab_list"), null, () -> tab(Tab.LIST)).style(Style.TAB).selected(() -> tab == Tab.LIST).size(0, ROW);
        rawTab = (Button) new Button(t("tab_raw"), null, () -> tab(Tab.RAW)).style(Style.TAB).selected(() -> tab == Tab.RAW).size(0, ROW);
        apply = (Button) new Button(() -> s.applying() ? t("sending", s.progress()) : t("apply"), null, s::applyEdits)
                .style(Style.PRIMARY).size(0, BUTTON_H);
        reset = (Button) new Button(() -> s.dirty() ? t("discard") : t("restore"), null, this::reset).size(0, BUTTON_H);
        copy = (Button) new Button(t("copy"), null, this::copy).size(0, BUTTON_H);
        format = (Button) new Button(t("format"), null, this::format).size(0, ROW);
        apply.tip(t("apply_tip"));
        reset.tip(() -> List.of(s.dirty() ? t("discard_tip") : t("restore_tip")));
        copy.tip(t("copy_tip"));
        search = text("#search", 64, t("search"));
        cx = coordinate("#x");
        cy = coordinate("#y");
        cz = coordinate("#z");
        signalTarget = text("#signal", 2, Text.literal("0-15"));
        signalItem = text("#filler", 64, Text.literal("minecraft:redstone"));
        signalItem.quiet("minecraft:redstone");
        fill = (Button) new Button(t("signal_fill"), null, this::fill).size(0, ROW);
        fill.tip(t("signal_fill_tip"));
        raw = new EditBoxWidget(client.textRenderer, 0, 0, 200, 100, Text.empty(), Text.empty());
        raw.setChangeListener(this::rawChanged);
    }

    private static Text t(String key, Object... args) { return DataList.b(key, args); }

    /** One of the panel's own fields (search, coordinates, helper), kept for good; Enter here only lets it go. */
    private DataList.ValueField text(String id, int limit, Text hint) {
        var f = list.new ValueField(id, limit);
        f.widget.setPlaceholder(hint);
        return f;
    }

    private DataList.ValueField coordinate(String id) {
        var f = text(id, 12, Text.empty());
        f.edit = t -> coordsChanged();
        return f;
    }

    /** Whether a field or the raw text has the keyboard (the cursor screen: TypingScreen). */
    boolean typing() { return focus != null; }

    // ---- layout -----------------------------------------------------------------------------------------------

    /** Lays the panel out at its side, or where the player moved it, as tall as they pulled it (place). */
    void layout(int sw, int sh, PanelPlace place) {
        list.sendWaiting();
        if (s.version != builtVersion || !query().equals(builtQuery) || names.getAsBoolean() != builtNames
                || s.editable() != builtEditable || list.stale) build();
        // Never past the middle of the screen, so the crosshair and what it points at stay clear of the panel.
        w = Math.max(150, Math.min(width.getAsInt(), sw / 2 - 14));
        x = place.x(left.getAsBoolean() ? 4 : sw - w - 4, w, sw);
        y = place.y(TOP, sh);
        int head = ROW + 3 + ROW + (s.mode == BlockDataSession.Mode.COORDINATES ? ROW + 2 : 0) + ROW + 4;
        // The 2 between the body and the foot counts too, so a pulled height comes back as the panel's own.
        int foot = 2 + BUTTON_H + 3 + ROW + 2;
        int chosen = place.height(), most = sh - y - 6;
        int room = Math.max(ROW * 3, (chosen > 0 ? Math.min(chosen, most) : most) - head - foot);
        // As in DataPanel: the panel's own height ends on a whole row.
        if (chosen <= 0) room -= room % ROW;
        bodyH = tab == Tab.RAW || chosen > 0 ? room : Math.min(room, Math.max(ROW, list.contentHeight()));
        bodyTop = y + head;
        footTop = bodyTop + bodyH + 2;
        h = head + bodyH + foot;
    }

    private String query() { return search.widget.getText().trim().toLowerCase(Locale.ROOT); }

    // ---- rows -------------------------------------------------------------------------------------------------

    private void build() {
        builtVersion = s.version;
        builtQuery = query();
        builtNames = names.getAsBoolean();
        builtEditable = s.editable();
        if (!Objects.equals(builtPos, s.pos)) {
            // Another block: its paths mean other values, and the fields of the last one would only pile up.
            builtPos = s.pos;
            list.forget();
        }
        // The helper's filler starts from the item already in the block's first slot, once the tag is known.
        if (s.nbt != null && !Objects.equals(fillerFor, s.pos)) {
            fillerFor = s.pos;
            fillerFromItems();
        }
        list.begin(builtQuery);
        rows();
        list.end();
    }

    private void rows() {
        BlockState st = s.effectiveState();
        if (s.pos == null) {
            list.info(s.mode == BlockDataSession.Mode.CROSSHAIR ? t("no_target", reach.getAsInt()) : t("no_coordinates"), Theme.MUTED, 2);
            return;
        }
        if (st == null) { list.info(t("unloaded"), Theme.MUTED, 2); return; }
        if (!s.permitted) list.info(t("read_only"), Theme.MUTED, 2);
        list.section(t("section_block"));
        var id = list.row(1, -1, t("block_id"));
        var idField = list.field("#block", 64);
        idField.widget.setEditable(s.permitted);
        idField.show(Registries.BLOCK.getId(st.getBlock()).toString());
        idField.edit = t -> {
            var ident = Identifier.tryParse(t.trim());
            if (ident != null && Registries.BLOCK.containsId(ident)) { list.bad.remove("#block"); s.setBlock(Registries.BLOCK.get(ident)); }
            else list.bad.add("#block");
        };
        id.control = idField.node;
        id.field = idField;
        id.type = () -> "id";
        id.marked = s::touchedBlock;
        id.revert = () -> s.setBlock(s.state == null ? null : s.state.getBlock());
        id.find = "id " + Registries.BLOCK.getId(st.getBlock());
        for (Property<?> p : st.getProperties()) property(p, st);
        redstone();
        list.section(t("section_data"));
        if (!st.hasBlockEntity()) list.info(t("no_entity"), Theme.MUTED, 2);
        else if (s.state == null || !s.state.hasBlockEntity()) list.info(t("entity_after_apply"), Theme.MUTED, 2);
        else if (s.nbt == null) list.info(s.load == BlockDataSession.Load.NO_ANSWER ? t("no_answer") : t("loading"), Theme.MUTED, 2);
        else {
            var tag = s.effectiveNbt();
            boolean shared = s.source == BlockDataSession.Source.CLIENT;
            if (shared) list.info(t(tag == null || tag.isEmpty() ? "public_none" : "public_only"), Theme.MUTED, 2);
            else if ((tag == null || tag.isEmpty()) && !s.editable()) list.info(t("empty"), Theme.MUTED, 2);
            list.tag(tag, s.shape());
        }
        // What every player is sent never holds a container's items, so the helper would only show a wrong level.
        var container = s.source == BlockDataSession.Source.CLIENT ? null : s.container();
        if (container != null) signal(container);
    }

    /** A state property: a check box for true or false, a cycler for the rest; read only, its value as text. */
    private <T extends Comparable<T>> void property(Property<T> p, BlockState st) {
        String name = p.getName();
        var label = list.name(name);
        var r = list.row(1, -1, label);
        if (!s.permitted) {
            r.control = new Label(() -> { var e = s.effectiveState(); return Text.literal(e != null && e.contains(p) ? BlockDataSession.name(e, p) : "?"); },
                    () -> Theme.TEXT);
        } else if (p instanceof BooleanProperty b) {
            r.control = new Switch(() -> { var e = s.effectiveState(); return e != null && e.contains(b) && e.get(b); },
                    () -> {
                        var e = s.effectiveState();
                        if (e == null || !e.contains(b)) return;
                        s.setProp(name, String.valueOf(!e.get(b)));
                        list.commit();
                    });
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
        list.commit();
    }

    /** Overlay colors of the removed power state, kept for what they meant there. */
    private static final int STRONG = 0xff4d48, WEAK = 0xffd945, DEVICE = 0x62ff95;

    /**
     * Read-only redstone readings of the block as it stands in the world, even with edits waiting: the power it
     * receives (a mechanism, or a solid block) and its nominal delay; no section for a block with neither. They took
     * the place of the power state and component delay overlays (user decision). The received level is read again
     * every frame; the delay comes from the state, and a new state rebuilds the rows.
     */
    private void redstone() {
        var w = client.world;
        BlockState live = s.state;
        if (w == null || live == null || s.pos == null) return;
        boolean receives = Readings.receives(w, s.pos, live);
        String delay = Readings.delay(live, "both");
        if (!receives && delay.isEmpty()) return;
        list.section(t("section_redstone"));
        if (receives) {
            var r = list.row(1, -1, t("received"));
            r.control = new Label(this::receivedText, this::receivedColor);
            r.find = "power " + t("received").getString();
            r.tip = List.of(t("received"), t("received_tip"));
        }
        if (!delay.isEmpty()) {
            var r = list.row(1, -1, t("delay"));
            r.control = new Label(() -> Text.literal(delay), () -> Theme.TEXT);
            r.find = "delay " + t("delay").getString() + " " + delay;
            // The label may be cut short in a narrow panel: the tooltip holds the whole text, and a piston's stages.
            r.tip = live.getBlock() instanceof PistonBlock || live.isOf(Blocks.MOVING_PISTON)
                    ? List.of(Text.literal(delay), Text.literal(Readings.pistonStages("both")), t("delay_tip"))
                    : List.of(Text.literal(delay), t("delay_tip"));
        }
    }

    /** The live reading for the received power row; null while the block is gone or no longer reads one. */
    private @Nullable Readings.Received received() {
        var w = client.world;
        var live = s.state;
        return w == null || live == null || s.pos == null || !Readings.receives(w, s.pos, live) ? null : Readings.received(w, s.pos, live);
    }

    private @Nullable Readings.Received drawnPower;

    /** Lazily share one reading between the visible label and its color, including in a scrolled list. */
    private @Nullable Readings.Received samplePower() {
        if (drawnPower == null) drawnPower = received();
        return drawnPower;
    }

    /** Format mixed inputs as total / strong, even when only the total is known. */
    private Text receivedText() {
        var r = samplePower();
        if (r == null || r.level() < 0) return Text.literal("?");
        if (r.level() == 0 || r.device()) return Text.literal(Integer.toString(r.level()));
        if (r.split()) return Text.literal(r.level() + " / " + (r.strongLevel() < 0 ? "?" : r.strongLevel()));
        return t(r.strongLevel() > 0 ? "received_strong" : "received_weak", r.level());
    }

    /** A split reading has no single strength class. */
    private int receivedColor() {
        var r = samplePower();
        if (r == null || r.level() < 0) return Theme.MUTED;
        return r.level() == 0 || r.split() ? Theme.TEXT : r.device() ? DEVICE : r.strongLevel() > 0 ? STRONG : WEAK;
    }

    /** The comparator helper: a target level and a filler item, Fill writes the Items; read only, the level alone. */
    private void signal(BlockDataSession.Container c) {
        list.section(t("section_signal"));
        if (!s.permitted) {
            var now = list.row(1, -1, t("signal_current"));
            now.control = new Label(() -> Text.literal(Integer.toString(s.level(c))), () -> Theme.TEXT);
            now.tip = List.of(t(c.slots() > c.room() ? "signal_double" : "signal_slots", c.slots()));
            return;
        }
        var target = list.row(1, -1, t("signal_target"));
        target.control = signalTarget.node;
        target.type = () -> t("signal_now", s.level(c)).getString();
        target.tip = List.of(t(c.slots() > c.room() ? "signal_double" : "signal_slots", c.slots()));
        var item = list.row(1, -1, t("signal_item"));
        item.control = signalItem.node;
        item.side = fill;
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
        if (s.fill(target, signalItem.widget.getText())) list.commit();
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
        drawnPower = null;
        var bodyTip = tab == Tab.LIST ? list.draw(ctx, x, bodyTop, w, bodyH, mx, my, interactive) : raw(ctx, mx, my);
        drawnPower = null;
        if (bodyTip != null) tip = bodyTip;
        var footTip = footer(ctx, mx, my, interactive);
        if (footTip != null) tip = footTip;
        if (interactive) {
            DataPanel.drawGrip(ctx, x, y, w, h, grip(mx, my));
            if (grip(mx, my)) tip = List.of(t("resize_tip"));
        }
        if (interactive && tip != null && !tip.isEmpty()) {
            var window = client.getWindow();
            Theme.tooltip(ctx, tip, mx, my, window.getScaledWidth(), window.getScaledHeight());
        }
    }

    private @Nullable List<Text> header(DrawContext ctx, int mx, int my, boolean interactive) {
        int cy0 = y + 2;
        Theme.text(ctx, Theme.fit(Text.translatable("mc.feature.block_data_editor.name").getString(), w / 2), x + PAD, cy0 + 2, Theme.markAt(x + PAD, cy0));
        int bw = Math.max(Theme.font().getWidth(t("crosshair").getString()), Theme.font().getWidth(t("coordinates").getString())) + 8;
        DataList.place(coordinates, x + w - PAD - bw, cy0, bw);
        DataList.place(crosshair, x + w - PAD - 2 * bw, cy0, bw);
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
                DataList.place(pair.getValue().node, fx + 9, line + 1, fw);
                draw(ctx, pair.getValue().node, mx, my, interactive);
                fx += fw + 10;
            }
            line += ROW + 2;
        }
        int tw = Math.max(Theme.font().getWidth(t("tab_list").getString()), Theme.font().getWidth(t("tab_raw").getString())) + 8;
        DataList.place(listTab, x + PAD, line + 1, tw);
        DataList.place(rawTab, x + PAD + tw, line + 1, tw);
        draw(ctx, listTab, mx, my, interactive);
        draw(ctx, rawTab, mx, my, interactive);
        int rest = x + PAD + 2 * tw + 4;
        if (tab == Tab.LIST) {
            DataList.place(search.node, rest, line + 1, x + w - PAD - rest);
            draw(ctx, search.node, mx, my, interactive);
        } else {
            int fw = Theme.font().getWidth(t("format").getString()) + 10;
            DataList.place(format, x + w - PAD - fw, line + 1, fw);
            format.enabled = rawError == null && rawEdited;
            draw(ctx, format, mx, my, interactive);
        }
        Theme.bar(ctx, x + 1, bodyTop - 2, x + w - 1, bodyTop - 1, Theme.alpha(Theme.EDGE, 0xC0));
        return DataList.hovered(active, mx, my);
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

    private @Nullable List<Text> raw(DrawContext ctx, int mx, int my) {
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
        apply.enabled = s.canApply() && list.bad.isEmpty() && !(tab == Tab.RAW && rawError != null);
        apply.style(apply.enabled ? Style.PRIMARY : Style.NORMAL);
        reset.enabled = s.dirty() ? !s.applying() : s.canRestore();
        copy.enabled = s.effectiveState() != null && s.pos != null;
        DataList.place(apply, x + PAD, footTop, bw);
        DataList.place(reset, x + PAD + bw + 2, footTop, bw);
        DataList.place(copy, x + PAD + 2 * (bw + 2), footTop, w - 2 * PAD - 2 * (bw + 2));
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
        var nodeTip = DataList.hovered(active, mx, my);
        if (nodeTip != null) return nodeTip;
        int ly = footTop + BUTTON_H + 3;
        return s.note != null && mx >= x && mx < x + w && my >= ly && my < ly + ROW - 2 ? List.of(s.note) : null;
    }

    /** Draws a node and, in an interactive frame, keeps it for the pointer. */
    private void draw(DrawContext ctx, Node n, int mx, int my, boolean interactive) {
        n.render(ctx, mx, my, 0);
        if (interactive) active.add(n);
    }

    // ---- pointer and keys -------------------------------------------------------------------------------------

    boolean over(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }

    /** Whether the pointer is on the title row outside its mode buttons; that part moves the panel (PanelPlace). */
    boolean head(double mx, double my) {
        return over(mx, my) && my < y + ROW + 3 && !crosshair.over(mx, my) && !coordinates.over(mx, my);
    }

    /** Whether the pointer is on the bottom edge, which resizes the panel (PanelPlace). */
    boolean grip(double mx, double my) { return mx >= x && mx < x + w && my >= y + h - DataPanel.GRIP && my < y + h + 2; }

    /** Mouse press from the cursor screen; true when the panel took it. */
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

    /** Wheel: the list scrolls (a dropdown in it scrolls itself), the raw text scrolls itself, Shift over a cycler steps it. */
    boolean scroll(double mx, double my, double amount, boolean shift) {
        if (!over(mx, my) || amount == 0) return false;
        if (tab == Tab.RAW) { raw.mouseScrolled(mx, my, 0, amount); return true; }
        list.scroll(mx, my, amount, shift);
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
            if (s.permitted || DataPanel.reading(keyCode)) box.keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        return false;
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
        list.left(focus);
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
