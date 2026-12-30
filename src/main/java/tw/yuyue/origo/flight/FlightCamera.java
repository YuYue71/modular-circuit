package tw.yuyue.origo.flight;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.MathHelper;
import tw.yuyue.origo.play.Act;
import tw.yuyue.origo.play.Freecam;

/**
 * Third person camera of the Elytra experience: a base distance the camera keys and free look + scroll change, an
 * extra pull back that grows with flight speed, and free look, which orbits the camera around the player while its
 * key is held, without turning the player, and eases back behind it on release.
 *
 * How: FlightCameraMixin hands vanilla's third person distance (4) to computeCameraDistance just before
 * Camera.clipToSpace, so walls still pull the camera in as in vanilla; the free look offsets turn the camera there
 * too. All of it only while gliding or riptiding: on foot the camera eases back to vanilla's distance and free
 * look is off, so third person outside flight stays vanilla. First person is untouched. The distance changed by keys lasts for the session; the reset key goes back to
 * the camera_distance setting. Freecam owns the camera while its view is detached, so nothing changes then.
 * Depends on: FlightConfig, FlightState, Freecam, Act. Mixins: FlightCameraMixin, FlightScrollMixin, LookMixin.
 */
public final class FlightCamera {
    private FlightCamera() {}

    private static double currentDistance = 6.0;
    /** Session change of the base distance from the setting, by keys and scrolling. */
    private static double adjust;
    private static boolean initialized;
    private static long lastFrameNs = -1L;
    private static float freeLookYawOffset, freeLookPitchOffset;

    public static void reset() {
        adjust = 0;
        initialized = false;
        lastFrameNs = -1L;
        resetFreeLook();
    }

    /** Per client tick: the hold keys move the camera half a block per tick. */
    static void onClientTick(MinecraftClient client, boolean far, boolean near) {
        if (client.player == null) {
            resetFreeLook();
            return;
        }
        if (far != near && client.currentScreen == null) adjustBaseDistance(far ? 0.5 : -0.5);
    }

    /** The camera reset key: base distance back to the setting, free look back behind the player. */
    static void resetDistance() {
        adjust = 0;
        resetFreeLook();
        tell(base());
    }

    public static void resetFreeLook() {
        freeLookYawOffset = 0.0f;
        freeLookPitchOffset = 0.0f;
    }

    private static boolean flying(MinecraftClient client) {
        return client.player != null && (client.player.isFallFlying() || client.player.isUsingRiptide());
    }

    /** Free look held in third person while flying with no screen open; never while Freecam has the view. */
    private static boolean isFreeLookActive() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!flying(client) || client.currentScreen != null || Freecam.active()) return false;
        if (client.options.getPerspective().isFirstPerson()) return false;
        return ElytraExperience.freeLookHeld();
    }

    /** Mouse turn while free look is held: the camera orbits, the player keeps its look. */
    static boolean handleFreeLookMouseDelta(double dx, double dy) {
        if (!isFreeLookActive()) return false;
        // Vanilla Entity.changeLookDirection turns 0.15 degrees per unit.
        freeLookYawOffset = MathHelper.wrapDegrees(freeLookYawOffset + (float) (dx * 0.15));
        freeLookPitchOffset = MathHelper.clamp(freeLookPitchOffset + (float) (dy * 0.15), -85.0f, 85.0f);
        return true;
    }

    /** Scrolling while free look is held changes the base distance; true when it took the scroll. */
    static boolean handleScroll(double vertical) {
        if (!isFreeLookActive() || Math.abs(vertical) < 0.01) return false;
        adjustBaseDistance(-vertical);
        return true;
    }

    private static double base() {
        FlightConfig cfg = FlightConfig.get();
        double maxDist = Math.max(4.0, cfg.maxCameraDistance);
        return MathHelper.clamp(cfg.thirdPersonBaseDistance + adjust, 3.0, maxDist);
    }

    private static void adjustBaseDistance(double delta) {
        FlightConfig cfg = FlightConfig.get();
        double before = base();
        double after = MathHelper.clamp(before + delta, 3.0, Math.max(4.0, cfg.maxCameraDistance));
        adjust += after - before;
        tell(after);
    }

    private static void tell(double dist) {
        Act.tell("mc.ui.elytra_experience_distance", String.format("%.1f", dist));
    }

    public static float getFreeLookYawOffset() { return freeLookYawOffset; }
    public static float getFreeLookPitchOffset() { return freeLookPitchOffset; }

    public static boolean hasFreeLookOffset() {
        return ElytraExperience.on() && !Freecam.active()
                && (Math.abs(freeLookYawOffset) > 0.01f || Math.abs(freeLookPitchOffset) > 0.01f);
    }

    /**
     * Third person distance for this frame from vanilla's, with frame-rate independent smoothing (out faster than
     * in). Also eases the free look back to center once its key is let go.
     */
    public static double computeCameraDistance(double vanillaDistance) {
        if (!ElytraExperience.on() || Freecam.active()) return vanillaDistance;
        MinecraftClient client = MinecraftClient.getInstance();
        FlightConfig cfg = FlightConfig.get();
        double maxDist = Math.max(4.0, cfg.maxCameraDistance);
        double dynamicExtra = 0.0;
        if (cfg.enableDynamicFlightCamera && client.player != null) {
            FlightState.PlayerFlightState state = FlightState.getState(client.player.getUuid());
            if (state != null && state.active) {
                double s = MathHelper.clamp(state.speedFactor, 0.0, 1.35);
                double pull = Math.min(1.0, s) * 0.78 + state.superFade * 0.22;
                dynamicExtra = pull * Math.max(0.0, cfg.dynamicCameraExtraDistance);
            }
        }
        double target = flying(client) ? MathHelper.clamp(base() + dynamicExtra, 3.0, maxDist) : vanillaDistance;
        long now = System.nanoTime();
        if (!initialized || lastFrameNs < 0L) {
            currentDistance = target;
            initialized = true;
            lastFrameNs = now;
            return currentDistance;
        }
        double dt = MathHelper.clamp((now - lastFrameNs) / 1_000_000_000.0, 0.0005, 0.1);
        lastFrameNs = now;
        double stiffness = (target > currentDistance) ? 6.5 : 4.2;
        currentDistance += (target - currentDistance) * (1.0 - Math.exp(-stiffness * dt));
        if (!isFreeLookActive()) {
            float returnAlpha = (float) (1.0 - Math.exp(-8.5 * dt));
            freeLookYawOffset += (0.0f - freeLookYawOffset) * returnAlpha;
            freeLookPitchOffset += (0.0f - freeLookPitchOffset) * returnAlpha;
            if (Math.abs(freeLookYawOffset) < 0.02f) freeLookYawOffset = 0.0f;
            if (Math.abs(freeLookPitchOffset) < 0.02f) freeLookPitchOffset = 0.0f;
        }
        return currentDistance;
    }
}
