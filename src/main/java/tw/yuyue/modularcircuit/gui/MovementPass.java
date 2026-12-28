package tw.yuyue.modularcircuit.gui;

import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.option.StickyKeyBinding;
import net.minecraft.client.util.InputUtil;

/**
 * Keeps the player moving under a screen that frees the mouse over the game (the quick panels' cursor screen, the
 * block data editor's): every tick the movement keys (forward, back, left, right, jump, sneak, sprint) take the
 * state of their physical keys, which vanilla stops reading while any screen is open. The camera stays still
 * because the mouse is the cursor. Attack and use are mouse buttons and stay with the screen.
 *
 * Risk: sneak and sprint in toggle mode are StickyKeyBinding, where setPressed(true) flips the toggle and
 * setPressed(false) does nothing; they get one press on each physical press edge instead of the held state, which
 * is what vanilla does with a key event. Keys bound to a mouse button are not passed through.
 * Depends on: Fabric's KeyBindingHelper. Used by: ClickGuiScreen. Client thread only.
 */
public final class MovementPass {
    private KeyBinding[] keys;
    private boolean[] wasDown;

    /** Screen init. Keys already down count as held, so a toggle key is not flipped by opening; a resize keeps the edge state. */
    public void start(MinecraftClient client) {
        if (keys != null) return;
        var o = client.options;
        keys = new KeyBinding[]{o.forwardKey, o.backKey, o.leftKey, o.rightKey, o.jumpKey, o.sneakKey, o.sprintKey};
        wasDown = new boolean[keys.length];
        for (int i = 0; i < keys.length; i++) wasDown[i] = physical(client, keys[i]);
        tick(client, false);
    }

    /**
     * Every screen tick. typing: a text field has the keyboard, so the letters it gets do not walk the player;
     * the plain movement keys are let go and the toggles keep their state.
     */
    public void tick(MinecraftClient client, boolean typing) {
        if (keys == null) return;
        var o = client.options;
        for (int i = 0; i < keys.length; i++) {
            boolean down = physical(client, keys[i]);
            boolean toggles = keys[i] instanceof StickyKeyBinding
                    && (keys[i] == o.sneakKey ? o.getSneakToggled().getValue() : keys[i] == o.sprintKey && o.getSprintToggled().getValue());
            if (toggles) { if (down && !wasDown[i] && !typing) keys[i].setPressed(true); }
            else keys[i].setPressed(down && !typing);
            wasDown[i] = down;
        }
    }

    private static boolean physical(MinecraftClient client, KeyBinding key) {
        var bound = KeyBindingHelper.getBoundKeyOf(key);
        return bound.getCategory() == InputUtil.Type.KEYSYM && bound.getCode() != InputUtil.UNKNOWN_KEY.getCode()
                && InputUtil.isKeyPressed(client.getWindow().getHandle(), bound.getCode());
    }
}
