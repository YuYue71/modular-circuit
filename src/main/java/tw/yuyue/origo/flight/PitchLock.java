package tw.yuyue.origo.flight;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;
import tw.yuyue.origo.control.Control;

/**
 * Pitch lock of the Elytra experience (user decision 2026-12-30, in place of taking the hyperspeed cruise to
 * servers): while gliding, the look's up and down angle is held at pitch_lock_angle, so the flight keeps one climb or
 * level line and only the mouse's left and right turn it. Two ways turn it on, either is enough:
 * - its key, the child feature elytra_experience_pitch_lock: toggle, hold, inverse or double press as its trigger
 *   mode says, or its switch in the screen for always on;
 * - pitch_lock_auto: from pitch_lock_mach up, let go only below AUTO_RELEASE of that, so speed noise at the
 *   threshold does not flicker it.
 * The angle is the game's own pitch, as F3 shows it: negative looks up, positive down.
 *
 * How: once per frame from FlightView.updateFrame, after the mouse turned the look and before the camera reads it,
 * the pitch and its previous value are written, so the frame, the camera and the next ticks' movement packets all
 * carry the locked angle; LookMixin drops the mouse's up and down while it holds, as the mouse also turns the look
 * when events are polled after the frame (Mouse.onCursorPos). A lock that starts eases to the angle with a time
 * constant of about 0.1 s instead of snapping the view, and follows a changed angle setting the same way.
 * Barrel roll steering stands aside while the lock holds (BarrelRoll.allowed), as both would write the pitch.
 * Balance: only the look, as the mouse sets it; the physics and what the server sees stay vanilla.
 * Risk: it writes the rotation every frame, so it yields to whatever owns rotation (Control: the rotation lock,
 * automation), as barrel roll does.
 * Depends on: FlightConfig, FlightState, Control. Called by: FlightView.updateFrame, BarrelRoll.allowed,
 * ElytraExperience.pitchLocked (LookMixin).
 */
final class PitchLock {
    private PitchLock() {}

    /** Share of pitch_lock_mach the speed must fall under before the auto lock lets go. */
    private static final double AUTO_RELEASE = 0.9;
    /** Ease rate toward the angle, per second: about 0.1 s to most of the way. */
    private static final float EASE = 12.0f;

    /** Whether the lock holds this frame, and the angle it holds the pitch at, eased toward the setting. */
    private static boolean holding, autoOn;
    private static float pitch;

    /** Whether the lock holds the pitch now; barrel roll steering stands aside then. */
    static boolean holding() { return holding; }

    static void reset() {
        holding = autoOn = false;
    }

    /**
     * Per frame: decides whether the lock holds and writes the pitch.
     * @param keyOn the child feature is on (its key or switch)
     * @param dt frame time in seconds
     */
    static void updateFrame(MinecraftClient client, boolean keyOn, float dt) {
        ClientPlayerEntity player = client.player;
        FlightConfig cfg = FlightConfig.get();
        boolean gliding = player != null && player.isFallFlying() && player.isAlive();
        autoOn = gliding && cfg.pitchLockAuto && autoSpeed(player, cfg);
        boolean want = gliding && (keyOn || autoOn) && Control.free(Control.Input.ROTATION, "elytra_experience");
        if (!want) {
            holding = false;
            return;
        }
        float target = (float) MathHelper.clamp(cfg.pitchLockAngle, -90.0, 90.0);
        // A new hold starts from where the player looks, so the view eases there and does not jump.
        if (!holding) pitch = player.getPitch();
        holding = true;
        pitch += (target - pitch) * (1.0f - (float) Math.exp(-EASE * dt));
        if (Math.abs(target - pitch) < 0.05f) pitch = target;
        player.setPitch(pitch);
        player.prevPitch = pitch;
    }

    /** Whether the speed is at the auto lock's Mach number, or still above its release while it holds. */
    private static boolean autoSpeed(ClientPlayerEntity player, FlightConfig cfg) {
        FlightState.PlayerFlightState state = FlightState.getState(player.getUuid());
        if (state == null || !state.active) return false;
        double mach = state.smoothedSpeedBps / Math.max(10.0, cfg.machSpeedBlocksPerSec);
        double from = Math.max(0.1, cfg.pitchLockMach);
        // Written so a NaN speed gives no lock.
        return autoOn ? mach >= from * AUTO_RELEASE : mach >= from;
    }
}
