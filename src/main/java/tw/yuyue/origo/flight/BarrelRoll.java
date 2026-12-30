package tw.yuyue.origo.flight;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.util.math.MathHelper;
import org.joml.Vector3d;
import tw.yuyue.origo.control.Control;
import tw.yuyue.origo.play.Freecam;

/**
 * 360 degree flight steering of the Elytra experience: while gliding or riptiding, the mouse turns the player around
 * its own axes like an aircraft, so loops and inverted flight need no gimbal tricks.
 * - Mouse X: turn around the player's own up axis, so level flight turns exactly as vanilla (the default, user
 *   report 2026-12-30: the original mod's mouse roll made normal turns impossible). With mouse_x "roll" it rolls
 *   around the flight axis instead, the aircraft way, and a banked player then turns at a rate from the bank angle.
 * - Mouse Y: pitch around the player's own right axis, full loops.
 * - A / D: roll left / right, a full 360 degrees while held (user report 2026-12-30: A/D looked reversed, because the
 *   camera turned the picture the wrong way round; FlightRenderMixin now rolls it as the body rolls).
 * - W / S: pitch the nose down / up, the stick of an aircraft (user decision 2026-12-30), full loops while held.
 * - A key already held when steering starts (W from running, A/D from strafing at takeoff) does nothing until it is
 *   let go, so opening the elytra does not dive or roll on its own.
 * - The level key and the auto level setting roll the wings back level.
 *
 * How: an orthonormal basis (forward F, right R, up U) is kept and turned; the player's yaw and pitch are written
 * from F, and the roll stays here for the camera and the model (FlightView). Past straight up or down the yaw flips
 * by 180 and the roll by 180, which is how vanilla's yaw and pitch spell that attitude.
 * Balance: only the look turns, exactly as mouse look turns it, so the elytra physics and what the server sees stay
 * vanilla; the original mod's velocity lock to the nose is left out on purpose.
 * Risk: it writes the player's rotation each frame while A/D or the bank turn it, so it yields to whatever owns
 * rotation (Control: the rotation lock, automation), to Freecam and to the pitch lock (PitchLock); then the mouse
 * turns as vanilla.
 * Depends on: FlightConfig, Control, Freecam, PitchLock. Called by: ElytraExperience (LookMixin), FlightView.updateFrame.
 */
public final class BarrelRoll {

    private static final Vector3d F = new Vector3d(0, 0, 1);
    private static final Vector3d R = new Vector3d(-1, 0, 0);
    private static final Vector3d U = new Vector3d(0, 1, 0);

    private static boolean engaged = false;
    private static float currentRollDeg = 0.0f;
    private static float lastValidYaw = 0.0f;
    private static boolean levelingRequested = false;

    /** Smoothed A/D roll rate and W/S pitch rate in degrees per second. */
    private static float rollVelDeg = 0.0f, pitchVelDeg = 0.0f;
    /** W/S pitch rate at sensitivity 1, degrees per second. */
    private static final double PITCH_RATE = 70.0;
    /** W, S, A, D held since before steering started, ignored until released. */
    private static final boolean[] HELD_OVER = new boolean[4];

    public static boolean isEngaged() {
        return engaged;
    }

    public static float getRollDeg() {
        return currentRollDeg;
    }

    public static net.minecraft.util.math.Vec3d getForwardVec() {
        return new net.minecraft.util.math.Vec3d(F.x, F.y, F.z);
    }

    public static net.minecraft.util.math.Vec3d getUpVec() {
        return new net.minecraft.util.math.Vec3d(U.x, U.y, U.z);
    }

    public static void requestLevelWings() {
        levelingRequested = true;
    }

    public static void reset() {
        engaged = false;
        currentRollDeg = 0.0f;
        levelingRequested = false;
        rollVelDeg = pitchVelDeg = 0.0f;
    }

    /**
     * Initializes the orthonormal basis (F, R, U) from the player's current vanilla yaw/pitch.
     */
    private static void syncFromPlayer(ClientPlayerEntity player) {
        float yaw = player.getYaw();
        float pitch = player.getPitch();
        lastValidYaw = yaw;

        double yRad = Math.toRadians(yaw);
        double pRad = Math.toRadians(pitch);
        double cosP = Math.cos(pRad);

        F.set(-Math.sin(yRad) * cosP, -Math.sin(pRad), Math.cos(yRad) * cosP).normalize();

        // Build horizontal right wing: F x WorldUp
        Vector3d worldUp = new Vector3d(0, 1, 0);
        if (Math.abs(F.y) > 0.98) {
            R.set(-Math.cos(yRad), 0, -Math.sin(yRad)).normalize();
        } else {
            F.cross(worldUp, R).normalize();
        }
        R.cross(F, U).normalize();
        currentRollDeg = 0.0f;
        levelingRequested = false;
        engaged = true;
        var options = MinecraftClient.getInstance().options;
        KeyBinding[] keys = {options.forwardKey, options.backKey, options.leftKey, options.rightKey};
        for (int i = 0; i < keys.length; i++) HELD_OVER[i] = keys[i].isPressed();
    }

    /** Whether key i (W, S, A, D) is down and was pressed since steering started. */
    private static boolean pressed(int i, KeyBinding key) {
        boolean down = key.isPressed();
        if (!down) HELD_OVER[i] = false;
        return down && !HELD_OVER[i];
    }

    /** Whether steering may turn the player now: on in the settings, flying, and nothing else owns the rotation. */
    private static boolean allowed(ClientPlayerEntity player) {
        return player != null && FlightConfig.get().enableBarrelRollFlight
                && (player.isFallFlying() || player.isUsingRiptide())
                && !Freecam.active() && !PitchLock.holding() && Control.free(Control.Input.ROTATION, "elytra_experience");
    }

    /**
     * Mouse turn while flying (LookMixin, after the rotation lock). Returns true when steering took it, false to let
     * vanilla turn the look.
     */
    public static boolean handleMouseInput(ClientPlayerEntity player, double dx, double dy) {
        FlightConfig cfg = FlightConfig.get();
        if (!allowed(player)) {
            return false;
        }
        if (!engaged) {
            syncFromPlayer(player);
        }

        // Vanilla turns 0.15 degrees per mouse unit; the game's own mouse sensitivity is already in dx and dy.
        double pitchDeg = dy * 0.15 * MathHelper.clamp(cfg.dabrPitchSensitivity, 0.2, 3.0);
        if (cfg.mouseRolls) {
            // Aircraft mode: mouse X rolls; the roll ends a leveling in progress.
            levelingRequested = false;
            applyLocalRoll(Math.toRadians(dx * 0.15 * MathHelper.clamp(cfg.dabrRollSensitivity, 0.2, 3.0)));
        } else {
            // Default: mouse X turns as vanilla does in level flight, around the player's own up axis when banked.
            applyLocalYaw(Math.toRadians(dx * 0.15));
        }
        applyLocalPitch(Math.toRadians(pitchDeg));

        orthonormalize();
        applyBasisToPlayer(player);
        return true;
    }

    /**
     * Per-frame update: A/D roll, W/S pitch, the turn from the bank angle, leveling, and a smooth unwind after landing.
     */
    public static void updateFrame(MinecraftClient client, float dt) {
        ClientPlayerEntity player = client.player;
        FlightConfig cfg = FlightConfig.get();
        if (!allowed(player)) {
            rollVelDeg = pitchVelDeg = 0.0f;
            if (engaged) {
                // Smoothly unwind roll on landing
                float alpha = 1.0f - (float) Math.exp(-10.0f * dt);
                currentRollDeg += (0.0f - currentRollDeg) * alpha;
                if (Math.abs(currentRollDeg) < 0.05f) {
                    reset();
                }
            }
            return;
        }

        if (!engaged) {
            syncFromPlayer(player);
        }

        boolean changed = false;

        if (client.currentScreen == null) {
            double left = pressed(2, client.options.leftKey) ? 1.0 : 0.0;
            double right = pressed(3, client.options.rightKey) ? 1.0 : 0.0;
            double lrAxis = right - left;

            float damp = 1.0f - (float) Math.exp(-9.0f * dt);

            // W / S: nose down / up around the player's own right axis, smoothed like the roll.
            double fbAxis = (pressed(0, client.options.forwardKey) ? 1.0 : 0.0) - (pressed(1, client.options.backKey) ? 1.0 : 0.0);
            float targetPitchVel = (float) (fbAxis * PITCH_RATE * MathHelper.clamp(cfg.dabrPitchSensitivity, 0.2, 3.0));
            pitchVelDeg += (targetPitchVel - pitchVelDeg) * damp;
            if (Math.abs(pitchVelDeg) > 0.05f) {
                applyLocalPitch(Math.toRadians(pitchVelDeg * dt));
                changed = true;
            }

            // A / D ONLY adjusts the bank/tilt angle (NEVER directly yaws the character!)
            float targetRollVel = (float) (lrAxis * 115.0 * MathHelper.clamp(cfg.dabrRollSensitivity, 0.2, 3.0));
            rollVelDeg += (targetRollVel - rollVelDeg) * damp;
            if (Math.abs(rollVelDeg) > 0.05f) {
                levelingRequested = false;
                applyLocalRoll(Math.toRadians(rollVelDeg * dt));
                changed = true;
            }

            // Compute horizontal turn rate PURELY from the current bank angle:
            // Horizontal lift component = Lift * sin(bankAngle) -> smooth across all angles (0°..360°), zero jump at 90°!
            // Only in aircraft mode: there the bank is how the player turns. With mouse turning a bank stays a bank.
            double bankSin = cfg.mouseRolls ? Math.sin(Math.toRadians(currentRollDeg)) : 0.0;
            if (Math.abs(bankSin) > 0.015) {
                double turnDegPerSec = bankSin * 45.0 * MathHelper.clamp(cfg.dabrYawSensitivity, 0.2, 3.0);
                applyWorldYaw(Math.toRadians(turnDegPerSec * dt));
                changed = true;
            }
        }

        // Smoothly level wings when X is pressed or rollAutoLevel is enabled
        if (levelingRequested || cfg.rollAutoLevel) {
            float rollErr = currentRollDeg;
            if (Math.abs(rollErr) > 0.15f) {
                double step = -Math.toRadians(rollErr) * Math.min(1.0, 6.5 * dt);
                applyLocalRoll(step);
                changed = true;
            } else {
                levelingRequested = false;
            }
        }

        if (changed) {
            orthonormalize();
            applyBasisToPlayer(player);
        } else {
            // Recompute roll smoothly in case anything else updated
            recomputeRollDeg();
        }
    }

    /** Positive angle pitches nose DOWN toward -U (matches Minecraft mouse down). */
    private static void applyLocalPitch(double rad) {
        if (Math.abs(rad) < 1e-8) return;
        double c = Math.cos(rad);
        double s = Math.sin(rad);
        double fx = F.x, fy = F.y, fz = F.z;
        double ux = U.x, uy = U.y, uz = U.z;

        F.set(fx * c - ux * s, fy * c - uy * s, fz * c - uz * s);
        U.set(ux * c + fx * s, uy * c + fy * s, uz * c + fz * s);
    }

    /** Positive angle rolls RIGHT (right wing dips toward -U, cockpit roof tilts toward +R). */
    public static void applyLocalRoll(double rad) {
        if (Math.abs(rad) < 1e-8) return;
        double c = Math.cos(rad);
        double s = Math.sin(rad);
        double rx = R.x, ry = R.y, rz = R.z;
        double ux = U.x, uy = U.y, uz = U.z;

        R.set(rx * c - ux * s, ry * c - uy * s, rz * c - uz * s);
        U.set(ux * c + rx * s, uy * c + ry * s, uz * c + rz * s);
    }

    /** Positive angle yaws RIGHT (nose turns toward +R). */
    private static void applyLocalYaw(double rad) {
        if (Math.abs(rad) < 1e-8) return;
        double c = Math.cos(rad);
        double s = Math.sin(rad);
        double fx = F.x, fy = F.y, fz = F.z;
        double rx = R.x, ry = R.y, rz = R.z;

        F.set(fx * c + rx * s, fy * c + ry * s, fz * c + rz * s);
        R.set(rx * c - fx * s, ry * c - fy * s, rz * c - fz * s);
    }

    /**
     * Rotates the entire aircraft basis (F, R, U) smoothly around World-Up (Y) for coordinated bank turns.
     * Positive angle turns RIGHT (clockwise when viewed from above: +Z South -> -X West).
     */
    private static void applyWorldYaw(double rad) {
        if (Math.abs(rad) < 1e-8) return;
        // For +Z -> -X when rad > 0: x' = x*cos - z*sin, z' = x*sin + z*cos
        double c = Math.cos(rad);
        double s = Math.sin(rad);
        rotateVecY(F, c, s);
        rotateVecY(R, c, s);
        rotateVecY(U, c, s);
    }

    private static void rotateVecY(Vector3d v, double c, double s) {
        double x = v.x, z = v.z;
        v.x = x * c - z * s;
        v.z = x * s + z * c;
    }

    private static void orthonormalize() {
        F.normalize();
        F.cross(U, R);
        if (R.lengthSquared() < 1e-8) {
            R.set(1, 0, 0);
        } else {
            R.normalize();
        }
        R.cross(F, U).normalize();
    }

    private static void applyBasisToPlayer(ClientPlayerEntity player) {
        // Compute Minecraft pitch (-90 = up, +90 = down)
        double clampedFy = MathHelper.clamp(F.y, -0.99995, 0.99995);
        float pitch = (float) Math.toDegrees(-Math.asin(clampedFy));

        // Compute Minecraft yaw safely near vertical poles
        float yaw;
        if (Math.abs(F.y) < 0.998) {
            yaw = (float) Math.toDegrees(Math.atan2(-F.x, F.z));
            lastValidYaw = yaw;
        } else {
            yaw = lastValidYaw;
        }

        // Preserve continuous yaw wrapping to avoid 360-degree interpolation snaps
        float prevYaw = player.getYaw();
        float deltaYaw = MathHelper.wrapDegrees(yaw - prevYaw);
        float continuousYaw = prevYaw + deltaYaw;

        player.setYaw(continuousYaw);
        player.prevYaw = continuousYaw;
        player.setHeadYaw(continuousYaw);
        player.bodyYaw = continuousYaw;

        player.setPitch(pitch);
        player.prevPitch = pitch;

        recomputeRollDeg();
    }

    private static void recomputeRollDeg() {
        // Reference level-wings Right and Up for the current forward vector F
        Vector3d refRight = new Vector3d();
        Vector3d refUp = new Vector3d();
        if (Math.abs(F.y) < 0.998) {
            F.cross(new Vector3d(0, 1, 0), refRight).normalize();
        } else {
            double yRad = Math.toRadians(lastValidYaw);
            refRight.set(-Math.cos(yRad), 0, -Math.sin(yRad)).normalize();
        }
        refRight.cross(F, refUp).normalize();

        double cosR = U.dot(refUp);
        double sinR = U.dot(refRight);
        currentRollDeg = (float) Math.toDegrees(Math.atan2(sinR, cosR));
    }
}
