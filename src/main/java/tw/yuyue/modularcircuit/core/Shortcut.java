package tw.yuyue.modularcircuit.core;

import fi.dy.masa.malilib.hotkeys.*;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.client.MinecraftClient;

/** Per-binding edge state. An interrupted chord cannot fire in a later input context. */
public final class Shortcut {
    private int epoch = -1;
    private boolean armed;
    private long first = -1;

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

    public static KeybindMulti bind(FeatureManager manager, String value, String mode, BooleanSupplier allowed,
                                    Predicate<KeybindMulti> fire, Runnable release) {
        var key = KeybindMulti.fromStorageString(value, KeybindSettings.INGAME_BOTH);
        var state = new Shortcut();
        key.setCallback((action, ignored) -> {
            var client = MinecraftClient.getInstance();
            boolean press = action == KeyAction.PRESS;
            if (!press) release.run();
            if (client.currentScreen != null || !client.isWindowFocused() || !allowed.getAsBoolean()) {
                state.epoch = -1;
                return false;
            }
            boolean trigger = state.edge(manager.inputEpoch(), mode, press, net.minecraft.util.Util.getMeasuringTimeMs());
            if (!trigger) return press;
            // MaLiLib may also report release when an unrelated key changes the chord.
            if (!press && down(key)) return false;
            boolean consumed = fire.test(key);
            if (client.currentScreen != null) state.epoch = -1;
            return consumed;
        });
        return key;
    }
}
