package tw.yuyue.origo.flight;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import tw.yuyue.origo.play.Act;
import tw.yuyue.origo.play.Freecam;

/**
 * View side of the Elytra experience: the bank roll of the model and of the first person camera, manual roll on
 * keys, the speed FOV with the sonic boom punch and the firework push kick, the fisheye, radial blur and speed line
 * amounts, the smoothed flight direction they aim along, and the flight mode the HUD names.
 *
 * How: updateFrame runs once per frame at the head of GameRenderer.renderWorld (FlightRenderMixin) with the real
 * frame time, so the motion is smooth at any frame rate; it runs BarrelRoll first, which may turn the player.
 * Bank roll: from the yaw turn rate and A/D, at most 8 degrees in fighter mode (firework) and 5 in Mach mode
 * (riptide), about half the original mod's lean (user decision 2026-12-30: smaller); while BarrelRoll steers, its
 * real roll plus (with mouse turning) the lean from the turn rate. The camera rolls only in first person and not while Freecam
 * has the view. Speed FOV: +16 degrees at Mach 1, then slower growth, and from Mach 4.5 on a little more for every
 * tenfold of speed (HYPER_FOV), times the setting; the sonic boom, once at Mach 1, first pulls the view in
 * (-5 x intensity) and then punches it out (+14 x intensity) as the boom fades, with intensity at most 1.5.
 * Tension (user request 2026-12-30): while the speed climbs (accelLevel) the FOV opens up to PUSH_FOV degrees more,
 * the fisheye and the radial blur deepen and the speed lines thicken, and they settle back once the speed holds,
 * so speeding up is felt more than the speed reached.
 * Firework push kick (user decision 2026-12-30): each rocket's first push of the local player (FireworkBoostMixin)
 * adds an impulse, larger for a longer flight duration, that fades in about 0.16 s; an envelope catches it within a
 * few frames and opens the FOV by up to 4.5 degrees x strength and pulses the radial blur, so each firework is felt
 * and held fireworks keep the view a little open. It stays off the smoothed FOV, which would blunt the snap.
 * Radial blur and speed lines: from about a fifth of Mach 1, growing slowly past it, times their settings; while
 * the speed climbs (accelLevel, from FlightState's accel) they, and the FOV, open further, so speeding up reads as
 * tension and not only the speed reached (user decision 2026-12-30).
 * Space collapse (user decision 2026-12-30): from COLLAPSE_FROM (Mach 3 731, where the trail turns blue) to full at
 * COLLAPSE_FULL (Mach 30 000, about the top speed inside the world border), on the log of Mach eased out so most
 * of it comes early (user report 2026-12-30: too weak at the speeds reached), times its setting; FlightGl draws it,
 * as a smear toward the aim or the player (user decision 2026-12-30). As it grows the fisheye and the radial blur
 * fade (COLLAPSE_HIDES), as all three work on the same frame and stacked they blur it (user report 2026-12-30: the
 * screen blurred badly at speed).
 * Plasma (plasma, user decision 2026-12-30): from PLASMA_FROM (Mach 6, hypersonic) to full at PLASMA_FULL, the
 * first person view gets the hot sheath's edge glow (FlightGl); FlightFx draws the nose glow for everyone else.
 * G-force vision (g_vision, user decision 2026-12-30): the turn rate of the flight direction, weighted by the speed
 * up to Mach 1, from G_FROM to G_FULL radians a second; pulling toward the pilot's head greys the view and closes it
 * in, pushing away washes it red. It builds over about half a second, so only a held hard turn does it, and shows
 * at half strength in third person, where the camera is not the pilot's eyes; never under Freecam.
 * The pitch lock (PitchLock) runs here too, first, as it must write the look after the mouse and before the camera.
 * Nothing here changes velocity.
 * Depends on: FlightState, BarrelRoll, PitchLock, FireworkBoost, Freecam, Act. Mixins: FlightRenderMixin, FlightBankMixin.
 */
public final class FlightView {
    private FlightView() {}

    public enum FlightMode { FIGHTER_JET, MACH_INTERCEPTOR }

    private static FlightMode currentMode = FlightMode.FIGHTER_JET;
    private static float autoBankRoll, manualRollDeg;
    private static float lastPlayerYaw;
    private static boolean hasLastYaw;
    private static float dynamicFovOffset, fisheyeAmount, radialAmount, lineAmount, collapseAmount, plasmaAmount, gAmount;
    /** Mach numbers where the plasma starts and where it is full. */
    private static final double PLASMA_FROM = 6.0, PLASMA_FULL = 25.0;
    /** Turn rates in radians a second, at Mach 1 or faster, where the G-force vision starts and where it is full. */
    private static final double G_FROM = 1.4, G_FULL = 3.6;
    /** Mach numbers where the space collapse starts and where it is full. */
    private static final double COLLAPSE_FROM = 3731.0, COLLAPSE_FULL = 30000.0;
    /** Share of the fisheye and the radial blur a full collapse takes away. */
    private static final float COLLAPSE_HIDES = 0.85f;
    /** Firework push kick: the impulse, the envelope that follows it fast, and what it adds this frame. */
    private static float kick, kickEnvelope, kickFovDeg, kickBlur;
    /**
     * Fisheye ceiling: the bend magnifies the frame's center by tan(1.335 k) / (1.335 k), stretching pixels that are
     * already there, so past about 1.4 times the middle turns to blur (user report 2026-12-30, after 1.12 or 9 times:
     * the screen blurs badly at speed). 0.67 magnifies 1.39 times; the strength setting only sets how soon it gets
     * there.
     */
    static final float FISHEYE_MAX = 0.67f;
    /** FOV degrees, times the speed_fov setting, for each tenfold of speed past Mach 4.5, and at full speeding up. */
    private static final float HYPER_FOV = 3.0f, PUSH_FOV = 9.0f;
    /** Most the kick impulse stacks to while fireworks are held, so the view never opens far. */
    private static final float KICK_MAX = 1.8f;
    /** Flight direction smoothed per frame (FlightState's moves once a tick), or null when not flying. */
    private static Vec3d motionDir;
    private static long lastFrameNs = -1L;
    private static boolean fireworkNear;

    public static FlightMode getCurrentMode() { return currentMode; }
    public static boolean fireworkBoosting() { return fireworkNear || FireworkBoost.boosting(); }

    public static void reset() {
        autoBankRoll = manualRollDeg = 0;
        dynamicFovOffset = fisheyeAmount = radialAmount = lineAmount = collapseAmount = plasmaAmount = gAmount = 0;
        kick = kickEnvelope = kickFovDeg = kickBlur = 0;
        motionDir = null;
        SpeedLines.reset();
        PitchLock.reset();
        hasLastYaw = false;
        lastFrameNs = -1L;
        fireworkNear = false;
        currentMode = FlightMode.FIGHTER_JET;
    }

    /** Combined body roll in degrees, for the player model, the HUD horizon and the wingtip capture. */
    public static float getSmoothedBankRoll() {
        // While steering, the real roll is BarrelRoll's; with mouse turning the turn's own bank comes on top.
        if (BarrelRoll.isEngaged())
            return MathHelper.wrapDegrees(BarrelRoll.getRollDeg() + (FlightConfig.get().mouseRolls ? 0 : autoBankRoll));
        return MathHelper.wrapDegrees(autoBankRoll + manualRollDeg);
    }

    /** Camera horizon roll in degrees: first person only; level in third person and while Freecam has the view. */
    public static float getCameraRollDeg(MinecraftClient client) {
        if (!ElytraExperience.on() || client == null || client.player == null || Freecam.active()) return 0;
        if (!client.options.getPerspective().isFirstPerson()) return 0;
        return getSmoothedBankRoll();
    }

    public static float getDynamicFovOffset() { return ElytraExperience.on() ? dynamicFovOffset + kickFovDeg : 0; }

    /** Fisheye strength for the post pass, 0 (none) to FISHEYE_MAX. */
    public static float fisheye() { return ElytraExperience.on() ? fisheyeAmount : 0; }

    /** Radial blur strength for the post pass, 0 (none) to 2.5, with the firework kick's pulse. */
    public static float radialBlur() { return ElytraExperience.on() ? Math.min(2.5f, radialAmount + kickBlur) : 0; }

    /** Space collapse strength for the post pass, 0 (none) to 2. */
    public static float spaceCollapse() { return ElytraExperience.on() ? collapseAmount : 0; }

    /** The first person plasma glow for the post pass, 0 (none) to 1. */
    public static float plasma() { return ElytraExperience.on() ? plasmaAmount : 0; }

    /** The G-force vision for the post pass: 0 none, up to 1 pulling (grey tunnel), down to -1 pushing (red). */
    public static float gForce() { return ElytraExperience.on() ? gAmount : 0; }

    /** Hypersonic plasma at a Mach number: 0 below PLASMA_FROM, 1 from PLASMA_FULL, eased on the log between. */
    static float plasmaLevel(double mach) {
        if (!(mach > PLASMA_FROM)) return 0.0f;
        float t = (float) Math.min(1.0, Math.log(mach / PLASMA_FROM) / Math.log(PLASMA_FULL / PLASMA_FROM));
        return t * t * (3.0f - 2.0f * t);
    }

    /** Speed line strength, 0 (none) to about 3. */
    static float speedLines() { return ElytraExperience.on() ? lineAmount : 0; }

    /**
     * How hard a player is speeding up, 0 to 1.5: 1 at 120 blocks per second gained each second, about what held
     * fireworks of flight duration 3 give.
     */
    static float accelLevel(FlightState.PlayerFlightState state) {
        return MathHelper.clamp(state.accel / 120.0f, 0.0f, 1.5f);
    }

    /** The local player's flight direction smoothed per frame, or null when not flying. */
    static Vec3d motionDir() { return motionDir; }

    /**
     * FireworkBoostMixin, on the client thread at a rocket's first push of the local player: the push kick. Called
     * with the boost setting off too, as the push is still a firework's.
     */
    public static void fireworkKick(int flight) {
        // Below level 0 vanilla's rocket burns out almost at once and FireworkBoost adds nothing, so no kick either.
        if (!ElytraExperience.on() || flight < 0) return;
        kick = Math.min(KICK_MAX, kick + 0.8f + 0.2f * MathHelper.clamp(flight, 1, 3));
    }

    /** The level key: wings level, manual roll cleared, free look back behind the player. */
    static void levelWings() {
        manualRollDeg = 0;
        BarrelRoll.requestLevelWings();
        FlightCamera.resetFreeLook();
        Act.tell("mc.ui.elytra_experience_level");
    }

    /** Per client tick: the flight mode. Riptide switches to Mach mode, a firework boost to fighter mode. */
    static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null) {
            reset();
            return;
        }
        fireworkNear = player.isFallFlying() && !client.world.getEntitiesByClass(FireworkRocketEntity.class,
                player.getBoundingBox().expand(2.2), e -> e.isAlive() && e.squaredDistanceTo(player) < 4).isEmpty();
        if (player.isUsingRiptide()) currentMode = FlightMode.MACH_INTERCEPTOR;
        else if (fireworkBoosting()) currentMode = FlightMode.FIGHTER_JET;
    }

    /** Once per frame, from the head of GameRenderer.renderWorld. */
    public static void updateFrame(MinecraftClient client) {
        if (!ElytraExperience.on()) return;
        long now = System.nanoTime();
        if (lastFrameNs < 0L) {
            lastFrameNs = now;
            return;
        }
        float dt = (float) MathHelper.clamp((now - lastFrameNs) / 1_000_000_000.0, 0.0005, 0.05);
        lastFrameNs = now;
        ClientPlayerEntity player = client.player;
        FlightConfig cfg = FlightConfig.get();
        boolean flying = player != null && (player.isFallFlying() || player.isUsingRiptide());

        // 0. The pitch lock, then 360 degree barrel roll steering, so the roll below reads this frame's attitude and
        // steering stands aside in the same frame the lock takes the pitch.
        PitchLock.updateFrame(client, ElytraExperience.pitchLockOn(), dt);
        BarrelRoll.updateFrame(client, dt);

        // 1. Manual roll keys.
        boolean rollingManually = false;
        int input = ElytraExperience.manualRollInput();
        if (flying && client.currentScreen == null && input != 0 && !Freecam.active()) {
            float rollSpeed = (float) MathHelper.clamp(cfg.manualRollSpeed, 30.0, 360.0);
            if (BarrelRoll.isEngaged()) BarrelRoll.applyLocalRoll(Math.toRadians(input * rollSpeed * dt));
            else manualRollDeg = MathHelper.wrapDegrees(manualRollDeg + input * rollSpeed * dt);
            rollingManually = true;
        }
        if (!flying || (!rollingManually && cfg.rollAutoLevel)) {
            float returnAlpha = 1.0f - (float) Math.exp(-6.5f * dt);
            manualRollDeg += (0.0f - manualRollDeg) * returnAlpha;
            if (Math.abs(manualRollDeg) < 0.05f) manualRollDeg = 0.0f;
        }

        // 2. Automatic bank from the yaw turn rate and A/D.
        float targetAutoBank = 0.0f;
        if (flying && cfg.enableBankingRoll) {
            float yaw = player.getYaw();
            float yawDelta = hasLastYaw ? MathHelper.wrapDegrees(yaw - lastPlayerYaw) : 0.0f;
            lastPlayerYaw = yaw;
            hasLastYaw = true;
            float yawRate = yawDelta / Math.max(0.008f, dt);
            // A/D add a lean of their own only without steering; with it they roll for real (BarrelRoll).
            float inputBank = BarrelRoll.isEngaged() ? 0.0f : ((client.options.rightKey.isPressed() ? 1.0f : 0.0f)
                    - (client.options.leftKey.isPressed() ? 1.0f : 0.0f)) * 9.0f;
            float maxBank = currentMode == FlightMode.FIGHTER_JET ? 8.0f : 5.0f;
            targetAutoBank = MathHelper.clamp(yawRate * 0.03f + inputBank, -maxBank, maxBank);
        } else {
            hasLastYaw = false;
        }
        float rollAlpha = 1.0f - (float) Math.exp(-8.5f * dt);
        autoBankRoll += (targetAutoBank - autoBankRoll) * rollAlpha;
        if (Math.abs(autoBankRoll) < 0.02f) autoBankRoll = 0.0f;

        // 3. Speed FOV and the sonic boom punch; the fisheye, the radial blur and the speed lines follow the same
        // speed curve, and the firework push kick comes on top of the FOV and the blur.
        float kickStrength = (float) MathHelper.clamp(cfg.boostKick, 0.0, 2.0);
        kick *= (float) Math.exp(-dt / 0.16f);
        if (kick < 0.002f) kick = 0.0f;
        kickEnvelope += (kick - kickEnvelope) * (1.0f - (float) Math.exp(-40.0f * dt));
        if (kickEnvelope < 0.002f) kickEnvelope = 0.0f;
        kickFovDeg = kickEnvelope * 4.5f * kickStrength;
        kickBlur = 0.0f;
        float targetFov = 0.0f;
        float targetFisheye = 0.0f;
        float targetRadial = 0.0f;
        float targetLines = 0.0f;
        float targetCollapse = 0.0f;
        float targetPlasma = 0.0f;
        float targetG = 0.0f;
        boolean firstPerson = client.options.getPerspective().isFirstPerson();
        if (player != null) {
            FlightState.PlayerFlightState state = FlightState.getState(player.getUuid());
            if (state == null || !state.active) motionDir = null;
            else {
                float speedNorm = (float) MathHelper.clamp((state.smoothedSpeedBps - 20.0)
                        / Math.max(20.0, cfg.machSpeedBlocksPerSec - 20.0), 0.0, 4.5);
                float subsonic = (float) Math.pow(Math.min(1.0f, speedNorm), 0.85);
                float supersonic = (float) Math.log1p(Math.max(0.0f, speedNorm - 1.0f) * 2.2);
                float push = accelLevel(state);
                // Past Mach 4.5, where speedNorm stops, the log of the speed still opens the view a little.
                float hyper = (float) Math.log10(Math.max(1.0, state.smoothedSpeedBps
                        / (4.5 * Math.max(1.0, cfg.machSpeedBlocksPerSec))));
                if (cfg.speedFovStrength > 0.01)
                    targetFov += (subsonic * 16.0f + supersonic * 10.5f + hyper * HYPER_FOV + push * PUSH_FOV)
                            * (float) MathHelper.clamp(cfg.speedFovStrength, 0.0, 5.0);
                // Fisheye: 0.35 at Mach 1, growing with the log of Mach and reaching FISHEYE_MAX at about Mach 4.5
                // with strength 1, where speedNorm stops; a stronger setting gets there sooner.
                if (cfg.fisheye && cfg.fisheyeStrength > 0.01)
                    targetFisheye = MathHelper.clamp((subsonic * 0.35f + supersonic * 0.15f + push * 0.10f)
                            * (float) MathHelper.clamp(cfg.fisheyeStrength, 0.0, 5.0), 0.0f, FISHEYE_MAX);
                // Radial blur: faint at a third of Mach 1, 0.55 at Mach 1, about 1.6 at Mach 20; the kick pulses it.
                float radialStrength = (float) MathHelper.clamp(cfg.radialBlur, 0.0, 2.0);
                if (radialStrength > 0.01f) {
                    targetRadial = (subsonic * subsonic * 0.55f + supersonic * 0.28f + push * 0.55f) * radialStrength;
                    kickBlur = kickEnvelope * 0.6f * Math.min(1.0f, kickStrength) * radialStrength;
                }
                // Speed lines: from about 65 to 250 blocks per second at the default Mach 1, then on with the log of Mach.
                float lineStrength = (float) MathHelper.clamp(cfg.speedLines, 0.0, 2.0);
                if (lineStrength > 0.01f)
                    targetLines = (MathHelper.clamp((speedNorm - 0.15f) / 0.6f, 0.0f, 1.0f)
                            + Math.min(0.8f, supersonic * 0.2f) + push * 0.7f) * lineStrength;
                float collapseStrength = (float) MathHelper.clamp(cfg.spaceCollapse, 0.0, 2.0);
                double mach = state.smoothedSpeedBps / Math.max(1.0, cfg.machSpeedBlocksPerSec);
                // Written so a NaN speed gives no collapse.
                if (collapseStrength > 0.01f && mach > COLLAPSE_FROM) {
                    float t = (float) Math.min(1.0, Math.log(mach / COLLAPSE_FROM) / Math.log(COLLAPSE_FULL / COLLAPSE_FROM));
                    // Eased out, so it is strong soon after the start: about 0.8 at Mach 9 000.
                    float level = 1.0f - (1.0f - t) * (1.0f - t) * (1.0f - t);
                    targetCollapse = level * collapseStrength;
                    float keep = 1.0f - COLLAPSE_HIDES * Math.min(1.0f, targetCollapse);
                    targetFisheye *= keep;
                    targetRadial *= keep;
                    kickBlur *= keep;
                }
                if (cfg.plasma && firstPerson && !Freecam.active()) targetPlasma = plasmaLevel(mach);
                Vec3d target = state.flightDir;
                Vec3d prevDir = motionDir;
                Vec3d next = motionDir == null ? target
                        : motionDir.add(target.subtract(motionDir).multiply(1.0 - Math.exp(-10.0 * dt)));
                // A direct reversal passes through zero; take the new direction then.
                motionDir = next.lengthSquared() < 1e-6 ? target : next.normalize();
                if (cfg.gVision && prevDir != null && !Freecam.active()) {
                    // For small steps the change over dt is the turn rate in radians a second, pointing into the turn.
                    Vec3d turn = motionDir.subtract(prevDir).multiply(1.0 / dt);
                    double sp = Math.min(1.0, state.smoothedSpeedBps / Math.max(10.0, cfg.machSpeedBlocksPerSec));
                    double load = turn.length() * (0.25 + 0.75 * Math.sqrt(Math.max(0.0, sp)));
                    double t = MathHelper.clamp((load - G_FROM) / (G_FULL - G_FROM), 0.0, 1.0);
                    float level = (float) (t * t * (3.0 - 2.0 * t)) * (firstPerson ? 1.0f : 0.5f);
                    // Toward the pilot's head is pulling: the body's up, BarrelRoll's while it steers.
                    Vec3d up = BarrelRoll.isEngaged() ? BarrelRoll.getUpVec()
                            : Vec3d.fromPolar(player.getPitch() - 90.0f, player.getYaw());
                    targetG = turn.dotProduct(up) >= 0.0 ? level : -level;
                }
            }
            // First person only, as the post pass's boom (FlightFx.renderPost).
            if (cfg.enableSonicBoomDistortion && client.options.getPerspective().isFirstPerson()) {
                // The punch moves the whole view, so it stays at most what intensity 1.5 gives.
                float intensity = (float) Math.min(1.5, MathHelper.clamp(cfg.sonicBoomIntensity, 0.0, 5.0));
                // On the boom's own clock, so the slow motion holds the punch back too.
                float secSinceBoom = FlightState.getLocalBoomClock();
                if (secSinceBoom >= 0.0f && secSinceBoom < 0.90f) {
                    if (secSinceBoom < 0.06f) {
                        targetFov -= 5.0f * intensity * (secSinceBoom / 0.06f);
                    } else {
                        float t = (secSinceBoom - 0.06f) / 0.84f;
                        targetFov += 14.0f * intensity * (1.0f - t) * (1.0f - t);
                    }
                } else {
                    targetFov -= 3.5f * intensity * FlightState.getLocalTransonicBuildup();
                }
            }
        }
        targetFov = MathHelper.clamp(targetFov, -12.0f, 80.0f);
        float fovStiffness = targetFov > dynamicFovOffset ? 14.0f : 6.0f;
        dynamicFovOffset += (targetFov - dynamicFovOffset) * (1.0f - (float) Math.exp(-fovStiffness * dt));
        if (Math.abs(dynamicFovOffset) < 0.02f) dynamicFovOffset = 0.0f;
        fisheyeAmount += (targetFisheye - fisheyeAmount) * (1.0f - (float) Math.exp(-6.0f * dt));
        if (fisheyeAmount < 0.002f) fisheyeAmount = 0.0f;
        radialAmount += (targetRadial - radialAmount) * (1.0f - (float) Math.exp(-6.0f * dt));
        if (radialAmount < 0.002f) radialAmount = 0.0f;
        collapseAmount += (targetCollapse - collapseAmount) * (1.0f - (float) Math.exp(-3.0f * dt));
        if (collapseAmount < 0.002f) collapseAmount = 0.0f;
        lineAmount += (targetLines - lineAmount) * (1.0f - (float) Math.exp(-4.0f * dt));
        if (lineAmount < 0.005f) lineAmount = 0.0f;
        plasmaAmount += (targetPlasma - plasmaAmount) * (1.0f - (float) Math.exp(-3.0f * dt));
        if (plasmaAmount < 0.003f) plasmaAmount = 0.0f;
        // Builds in about half a second and clears in about 0.8, like the eyes' blood supply.
        float gTime = Math.abs(targetG) > Math.abs(gAmount) ? 0.5f : 0.8f;
        gAmount += (targetG - gAmount) * (1.0f - (float) Math.exp(-dt / gTime));
        if (Math.abs(gAmount) < 0.003f) gAmount = 0.0f;
    }
}
