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
 * 1. Charge: from CHARGE_FROM of the jump speed (jump_mach, Mach 8000 by default) up to it, on the speed: a field of
 *    faint stars twinkles in, the view shakes a little and narrows, and a hum climbs (FlightSound's charge loop).
 * 2. Jump, on reaching the jump speed (t, real seconds since then): the whole view drains in toward the center (the
 *    user's first idea, the collapse widened to the whole frame for a moment), each star stretches into a line
 *    outward, starting at its own depth's delay so the lines do not grow in step, gate rings flash out from the center
 *    one after another from RINGS_FROM as hoops flown through, and at BANG_S, the lines at their longest, a blue-white
 *    flash overexposes the frame while the view punches wide and rebounds, with the jump's sound and a low boom.
 * 3. Hyperspace: from BANG_S a tunnel streams past along the flight axis toward a glowing core, the world faint behind
 *    it, for as long as the speed stays at EXIT_FRAC of the jump speed or more; past Mach 8000 the cruise crosses the
 *    world in seconds, so it lasts until the world border or slowing down.
 * 4. Exit: below that, or when the flight ends, a white flash back to the world, then the lines shrink back into stars
 *    that fade (EXIT_S). Speed dropping before the flash cancels the jump quietly instead, sound and all.
 * The next jump needs the exit to have run out and the jump speed reached again.
 * The stages run on real time (System.currentTimeMillis), so the frame rate does not change their length; the charge
 * follows FlightState's smoothed speed, eased per tick. jump.ogg is cut to this timeline: change BANG_S with it.
 * Read only: nothing here changes the player or its speed.
 * Depends on: FlightConfig, FlightState, FlightSound. Client thread only.
 */
final class HyperJump {
    private HyperJump() {}

    /** Share of the jump speed where the charge starts, and where hyperspace ends. */
    private static final double CHARGE_FROM = 0.8, EXIT_FRAC = 0.85;
    /** Seconds from the jump to the flash, to the first gate ring and between rings, and the gap after the last. */
    static final float BANG_S = 0.8f, RINGS_FROM = 0.3f;
    private static final float RINGS_END = RINGS_FROM + 0.1f * 4 + 0.4f;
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
    /** The charge, 0 to 1, eased toward the speed's share of the way to the jump speed each tick. */
    private static float charge;

    /** Whether the jump is on: hyper_jump, and jump_strength above 0 (its 0 turns the look and the sound off). */
    private static boolean on() {
        FlightConfig cfg = FlightConfig.get();
        return cfg.hyperJump && cfg.jumpStrength > 0.001;
    }

    /** Forgets the sequence: the feature's onDisable, a world change, or the setting turned off. */
    static void reset() {
        jumpMs = exitMs = -1L;
        banged = false;
        charge = 0.0f;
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

        // Written so a NaN speed charges nothing.
        float target = mach > jumpAt * CHARGE_FROM
                ? (float) Math.min(1.0, (mach - jumpAt * CHARGE_FROM) / (jumpAt * (1.0 - CHARGE_FROM))) : 0.0f;
        charge += (target - charge) * (target > charge ? 0.25f : 0.12f);
        if (charge < 0.003f) charge = 0.0f;

        if (exitMs >= 0L && now - exitMs > (long) (EXIT_S * 1000.0f)) exitMs = -1L;
        if (jumpMs < 0L) {
            if (flying && mach >= jumpAt && exitMs < 0L) {
                jumpMs = now;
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
            jumpMs = -1L;
            if (t >= BANG_S) {
                exitMs = now;
                FlightSound.playJumpExit(client);
            } else {
                // Not in hyperspace yet: the jump just stops, and its sound, which holds the flash, with it.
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
     * The screen pass's numbers into out (12 floats): drain, flash, tunnel and star field (FlightGl's JumpA); the
     * lines' stretch (0 points to 1 full), seconds into the gate rings (-1 none), seconds since the flash for the
     * tunnel's flow (-1 none) and the strength setting (JumpB); the shake in screen heights and a twinkle clock in
     * seconds (JumpC, whose other two, 0 here, FlightFx.jumpCenter fills in: the side looked from and the flip's dip).
     */
    static void uniforms(float[] out) {
        FlightConfig cfg = FlightConfig.get();
        float t = sinceJump();
        float e = sinceExit();
        // Charging: faint twinkling stars, a hint of the drain and a light shake.
        float pull = 0.10f * charge * charge;
        float flash = 0.0f, tunnel = 0.0f;
        float stars = 0.6f * charge;
        float stretch = 0.0f, ringTime = -1.0f, tau = -1.0f;
        float shake = 0.0012f * charge * charge;
        if (t >= 0.0f) {
            stars = 1.0f;
            if (t < BANG_S) {
                float p = t / BANG_S;
                pull = Math.max(pull, ease(p));
                stretch = p;
                shake = 0.0012f + 0.0040f * p * p;
            } else {
                float since = t - BANG_S;
                pull = (float) Math.exp(-since / 0.07f);
                stretch = 1.0f;
                flash = (float) Math.exp(-since / 0.22f);
                tunnel = smooth(0.0f, 0.15f, since);
                tau = since % TAU_WRAP;
                shake = 0.010f * (float) Math.exp(-since / 0.12f) + 0.0007f;
            }
            if (t >= RINGS_FROM && t < RINGS_END) ringTime = t - RINGS_FROM;
        }
        if (e >= 0.0f) {
            // Out: the flash within 25 ms, the tunnel gone under it, the lines shrinking back, then the stars fading.
            flash = Math.max(flash, (float) Math.exp(-e / 0.16f) * smooth(0.0f, 0.025f, e));
            tunnel = 1.0f - smooth(0.0f, 0.06f, e);
            stars = 1.0f - smooth(0.4f, EXIT_S, e);
            stretch = 1.0f - smooth(0.08f, 0.6f, e);
            shake = 0.004f * (float) Math.exp(-e / 0.15f);
            pull = 0.0f;
        }
        out[0] = pull;
        out[1] = flash;
        out[2] = tunnel;
        out[3] = stars;
        out[4] = stretch;
        out[5] = ringTime;
        out[6] = tau;
        out[7] = (float) MathHelper.clamp(cfg.jumpStrength, 0.0, 2.0);
        out[8] = shake;
        out[9] = (System.currentTimeMillis() % 1_000_000L) / 1000.0f;
        out[10] = 0.0f;
        out[11] = 0.0f;
    }

    /**
     * FOV degrees on top of the speed's, outside its smoothing so the punch snaps: narrowing while charging and
     * draining, at the flash wide at once and rebounding to a held width in hyperspace, back with a small dip on exit.
     */
    static float fov() {
        FlightConfig cfg = FlightConfig.get();
        if (!on()) return 0.0f;
        float t = sinceJump();
        float e = sinceExit();
        float f = -4.0f * charge;
        if (t >= 0.0f) {
            if (t < BANG_S) f = -4.0f - 8.0f * ease(t / BANG_S);
            else {
                float since = t - BANG_S;
                float in = smooth(0.0f, 0.035f, since);
                f = in * (14.0f + 24.0f * (float) Math.exp(-since / 0.16f)) - 12.0f * (1.0f - in);
            }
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

    /** Real seconds since this jump's flash, for the HUD banner, -1 before it or without a jump. */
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
