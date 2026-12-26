package tw.yuyue.modularcircuit.play;

import java.util.function.LongSupplier;

/**
 * Warped monotonic clock behind Client Timer: now() = anchorWarp + (real - anchorReal) x factor, where real is the
 * wrapped base clock in nanoseconds. Pure logic, no Minecraft types, so it is unit tested on its own.
 *
 * Rules that keep every reader safe:
 * - Every factor change re-anchors at the current moment, so the value is continuous: it never jumps and, with a
 *   positive factor, never goes backwards. Switching back to factor 1 keeps the accumulated offset; the clock never
 *   returns to the raw base value, because a game server that waits for its next tick would stall until real time
 *   caught up.
 * - The state is one immutable Anchor behind a volatile field, so the render thread, the server thread and worker
 *   threads all read a consistent (anchor, factor) pair without locks. Only the client thread writes.
 * - Risk: a reader that took the old anchor just before a swap but read the base clock after it may be off by
 *   (old factor - new factor) x (a few nanoseconds); no caller compares clock values at that resolution.
 *
 * Depends on: nothing. Used by ClientTimer.
 */
final class TimeWarp {
    /** Immutable anchor: at base time real the warped clock read warped and ran at factor from then on. */
    private record Anchor(long real, long warped, double factor) {
        long at(long nowReal) { return warped + (long) ((nowReal - real) * factor); }
    }

    private final LongSupplier base;
    private volatile Anchor anchor;

    TimeWarp(LongSupplier base) {
        this.base = base;
        long now = base.getAsLong();
        anchor = new Anchor(now, now, 1);
    }

    /** Warped nanoseconds; any thread. */
    long now() {
        var a = anchor;
        return a.at(base.getAsLong());
    }

    /** Current factor; any thread. */
    double factor() { return anchor.factor; }

    /** Runs the clock at the given factor from now on, keeping the value reached so far; client thread only. */
    void factor(double factor) {
        var a = anchor;
        if (factor == a.factor) return;
        long real = base.getAsLong();
        anchor = new Anchor(real, a.at(real), factor);
    }

    /**
     * Factor the clock should run at. Zero when not playing or the feature is off (the caller passes 1), the
     * requested factor otherwise; on a remote server a block being broken caps it, since a vanilla server finishes a
     * break when progress x (ticks + 1) reaches 0.7, so the client may not run faster than 1/0.7 of real time then.
     */
    static double target(boolean active, double requested, boolean remote, boolean breaking, double miningCap) {
        if (!active) return 1;
        return remote && breaking ? Math.min(requested, miningCap) : requested;
    }
}
