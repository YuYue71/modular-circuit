package tw.yuyue.origo.gui;

import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.jetbrains.annotations.Nullable;

/**
 * Cursor mode: the quick panels and the other features' cursor layers (the block data editor's panel) with a free
 * mouse, open while the one cursor key is held (Origo's tool screen handling closes it on release, or on
 * the next press in toggle mode; a field with the keyboard keeps it open, see TypingScreen). It draws nothing but
 * the panels, never pauses a singleplayer game, and keeps the player moving through MovementPass (the camera stays
 * still because the mouse is the cursor; attack and use are mouse buttons and stay with the panels), except while a
 * field has the keyboard, so the letters typed do not walk.
 * Layers are drawn first and the quick panels on top; the pointer goes to the topmost that takes it. With nothing
 * pinned the quick panels stay away while a layer is shown, so the empty panel's pin hint is not in the way.
 * Depends on: ClickGuiPanels, CursorLayer, MovementPass. Used by: ClickGui.Cursor.
 */
final class ClickGuiScreen extends Screen implements TypingScreen {
    private final ClickGuiPanels panel;
    private final List<CursorLayer> layers;
    private final MovementPass movement = new MovementPass();
    /** Where the last press went, so its drag and release follow it: a layer, or null for the quick panels. */
    private @Nullable CursorLayer pressed;
    private int capturedButton = -1;
    private double lastX, lastY;

    ClickGuiScreen(ClickGuiPanels panel, List<CursorLayer> layers) {
        super(Text.translatable("mc.feature.quick_panel_cursor.name"));
        this.panel = panel;
        this.layers = layers;
    }

    @Override protected void init() {
        cancelPointer();
        panel.closeScreen = this::close;
        movement.start(client);
        for (var l : layers) l.opened();
    }

    @Override public boolean typing() {
        for (var l : layers) if (l.shown() && l.typing()) return true;
        return false;
    }

    /** Whether the quick panels take part: when something is pinned, or when no layer is shown either. */
    private boolean quick() {
        if (panel.anyUsed()) return true;
        for (var l : layers) if (l.shown()) return false;
        return true;
    }

    @Override public boolean shouldPause() { return false; }

    /** No darkening and no blur: the game stays visible and playable behind the panels. */
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {}

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        for (var l : layers) {
            if (!l.shown()) continue;
            l.layout(width, height);
            l.render(ctx, mx, my);
        }
        if (!quick()) return;
        panel.layout(width, height);
        panel.render(ctx, mx, my, true);
    }

    @Override public void tick() {
        movement.tick(client, typing());
        // Alt-Tab mid-drag: the release never arrives, so the gesture (and a held slider) ends here.
        if (!client.isWindowFocused() || (pressed != null && !pressed.shown())) cancelPointer();
        else panel.tickDrag();
    }

    /** Cancel panel actions without clicking. A text layer still needs its matching release to end selection. */
    private void cancelPointer() {
        var layer = pressed;
        int button = capturedButton;
        pressed = null;
        capturedButton = -1;
        panel.cancel();
        if (layer != null) layer.release(lastX, lastY, button);
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        // A second button must not steal a drag or blur the active layer's text field.
        if (capturedButton >= 0) return true;
        lastX = mx;
        lastY = my;
        if (quick() && panel.press(mx, my, button)) {
            capturedButton = button;
            for (var l : layers) if (l.shown()) l.pressedElsewhere();
            return true;
        }
        CursorLayer took = null;
        for (int i = layers.size() - 1; i >= 0; i--) {
            var l = layers.get(i);
            if (l.shown() && l.press(mx, my, button)) { took = l; break; }
        }
        if (took == null) return super.mouseClicked(mx, my, button);
        for (var l : layers) if (l != took && l.shown()) l.pressedElsewhere();
        capturedButton = button;
        pressed = took;
        return true;
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button != capturedButton) return true;
        lastX = mx;
        lastY = my;
        if (pressed != null) pressed.drag(mx, my, button);
        else panel.drag(mx, my, button, width, height);
        return true;
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if (button != capturedButton) return true;
        // Release ownership first: a panel action can synchronously remove this screen.
        var layer = pressed;
        pressed = null;
        capturedButton = -1;
        if (layer != null) layer.release(mx, my, button);
        else panel.release(mx, my, button);
        return true;
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (quick() && panel.scroll(mx, my, vertical, hasShiftDown())) return true;
        for (int i = layers.size() - 1; i >= 0; i--) {
            var l = layers.get(i);
            if (l.shown() && l.scroll(mx, my, vertical, hasShiftDown())) return true;
        }
        return false;
    }

    /** Keys go to a layer's field first; Escape, unless a field takes it, closes the screen as usual. */
    @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        for (var l : layers) if (l.shown() && l.keyPressed(keyCode, scanCode, modifiers)) return true;
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override public boolean charTyped(char chr, int modifiers) {
        for (var l : layers) if (l.shown() && l.charTyped(chr, modifiers)) return true;
        return super.charTyped(chr, modifiers);
    }

    @Override public void removed() {
        cancelPointer();
        panel.closed();
        panel.closeScreen = () -> {};
        for (var l : layers) l.closed();
    }

    @Override public void close() {
        if (client != null && client.currentScreen == this) client.setScreen(null);
    }
}
