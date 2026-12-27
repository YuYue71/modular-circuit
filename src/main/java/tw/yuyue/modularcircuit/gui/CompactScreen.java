package tw.yuyue.modularcircuit.gui;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import java.util.function.Consumer;

/** Base of the tool screens. Themed: vanilla widgets inside are drawn by the theme mixins. */
public abstract class CompactScreen extends Screen implements tw.yuyue.modularcircuit.gui.theme.Themed {
    protected final Screen parent;
    protected int left, top, span;
    /** Theme colours without alpha (2.2): GOLD is vanilla yellow, the content highlight; titles are WHITE. */
    protected static final int GOLD = 0xffff55, DIM = 0x9ca2af, WHITE = 0xe6e8ee, RED = 0xff5555;

    protected CompactScreen(Screen parent, String id) {
        super(Text.translatable("mc.feature." + id + ".name"));
        this.parent = parent;
    }

    protected static Text t(String key, Object... args) { return Text.translatable("mc.ui." + key, args); }

    protected void layout(int preferred, int h) {
        span = Math.min(width - 20, preferred);
        left = (width - span) / 2;
        top = Math.max(0, (height - h) / 2);
    }

    protected ButtonWidget button(int x, int y, int w, Text label, Runnable action) {
        return addDrawableChild(ButtonWidget.builder(label, b -> action.run())
                .dimensions(left+x, top+y, w, 17).build());
    }

    protected TextFieldWidget field(int x, int y, int w, int limit, String value, Text hint, Consumer<String> change) {
        var f = addDrawableChild(new TextFieldWidget(textRenderer, left+x+1, top+y+1, w-2, 15, hint));
        f.setMaxLength(limit);
        f.setPlaceholder(hint);
        f.setText(value);
        f.setChangedListener(change);
        return f;
    }

    protected void line(DrawContext ctx, int x, int y, int w, String text, int color) {
        if (textRenderer.getWidth(text) > w) text = textRenderer.trimToWidth(text, Math.max(0, w-10)) + "...";
        ctx.drawTextWithShadow(textRenderer, text, left+x, top+y, color);
    }

    protected int titleWidth() { return span; }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        tw.yuyue.modularcircuit.gui.theme.Theme.backdrop(ctx, width, height, delta);
        tw.yuyue.modularcircuit.gui.theme.Theme.glass(ctx, left-8, Math.max(2, top-2), span+16, height-2*Math.max(2, top-2));
        line(ctx, 0, 6, titleWidth(), title.getString(), WHITE);
    }

    @Override public void close() { client.setScreen(parent); }
}
