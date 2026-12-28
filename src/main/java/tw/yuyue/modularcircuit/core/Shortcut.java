package tw.yuyue.modularcircuit.core;

import fi.dy.masa.malilib.hotkeys.*;
import fi.dy.masa.malilib.util.KeyCodes;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import org.lwjgl.glfw.GLFW;

/**
 * Per-binding edge state of the in-game shortcuts (menu, master, features, command macros). An interrupted chord
 * cannot fire in a later input context.
 * 2.0: bindings allow extra held keys that are game controls (movement, sneak, sprint, attack, use and the like).
 * MaLiLib re-checks a binding only when one of its own keys changes (InputEventHandler.checkKeyBindsForChanges) and
 * an exact match fails while any other key is down, so a shortcut pressed while already moving never fired, while one
 * held first kept working once movement started. Any other held key still makes it a different shortcut, as exact
 * matching did: F3 debug combinations and other mods' chords stay theirs, and a longer configured chord wins over its
 * shorter part (shadowed).
 * 2.2: a press binding whose keys start a longer configured chord (Y under Y + C) acts on its release instead, and only
 * when no other shortcut was pressed while it was held. Otherwise pressing Y + C also fired Y on the way.
 * Depends on: MaLiLib KeybindMulti and KeyCodes; GameOptions.allKeys for the game controls; FeatureManager.conflict
 * knows the configured chords.
 */
public final class Shortcut {
    /** In game only, press and release, extra keys allowed, order sensitive, not exclusive, cancels a used key. */
    private static final KeybindSettings INGAME = KeybindSettings.create(KeybindSettings.Context.INGAME, KeyAction.BOTH,
            true, true, false, true);
    /** Most extra keys tried when looking for a longer chord; 63 combinations at most. */
    private static final int EXTRA = 6;

    /** Presses seen by every shortcut, client thread only. A changed count means another shortcut was pressed. */
    private static int presses;

    private int epoch = -1;
    private boolean armed;
    private long first = -1;
    /** Set at each press: this press waits for the release (see the class note), and the count it started at. */
    private boolean deferred;
    private int pressedAt;

    boolean edge(int generation, String mode, boolean press, long now) {
        if (generation != epoch) {
            epoch = generation;
            armed = false;
            first = -1;
        }
        if (!press) {
            boolean fire = armed && mode.equals("release");
            armed = false;
            return fire;
        }
        if (armed) return false;
        armed = true;
        if (mode.equals("release")) return false;
        if (!mode.equals("double")) return true;
        if (first >= 0 && now - first <= 300) {
            first = -1;
            return true;
        }
        first = now;
        return false;
    }

    public static boolean down(KeybindMulti binding) {
        var keys = binding.getKeys();
        return !keys.isEmpty() && keys.stream().allMatch(KeybindMulti::isKeyDown);
    }

    /**
     * Whether every key of a stored binding ("LEFT_ALT", "LEFT_CONTROL,B") is held now, also over a screen, where
     * MaLiLib runs no in-game shortcut; false when unbound or a name is unknown.
     */
    public static boolean held(String value) {
        if (value == null || value.isBlank()) return false;
        for (String name : value.split(",")) {
            int code = KeyCodes.getKeyCodeFromName(name.trim());
            if (code == KeyCodes.KEY_NONE || !KeybindMulti.isKeyDown(code)) return false;
        }
        return true;
    }

    /** Keys held now besides the binding's own, mouse buttons included (MaLiLib codes, button n is -100 + n). */
    static List<Integer> held(List<Integer> own) {
        List<Integer> held = new ArrayList<>();
        for (int code = KeyCodes.MOUSE_BUTTON_1; code <= GLFW.GLFW_KEY_LAST; code++)
            if (!own.contains(code) && KeyCodes.getNameForKey(code) != null && KeybindMulti.isKeyDown(code)) held.add(code);
        return held;
    }

    /** Whether the key is bound to a game control: a key binding of the game or of a mod (GameOptions.allKeys). */
    static boolean control(MinecraftClient client, int code) {
        for (KeyBinding binding : client.options.allKeys)
            if (code < 0 ? binding.matchesMouse(code - KeyCodes.MOUSE_BUTTON_1) : binding.matchesKey(code, -1)) return true;
        return false;
    }

    /**
     * Whether a longer configured shortcut is held right now: this binding's keys plus some of the held keys. That
     * chord acts alone, as with exact matching.
     */
    static boolean shadowed(FeatureManager manager, List<Integer> own, List<Integer> held) {
        List<String> names = new ArrayList<>();
        for (int code : own) {
            String name = KeyCodes.getNameForKey(code);
            if (name == null) return false;
            names.add(name);
        }
        List<String> extra = new ArrayList<>();
        for (int code : held) if (extra.size() < EXTRA) extra.add(KeyCodes.getNameForKey(code));
        for (int mask = 1; mask < 1 << extra.size(); mask++) {
            List<String> chord = new ArrayList<>(names);
            for (int i = 0; i < extra.size(); i++) if ((mask & 1 << i) != 0) chord.add(extra.get(i));
            if (manager.conflict(null, String.join(",", chord))) return true;
        }
        return false;
    }

    public static KeybindMulti bind(FeatureManager manager, String value, String mode, BooleanSupplier allowed,
                                    Predicate<KeybindMulti> fire, Runnable release) {
        var key = KeybindMulti.fromStorageString(value, INGAME);
        var state = new Shortcut();
        key.setCallback((action, ignored) -> {
            var client = MinecraftClient.getInstance();
            boolean press = action == KeyAction.PRESS;
            if (press) presses++;
            if (!press) release.run();
            if (client.currentScreen != null || !client.isWindowFocused() || !allowed.getAsBoolean()) {
                state.epoch = -1;
                return false;
            }
            if (press) {
                var own = key.getKeys();
                var held = held(own);
                // A held key that is no game control makes this another shortcut (F3 debug keys, other mods' chords),
                // and a longer configured chord takes precedence: leave the press to them, unarmed for the release.
                if (held.stream().anyMatch(code -> !control(client, code)) || shadowed(manager, own, held)) return false;
                state.deferred = mode.equals("press") && manager.extended(value);
                state.pressedAt = presses;
            }
            String effective = state.deferred ? "release" : mode;
            boolean trigger = state.edge(manager.inputEpoch(), effective, press, net.minecraft.util.Util.getMeasuringTimeMs());
            if (!trigger) return press;
            // MaLiLib may also report release when an unrelated key changes the chord.
            if (!press && down(key)) return false;
            // A deferred key gives way to the longer chord pressed while it was held.
            if (!press && state.deferred && presses != state.pressedAt) return false;
            boolean consumed = fire.test(key);
            if (client.currentScreen != null) state.epoch = -1;
            return consumed;
        });
        return key;
    }
}
