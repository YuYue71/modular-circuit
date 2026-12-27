package tw.yuyue.modularcircuit.gui;

import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.option.StickyKeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;

/**
 * The quick panels with a free mouse (2.2 ClickGUI): open while the cursor key is held (ModularCircuit's tool screen
 * handling closes it on release, or on the next press in toggle mode). It draws nothing but the panel, never
 * pauses a singleplayer game, and keeps the player moving: every tick the movement keys (forward, back, left, right,
 * jump, sneak, sprint) take the state of their physical keys, which vanilla stops reading while any screen is open.
 * The camera stays still because the mouse is the cursor. Attack and use are mouse buttons and stay with the panel.
 *
 * Risk: sneak and sprint in toggle mode are StickyKeyBinding, where setPressed(true) flips the toggle and
 * setPressed(false) does nothing; they get one press on each physical press edge instead of the held state, which
 * is what vanilla does with a key event. Keys bound to a mouse button are not passed through.
 * Depends on: ClickGuiPanels, Fabric's KeyBindingHelper. Used by: ClickGui.Cursor.
 */
final class ClickGuiScreen extends Screen {
    private final ClickGuiPanels panel;
    private KeyBinding[] keys;
    private boolean[] wasDown;

    ClickGuiScreen(ClickGuiPanels panel) {
        super(Text.translatable("mc.feature.quick_panel.name"));
        this.panel = panel;
    }

    @Override protected void init() {
        panel.closeScreen = this::close;
        if (keys != null) return; // a resize keeps the edge state
        var o = client.options;
        keys = new KeyBinding[]{o.forwardKey, o.backKey, o.leftKey, o.rightKey, o.jumpKey, o.sneakKey, o.sprintKey};
        wasDown = new boolean[keys.length];
        // Keys already down when the panel opened count as held, so a toggle key is not flipped by opening.
        for (int i = 0; i < keys.length; i++) wasDown[i] = physical(keys[i]);
        passMovement();
    }

    @Override public boolean shouldPause() { return false; }

    /** No darkening and no blur: the game stays visible and playable behind the panel. */
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {}

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        panel.layout(width, height);
        panel.render(ctx, mx, my, true);
    }

    @Override public void tick() {
        passMovement();
        // Alt-Tab mid-drag: the release never arrives, so the gesture (and a held slider) ends here.
        if (!client.isWindowFocused()) panel.cancel();
    }

    /** Copies the physical state of the movement keys into their bindings (see the class note for toggles). */
    private void passMovement() {
        var o = client.options;
        for (int i = 0; i < keys.length; i++) {
            boolean down = physical(keys[i]);
            boolean toggles = keys[i] instanceof StickyKeyBinding
                    && (keys[i] == o.sneakKey ? o.getSneakToggled().getValue() : keys[i] == o.sprintKey && o.getSprintToggled().getValue());
            if (toggles) { if (down && !wasDown[i]) keys[i].setPressed(true); }
            else keys[i].setPressed(down);
            wasDown[i] = down;
        }
    }

    private boolean physical(KeyBinding key) {
        var bound = KeyBindingHelper.getBoundKeyOf(key);
        return bound.getCategory() == InputUtil.Type.KEYSYM && bound.getCode() != InputUtil.UNKNOWN_KEY.getCode()
                && InputUtil.isKeyPressed(client.getWindow().getHandle(), bound.getCode());
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        return panel.press(mx, my, button) || super.mouseClicked(mx, my, button);
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        panel.drag(mx, my, button, width, height);
        return true;
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        panel.release(mx, my, button);
        return true;
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        return panel.scroll(mx, my, vertical, hasShiftDown());
    }

    @Override public void removed() {
        panel.closed();
        panel.closeScreen = () -> {};
    }

    @Override public void close() {
        if (client != null && client.currentScreen == this) client.setScreen(null);
    }
}
