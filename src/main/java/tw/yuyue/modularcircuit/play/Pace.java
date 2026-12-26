package tw.yuyue.modularcircuit.play;

/**
 * Millisecond pacing for repeated actions (2.0).
 *
 * Minecraft runs client and server logic 20 times a second, so an action can only happen on a client tick.
 * An interval below one tick (50 ms) therefore runs several actions in the same tick, and the server handles
 * them together on its next tick. The schedule follows the system clock rather than counting ticks, so a lag
 * spike does not stretch it, and a burst is capped so a long freeze never fires a backlog at once.
 * Ticks follow render frames (RenderTickCounter.beginRenderTick), so they arrive a few milliseconds early or
 * late; an action due within half a tick runs on the current tick, which puts it on the nearest tick.
 *
 * Depends on: nothing. Used by the 2.0 automation features through Setting.millis values.
 * Client thread only: one instance per feature, not shared between threads.
 */
public final class Pace {
    private static final long UNSET = Long.MIN_VALUE;
    /**
     * Half a client tick in nanoseconds. Without it an action due just after a tick waited for the next one,
     * so whenever ticks came a little under 50 ms apart a 50 ms interval ran on every other tick only.
     */
    private static final long SLACK = 25_000_000L;
    /** Nanosecond clock: System.nanoTime, or a fake one in unit tests. */
    private final java.util.function.LongSupplier clock;
    /** Clock time when the next action is due, UNSET before the first use. */
    private long next = UNSET;

    public Pace() { this(System::nanoTime); }

    /** Test seam: paces against the given nanosecond clock instead of System.nanoTime. */
    Pace(java.util.function.LongSupplier clock) { this.clock = clock; }

    /**
     * Actions due right now for the given interval, at most cap, and advances the schedule by that many.
     * An interval of 0 or less allows cap actions every tick. The first call after reset() is due at once.
     * Over many ticks the count averages one action per interval, limited by cap per call.
     */
    public int due(int intervalMs, int cap) {
        if (cap <= 0) return 0;
        long now = clock.getAsLong();
        if (intervalMs <= 0) { next = now; return cap; }
        long step = intervalMs * 1_000_000L;
        long burst = step > Long.MAX_VALUE / cap ? Long.MAX_VALUE : step * cap;
        // First use, or overdue by more than a full burst (paused game, closed screen): start fresh, no backlog.
        if (next == UNSET || now - next > burst) next = now;
        int n = 0;
        while (n < cap && now - next >= -SLACK) { n++; next += step; }
        return n;
    }

    /** Whether one action is due; the usual check for intervals of a tick or longer. */
    public boolean ready(int intervalMs) { return due(intervalMs, 1) > 0; }

    /**
     * Starts waiting a full interval from now, for example after an event that should delay the next action.
     * The action then runs on the tick nearest to the end of the wait, at most half a tick early.
     */
    public void restart(int intervalMs) { next = clock.getAsLong() + Math.max(0, intervalMs) * 1_000_000L; }

    /** Forgets the schedule; the next due() or ready() fires immediately. */
    public void reset() { next = UNSET; }
}
