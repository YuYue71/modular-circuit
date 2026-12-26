package tw.yuyue.modularcircuit.play;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.BookEditScreen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.mixin.BookEditAccessor;
import static tw.yuyue.modularcircuit.api.Setting.*;

// 1.6.1 book bot; its own file since 2.0, still registered by SiteWork.register.

/**
 * Fills an open book and quill with the active text (BookTexts: book.txt or books/<name>.txt). Pages follow the
 * vanilla editor limits, so no page holds more than a book shows. The vanilla Done button saves the book unsigned;
 * signing stays a manual step. Lines starting with "---" start a new page.
 * The text manager (BookTextScreen) opens from the feature row and from a Texts button beside an open book; going
 * back from it to the book refills the book with the edited or newly chosen text.
 * Depends on: BookTexts, BookTextScreen, Act, mixin BookEditAccessor, Fabric screen events.
 */
final class BookBot implements ToggleFeature, SettingsScreenProvider {
    private final Setting<String> text = string("text", BookTexts.DEFAULT, BookTexts.NAME_LENGTH);
    private final Setting<Integer> chars = integer("chars_per_page", 240, 32, 1024);
    private final Setting<Integer> pages = integer("max_pages", 50, 1, 100);
    private BookEditScreen filled;
    /** The screen callback outlives a disable, so it checks this. */
    private boolean on;

    BookBot() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (on && screen instanceof BookEditScreen book) Screens.getButtons(book).add(textsButton(client, book, width));
        });
    }

    public String id() { return "book_bot"; }
    public String category() { return "other"; }
    public String subcategory() { return "building"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(text, chars, pages); }
    public void onEnable() { on = true; }
    public void onDisable() { on = false; filled = null; }
    public Screen settingsScreen(Screen parent) { return new BookTextScreen(parent, this); }

    /** Active text name, trimmed; blank means the default text. */
    String active() { return BookTexts.canonical(text.get()); }
    /** Makes a text active. Saved with the other settings when the settings screen closes or the game quits. */
    void activate(String name) { text.parse(name); }
    int charsPerPage() { return chars.get(); }
    int maxPages() { return pages.get(); }

    public void tick() {
        var client = MinecraftClient.getInstance();
        // Any other screen, the text manager included, arms the fill for the next book screen shown.
        if (!(client.currentScreen instanceof BookEditScreen screen)) { filled = null; return; }
        if (screen == filled) return;
        filled = screen;
        fill(client, screen);
    }

    /** Writes the active text into the open book; results and problems go to the action bar. */
    private void fill(MinecraftClient client, BookEditScreen screen) {
        String name = active();
        Path path = BookTexts.path(name);
        if (path == null) { Act.tell("mc.ui.book_bot_name", "\"" + name + "\""); return; }
        BookTexts.Loaded loaded;
        try {
            // As in 1.6.1, a missing text gets an empty file to write into.
            if (!Files.exists(path)) BookTexts.create(name);
            loaded = BookTexts.read(name);
        } catch (BookTexts.NotText e) {
            Act.tell("mc.ui.book_bot_encoding", path.getFileName().toString());
            return;
        } catch (BookTexts.TooLarge e) {
            Act.tell("mc.ui.book_bot_large", path.getFileName().toString());
            return;
        } catch (IOException e) {
            Act.tell("mc.ui.book_bot_error", e.getClass().getSimpleName());
            return;
        }
        var layout = BookTexts.paginate(loaded.text(), chars.get(), pages.get(), client.textRenderer.getTextHandler());
        var texts = layout.texts(loaded.text(), pages.get());
        if (loaded.text().isBlank() || texts.isEmpty()) { Act.tell("mc.ui.book_bot_empty", "\"" + name + "\""); return; }
        var access = (BookEditAccessor) screen;
        var out = access.modularCircuit$pages();
        out.clear();
        out.addAll(texts);
        // A refill reuses the screen: keep its page while it exists and put the cursor into the new page text, so no
        // stale selection points past the end of a shorter page (BookEditScreen.createPageContent would throw).
        access.modularCircuit$setCurrentPage(Math.max(0, Math.min(access.modularCircuit$currentPage(), out.size() - 1)));
        access.modularCircuit$setDirty(true);
        access.modularCircuit$changePage();
        access.modularCircuit$updateButtons();
        Act.tell(layout.cut() >= 0 ? "mc.ui.book_bot_cut" : "mc.ui.book_bot_filled", out.size());
    }

    /**
     * Texts button right of the vanilla Done button: BookEditScreen.init places Sign and Done, 98 x 20 each, at y 196
     * around the center, so this fits even on a 320 px wide screen.
     */
    private ButtonWidget textsButton(MinecraftClient client, BookEditScreen book, int width) {
        Text label = Text.translatable("mc.ui.book_button");
        int w = Math.max(40, client.textRenderer.getWidth(label) + 12);
        return ButtonWidget.builder(label, b -> client.setScreen(new BookTextScreen(book, this)))
                .dimensions(Math.min(width / 2 + 104, width - w - 2), 196, w, 20)
                .tooltip(Tooltip.of(Text.translatable("mc.ui.book_button_hint"))).build();
    }
}
