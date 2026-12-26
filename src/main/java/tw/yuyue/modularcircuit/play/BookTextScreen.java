package tw.yuyue.modularcircuit.play;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.EditBox;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.EditBoxWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.CursorMovement;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.gui.theme.Theme;
import tw.yuyue.modularcircuit.gui.theme.Theme.Icon;
import tw.yuyue.modularcircuit.gui.theme.Themed;
import tw.yuyue.modularcircuit.gui.theme.Ui;
import tw.yuyue.modularcircuit.mixin.EditBoxAccessor;

/**
 * In-game manager and editor for Book Bot texts (2.0). One glass panel: the text list on the left (new, rename,
 * delete), a multi-line editor on the right with each page's number in a narrow gutter, page breaks drawn into the
 * text and text past max_pages dimmed, and a footer with the page count against max_pages. The selected text is the
 * one Book Bot writes.
 * Streaming: an edit is written 0.5 s after typing pauses (at most 3 s while typing goes on), on Ctrl+S, before
 * switching texts and when the screen closes. The file is polled every 0.5 s: an outside change reloads in place and
 * keeps the cursor, and texts added or removed outside appear in the list. Edits not yet written win over an outside
 * change made at the same moment; the next save replaces the file.
 * Depends on: BookTexts (files, pagination), BookBot (settings), gui.theme (Theme, Ui), mixin EditBoxAccessor.
 * Opened from: the Book bot row of the settings screen and the Texts button beside an open book. Render thread only.
 */
final class BookTextScreen extends Screen implements Themed {
    private static final int ROW = 13, GUTTER = 20;
    private static final long SAVE_DELAY = 500, SAVE_MAX = 3000, POLL = 500, RETRY = 2000;

    private final Screen parent;
    private final BookBot bot;
    private List<String> names = List.of();
    private String current;

    // Text state. text mirrors the editor, so file work never depends on the widget's lifetime.
    private String text = "";
    private boolean crlf, bom, dirty, applying, discard;
    private BookTexts.Stamp stamp;
    /** Why the current text cannot be edited here (not UTF-8, too large, unreadable), or null. */
    private Text blocked;
    private long firstEdit, lastEdit, retryAt, nextPoll;
    private String lastError = "";

    // Pages of the text and where they fall in the editor's wrapped lines; rebuilt lazily after a change.
    private BookTexts.Layout layout = new BookTexts.Layout(List.of(), -1, false);
    private boolean relayout = true;
    private int[] lineStarts = {0}, pageLine = {}, pageX = {};
    private int cutLine = -1, cutX;

    // Geometry from init, in GUI pixels.
    private int px, py, pw, ph, listX, listW, rowsTop, rows, edX, edY, edW, edH;
    private int listScroll;
    private Editor editor;
    private final List<Ui.Node> nodes = new ArrayList<>();
    private Ui.Node newButton, deleteButton, nameOk, nameCancel;
    private Ui.Field nameField;
    /** Name row state: open, and whether it renames the current text instead of creating one. */
    private boolean naming, renaming;
    private String nameDraft = "";
    private Modal modal;
    private Text notice;
    private int noticeColor;
    private long noticeUntil;

    BookTextScreen(Screen parent, BookBot bot) {
        super(Text.translatable("mc.ui.book_title"));
        this.parent = parent;
        this.bot = bot;
        current = bot.active();
        if (!BookTexts.valid(current)) {
            notice(t("book_switched", BookTexts.DEFAULT), Theme.ACCENT, 5000);
            current = BookTexts.DEFAULT;
        }
        refreshNames();
        // Use the spelling on disk, so a name typed in the settings with other letter case selects that text.
        String typed = current;
        if (!names.contains(typed)) current = names.stream().filter(typed::equalsIgnoreCase).findFirst().orElse(typed);
        bot.activate(current);
        load();
    }

    private static Text t(String key, Object... args) { return Text.translatable("mc.ui." + key, args); }

    // ======================================================================================================
    // Files
    // ======================================================================================================

    /** Reads the current text. A file that cannot be edited safely blocks the editor instead of being replaced. */
    private void load() {
        blocked = null;
        dirty = false;
        String value = "";
        try {
            var loaded = BookTexts.read(current);
            stamp = loaded.stamp();
            crlf = loaded.crlf();
            bom = loaded.bom();
            if (loaded.text().length() > BookTexts.MAX_CHARS) blocked = t("book_too_large", BookTexts.MAX_CHARS);
            else value = loaded.text();
        } catch (BookTexts.NotText e) {
            blocked = t("book_not_utf8");
            stamp = stampOf(current);
        } catch (BookTexts.TooLarge e) {
            blocked = t("book_too_large", BookTexts.MAX_CHARS);
            stamp = stampOf(current);
        } catch (IOException e) {
            // No stamp: the next poll sees the file and tries again, which covers a file another program holds.
            blocked = t("book_bot_error", e.getClass().getSimpleName());
            stamp = null;
        }
        show(value, 0, 0);
        if (editor == null) return;
        editor.visible = blocked == null;
        // EditBoxWidget takes keys while focused even when hidden, so a blocked text drops the focus; an editable
        // one takes it back, unless the name row is being typed in.
        if (blocked != null && getFocused() == editor) setFocused(null);
        else if (blocked == null && getFocused() == null && !naming) setFocused(editor);
    }

    /** Stamp of a text's file, or null when it is missing or unreadable. */
    private static BookTexts.Stamp stampOf(String name) {
        try {
            return BookTexts.stamp(BookTexts.path(name));
        } catch (IOException e) {
            return null;
        }
    }

    /** Writes pending edits. Returns false when the file could not be written; the edits then stay pending. */
    private boolean save() {
        if (!dirty || blocked != null) return true;
        try {
            stamp = BookTexts.write(current, text, crlf, bom);
        } catch (IOException e) {
            lastError = e.getClass().getSimpleName();
            retryAt = Util.getMeasuringTimeMs() + RETRY;
            notice(t("book_save_error", lastError), Theme.DANGER, Long.MAX_VALUE);
            return false;
        }
        dirty = false;
        discard = false;
        if (noticeColor == Theme.DANGER) notice = null;
        return true;
    }

    /** Picks up outside changes to the current file. Skipped while edits are pending: those win on the next save. */
    private void poll() {
        if (dirty) return;
        BookTexts.Stamp now;
        try {
            now = BookTexts.stamp(BookTexts.path(current));
        } catch (IOException e) {
            return;
        }
        if (Objects.equals(now, stamp)) return;
        if (blocked != null) { load(); return; }
        if (now == null) {
            // Removed outside: the text stays on screen and the next edit writes it again.
            stamp = null;
            if (!text.isEmpty()) notice(t("book_removed"), Theme.ACCENT, 5000);
            return;
        }
        try {
            var loaded = BookTexts.read(current);
            // Replaced between the stamp and the read: the next poll sees the new file.
            if (loaded.stamp() == null) return;
            if (loaded.text().length() > BookTexts.MAX_CHARS) { load(); return; }
            stamp = loaded.stamp();
            crlf = loaded.crlf();
            bom = loaded.bom();
            if (!loaded.text().equals(text)) {
                show(loaded.text(), box().getCursor(), editor.scroll());
                notice(t("book_reloaded"), Theme.ACCENT, 2500);
            }
        } catch (BookTexts.NotText | BookTexts.TooLarge e) {
            load();
        } catch (IOException e) {
            // Another program may be writing the file right now: try again on the next poll.
        }
    }

    /** Re-lists the texts; the current one stays listed even before its file exists. */
    private void refreshNames() {
        try {
            names = BookTexts.names(current);
        } catch (IOException e) {
            // Keep the last list; the next poll tries again.
        }
        listScroll = Math.max(0, Math.min(listScroll, names.size() - rows));
    }

    // ======================================================================================================
    // Actions
    // ======================================================================================================

    /** Switches to another text after writing pending edits; that text becomes the one Book Bot writes. */
    private void select(String name) {
        if (name.equals(current) || !save()) return;
        current = name;
        bot.activate(name);
        load();
    }

    private void startNaming(boolean rename) {
        naming = true;
        renaming = rename;
        nameField.widget.setText(rename ? current : "");
        setFocused(null);
        nameField.widget.setFocused(true);
    }

    private void stopNaming() {
        naming = false;
        nameField.widget.setFocused(false);
        if (blocked == null) setFocused(editor);
    }

    /** Creates or renames from the name row. A problem shows in the footer and keeps the row open. */
    private void confirmName() {
        String typed = nameField.widget.getText().strip();
        if (!BookTexts.valid(typed)) { notice(t("book_name_invalid"), Theme.DANGER, 5000); return; }
        String name = BookTexts.canonical(typed);
        if (renaming && name.equals(current)) { stopNaming(); return; }
        // Names compare without case, as Windows file names do; a rename may change only the case of its own name.
        if (names.stream().anyMatch(n -> n.equalsIgnoreCase(name) && !(renaming && n.equals(current)))) {
            notice(t("book_name_taken"), Theme.DANGER, 4000);
            return;
        }
        if (!save()) return;
        try {
            if (renaming) BookTexts.rename(current, name);
            else BookTexts.create(name);
        } catch (IOException e) {
            notice(t("book_file_error", e.getClass().getSimpleName()), Theme.DANGER, 5000);
            return;
        }
        boolean renamed = renaming;
        stopNaming();
        current = name;
        bot.activate(name);
        if (renamed) stamp = stampOf(name);
        else load();
        refreshNames();
    }

    private void askDelete() {
        modal = new Modal(t("book_delete_confirm", "\"" + current + "\""), this::delete);
    }

    /** Deletes the current text after the confirmation; the first remaining text, or the default one, takes over. */
    private void delete() {
        try {
            BookTexts.delete(current);
        } catch (IOException e) {
            notice(t("book_file_error", e.getClass().getSimpleName()), Theme.DANGER, 5000);
            return;
        }
        // Pending edits belonged to the deleted text.
        dirty = false;
        String gone = current;
        refreshNames();
        current = names.stream().filter(n -> !n.equals(gone)).findFirst().orElse(BookTexts.DEFAULT);
        bot.activate(current);
        refreshNames();
        load();
    }

    /** Opens the current text's folder in the system file manager, as the vanilla pack screen does. */
    private void openFolder() {
        Path dir = BookTexts.path(current).getParent();
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            notice(t("book_file_error", e.getClass().getSimpleName()), Theme.DANGER, 5000);
            return;
        }
        Util.getOperatingSystem().open(dir.toUri());
    }

    /** Footer message for a while; Long.MAX_VALUE keeps it until the next one. */
    private void notice(Text message, int color, long millis) {
        notice = message;
        noticeColor = color;
        noticeUntil = millis == Long.MAX_VALUE ? Long.MAX_VALUE : Util.getMeasuringTimeMs() + millis;
    }

    // ======================================================================================================
    // Layout
    // ======================================================================================================

    @Override protected void init() {
        int cursor = editor == null ? 0 : box().getCursor();
        double scroll = editor == null ? 0 : editor.scroll();
        pw = Math.min(width - 16, 420);
        ph = Math.min(height - 16, 300);
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        listX = px + 8;
        listW = Math.max(80, Math.min(110, pw / 4));
        int top = py + 30, bottom = py + ph - 22;
        rowsTop = top + 17;
        rows = Math.max(1, (bottom - 17 - rowsTop) / ROW);
        edX = listX + listW + 6 + GUTTER;
        edY = top;
        edW = px + pw - 12 - edX;
        edH = bottom - top;

        editor = addDrawableChild(new Editor(edX, edY, edW, edH));
        editor.setMaxLength(BookTexts.MAX_CHARS);
        editor.setChangeListener(this::edited);
        editor.visible = blocked == null;
        show(text, cursor, scroll);

        nodes.clear();
        newButton = place(new Ui.Button(t("book_new"), Icon.PLUS, () -> startNaming(false)), listX, top, listW);
        int half = (listW - 4) / 2;
        place(new Ui.Button(t("book_rename"), null, () -> startNaming(true)), listX, bottom - 12, half);
        deleteButton = place(new Ui.Button(t("delete"), null, this::askDelete).style(Ui.Style.DANGER), listX + listW - half, bottom - 12, half);
        place(new Ui.Button((Text) null, Icon.FOLDER, this::openFolder).style(Ui.Style.GHOST).tip(t("book_folder")), px + pw - 36, py + 7, 12);
        place(new Ui.Button((Text) null, Icon.CLOSE, this::close).style(Ui.Style.GHOST).tip(ScreenTexts.DONE), px + pw - 20, py + 7, 12);

        var field = new TextFieldWidget(textRenderer, 0, 0, 100, 10, t("book_name"));
        field.setMaxLength(BookTexts.NAME_LENGTH);
        field.setPlaceholder(Text.literal(t("book_name").getString()).withColor(Theme.FAINT));
        field.setText(nameDraft);
        field.setChangedListener(value -> nameDraft = value);
        nameField = set(new Ui.Field(field), listX, top, listW - 30);
        nameOk = set(new Ui.Button((Text) null, Icon.CHECK, this::confirmName), listX + listW - 26, top, 12);
        nameCancel = set(new Ui.Button((Text) null, Icon.CLOSE, this::stopNaming), listX + listW - 12, top, 12);
        if (naming) field.setFocused(true);
        else if (blocked == null) setInitialFocus(editor);
        relayout = true;
    }

    /** Positions a node; every themed control is 12 px tall. */
    private static <T extends Ui.Node> T set(T node, int x, int y, int w) {
        node.x = x;
        node.y = y;
        node.w = w;
        node.h = 12;
        return node;
    }

    private Ui.Node place(Ui.Node node, int x, int y, int w) {
        nodes.add(set(node, x, y, w));
        return node;
    }

    private List<Ui.Node> visibleNodes() {
        var out = new ArrayList<>(nodes);
        if (naming) {
            out.remove(newButton);
            out.addAll(List.of(nameField, nameOk, nameCancel));
        }
        return out;
    }

    /** The editor's EditBox; the cast goes through EditBoxWidget, which carries the accessor mixin. */
    private EditBox box() { return ((EditBoxAccessor) (EditBoxWidget) editor).modularCircuit$editBox(); }

    /** Puts text into the editor without counting it as an edit, with the cursor and scroll position given. */
    private void show(String value, int cursor, double scroll) {
        text = value;
        relayout = true;
        if (editor == null) return;
        applying = true;
        try {
            editor.setText(value);
        } finally {
            applying = false;
        }
        box().moveCursor(CursorMovement.ABSOLUTE, Math.max(0, Math.min(cursor, value.length())));
        editor.scroll(scroll);
    }

    /** Editor change listener: every keystroke lands here, the file write waits for tick. */
    private void edited(String value) {
        // The editor is hidden while blocked; show() sets the text itself.
        if (blocked != null) return;
        text = value;
        relayout = true;
        if (applying) return;
        long now = Util.getMeasuringTimeMs();
        if (!dirty) firstEdit = now;
        dirty = true;
        lastEdit = now;
    }

    /** Recomputes the pages and where they fall in the editor's lines, wrapped like EditBox.rewrap at the box width. */
    private void relayout() {
        relayout = false;
        var handler = textRenderer.getTextHandler();
        layout = BookTexts.paginate(text, bot.charsPerPage(), bot.maxPages(), handler);
        var starts = new IntArrayList();
        handler.wrapLines(text, editor.getWidth() - 8, Style.EMPTY, false, (style, from, to) -> starts.add(from));
        if (text.isEmpty() || text.endsWith("\n")) starts.add(text.length());
        lineStarts = starts.toIntArray();
        var pages = layout.pages();
        pageLine = new int[pages.size()];
        pageX = new int[pages.size()];
        for (int i = 0; i < pages.size(); i++) {
            int at = pages.get(i)[0];
            pageLine[i] = lineOf(at);
            pageX[i] = textRenderer.getWidth(text.substring(lineStarts[pageLine[i]], at));
        }
        cutLine = layout.cut() < 0 ? -1 : lineOf(layout.cut());
        cutX = cutLine < 0 ? 0 : textRenderer.getWidth(text.substring(lineStarts[cutLine], layout.cut()));
    }

    private int lineOf(int offset) {
        int i = Arrays.binarySearch(lineStarts, offset);
        return i >= 0 ? i : Math.max(0, -i - 2);
    }

    /** Page that holds the cursor (the last one starting at or before it), or -1 before the first page. */
    private int cursorPage() {
        if (blocked != null) return -1;
        int cursor = box().getCursor(), page = -1;
        var pages = layout.pages();
        for (int i = 0; i < pages.size() && pages.get(i)[0] <= cursor; i++) page = i;
        return page;
    }

    // ======================================================================================================
    // Rendering
    // ======================================================================================================

    @Override public void tick() {
        long now = Util.getMeasuringTimeMs();
        if (dirty && now >= retryAt && (now - lastEdit >= SAVE_DELAY || now - firstEdit >= SAVE_MAX)) save();
        if (now >= nextPoll) {
            nextPoll = now + POLL;
            refreshNames();
            poll();
        }
    }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        Theme.backdrop(ctx, width, height, delta);
        Theme.glass(ctx, px, py, pw, ph);
    }

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        if (relayout) relayout();
        // While the confirmation is open nothing below it reacts to the cursor.
        int hx = modal == null ? mx : -1, hy = modal == null ? my : -1;
        super.render(ctx, hx, hy, delta);
        String title = this.title.getString();
        Theme.text(ctx, title, px + 10, py + 9, Theme.TEXT);
        int pathX = px + 18 + textRenderer.getWidth(title);
        Theme.text(ctx, Theme.fit(display(BookTexts.path(current)), px + pw - 44 - pathX), pathX, py + 9, Theme.FAINT);
        ctx.fill(px + 6, py + 24, px + pw - 6, py + 25, Theme.alpha(Theme.BORDER, 0x90));
        List<Text> tip = list(ctx, hx, hy);
        if (blocked != null) blockedNote(ctx);
        else gutter(ctx);
        footer(ctx);
        deleteButton.enabled = stamp != null;
        for (Ui.Node n : visibleNodes()) {
            n.render(ctx, hx, hy, delta);
            if (tip == null && n.tip != null && n.over(hx, hy)) tip = n.tip.get();
        }
        if (modal != null) modal.render(ctx, mx, my, delta);
        else if (tip != null) Theme.tooltip(ctx, tip, mx, my, width, height);
    }

    /** Text rows; the current one carries the accent. Returns the tooltip of the hovered row. */
    private List<Text> list(DrawContext ctx, int mx, int my) {
        List<Text> tip = null;
        for (int i = 0; i < rows && listScroll + i < names.size(); i++) {
            String name = names.get(listScroll + i);
            int y = rowsTop + i * ROW;
            boolean selected = name.equals(current), hover = mx >= listX && mx < listX + listW && my >= y && my < y + 12;
            if (selected || hover) Theme.round(ctx, listX, y, listW, 12, selected ? Theme.alpha(Theme.RAISED, 0xE0) : Theme.alpha(Theme.HOVER, 0x90));
            if (selected) ctx.fill(listX + 1, y + 3, listX + 2, y + 9, Theme.ACCENT);
            Theme.text(ctx, Theme.fit(name, listW - 12), listX + 6, y + 2, selected ? Theme.ACCENT : hover ? Theme.TEXT : Theme.MUTED);
            if (hover) {
                Text where = Text.literal(display(BookTexts.path(name)));
                tip = selected ? List.of(where, t("book_active")) : List.of(where);
            }
        }
        if (names.size() > rows) {
            // Hairline scroll hint right of the list.
            int track = rows * ROW, thumb = Math.max(8, track * rows / names.size());
            int y = rowsTop + (track - thumb) * listScroll / Math.max(1, names.size() - rows);
            ctx.fill(listX + listW + 2, y, listX + listW + 3, y + thumb, Theme.alpha(Theme.MUTED, 0x90));
        }
        return tip;
    }

    /** Page numbers left of the editor, on the line where each page starts; the cursor's page is highlighted. */
    private void gutter(DrawContext ctx) {
        int top = edY + 4 - (int) Math.round(editor.scroll()), cursor = cursorPage(), max = bot.maxPages(), last = -1;
        ctx.enableScissor(edX - GUTTER, edY + 1, edX, edY + edH - 1);
        for (int i = 0; i < pageLine.length; i++) {
            // Several pages starting on one editor line: the first number stands for them.
            if (pageLine[i] == last) continue;
            last = pageLine[i];
            int y = top + pageLine[i] * 9;
            if (y < edY - 9 || y > edY + edH) continue;
            String label = Integer.toString(i + 1);
            int color = i == cursor ? Theme.ACCENT : i >= max ? Theme.alpha(Theme.DANGER, 0xA0) : Theme.FAINT;
            Theme.text(ctx, label, edX - 4 - textRenderer.getWidth(label), y, color);
        }
        ctx.disableScissor();
    }

    /** In place of the editor when the file cannot be edited safely. */
    private void blockedNote(DrawContext ctx) {
        Theme.round(ctx, edX, edY, edW, edH, Theme.alpha(Theme.BG, 0xD0));
        Theme.outline(ctx, edX, edY, edW, edH, Theme.EDGE);
        var lines = textRenderer.wrapLines(blocked, edW - 16);
        for (int i = 0; i < lines.size(); i++) ctx.drawText(textRenderer, lines.get(i), edX + 8, edY + 8 + i * 10, Theme.DANGER, false);
    }

    /** Page count against max_pages, the cursor's page and the page rule on the left; save state on the right. */
    private void footer(DrawContext ctx) {
        int y = py + ph - 15;
        String status;
        int color;
        boolean noticed = notice != null && Util.getMeasuringTimeMs() < noticeUntil;
        if (noticed) { status = notice.getString(); color = noticeColor; }
        else if (dirty) { status = t("book_saving").getString(); color = Theme.MUTED; }
        else if (stamp != null && blocked == null) { status = t("book_saved").getString(); color = Theme.FAINT; }
        else { status = ""; color = Theme.FAINT; }
        // A notice may take the whole footer; the page figures on the left then shorten or step aside until it ends.
        status = Theme.fit(status, noticed ? pw - 20 : pw / 2);
        int right = px + pw - 10 - textRenderer.getWidth(status);
        Theme.text(ctx, status, right, y, color);
        if (blocked != null) return;
        int max = bot.maxPages(), count = layout.pages().size(), limit = right - 8;
        String used = layout.more() ? count + "+" : Integer.toString(count);
        int x = segment(ctx, t("book_pages", used, max).getString(), listX, y, limit, count > max || layout.more() ? Theme.DANGER : Theme.TEXT);
        int page = cursorPage();
        if (page >= 0) x = segment(ctx, "  " + t("book_page", page + 1).getString(), x, y, limit, page >= max ? Theme.DANGER : Theme.MUTED);
        int chars = Math.min(bot.charsPerPage(), BookTexts.PAGE_CHARS);
        segment(ctx, "  " + t("book_rule", chars, BookTexts.PAGE_LINES).getString(), x, y, limit, Theme.FAINT);
    }

    /** Draws text up to limit and returns where the next piece starts. */
    private int segment(DrawContext ctx, String s, int x, int y, int limit, int color) {
        if (x >= limit) return x;
        String shown = Theme.fit(s, limit - x);
        Theme.text(ctx, shown, x, y, color);
        return x + textRenderer.getWidth(shown);
    }

    /** Path shown to the player: relative to the game folder, with forward slashes. */
    private static String display(Path path) {
        Path game = FabricLoader.getInstance().getGameDir();
        return (path.startsWith(game) ? game.relativize(path) : path).toString().replace('\\', '/');
    }

    // ======================================================================================================
    // Input
    // ======================================================================================================

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (modal != null) {
            if (!modal.ok.click(mx, my, button)) modal.cancel.click(mx, my, button);
            return true;
        }
        if (naming) {
            if (nameField.click(mx, my, button) || nameOk.click(mx, my, button) || nameCancel.click(mx, my, button)) return true;
            // The gaps between the row's controls belong to the row: the hidden New button under it must not reopen it.
            if (newButton.over(mx, my)) return true;
            // A click anywhere else closes the name row, then does its usual job.
            stopNaming();
        }
        for (Ui.Node n : nodes) if (n.click(mx, my, button)) return true;
        int row = rowAt(mx, my);
        if (row >= 0) {
            if (button == 0) select(names.get(row));
            return true;
        }
        // EditBoxWidget.mouseClicked checks bounds, not visibility: a hidden editor must not take the click and focus.
        return blocked == null && super.mouseClicked(mx, my, button);
    }

    private int rowAt(double mx, double my) {
        if (mx < listX || mx >= listX + listW || my < rowsTop) return -1;
        int i = (int) ((my - rowsTop) / ROW);
        boolean inRow = my < rowsTop + i * ROW + 12;
        return inRow && i < rows && listScroll + i < names.size() ? listScroll + i : -1;
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (modal != null) return true;
        if (mx >= listX && mx < listX + listW && my >= rowsTop && my < rowsTop + rows * ROW) {
            listScroll = Math.max(0, Math.min(names.size() - rows, listScroll - (int) Math.signum(vertical)));
            return true;
        }
        return super.mouseScrolled(mx, my, horizontal, vertical);
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        boolean enter = key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER;
        if (modal != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) modal = null;
            else if (enter) modal.accept();
            return true;
        }
        if (naming && nameField.widget.isFocused()) {
            if (key == GLFW.GLFW_KEY_ESCAPE) stopNaming();
            else if (enter) confirmName();
            else nameField.widget.keyPressed(key, scan, mods);
            return true;
        }
        if (key == GLFW.GLFW_KEY_S && hasControlDown()) { save(); return true; }
        return super.keyPressed(key, scan, mods);
    }

    @Override public boolean charTyped(char c, int mods) {
        if (modal != null) return true;
        if (naming && nameField.widget.isFocused()) return nameField.widget.charTyped(c, mods);
        return super.charTyped(c, mods);
    }

    /** Writes pending edits first. If that fails, the screen stays with the error; a second close drops the edits. */
    @Override public void close() {
        if (!save() && !discard) {
            discard = true;
            notice(t("book_close_unsaved", lastError), Theme.DANGER, Long.MAX_VALUE);
            return;
        }
        client.setScreen(parent);
    }

    /** Also covers leaving without close(): disconnects, other screens opening, the game quitting. */
    @Override public void removed() { save(); }

    // ======================================================================================================
    // Parts
    // ======================================================================================================

    /** Multi-line box in the theme: flat dark field, accent edge when focused, slim scrollbar and page marks. */
    private final class Editor extends EditBoxWidget {
        Editor(int x, int y, int w, int h) {
            super(BookTextScreen.this.textRenderer, x, y, w, h, t("book_placeholder"), BookTextScreen.this.title);
        }

        double scroll() { return getScrollY(); }

        void scroll(double value) { setScrollY(value); }

        /** Two lines per wheel notch instead of half a line. */
        @Override protected double getDeltaYPerScroll() { return 18; }

        @Override protected void drawBox(DrawContext ctx, int x, int y, int w, int h) {
            Theme.round(ctx, x, y, w, h, Theme.alpha(Theme.BG, 0xD0));
            Theme.outline(ctx, x, y, w, h, isFocused() ? Theme.alpha(Theme.ACCENT, 0xB0) : isHovered() ? Theme.EDGE_HOVER : Theme.EDGE);
        }

        @Override protected void renderContents(DrawContext ctx, int mx, int my, float delta) {
            super.renderContents(ctx, mx, my, delta);
            marks(ctx);
        }

        /**
         * Slim scrollbar in the 8 px lane ScrollableWidget keeps clickable right of the box; no character counter.
         * The thumb size is ScrollableWidget.getScrollbarThumbHeight's, so dragging moves it with the pointer.
         */
        @Override protected void renderOverlay(DrawContext ctx) {
            if (!overflows()) return;
            int thumb = MathHelper.clamp(height * height / (getContentsHeight() + 4), 32, height);
            int x = getX() + width + 3, y = getY() + (int) ((height - thumb) * getScrollY() / Math.max(1, getMaxScrollY()));
            ctx.fill(x, getY(), x + 2, getY() + height, Theme.alpha(Theme.BORDER, 0x70));
            ctx.fill(x, y, x + 2, y + thumb, Theme.alpha(Theme.MUTED, 0xA0));
        }

        /**
         * Page breaks drawn into the text: a faint rule where a page starts a line, a short tick where it starts
         * inside one; text past max_pages is dimmed below a red mark. Content coordinates: the caller applies scroll
         * and clipping (ScrollableWidget.renderWidget).
         */
        private void marks(DrawContext ctx) {
            int left = getX() + 1, right = getX() + width - 1, x = getX() + getPadding(), y = getY() + getPadding();
            int max = bot.maxPages();
            for (int i = 1; i < pageLine.length && !(cutLine >= 0 && i >= max); i++) {
                int line = y + pageLine[i] * 9;
                if (pageX[i] == 0) ctx.fill(left, line - 1, right, line, Theme.alpha(Theme.ACCENT, 0x50));
                else ctx.fill(x + pageX[i] - 1, line - 1, x + pageX[i], line + 8, Theme.alpha(Theme.ACCENT, 0xB0));
            }
            if (cutLine < 0) return;
            int line = y + cutLine * 9, dim = Theme.alpha(Theme.BG, 0xB4), mark = Theme.alpha(Theme.DANGER, 0xC0);
            ctx.fill(x + cutX - 1, line - 1, right, line + 8, dim);
            ctx.fill(left, line + 8, right, y + lineStarts.length * 9 + 2, dim);
            if (cutX == 0) ctx.fill(left, line - 1, right, line, mark);
            else ctx.fill(x + cutX - 1, line - 1, x + cutX, line + 8, mark);
        }
    }

    /** Centered confirmation like the settings screen's; blocks other input while open. */
    private final class Modal {
        final Text message;
        final Runnable yes;
        final Ui.Button ok, cancel;

        Modal(Text message, Runnable yes) {
            this.message = message;
            this.yes = yes;
            ok = new Ui.Button(t("delete"), null, this::accept).style(Ui.Style.DANGER);
            cancel = new Ui.Button(Text.translatable("mc.gui.cancel"), null, () -> modal = null);
        }

        void accept() {
            modal = null;
            yes.run();
        }

        void render(DrawContext ctx, int mx, int my, float delta) {
            ctx.getMatrices().push();
            ctx.getMatrices().translate(0, 0, 300);
            ctx.fill(0, 0, width, height, 0x80050609);
            int w = Math.min(240, width - 40);
            var wrapped = textRenderer.wrapLines(message, w - 20);
            int h = 36 + wrapped.size() * 10, x = (width - w) / 2, y = (height - h) / 2;
            Theme.round(ctx, x, y, w, h, Theme.SURFACE);
            Theme.outline(ctx, x, y, w, h, Theme.BORDER);
            for (int i = 0; i < wrapped.size(); i++) ctx.drawText(textRenderer, wrapped.get(i), x + 10, y + 10 + i * 10, Theme.TEXT, false);
            set(cancel, x + w - 108, y + h - 20, 48);
            set(ok, x + w - 56, y + h - 20, 48);
            cancel.render(ctx, mx, my, delta);
            ok.render(ctx, mx, my, delta);
            ctx.getMatrices().pop();
        }
    }
}
