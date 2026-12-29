package tw.yuyue.origoblack.play;

import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;
import tw.yuyue.origo.api.*;
import static tw.yuyue.origo.api.Setting.*;
import tw.yuyue.origo.play.LocalServer;

/**
 * Client Timer (2.0): a speedhack in the style of Cheat Engine. It scales the game's own time source, so everything
 * that measures time with Util.getMeasuringTimeNano runs faster or slower together.
 *
 * Mechanism (1.20.4): Util.getMeasuringTimeNano and getMeasuringTimeMs read the public static field
 * Util.nanoTimeSupplier, and so does Util.TICKER. MinecraftClient.render passes Util.getMeasuringTimeMs() to
 * RenderTickCounter.beginRenderTick, which turns the milliseconds since the last frame into client ticks (at most 10
 * per frame), and the MinecraftServer tick loop (tickStartTimeNanos, its waiting and its "can't keep up" check)
 * reads Util.getMeasuringTimeNano. The supplier is replaced once, by a TimeWarp over the previous supplier, and kept
 * for the whole session; while the factor is 1 it returns exactly what the base clock does apart from a constant
 * offset. Because the render tick counter reads the scaled clock, mods that replace its tick computation from the
 * time argument (g4mespeed's GSRenderTickCounterMixin injects at the head of beginRenderTick) are scaled as well, and
 * no getTargetMillisPerTick hook is needed or used (scaling both would square the factor).
 *
 * Singleplayer or a LAN world this client hosts: the integrated server shares Util, so the whole world speeds up
 * with the client (mobs, crops, redstone, the day cycle). Keep-alive stays consistent because both ends scale alike.
 * A remote server: only the client speeds up. The client sends one move packet per client tick, so movement and
 * every other client-side action get faster; the server keeps its own time.
 * - Player movement is client authoritative. ServerPlayNetworkHandler.onPlayerMove refuses a position whose squared
 *   distance from the last server tick exceeds 100 per packet gathered since (more than 5 packets count as 1). Up to
 *   factor 5 everything vanilla passes, falling included (3.92 blocks per tick); above it the limit is 10 blocks per
 *   server tick, which sprinting passes up to about 35 but a long fall does not above about 2.5.
 * - Block breaking ends on server time: STOP_DESTROY_BLOCK needs delta x (server ticks + 1) of at least 0.7, so
 *   breaking can be at most 1/0.7 (about 1.43) times faster than vanilla. A faster client finishes early and the
 *   server puts the block back, so on a remote server the factor is held at MINING_CAP while a block is broken. In
 *   singleplayer the server is scaled too, so mining needs no cap.
 * - Eating, drawing a bow, attack cooldown damage, effects and every other server timer keep real time; client
 *   predictions may run ahead and get corrected.
 * Nothing is scaled without a world: leaving the world stops the feature and the factor returns to 1. The accumulated
 * offset stays (see TimeWarp), so nothing waits for real time to catch up.
 * Side effects of the global warp: everything timed with Util speeds up, which includes GUI double-click windows,
 * toasts, the world load progress and Sodium or Iris timers that use it; Pace based features read System.nanoTime and
 * stay in real time. At most 10 ticks run per frame, so the real factor is capped at half the frame rate in ticks per
 * second (at 20 frames per second no factor above 10 has more effect). A LAN world's guests see the host's world
 * speed up and may lag or be pulled back.
 *
 * Depends on: Setting, TimeWarp, LocalServer.available. Client thread writes; the clock is read from any thread.
 */
public final class ClientTimer {
    private ClientTimer() {}

    /** Highest factor while breaking a block on a remote server: just under the 1/0.7 it accepts, with room for jitter. */
    static final double MINING_CAP = 1.4;

    /** Installed at the first request for a factor other than 1, then kept: see TimeWarp. */
    private static TimeWarp warp;

    public static void register(FeatureRegistrar r) { r.register(new Timer()); }

    /** Runs the game clock at the factor; installs the warped supplier on first use. */
    private static void apply(double factor) {
        if (warp == null) {
            if (factor == 1) return;
            // Wraps whatever supplier is current, so another mod's replacement keeps working underneath.
            var previous = Util.nanoTimeSupplier;
            warp = new TimeWarp(previous);
            var w = warp;
            Util.nanoTimeSupplier = w::now;
        }
        warp.factor(factor);
    }

    static final class Timer implements ToggleFeature {
        /** Below 0.1 a tick lasts 500 ms; above 20 the 10 ticks per frame cap rules on any normal frame rate. */
        final Setting<Double> factor = decimal("factor", 2.0, 0.1, 20);
        public String id() { return "client_timer"; }
        public String category() { return "other"; }
        public String subcategory() { return "system"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(factor); }
        /** Re-evaluated every client tick: setting changes and the mining cap take effect within a tick. */
        public void tick() {
            var client = MinecraftClient.getInstance();
            boolean active = client.world != null && client.player != null;
            var im = client.interactionManager;
            boolean breaking = im != null && im.isBreakingBlock();
            apply(TimeWarp.target(active, factor.get(), !LocalServer.available(), breaking, MINING_CAP));
        }
        public void onDisable() { apply(1); }
    }
}
