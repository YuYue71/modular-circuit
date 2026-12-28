package tw.yuyue.modularcircuit.gui;

import net.minecraft.client.gui.DrawContext;

/**
 * A panel of another feature that takes the mouse under the one cursor key (Cursor mode, quick_panel_cursor), such
 * as the block data editor's. A feature adds its layer once when it registers (ClickGui.addLayer); ClickGuiScreen
 * asks shown() every frame, so a layer comes and goes with its feature while the screen stays open. Layers are drawn
 * below the quick panels, which the player can drag out of the way, and get the pointer only where no quick panel
 * took it.
 * Depends on: nothing. Used by: ClickGuiScreen. Render thread only.
 */
public interface CursorLayer {
    /** Whether the layer takes part now, for example while its feature is on. */
    boolean shown();

    void layout(int width, int height);

    /** Draws the layer with hover marks and its tooltip. */
    void render(DrawContext ctx, int mx, int my);

    /** A press; true when the layer took it (its drag and release then go to it as well). */
    boolean press(double mx, double my, int button);

    /** A press another panel took: whatever of this layer had the keyboard lets it go. */
    default void pressedElsewhere() {}

    default void drag(double mx, double my, int button) {}

    default void release(double mx, double my, int button) {}

    default boolean scroll(double mx, double my, double amount, boolean shift) { return false; }

    default boolean keyPressed(int keyCode, int scanCode, int modifiers) { return false; }

    default boolean charTyped(char chr, int modifiers) { return false; }

    /** Whether a field of the layer has the keyboard: the screen then stays open, see TypingScreen. */
    default boolean typing() { return false; }

    /** The cursor screen opened. */
    default void opened() {}

    /** The cursor screen closed: nothing of the layer keeps the keyboard. */
    default void closed() {}
}
