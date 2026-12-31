package tw.yuyue.origo.flight;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;

/**
 * The hyperspace jump of the Elytra experience (user request 2026-12-31: a jump to hyperspace as in space films, with
 * both the look and the sound hitting harder than the sonic boom, in place of the space collapse): the local player's
 * sequence, kept here as plain numbers that the screen pass (FlightGl, through FlightFx), the view (FlightView), the
 * sounds (FlightSound) and the HUD banner (FlightHud) read.
 *
 * Stages, after the user's breakdown of 2026-12-31:
 * 1. Charge: from CHARGE_FROM of the jump speed (jump_mach, Mach 8000 by default) up to it, on the log of the speed,
 *    and never faster than CHARGE_MIN_S for the whole of it, so the wind-up is seen however fast the speed climbs
 *    (user request 2026-12-31: the rings came only in the last second or two). Rings of light form ahead, widen and are
 *    flown through (FlightFx draws them in the world), see-through white balls of air shrink onto the player (not in first
 *    person), both more
 *    often the faster the flight (user requests 2026-12-31), the view closes in slowly, stars twinkle in, and a hum climbs
 *    (FlightSound's charge loop).
 * 2. Jump, on reaching the jump speed with the charge full (t, real seconds since then): the view rushes in close
 *    (user request 2026-12-31: a strong zoom in before the jump and a fast pull out into it, for tension), each star
 *    stretches into a line outward, starting at its own depth's delay so the lines do not grow in step, the rings and
 *    the air come at their fastest, the rings on every other of the sound's pulses from RINGS_FROM, and at BANG_S,
 *    the lines at their longest, a blue-white flash overexposes the frame while the view snaps out wide and rebounds,
 *    with the jump's sound and a low boom.
 * 3. Hyperspace: from BANG_S a tunnel streams past along the flight axis toward a glowing core, the world faint behind
 *    it, for as long as the speed stays at EXIT_FRAC of the jump speed or more; past Mach 8000 the cruise crosses the
 *    world in seconds, so it lasts until the world border or slowing down.
 * 4. Exit: below that, or when the flight ends, a white flash back to the world, then the lines shrink back into stars
 *    that fade (EXIT_S). Speed dropping before the flash cancels the jump quietly instead, sound and all. Slowing
 *    down afterwards does not charge; only speed gained again does.
 * The next jump needs the exit to have run out and the jump speed reached again.
 * The stages run on real time (System.currentTimeMillis), so the frame rate does not change their length; the charge
 * follows FlightState's smoothed speed, a step per tick, drawn between ticks. jump.ogg is cut to this timeline: change
 * BANG_S with it.
 * Read only: nothing here changes the player or its speed.
 * Depends on: FlightConfig, FlightState, FlightSound. Client thread only.
 */
final class HyperJump {
    private HyperJump() {}

    /** Share of the jump speed where the charge starts, and where hyperspace ends. */
    private static final double CHARGE_FROM = 0.4, EXIT_FRAC = 0.85;
    /** Shortest time a whole charge takes, in seconds, and how long a lost one takes to go. */
    private static final float CHARGE_MIN_S = 4.5f, CHARGE_LOSS_S = 1.5f;
    /** Seconds from the jump to the flash, and to where the rings fall on the pulses in jump.ogg, 0.1 s apart. */
    static final float BANG_S = 0.8f, RINGS_FROM = 0.3f;
    /** Rings a second, and breaths of the drawn in air a second, as the charge starts and as it is full. */
    private static final float RING_SLOW = 0.8f, RING_FAST = 4.6f, AIR_SLOW = 1.0f, AIR_FAST = 7.0f, AIR_JUMP = 9.0f;
    /** The view's vertical FOV in degrees at its closest, right before the flash, and how far the charge alone goes. */
    private static final double CLOSE_FOV = 30.0;
    private static final float CHARGE_ZOOM = 0.28f;
    /** Seconds the exit takes, from its flash until the last star is gone. */
    private static final float EXIT_S = 1.0f;
    /** Seconds after which the tunnel's flow clock wraps, so the shader's noise keeps its precision. */
    private static final float TAU_WRAP = 120.0f;

    /** Real time of the jump, -1 while there is none (charging, idle or exiting). */
    private static long jumpMs = -1L;
    /** Real time of the exit, -1 while there is none. */
    private static long exitMs = -1L;
    /** Whether this jump's flash sound has played. */
    private static boolean banged;
    /** The charge, 0 to 1, this tick and the last, and when this tick's was set. */
    private static float charge, lastCharge;
    private static long chargeMs;
    /** After an exit: the lowest Mach number since, which the speed must pass again to charge; -1 while free to. */
    private static double spentMach = -1.0;
    /** A cancelled jump's zoom, let go over DROP_S from then. */
    private static final float DROP_S = 0.45f;
    private static float dropZoom;
    private static long dropMs = -1L;
    /** Clocks of the rings and of the air, in rings and breaths, moved per frame; the ring clock at the jump. */
    private static float ringClock, airClock, ringAtJump, ringLevel;
    private static long clockNs = -1L;

    /** Whether the jump is on: hyper_jump, and jump_strength above 0 (its 0 turns the look and the sound off). */
    private static boolean on() {
        FlightConfig cfg = FlightConfig.get();
        return cfg.hyperJump && cfg.jumpStrength > 0.001;
    }

    /** Forgets the sequence: the feature's onDisable, a world change, or the setting turned off. */
    static void reset() {
        jumpMs = exitMs = -1L;
        banged = false;
        charge = lastCharge = 0.0f;
        spentMach = -1.0;
        dropMs = clockNs = -1L;
        ringClock = airClock = ringLevel = 0.0f;
    }

    /** The charge between ticks, so what it drives moves every frame. */
    private static float shownCharge() {
        float part = MathHelper.clamp((System.currentTimeMillis() - chargeMs) / 50.0f, 0.0f, 1.0f);
        return MathHelper.lerp(part, lastCharge, charge);
    }

    /** Per client tick, after FlightState has the speed and before FlightSound reads the levels. */
    static void tick(MinecraftClient client) {
        FlightConfig cfg = FlightConfig.get();
        ClientPlayerEntity player = client.player;
        if (!on() || player == null || client.world == null) {
            if (jumpMs >= 0L) FlightSound.stopJump(client);
            reset();
            return;
        }
        FlightState.PlayerFlightState state = FlightState.getState(player.getUuid());
        boolean flying = state != null && state.active;
        double jumpAt = Math.max(1.0, cfg.jumpMach);
        double mach = flying ? state.smoothedSpeedBps / Math.max(10.0, cfg.machSpeedBlocksPerSec) : 0.0;
        long now = System.currentTimeMillis();

        if (spentMach >= 0.0) {
            spentMach = Math.min(spentMach, mach);
            if (mach > spentMach * 1.05 + 1.0) spentMach = -1.0;
        }
        // Written so a NaN speed charges nothing. On the log, as fireworks raise the speed by a share of itself.
        float target = spentMach < 0.0 && mach > jumpAt * CHARGE_FROM
                ? (float) Math.min(1.0, Math.log(mach / (jumpAt * CHARGE_FROM)) / -Math.log(CHARGE_FROM)) : 0.0f;
        lastCharge = charge;
        chargeMs = now;
        charge += MathHelper.clamp(target - charge, -0.05f / CHARGE_LOSS_S, 0.05f / CHARGE_MIN_S);

        if (exitMs >= 0L && now - exitMs > (long) (EXIT_S * 1000.0f)) exitMs = -1L;
        if (jumpMs < 0L) {
            if (flying && mach >= jumpAt && charge >= 0.999f && exitMs < 0L) {
                jumpMs = now;
                ringAtJump = ringClock;
                banged = false;
                FlightSound.playJump(client);
            }
            return;
        }
        float t = (now - jumpMs) / 1000.0f;
        if (!banged && t >= BANG_S) {
            banged = true;
            FlightSound.playJumpBang(client);
        }
        if (!flying || mach < jumpAt * EXIT_FRAC) {
            float zoom = zoomLevel();
            jumpMs = -1L;
            if (t >= BANG_S) {
                exitMs = now;
                charge = lastCharge = 0.0f;
                spentMach = mach;
                FlightSound.playJumpExit(client);
            } else {
                // Not in hyperspace yet: the jump just stops, and its sound, which holds the flash, with it.
                dropZoom = zoom;
                dropMs = now;
                FlightSound.stopJump(client);
            }
        }
    }

    /** Real seconds since the jump, -1 while there is none. */
    private static float sinceJump() {
        return jumpMs < 0L ? -1.0f : (System.currentTimeMillis() - jumpMs) / 1000.0f;
    }

    /** Real seconds since the exit began, -1 while there is none or it has run out. */
    private static float sinceExit() {
        if (exitMs < 0L) return -1.0f;
        float e = (System.currentTimeMillis() - exitMs) / 1000.0f;
        return e < EXIT_S ? e : -1.0f;
    }

    /** Whether anything of the jump shows now, so the screen pass runs. */
    static boolean visible() {
        return on() && (charge > 0.0f || jumpMs >= 0L || sinceExit() >= 0.0f);
    }

    /**
     * The screen pass's numbers into out (14 floats): drain, flash, tunnel and star field (FlightGl's JumpA); the
     * lines' stretch (0 points to 1 full), 0, seconds since the flash for the tunnel's flow (-1 none)
     * and the strength setting (JumpB); the shake in screen heights and a twinkle clock in seconds (JumpC, whose other
     * two, 0 here, FlightFx.jumpCenter fills in: the side looked from and the flip's dip); the closing
     * air's presence and clock (JumpD). Once a frame, before the rings are drawn: it moves the clocks on.
     */
    static void uniforms(float[] out) {
        FlightConfig cfg = FlightConfig.get();
        float t = sinceJump();
        float e = sinceExit();
        long nowNs = System.nanoTime();
        float dt = clockNs < 0L ? 0.0f : Math.min(0.1f, (nowNs - clockNs) / 1e9f);
        clockNs = nowNs;
        // Charging: rings and air at a pace that follows the speed, faint twinkling stars, a hint of the drain and a
        // light shake.
        float charge = shownCharge();
        float pull = 0.10f * charge * charge;
        float flash = 0.0f, tunnel = 0.0f;
        float stars = 0.6f * charge * charge;
        float stretch = 0.0f, tau = -1.0f;
        float rings = smooth(0.0f, 0.12f, charge) * (0.45f + 0.40f * charge);
        float air = smooth(0.0f, 0.12f, charge) * (0.60f + 0.40f * charge);
        // Wrapped far out, where a jump in the pattern once in minutes goes unseen, to keep the shader's precision.
        ringClock = (ringClock + dt * RING_SLOW * (float) Math.pow(RING_FAST / RING_SLOW, charge)) % 1000.0f;
        airClock = (airClock + dt * (t >= 0.0f ? AIR_JUMP : AIR_SLOW * (float) Math.pow(AIR_FAST / AIR_SLOW, charge))) % 1000.0f;
        float shake = 0.0012f * charge * charge;
        if (t >= 0.0f) {
            stars = 1.0f;
            if (t < BANG_S) {
                float p = t / BANG_S;
                pull = Math.max(pull, ease(p));
                stretch = p;
                shake = 0.0012f + 0.0040f * p * p;
                rings = 0.85f + 0.15f * ease(p);
                air = 1.0f;
            } else {
                float since = t - BANG_S;
                pull = (float) Math.exp(-since / 0.07f);
                stretch = 1.0f;
                flash = (float) Math.exp(-since / 0.22f);
                tunnel = smooth(0.0f, 0.15f, since);
                tau = since % TAU_WRAP;
                shake = 0.010f * (float) Math.exp(-since / 0.12f) + 0.0007f;
            }
            // Onto whole rings by RINGS_FROM, then one on every other of the sound's pulses.
            double whole = Math.ceil(ringAtJump + 1.0);
            ringClock = (float) (t < RINGS_FROM ? MathHelper.lerp(t / RINGS_FROM, ringAtJump, whole) : whole + (t - RINGS_FROM) * 5.0);
            if (t >= BANG_S) {
                rings = 1.0f - smooth(0.0f, 0.35f, t - BANG_S);
                air = 0.0f;
            }
        }
        if (e >= 0.0f) {
            // Out: the flash within 25 ms, the tunnel gone under it, the lines shrinking back, then the stars fading.
            flash = Math.max(flash, (float) Math.exp(-e / 0.16f) * smooth(0.0f, 0.025f, e));
            tunnel = 1.0f - smooth(0.0f, 0.06f, e);
            stars = 1.0f - smooth(0.4f, EXIT_S, e);
            stretch = 1.0f - smooth(0.08f, 0.6f, e);
            shake = 0.004f * (float) Math.exp(-e / 0.15f);
            pull = rings = air = 0.0f;
        }
        out[0] = pull;
        out[1] = flash;
        out[2] = tunnel;
        out[3] = stars;
        out[4] = stretch;
        out[5] = 0.0f;
        out[6] = tau;
        out[7] = (float) MathHelper.clamp(cfg.jumpStrength, 0.0, 2.0);
        out[8] = shake;
        out[9] = (System.currentTimeMillis() % 1_000_000L) / 1000.0f;
        out[10] = 0.0f;
        out[11] = 0.0f;
        out[12] = Math.min(1.0f, air);
        out[13] = airClock;
        ringLevel = rings * Math.min(1.0f, out[7]);
    }

    /** The rings' presence, 0 to 1, and their clock, a new ring each whole step, as of this frame's uniforms. */
    static float ringLevel() { return visible() ? ringLevel : 0.0f; }
    static float ringClock() { return ringClock; }

    /**
     * How far the view has closed in, 0 none to 1 at CLOSE_FOV: slowly with the charge, rushing in up to the flash, and
     * out again within a tenth of a second.
     */
    private static float zoomLevel() {
        float t = sinceJump();
        if (t >= 0.0f) {
            if (t >= BANG_S) return 1.0f - smooth(0.0f, 0.11f, t - BANG_S);
            float p = t / BANG_S;
            // Gathering speed, and a breath held at the closest.
            float in = Math.min(1.0f, p / 0.92f);
            return CHARGE_ZOOM + (1.0f - CHARGE_ZOOM) * in * in * (0.4f + 0.6f * in);
        }
        if (sinceExit() >= 0.0f) return 0.0f;
        float c = shownCharge(), zoom = CHARGE_ZOOM * c * c;
        if (dropMs >= 0L) zoom = Math.max(zoom, dropZoom * (1.0f - smooth(0.0f, DROP_S, (System.currentTimeMillis() - dropMs) / 1000.0f)));
        return zoom;
    }

    /**
     * The view's FOV in degrees closed in by the jump. Toward one narrow FOV rather than by a factor: at these speeds
     * the view is very wide, and a fixed factor would only bring it back to normal. In steps of the picture's size, so
     * the zoom looks even.
     */
    static double close(double fov) {
        if (!on()) return fov;
        double z = zoomLevel() * Math.min(1.0, FlightConfig.get().jumpStrength);
        if (!(z > 0.001) || fov <= CLOSE_FOV) return fov;
        double wide = Math.tan(Math.toRadians(fov) * 0.5), near = Math.tan(Math.toRadians(CLOSE_FOV) * 0.5);
        return Math.toDegrees(2.0 * Math.atan(wide * Math.pow(near / wide, z)));
    }

    /**
     * FOV degrees on top of the speed's, outside its smoothing so the punch snaps: at the flash wide at once and
     * rebounding to a held width in hyperspace, back with a small dip on exit. Before it the view closes in (close).
     */
    static float fov() {
        FlightConfig cfg = FlightConfig.get();
        if (!on()) return 0.0f;
        float t = sinceJump();
        float e = sinceExit();
        float f = 0.0f;
        if (t >= BANG_S) {
            float since = t - BANG_S;
            f = smooth(0.0f, 0.035f, since) * (14.0f + 30.0f * (float) Math.exp(-since / 0.28f));
        } else if (e >= 0.0f) {
            f = 14.0f * (1.0f - smooth(0.0f, 0.35f, e)) - 5.0f * (float) Math.sin(Math.PI * Math.min(1.0f, e / 0.5f));
        }
        return f * (float) Math.min(1.5, MathHelper.clamp(cfg.jumpStrength, 0.0, 2.0));
    }

    /** How much the jump has the screen, 0 to 1: the fisheye and the radial blur give way by it (FlightView). */
    static float hold() {
        if (!on()) return 0.0f;
        float t = sinceJump();
        float e = sinceExit();
        float h = charge;
        if (t >= 0.0f) h = 1.0f;
        if (e >= 0.0f) h = Math.max(h, 1.0f - smooth(0.4f, EXIT_S, e));
        return h;
    }

    /** The charge loop's volume: climbing with the charge, held through the drain, cut just before the flash. */
    static float chargeVolume() {
        if (!on()) return 0.0f;
        float t = sinceJump();
        if (t >= 0.0f) return t < BANG_S - 0.06f ? 0.9f : 0.0f;
        return 0.75f * charge;
    }

    /** The charge loop's pitch: rising with the charge, and on to the game's top pitch through the drain. */
    static float chargePitch() {
        float t = sinceJump();
        if (t >= 0.0f) return 1.5f + 0.5f * Math.min(1.0f, t / BANG_S);
        return 0.6f + 0.9f * charge;
    }

    /** The hyperspace loop's volume: with the tunnel. */
    static float hyperVolume() {
        if (!on()) return 0.0f;
        float t = sinceJump();
        if (t >= BANG_S) return 0.8f * smooth(0.0f, 0.4f, t - BANG_S);
        float e = sinceExit();
        return e >= 0.0f ? 0.8f * (1.0f - smooth(0.0f, 0.3f, e)) : 0.0f;
    }

    /** The other flight layers' share of their volume: lower while charging, low through the jump, back on exit. */
    static float duck() {
        if (!on()) return 1.0f;
        float t = sinceJump();
        if (t >= 0.0f) return t < BANG_S ? 0.35f : 0.2f;
        float e = sinceExit();
        if (e >= 0.0f) return 0.2f + 0.8f * smooth(0.1f, EXIT_S, e);
        return 1.0f - 0.35f * charge;
    }

    /** How far the jump is charged, 0 to 1, for the HUD's ring: full through the drain, 0 once in hyperspace or out. */
    static float charge() {
        if (!on() || exitMs >= 0L) return 0.0f;
        float t = sinceJump();
        return t < 0.0f ? charge : t < BANG_S ? 1.0f : 0.0f;
    }

    /** Real seconds since this jump's flash, for the HUD, -1 before it or without a jump. */
    static float sinceFlash() {
        float t = sinceJump();
        return t >= BANG_S ? t - BANG_S : -1.0f;
    }

    /** Eased in and out, 0 to 1. */
    private static float ease(float x) {
        float c = MathHelper.clamp(x, 0.0f, 1.0f);
        return c * c * (3.0f - 2.0f * c);
    }

    /** 0 below a, 1 above b, eased in between. */
    private static float smooth(float a, float b, float x) {
        return ease((x - a) / (b - a));
    }
}
