package tw.yuyue.origo.gui;

import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.EditBox;
import net.minecraft.client.gui.widget.EditBoxWidget;
import net.minecraft.client.input.CursorMovement;
import net.minecraft.command.CommandSource;
import net.minecraft.server.command.CommandManager;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.text.Texts;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.origo.core.MacroPlan;
import tw.yuyue.origo.mixin.EditBoxAccessor;
import tw.yuyue.origo.mixin.ScrollAccessor;

/**
 * TAB completion and the usage hint of the macro editor (2.0), following vanilla ChatInputSuggestor: the line
 * under the cursor is parsed by the client's dispatcher (the server's command tree);
 * CommandDispatcher.getCompletionSuggestions lists literals locally and asks the server for argument suggestions
 * through ClientCommandSource.getCompletions; the usage of the remaining arguments comes from getSmartUsage, or the
 * parse error at the end of the line, and a second line describes the argument under the cursor by its type
 * (ArgumentHelp). Lines starting with @ complete MacroPlan.DIRECTIVES.
 * Keys while the list is open: TAB inserts the selection and moves on when pressed again, Shift+TAB moves back,
 * arrows move, Enter accepts, Esc closes the list. Without a list TAB opens it and Shift+TAB keeps focus
 * navigation; all other keys stay with the editor.
 * Depends on: mixin.EditBoxAccessor (cursor and text of the box), mixin.ScrollAccessor (scroll offset to place the
 * list), MacroPlan.DIRECTIVES, ArgumentHelp.
 */
final class CommandSuggestions {
    /** Rows of the list, and ScrollableWidget.getPadding and the 9 px line height of EditBoxWidget. */
    private static final int ROWS = 8, PADDING = 4, LINE = 9;
    private final EditBoxWidget widget;
    private final EditBox box;
    private final TextRenderer font;
    private CompletableFuture<Suggestions> pending;
    private boolean auto, shown, completed, editing;
    private List<Suggestion> list = List.of();
    private int selected, first, lastCursor = -1, at, lineStart = -1;
    /** The line as it was when the list was requested: text before its command, the command, text after the line. */
    private String prefix = "", typed = "", suffix = "";
    private int x, y, w, rows;
    /** Soft-wrapped lines of wrappedText as {begin, end}; see visualLine. */
    private final List<int[]> wrapped = new ArrayList<>();
    private String wrappedText;
    private Text usage = Text.empty(), help = Text.empty();
    private boolean usageError;

    CommandSuggestions(EditBoxWidget widget, TextRenderer font) {
        this.widget = widget;
        this.box = ((EditBoxAccessor) widget).origo$editBox();
        this.font = font;
    }

    /** Line start, line end and command start around the cursor; the command follows spaces and one optional slash. */
    static int[] bounds(String text, int cursor) {
        int start = text.lastIndexOf('\n', cursor - 1) + 1;
        int end = text.indexOf('\n', cursor);
        if (end < 0) end = text.length();
        int c = start;
        while (c < end && Character.isWhitespace(text.charAt(c))) c++;
        if (c < end && text.charAt(c) == '/') {
            c++;
            while (c < end && Character.isWhitespace(text.charAt(c))) c++;
        }
        return new int[]{start, end, c};
    }

    int cursor() { return box.getCursor(); }

    /** The whole logical line under the cursor. */
    String line() {
        String text = box.getText();
        int[] b = bounds(text, box.getCursor());
        return text.substring(b[0], b[1]);
    }

    Text usage() {
        if (shown && selected < list.size() && list.get(selected).getTooltip() != null)
            return Texts.toText(list.get(selected).getTooltip());
        return usage;
    }

    /** What the argument under the cursor is, by its type (ArgumentHelp); empty when only keywords can follow. */
    Text help() { return help; }

    boolean usageError() { return usageError && !(shown && selected < list.size() && list.get(selected).getTooltip() != null); }

    /** Starts a request for the cursor line; auto accepts a single result at once, as the first TAB does. */
    private void request(boolean auto) {
        String text = box.getText();
        int cursor = box.getCursor();
        int[] b = bounds(text, cursor);
        String input = text.substring(b[2], b[1]);
        // A refresh hides the old entries until the new ones arrive, so none is applied to the wrong text.
        close();
        if (input.startsWith("#")) return;
        lineStart = b[0];
        prefix = text.substring(0, b[2]);
        typed = input;
        suffix = text.substring(b[1]);
        at = Math.max(0, Math.min(input.length(), cursor - b[2]));
        this.auto = auto;
        lastCursor = cursor;
        String head = input.substring(0, at);
        var handler = MinecraftClient.getInstance().getNetworkHandler();
        if (input.startsWith("@") || handler == null) {
            pending = CompletableFuture.completedFuture(directives(head));
            return;
        }
        try {
            var dispatcher = handler.getCommandDispatcher();
            ParseResults<CommandSource> parse = dispatcher.parse(new StringReader(input), handler.getCommandSource());
            var future = dispatcher.getCompletionSuggestions(parse, at);
            // The first word of a line may also start a directive.
            pending = head.contains(" ") ? future : future.thenApply(s -> Suggestions.merge(input, List.of(directives(head), s)));
        } catch (RuntimeException unexpected) {
            pending = null;
        }
    }

    private static Suggestions directives(String head) {
        var builder = new SuggestionsBuilder(head, 0);
        if (!head.contains(" "))
            for (String d : MacroPlan.DIRECTIVES) if (d.startsWith(head.toLowerCase(Locale.ROOT))) builder.suggest(d);
        return builder.build();
    }

    /** Takes a finished request; ClientCommandSource cancels a request when a newer one starts. */
    private void poll() {
        if (pending == null || !pending.isDone()) return;
        Suggestions result;
        try { result = pending.getNow(null); } catch (RuntimeException cancelled) { result = null; }
        pending = null;
        if (result == null || result.isEmpty()) { close(); return; }
        list = sort(result, typed.substring(0, at));
        selected = first = 0;
        completed = false;
        if (auto && list.size() == 1) { apply(0); close(); return; }
        shown = true;
    }

    /** ChatInputSuggestor.sortSuggestions: entries starting with the current word, or minecraft: plus it, come first. */
    private static List<Suggestion> sort(Suggestions suggestions, String head) {
        String word = head.substring(head.lastIndexOf(' ') + 1).toLowerCase(Locale.ROOT);
        var match = new ArrayList<Suggestion>();
        var rest = new ArrayList<Suggestion>();
        for (var s : suggestions.getList())
            (s.getText().startsWith(word) || s.getText().startsWith("minecraft:" + word) ? match : rest).add(s);
        match.addAll(rest);
        return match;
    }

    /** Replaces the requested line's command with the suggestion applied to it, as typed when the list opened. */
    private void apply(int index) {
        String text = box.getText();
        int from = prefix.length(), to = text.length() - suffix.length();
        if (index >= list.size() || to < from || !text.startsWith(prefix) || !text.endsWith(suffix)) { close(); return; }
        var s = list.get(index);
        editing = true;
        try {
            // Select the old command, then replace it; the box keeps its scroll and notifies the editor once.
            box.setSelecting(false);
            box.moveCursor(CursorMovement.ABSOLUTE, to);
            box.setSelecting(true);
            box.moveCursor(CursorMovement.ABSOLUTE, from);
            box.setSelecting(false);
            box.replaceSelection(s.apply(typed));
            box.moveCursor(CursorMovement.ABSOLUTE, from + s.getRange().getStart() + s.getText().length());
        } finally {
            editing = false;
            lastCursor = box.getCursor();
        }
    }

    void close() {
        shown = false;
        pending = null;
        list = List.of();
    }

    private void move(int by) {
        if (list.isEmpty()) return;
        selected = Math.floorMod(selected + by, list.size());
        if (selected < first) first = selected;
        else if (selected >= first + ROWS) first = selected - ROWS + 1;
    }

    /** The editor's text changed: a typed change refreshes an open list, our own insertions do not. */
    void edited() {
        if (editing) return;
        lastCursor = box.getCursor();
        if (!shown && pending == null) return;
        // Enter or a paste that leaves the line ends the completion instead of opening it on another line.
        if (bounds(box.getText(), lastCursor)[0] != lineStart) close();
        else request(false);
    }

    /** Polls the request and closes the list when the cursor moved without an edit. */
    void tick() {
        poll();
        if (box.getCursor() != lastCursor) {
            lastCursor = box.getCursor();
            close();
        }
    }

    boolean keyPressed(int key, int mods) {
        boolean shift = (mods & GLFW.GLFW_MOD_SHIFT) != 0;
        if (!shown) {
            if (key != GLFW.GLFW_KEY_TAB || shift || !widget.isFocused()) return false;
            request(true);
            poll();
            return true;
        }
        switch (key) {
            case GLFW.GLFW_KEY_TAB -> {
                if (completed) move(shift ? -1 : 1);
                apply(selected);
                completed = true;
            }
            case GLFW.GLFW_KEY_UP -> { move(-1); completed = false; }
            case GLFW.GLFW_KEY_DOWN -> { move(1); completed = false; }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (!completed) apply(selected);
                close();
            }
            case GLFW.GLFW_KEY_ESCAPE -> close();
            default -> { return false; }
        }
        return true;
    }

    private boolean inside(double mx, double my) { return shown && mx >= x && mx < x + w && my >= y && my < y + rows * 10 + 2; }

    boolean mouseClicked(double mx, double my) {
        if (!shown) return false;
        boolean hit = inside(mx, my);
        if (hit) {
            int row = (int) ((my - y - 1) / 10);
            if (row >= 0 && row < rows) apply(first + row);
        }
        close();
        return hit;
    }

    boolean mouseScrolled(double mx, double my, double amount) {
        if (!inside(mx, my) || amount == 0) return false;
        move(amount > 0 ? -1 : 1);
        completed = false;
        return true;
    }

    /** Usage or parse error of the cursor line, like ChatInputSuggestor.showUsages and showCommandSuggestions. */
    void refreshUsage() {
        usage = Text.empty();
        help = Text.empty();
        usageError = false;
        String text = box.getText();
        int cursor = box.getCursor();
        int[] b = bounds(text, cursor);
        String input = text.substring(b[2], b[1]);
        if (input.isBlank() || input.startsWith("#")) return;
        // The cheat lock's command is missing from the tree on purpose and works anyway: no usage, no error.
        if (tw.yuyue.origo.core.CheatLock.isCommand("/" + input)) return;
        if (input.startsWith("@")) {
            String name = input.split(" +", 2)[0]; // Same split as MacroPlan.compile
            usageError = !MacroPlan.DIRECTIVES.contains(name);
            usage = Text.translatable(usageError ? "mc.ui.macro_syntax" : "mc.ui.macro_usage_" + name.substring(1));
            return;
        }
        var handler = MinecraftClient.getInstance().getNetworkHandler();
        if (handler == null) return;
        try {
            var dispatcher = handler.getCommandDispatcher();
            var source = handler.getCommandSource();
            ParseResults<CommandSource> parse = dispatcher.parse(new StringReader(input), source);
            int at = Math.max(0, Math.min(input.length(), cursor - b[2]));
            boolean end = at == input.length();
            if (end && !parse.getExceptions().isEmpty()) {
                CommandSyntaxException error = null;
                for (var e : parse.getExceptions().values())
                    if (e.getType() != CommandSyntaxException.BUILT_IN_EXCEPTIONS.literalIncorrect()) { error = e; break; }
                if (error == null) error = CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand().create();
                usage = Texts.toText(error.getRawMessage());
                usageError = true;
                return;
            }
            var context = parse.getContext().findSuggestionContext(at);
            // The command under the cursor is the last context: a redirect such as execute run starts a new one.
            var inner = parse.getContext();
            while (inner.getChild() != null) inner = inner.getChild();
            var typedNodes = inner.getNodes();
            var next = context.parent;
            boolean exact = false;
            // A keyword typed in full with nothing after it: what follows it, or that the command is complete.
            if (end && parse.getExceptions().isEmpty() && !parse.getReader().canRead() && !typedNodes.isEmpty()
                    && typedNodes.get(typedNodes.size() - 1).getNode() instanceof LiteralCommandNode<CommandSource> word) {
                next = word;
                exact = true;
            }
            String described = ArgumentHelp.help(typedNodes, at, next, exact);
            if (!described.isEmpty()) help = Text.literal(described);
            String joined = dispatcher.getSmartUsage(context.parent, source).entrySet().stream()
                    .filter(e -> !(e.getKey() instanceof LiteralCommandNode)).map(Map.Entry::getValue)
                    .collect(Collectors.joining("  "));
            if (!joined.isEmpty()) usage = Text.literal(joined);
            else if (end && parse.getReader().canRead()) {
                var e = CommandManager.getException(parse);
                if (e != null) { usage = Texts.toText(e.getRawMessage()); usageError = true; }
            }
        } catch (RuntimeException unexpected) {
            // findSuggestionContext throws when no node precedes the cursor; there is no usage then.
            usage = Text.empty();
            usageError = false;
        }
    }

    /**
     * The soft-wrapped line holding the cursor as {index, begin, end}. EditBox.Substring is package-private,
     * so this repeats EditBox.rewrap: the same wrap width (widget width minus both paddings) and the extra
     * empty line after a trailing newline. The wrap is cached until the text instance changes.
     */
    private int[] visualLine(String text, int cursor) {
        if (text != wrappedText) {
            wrappedText = text;
            wrapped.clear();
            if (text.isEmpty()) wrapped.add(new int[] {0, 0});
            else {
                font.getTextHandler().wrapLines(text, widget.getWidth() - 2 * PADDING, Style.EMPTY, false,
                        (style, start, end) -> wrapped.add(new int[] {start, end}));
                if (text.charAt(text.length() - 1) == '\n') wrapped.add(new int[] {text.length(), text.length()});
            }
        }
        for (int i = 0; i < wrapped.size(); i++) {
            int[] line = wrapped.get(i);
            if (cursor >= line[0] && cursor <= line[1]) return new int[] {i, line[0], line[1]};
        }
        int[] last = wrapped.get(wrapped.size() - 1);
        return new int[] {wrapped.size() - 1, last[0], last[1]};
    }

    /** The list under the cursor line, above it when the screen ends; drawn over the box. */
    void render(DrawContext ctx) {
        poll();
        if (!shown || list.isEmpty()) return;
        String text = box.getText();
        int[] visual = visualLine(text, box.getCursor());
        int index = visual[0];
        int anchor = Math.max(visual[1], Math.min(visual[2], prefix.length() + list.get(0).getRange().getStart()));
        rows = Math.min(ROWS, list.size());
        int widest = 0;
        for (var s : list) widest = Math.max(widest, font.getWidth(s.getText()));
        w = Math.min(widest + 6, 220);
        int h = rows * 10 + 2;
        double scroll = ((ScrollAccessor) widget).origo$scrollY();
        x = widget.getX() + PADDING + font.getWidth(text.substring(visual[1], anchor));
        y = widget.getY() + PADDING + (int) ((index + 1) * LINE - scroll) + 1;
        var screen = MinecraftClient.getInstance().currentScreen;
        if (screen != null) {
            if (y + h > screen.height - 2) y -= LINE + h + 2;
            x = Math.max(2, Math.min(x, screen.width - w - 2));
        }
        var m = ctx.getMatrices();
        m.push();
        m.translate(0, 0, 400);
        ctx.fill(x, y, x + w, y + h, tw.yuyue.origo.gui.theme.Theme.alpha(tw.yuyue.origo.gui.theme.Theme.PANEL, 0xF2));
        tw.yuyue.origo.gui.theme.Theme.frame(ctx, x - 1, y - 1, w + 2, h + 2, tw.yuyue.origo.gui.theme.Theme.EDGE);
        for (int i = 0; i < rows; i++) {
            int n = first + i;
            boolean on = n == selected;
            // Vanilla's chat suggestions: the chosen one yellow, the rest grey.
            if (on) ctx.fill(x, y + 1 + i * 10, x + w, y + 11 + i * 10, 0x30FFFFFF);
            ctx.drawText(font, font.trimToWidth(list.get(n).getText(), w - 5), x + 3, y + 2 + i * 10, on ? 0xFFFFFF55 : 0xFFAAAAAA, true);
        }
        if (list.size() > rows) {
            int bar = Math.max(4, h * rows / list.size()), top = y + (h - bar) * first / (list.size() - rows);
            ctx.fill(x + w - 2, top, x + w, top + bar, tw.yuyue.origo.gui.theme.Theme.MUTED);
        }
        m.pop();
    }
}
