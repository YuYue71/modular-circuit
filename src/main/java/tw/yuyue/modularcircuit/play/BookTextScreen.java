package tw.yuyue.modularcircuit.play;

import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import tw.yuyue.modularcircuit.gui.theme.Theme;

/**
 * Book Bot's text manager (2.0): TextFileScreen with book pages. Each page's number sits in the gutter on the line
 * where the page starts, page breaks are drawn into the text, text past max_pages is dimmed, and the footer shows
 * the page count against max_pages, the cursor's page and the page rule. Pages come from BookTexts.paginate, which
 * follows the vanilla book editor.
 * Depends on: TextFileScreen, BookTexts (library, pagination), BookBot (settings).
 * Opened from: the Book bot row of the settings screen and the Texts button beside an open book. Render thread only.
 */
final class BookTextScreen extends TextFileScreen {
    private final BookBot bot;
    // Pages of the text and where they fall in the editor's wrapped lines; rebuilt by layout().
    private BookTexts.Layout layout = new BookTexts.Layout(List.of(), -1, false);
    private int[] pageLine = {}, pageX = {};
    private int cutLine = -1, cutX;

    BookTextScreen(Screen parent, BookBot bot) {
        super(parent, BookTexts.library(bot));
        this.bot = bot;
    }

    @Override void layout() {
        layout = BookTexts.paginate(text, bot.charsPerPage(), bot.maxPages(), textRenderer.getTextHandler());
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

    /** Page that holds the cursor (the last one starting at or before it), or -1 before the first page. */
    private int cursorPage() {
        if (blocked != null) return -1;
        int cursor = box().getCursor(), page = -1;
        var pages = layout.pages();
        for (int i = 0; i < pages.size() && pages.get(i)[0] <= cursor; i++) page = i;
        return page;
    }

    /** Page numbers left of the editor, on the line where each page starts; the cursor's page is highlighted. */
    @Override void gutter(DrawContext ctx) {
        int top = firstLineY(), cursor = cursorPage(), max = bot.maxPages(), last = -1;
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

    /** Page count against max_pages, the cursor's page and the page rule. */
    @Override void footerLeft(DrawContext ctx, int x, int y, int limit) {
        int max = bot.maxPages(), count = layout.pages().size();
        String used = layout.more() ? count + "+" : Integer.toString(count);
        x = segment(ctx, t("book_pages", used, max).getString(), x, y, limit, count > max || layout.more() ? Theme.DANGER : Theme.TEXT);
        int page = cursorPage();
        if (page >= 0) x = segment(ctx, "  " + t("book_page", page + 1).getString(), x, y, limit, page >= max ? Theme.DANGER : Theme.MUTED);
        int chars = Math.min(bot.charsPerPage(), BookTexts.PAGE_CHARS);
        segment(ctx, "  " + t("book_rule", chars, BookTexts.PAGE_LINES).getString(), x, y, limit, Theme.FAINT);
    }

    /**
     * Page breaks drawn into the text: a faint rule where a page starts a line, a short tick where it starts inside
     * one; text past max_pages is dimmed below a red mark.
     */
    @Override void marks(DrawContext ctx, int left, int right, int x, int y) {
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
