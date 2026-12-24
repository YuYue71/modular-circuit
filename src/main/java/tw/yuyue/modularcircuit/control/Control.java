package tw.yuyue.modularcircuit.control;

import java.util.*;
import net.minecraft.client.MinecraftClient;

/**
 * One owner per input. Automation claims what it writes and releases it on stop.
 * Manual input marks a takeover window that automation must respect and never resumes from.
 */
public final class Control {
    public enum Input { MOVEMENT, ROTATION, SLOT, OFFHAND, USE, ATTACK }
    private static final EnumMap<Input, String> OWNERS = new EnumMap<>(Input.class);
    private static long now, manualMove = Long.MIN_VALUE / 2, manualLook = Long.MIN_VALUE / 2;

    private Control() {}

    /** All or nothing. The same owner may claim again. */
    public static synchronized boolean claim(String owner, Input... inputs) {
        for (Input input : inputs) {
            String current = OWNERS.get(input);
            if (current != null && !current.equals(owner)) return false;
        }
        for (Input input : inputs) OWNERS.put(input, owner);
        return true;
    }

    public static synchronized void release(String owner) { OWNERS.values().removeIf(owner::equals); }
    public static synchronized String owner(Input input) { return OWNERS.getOrDefault(input, ""); }
    public static synchronized boolean free(Input input, String owner) {
        String current = OWNERS.get(input);
        return current == null || current.equals(owner);
    }
    public static synchronized void clear() { OWNERS.clear(); }

    /** Called by the look mixin for mouse movement made by the player. */
    public static void lookedManually() { manualLook = now; }
    public static boolean manualMove(int ticks) { return now - manualMove <= ticks; }
    public static boolean manualLook(int ticks) { return now - manualLook <= ticks; }

    public static void tick(MinecraftClient client) {
        now++;
        var o = client.options;
        if (client.currentScreen == null && (o.forwardKey.isPressed() || o.backKey.isPressed() || o.leftKey.isPressed()
                || o.rightKey.isPressed() || o.jumpKey.isPressed() || o.sneakKey.isPressed()))
            manualMove = now;
    }
}
