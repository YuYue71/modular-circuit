package tw.yuyue.origo.flight;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import tw.yuyue.origo.play.Freecam;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * World effects of the Elytra experience for every flying player the client sees: the comet plume (an outer dust
 * tail, a bright ion core and a glowing head), elytra wingtip contrails, Mach diamonds above Mach 1, the sonic boom
 * shockwave rings and the vapor cone at each whole Mach number; the trail glow; the local player's speed lines
 * (SpeedLines); and the full-screen pass for the local sonic boom, the speed fisheye, the radial blur and the
 * hyperspace jump (renderPost, HyperJump).
 * Past Mach 1 the plume, contrails, glow and diamonds keep growing with FlightState's surge, and with trail_color on
 * every trail point takes the Mach color of the speed it was laid at (StarColor), so a speed-up shows as a gradient.
 * With top_trail set to the lightning, jagged arcs crackle along the plume from the lightning's speed (emitLightning).
 * Speed and impact (user decision 2026-12-30): the supersonic Mach cone and the heat haze behind the plume bend the
 * view through them (FlightGl.drawRefractBatch, emitMachCone, emitHeatHaze), the hypersonic plasma glows at the nose
 * (emitPlasma), and renderPost hands the screen pass the plasma's edge glow, the G-force vision and the sonic boom's
 * slow motion echo.
 * From the speed where the trail turns white the flyer shines as a four pointed star (user request 2026-12-31;
 * star_glow, emitStar).
 * Sizes, strengths and counts are the user's effect lab tuning (2026-12-30) unless a comment says otherwise.
 *
 * While the hyperspace jump charges, rings form ahead of the player and are flown through (emitGateRings).
 * How: ten batches of camera-facing ribbons, billboards and rings from FlightState's trails, drawn by FlightGl with
 * FlightTextures at WorldRenderEvents.END. With an Iris shader pack the main depth buffer may not match the
 * composited image any more, so the depth test is off there and the effects draw over everything. The local
 * player's own plume, diamonds, plasma, cone and haze are skipped in first person, where they would fill the screen.
 * The trail bands start narrow at the live head (emitTrailRibbon), so they meet the round plume head without a step.
 * The head's light (the plume head, the plasma, the hypersonic diamonds) takes the speed's color with trail_color
 * (StarColor.head), and the boom's flash goes with its flyer (emitBoomFlash).
 * Depends on: FlightState, FlightGl, FlightTextures, FlightView, FlightConfig, HyperJump, Freecam; Iris API by
 * reflection when present.
 * Render thread only.
 */
public final class FlightFx {

    private static final int CONE_RADIAL_SEGMENTS = 36;
    private static final int RING_SEGMENTS = 40;
    /** cos (row 0) and sin (row 1) round a ring and round the vapor cone, worked out once instead of per ring. */
    private static final double[][] RING = circle(RING_SEGMENTS), CONE = circle(CONE_RADIAL_SEGMENTS);
    /** Most Mach diamonds in one wake (Mach 62), about 31 000 vertices, so a runaway speed cannot flood the batch. */
    private static final int MAX_DIAMONDS = 64;
    /** Spacing of the Mach diamonds against the original mod's: 0.54 times as far apart. */
    private static final double DIAMOND_SPACING = 0.54;
    /** Half width in blocks of the wingtip contrails, the same at any speed, age and place along them (user request
     *  2026-12-30: a contrail keeps its thickness). */
    private static final float CONTRAIL_WIDTH = 0.06f;
    /** Peak opacity of the sonic boom's shockwave rings, of their bright crest, and the flash's length in ms (user
     *  report 2026-12-30: the flash was hard to see; it was 350). */
    private static final float SHOCK_ALPHA = 0.38f, SHOCK_CREST = 0.9f;
    private static final long FLASH_MS = 650L;
    /**
     * The share of their light the Mach diamonds keep at hypersonic speed (user report 2026-12-30: white beads at full
     * light made the trail's outline uneven; then: the rings were too faint at 0.45).
     */
    private static final float DIAMOND_KNOT = 0.85f;
    /**
     * A Mach ring's radius and half thickness against the plume core's half width near the head (user requests
     * 2026-12-31: the rings were too big; a ring sits just outside the trail's main column, inside the glow, with only
     * a small gap, enough to show its outline; then a little smaller and thicker; then, from screenshots, still too far
     * from the column and too thin). Against a bright sky the pale outer tail hardly shows, so the column is the white
     * core, which shows out to about 0.68 of its half width; the ring's bright line spans about 0.45 of its half
     * thickness each way, from 0.75 to 1.25 core half widths, so a sliver of 0.02 to 0.05 blocks shows between them,
     * and the line is 0.14 blocks thick at Mach 1.2 up to 0.31 at Mach 3000, about twice what it was.
     */
    private static final double RING_AT = 1.0, RING_HALF = 0.55;
    /** The slow motion echo: how much of the last frame lingers at first, and its length in real seconds. */
    private static final float ECHO = 0.72f, ECHO_S = 0.5f;
    /** Trail glow width growth per unit of surge (user report 2026-12-30: too wide at speed; was 0.35). */
    private static final float GLOW_GROW = 0.12f;
    /**
     * Width growth per unit of surge of the plume's outer tail and of its hot core (user report 2026-12-31: the trail
     * must not be too thick, and at the top speeds thinner than the player's own glow; they were 0.84 and 0.38, which
     * made the outer tail wider than the trail glow from about Mach 3 and wider than the plume head by Mach 3000). The
     * outer tail now shows to about 0.6 of the glow's width at any speed, which leaves room for the Mach rings.
     */
    private static final float DUST_GROW = 0.09f, CORE_GROW = 0.14f;
    /**
     * How narrow a trail band starts at the live head, over how many of its half widths it widens, and the most blocks
     * that may take: a wide band still widening past the plume head read as a pinched neck behind the head (user
     * report 2026-12-30: the shape was not smooth; it was 0.3 over 2 half widths, up to 5 blocks at speed).
     */
    private static final float HEAD_TAPER = 0.45f;
    private static final double HEAD_SPAN = 2.0, HEAD_SPAN_MAX = 1.2;
    /** The bow shock (mach_cone): rows out from its nose and its share of noise bend. */
    private static final int CONE_ROWS = 8;
    private static final float CONE_NOISE = 0.4f;
    /**
     * The bow shock's shape (bowGrid; user request 2026-12-30: a wide, blunt angle, bigger, in front of the player):
     * its half angle far from the nose just past Mach 1 and from Mach 30, its nose radius, how far ahead of the center
     * its apex stands, its rim radius, the rim's growth per unit of surge and the most it reaches, in blocks.
     */
    private static final double BOW_WIDE = Math.toRadians(68.0), BOW_NARROW = Math.toRadians(56.0);
    private static final double BOW_NOSE = 1.2, BOW_STANDOFF = 1.4, BOW_RIM = 7.0, BOW_GROW = 2.2, BOW_MAX = 22.0;
    /** The bow shock's largest bend in screen heights (the haze's is FlightGl's 0.012), and its glow's top opacity. */
    private static final float BOW_BEND = 0.022f, BOW_GLOW = 0.32f;
    /** Scratch grid of one bow shock, rows by segments: positions, strengths and the bend's screen direction, the
     *  outward normals and each row's share of the rim radius. */
    private static final Vec3d[][] CONE_P = new Vec3d[CONE_ROWS + 1][CONE_RADIAL_SEGMENTS + 1];
    private static final Vec3d[][] BOW_N = new Vec3d[CONE_ROWS + 1][CONE_RADIAL_SEGMENTS + 1];
    private static final double[] BOW_OUT = new double[CONE_ROWS + 1];
    private static final float[][] CONE_A = new float[CONE_ROWS + 1][CONE_RADIAL_SEGMENTS + 1],
            CONE_X = new float[CONE_ROWS + 1][CONE_RADIAL_SEGMENTS + 1],
            CONE_Y = new float[CONE_ROWS + 1][CONE_RADIAL_SEGMENTS + 1];
    /** Where along the heat haze, as shares of its length, its strip has a cross line. */
    private static final double[] HAZE_AT = {0.0, 0.06, 0.15, 0.3, 0.5, 0.75, 1.0};
    /** The vapor cone's size against the original mod's, and its shells' length and opacity scales. */
    private static final float VAPOR_SIZE = 1.15f, VAPOR_LENGTH = 0.74f, VAPOR_ALPHA = 0.86f;

    private static final FlightGl.Batch BATCH = new FlightGl.Batch();
    /** Hyperspace jump: radius in blocks kept clear around the player's center in third person, the body and wings. */
    private static final float JUMP_CLEAR = 0.6f;
    /** HyperJump.uniforms' numbers for the screen pass, filled each frame. */
    private static final float[] JUMP = new float[14];
    /** Farthest the jump's center may sit from the screen's center, in screen heights (side on it runs to infinity). */
    private static final float JUMP_REACH = 3.0f;
    /** The flight direction the jump last centered on, kept for its exit after the flight has ended. */
    private static Vec3d jumpDir;
    /** The side the jump's center is on, 1 ahead or -1 behind, and whether this jump has picked it yet. */
    private static float jumpSide = 1.0f;
    private static boolean jumpSideSet;
    /** Real time the side last flipped, -1 for none in this jump. */
    private static long jumpFlipMs = -1L;
    /** How far past side on (cosine) the view must turn before the side flips, so it does not flicker there. */
    private static final float SIDE_MARGIN = 0.05f;

    /** cos (row 0) and sin (row 1) at n + 1 even steps round a circle, the last one back at the start. */
    private static double[][] circle(int n) {
        double[][] t = new double[2][n + 1];
        for (int i = 0; i <= n; i++) {
            double a = Math.PI * 2.0 * i / n;
            t[0][i] = Math.cos(a);
            t[1][i] = Math.sin(a);
        }
        return t;
    }

    // Cached optional Iris API reflection
    private static boolean irisChecked = false;
    private static Object irisApiInstance = null;
    private static Method irisInUseMethod = null;

    private static boolean isIrisShaderActive() {
        if (!irisChecked) {
            irisChecked = true;
            try {
                Class<?> apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                Method getInst = apiClass.getMethod("getInstance");
                irisApiInstance = getInst.invoke(null);
                irisInUseMethod = apiClass.getMethod("isShaderPackInUse");
            } catch (Throwable ignored) {
                irisApiInstance = null;
                irisInUseMethod = null;
            }
        }
        if (irisApiInstance != null && irisInUseMethod != null) {
            try {
                return Boolean.TRUE.equals(irisInUseMethod.invoke(irisApiInstance));
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    /**
     * One player with flight state, for one frame: its center, its trail with the live head (null under two points)
     * and whether it is the local player seen in first person. render builds these once and every pass reads them;
     * before, each pass rebuilt the trail of every player, five times a frame.
     */
    private record Flyer(PlayerEntity player, FlightState.PlayerFlightState state, Vec3d center,
                         List<FlightState.TrailPoint> pts, boolean localFirstPerson) {}

    /** This frame's flyers, cleared after the passes so no player is held on to. Render thread only. */
    private static final List<Flyer> FLYERS = new ArrayList<>();

    /** This frame's flyer of a player id, or null when that player is not among them. */
    private static Flyer flyer(UUID id) {
        for (Flyer f : FLYERS) if (f.player().getUuid().equals(id)) return f;
        return null;
    }

    public static void render(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientWorld world = context.world();
        if (world == null || client.player == null) {
            return;
        }

        FlightTextures.ensureInitialized();

        FlightConfig cfg = FlightConfig.get();
        MatrixStack matrices = context.matrixStack();
        Matrix4f projMat = context.projectionMatrix();
        Vec3d camPos = context.camera().getPos();
        Quaternionf camRot = context.camera().getRotation();
        float tickDelta = context.tickDelta();
        float timeSec = (world.getTime() + tickDelta) * 0.05f;
        long nowMs = System.currentTimeMillis();

        boolean isFirstPerson = client.options.getPerspective().isFirstPerson();
        // Under Iris the main depth buffer may not match the shaded image after its final composite, so the effects
        // skip the depth test there and always show.
        boolean depthTest = !isIrisShaderActive();

        // The main framebuffer holds the finished world image, vanilla or Iris shaded.
        client.getFramebuffer().beginWrite(false);

        // Vertices go to the GPU relative to the camera (putV), so the view matrix leaves the camera's translation
        // out. Absolute positions in float lose a quarter block at 4 million blocks and two at the world border, and
        // the cruise reaches both, which shook and scattered every effect near the camera.
        origin = camPos;
        Matrix4f mvMat = new Matrix4f(matrices.peek().getPositionMatrix());
        // The star-colored passes draw with the gray textures (FlightTextures), so the tint does not turn them green.
        boolean neutral = cfg.trailColor;
        boolean plumeOn = cfg.enableJetPlume, contrailsOn = cfg.enableWingtipContrails;

        FLYERS.clear();
        for (PlayerEntity player : world.getPlayers()) {
            FlightState.PlayerFlightState state = FlightState.getState(player.getUuid());
            if (state == null) continue;
            Vec3d center = getInterpolatedCenter(player, tickDelta);
            List<FlightState.TrailPoint> pts = state.trail.isEmpty() ? null : buildInterpolatedTrail(state, center, nowMs);
            if (pts != null && pts.size() < 2) pts = null;
            FLYERS.add(new Flyer(player, state, center, pts, player == client.player && isFirstPerson));
        }

        // PASS 0: the refraction of the bow shocks and the heat haze, before the other passes, so it bends only the
        // world behind them (user report 2026-12-30: drawn after the trail, the haze bent the trail too, which looked
        // broken just behind the player)
        if (cfg.machCone) {
            BATCH.clear();
            for (Flyer f : FLYERS) {
                FlightState.PlayerFlightState s = f.state();
                if (!s.active || f.localFirstPerson()) continue;
                if (s.lastMach >= 1.0 && s.superFade > 0.02f)
                    emitMachCone(BATCH, camPos, mvMat, f.center(), s.flightDir, s.lastMach, s.surge, s.superFade, timeSec);
            }
            FlightGl.drawRefractBatch(BATCH, projMat, mvMat, FlightTextures.refractGlId(), depthTest, BOW_BEND);
        }
        if (cfg.heatHaze) {
            BATCH.clear();
            for (Flyer f : FLYERS) {
                FlightState.PlayerFlightState s = f.state();
                if (!s.active || f.localFirstPerson()) continue;
                if (f.pts() != null && s.speedFactor > 0.05f) {
                    float push = FlightView.accelLevel(s);
                    // The local player's fireworks are known; for others a climbing speed stands for them.
                    boolean burning = f.player() == client.player ? FlightView.fireworkBoosting() || s.isRiptide : push > 0.2f;
                    float speedF = Math.min(1.0f, s.speedFactor);
                    float level = Math.min(1.0f, speedF * (burning ? 0.85f : 0.3f + 0.5f * Math.min(1.0f, push))
                            + 0.3f * Math.min(1.0f, s.surge / 4.0f));
                    emitHeatHaze(BATCH, camPos, camRot, f.pts(), level, s.surge, s.speedFactor, timeSec);
                }
            }
            FlightGl.drawRefractBatch(BATCH, projMat, mvMat, FlightTextures.refractGlId(), depthTest);
        }

        // PASS 1: the plume's feathery outer dust tail (alpha blend)
        BATCH.clear();
        if (plumeOn) for (Flyer f : FLYERS) {
            if (f.pts() == null || f.localFirstPerson()) continue;
            emitCometOuterDustTail(BATCH, camPos, f.pts(), nowMs, timeSec, f.state().isRiptide, f.state().surge,
                    f.state().active);
        }
        FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.cometTailGlId(neutral), false, depthTest);

        // PASS 2: the plume's bright ion core (additive)
        BATCH.clear();
        if (plumeOn) for (Flyer f : FLYERS) {
            if (f.pts() == null || f.localFirstPerson()) continue;
            emitCometCoreIonTail(BATCH, camPos, f.pts(), nowMs, timeSec, f.state().isRiptide, f.state().surge,
                    f.state().active);
        }
        FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.cometTailGlId(neutral), true, depthTest);

        // PASS 2b: Trail glow (Additive): a wide faint band of the trail color around the plume and the contrails
        float glow = (float) MathHelper.clamp(cfg.trailGlow, 0.0, 2.0);
        if (glow > 0.01f) {
            BATCH.clear();
            for (Flyer f : FLYERS) {
                boolean plume = plumeOn && !f.localFirstPerson();
                if (f.pts() == null || (!plume && !contrailsOn)) continue;
                emitTrailGlow(BATCH, camPos, f.pts(), nowMs, f.state().surge, glow, plume, contrailsOn,
                        f.localFirstPerson(), f.state().isRiptide, f.state().active);
            }
            FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.glowGlId(neutral), true, depthTest);
        }

        // PASS 3: the plume's soft glowing head, facing the camera, and the sonic boom's flash (additive)
        BATCH.clear();
        if (plumeOn) for (Flyer f : FLYERS) {
            FlightState.PlayerFlightState s = f.state();
            if (!s.active || s.speedFactor <= 0.04f || f.localFirstPerson()) continue;
            emitCometHeadComa(BATCH, f.center(), camRot, s.speedFactor, s.superFade, s.isRiptide, s.surge,
                    s.smoothedSpeedBps, nowMs);
        }
        // The flash goes with its flyer (user report 2026-12-30: left at the boom's spot, which the flyer passes within
        // a few frames, it was hard to see); in first person the screen pass flashes instead.
        if (cfg.enableShockwave) for (FlightState.ShockwaveRing ring : FlightState.getShockwaves()) {
            if (!ring.flash) continue;
            Flyer owner = flyer(ring.owner);
            if (owner != null && owner.localFirstPerson()) continue;
            emitBoomFlash(BATCH, owner != null ? owner.center() : ring.origin, ring, camRot, nowMs);
        }
        FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.comaGlId(neutral), true, depthTest);

        // PASS 3b: the hypersonic plasma at the nose and the bow shock's glow (additive), on the gray head texture for
        // their own colors
        BATCH.clear();
        if (cfg.plasma) for (Flyer f : FLYERS) {
            FlightState.PlayerFlightState s = f.state();
            if (!s.active || f.localFirstPerson()) continue;
            float level = FlightView.plasmaLevel(s.lastMach) * s.superFade;
            if (level > 0.01f) {
                emitPlasma(BATCH, f.center(), s.flightDir, camRot, level, s.surge,
                        s.smoothedSpeedBps, nowMs, f.player().getUuid().hashCode());
                if (cfg.machCone) emitBowGlow(BATCH, camPos, f.center(), s.flightDir, s.lastMach, s.surge, level,
                        s.smoothedSpeedBps, nowMs);
            }
        }
        FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.comaGlId(true), true, depthTest);

        // PASS 4: Elytra Wingtip Contrails (Alpha Blend)
        BATCH.clear();
        if (contrailsOn) for (Flyer f : FLYERS) {
            if (f.pts() == null) continue;
            emitWingtipContrails(BATCH, camPos, f.pts(), nowMs, f.localFirstPerson(), f.state().surge);
        }
        FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.glowGlId(neutral), false, depthTest);

        // PASS 4b: Lightning arcs (Additive), only with top_trail on the lightning and past its speed; drawn after the
        // other trail passes so the wide hyperspeed plume does not bury them
        BATCH.clear();
        if (plumeOn) for (Flyer f : FLYERS) {
            if (f.pts() == null || f.localFirstPerson()) continue;
            if (StarColor.lightningLevel(f.state().smoothedSpeedBps) <= 0.0f) continue;
            emitLightning(BATCH, camPos, f.pts(), nowMs, f.player().getUuid().hashCode(), f.state().surge);
        }
        FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.glowGlId(true), true, depthTest);

        // PASS 5: Mach diamonds and the sonic boom's shockwave rings (additive)
        BATCH.clear();
        if (cfg.enableMachDiamonds) for (Flyer f : FLYERS) {
            FlightState.PlayerFlightState s = f.state();
            if (!s.active || s.superFade <= 0.02f || f.localFirstPerson()) continue;
            Vec3d forward = s.flightDir;
            Vec3d right = FlightState.buildRightAxis(forward);
            Vec3d up = forward.crossProduct(right).normalize();
            emitMachDiamonds(BATCH, f.center(), forward, right, up, s.speedFactor, s.superFade, timeSec, s.surge,
                    (float) s.lastMach, s.smoothedSpeedBps, nowMs);
        }
        if (cfg.enableShockwave) {
            for (FlightState.ShockwaveRing ring : FlightState.getShockwaves()) {
                float progress = FlightState.ringAgeMs(ring, nowMs) / (ring.durationSec * 1000.0f);
                if (progress < 0.0f || progress >= 1.0f) continue;

                float eased = 1.0f - (1.0f - progress) * (1.0f - progress);
                float radius = 0.85f + eased * ring.maxRadius;
                float thickness = MathHelper.lerp(progress, 0.95f, 0.22f);
                float alpha = (1.0f - progress) * (1.0f - progress) * SHOCK_ALPHA;

                Vec3d right = FlightState.buildRightAxis(ring.axis);
                Vec3d up = ring.axis.crossProduct(right).normalize();
                emitOpticalRing(BATCH, ring.origin, right, up, radius, thickness,
                        0.72f, 0.92f, 1.0f, alpha);
                // The front of the wave: a thin bright crest at the band's outer edge, so the ring reads as a hard
                // shock and not a soft glow (user request 2026-12-30: more impact).
                float crest = (float) Math.pow(1.0f - progress, 1.5) * SHOCK_CREST;
                emitOpticalRing(BATCH, ring.origin, right, up, radius + thickness * 0.8f, 0.10f + thickness * 0.12f,
                        0.88f, 0.97f, 1.0f, crest);
            }
        }
        FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.glowGlId(false), true, depthTest);

        // PASS 5a: the hyperspace jump's rings, flown through (additive)
        float gates = HyperJump.ringLevel();
        Flyer self = flyer(client.player.getUuid());
        if (gates > 0.01f && self != null && self.state().active) {
            BATCH.clear();
            emitGateRings(BATCH, camPos, self.center(), FlightView.motionDir() != null ? FlightView.motionDir() : self.state().flightDir,
                    projMat.m11(), gates, HyperJump.ringClock(), self.state().surge, self.localFirstPerson());
            FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.glowGlId(true), true, depthTest);
        }

        // PASS 5b: the star glow over the whole flyer (additive)
        if (cfg.starGlow) {
            BATCH.clear();
            for (Flyer f : FLYERS) {
                FlightState.PlayerFlightState s = f.state();
                if (!s.active || f.localFirstPerson()) continue;
                float level = StarColor.whiteLevel(s.smoothedSpeedBps);
                if (level > 0.01f) emitStar(BATCH, camPos, camRot, projMat.m11(), f.center(), level, s.smoothedSpeedBps, nowMs);
            }
            FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.starGlId(), true, depthTest);
        }

        // PASS 6: the vapor cone (alpha blend), fainter in the local first person view
        if (cfg.enableVaporCone) {
            BATCH.clear();
            for (Flyer f : FLYERS) {
                FlightState.PlayerFlightState s = f.state();
                if (!s.active || s.vaporFade <= 0.02f) continue;
                Vec3d forward = s.flightDir;
                Vec3d right = FlightState.buildRightAxis(forward);
                Vec3d up = forward.crossProduct(right).normalize();
                float alphaScale = f.localFirstPerson() ? 0.4f : 1.0f;
                emitTexturedVaporCone(BATCH, f.center(), forward, right, up, (float) s.lastMach,
                        s.vaporFade * alphaScale, timeSec);
            }
            FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.vaporGlId(), false, depthTest);
        }

        FLYERS.clear();

        // PASS 7: The local player's speed lines (Alpha Blend); SpeedLines clears its pool once they fade out.
        BATCH.clear();
        FlightState.PlayerFlightState local = FlightState.getState(client.player.getUuid());
        Vec3d motion = FlightView.motionDir();
        float lines = FlightView.speedLines();
        SpeedLines.emit(BATCH, camPos, motion == null || local == null ? 0.0f : lines, motion,
                local == null ? 0.0 : local.smoothedSpeedBps, local == null ? 0.0f : FlightView.accelLevel(local));
        FlightGl.draw3dBatch(BATCH, projMat, mvMat, FlightTextures.glowGlId(false), false, depthTest);
    }

    /**
     * Full-screen pass: the sonic boom distortion during the Mach 1 crossing (0.95 s) and the transonic build-up,
     * the speed fisheye and the speed radial blur; nothing is drawn when all of them are at rest.
     * The blur streams out from the crosshair with a clear core around it (user decision 2026-12-30), not from the
     * point the flight heads to: the smoothed flight direction lags the view in turns and 360 degree flight, which
     * slid the clear core off the aim. The flight direction still decides how much: the blur fades out as it leaves
     * the front, as when free look turns the camera sideways, since streams from the aim would then point wrong.
     * The boom runs on its own clock (FlightState.getLocalBoomClock), slowed at first with boom_slowmo, which also
     * lets the shown frame linger for ECHO_S seconds of real time, in either view; the plasma glow and the G-force
     * vision come from FlightView, the hyperspace jump from HyperJump, in either view (user request 2026-12-31: in
     * place of the space collapse, which had both).
     */
    public static void renderPost(WorldRenderContext context) {
        FlightConfig cfg = FlightConfig.get();
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return;
        // The boom's screen part is first person only (user decision 2026-12-30): in third person the camera sits
        // behind the player, and a shaking, rippling view of one's own back reads as a broken screen.
        boolean boomOn = cfg.enableSonicBoomDistortion && cfg.sonicBoomIntensity > 0.01
                && client.options.getPerspective().isFirstPerson();
        float secSinceBoom = FlightState.getLocalBoomClock();
        boolean boomActive = boomOn && secSinceBoom >= 0.0f && secSinceBoom < 0.95f;
        float plasma = FlightView.plasma();
        // The first person plasma glow takes the color the plasma has (emitPlasma).
        if (plasma > 0.001f && client.player != null) {
            FlightState.PlayerFlightState local = FlightState.getState(client.player.getUuid());
            plasmaColor(cfg.trailColor && local != null, local == null ? 0.0 : local.smoothedSpeedBps,
                    System.currentTimeMillis(), 0.15f, 1.0f, 0.42f, 0.14f, TINT);
        }
        float gForce = FlightView.gForce();
        // The slow motion's echo: strong for its first 0.15 s, gone by ECHO_S.
        float realSince = FlightState.getLocalSecondsSinceBoom();
        float echo = cfg.boomSlowmo && realSince >= 0.0f && realSince < ECHO_S
                ? ECHO * (1.0f - (float) smoothstep(0.15, ECHO_S, realSince)) : 0.0f;
        float buildup = boomOn ? FlightState.getLocalTransonicBuildup() : 0.0f;
        float fisheye = FlightView.fisheye();
        float radial = FlightView.radialBlur();
        Vec3d motion = FlightView.motionDir();
        // Under 0.02 the stretch is below a pixel; skipping it spares slow flight the frame copy.
        if (motion == null || radial < 0.02f) radial = 0.0f;
        if (radial > 0.001f) {
            // w = 0: a direction, so the camera translation drops out.
            Vector4f p = new Vector4f((float) motion.x, (float) motion.y, (float) motion.z, 0.0f);
            context.matrixStack().peek().getPositionMatrix().transform(p);
            // The view looks down -Z: facing is the cosine between the flight and the view.
            float facing = -p.z;
            float t = MathHelper.clamp((facing - 0.15f) / 0.4f, 0.0f, 1.0f);
            radial *= t * t * (3.0f - 2.0f * t);
        }
        // Hyperspace jump: centered where the flight direction meets the screen, or looking back where the way
        // behind does (user report 2026-12-31: centered on the screen it turned with the view under Freecam, and
        // ahead and behind looked the same); in third person (or Freecam) the local player stays clear where it shows.
        boolean jumpOn = HyperJump.visible();
        float jumpX = 0.5f, jumpY = 0.5f, clearX = 0.0f, clearY = 0.0f, clearR = 0.0f;
        if (jumpOn) {
            HyperJump.uniforms(JUMP);
            Vec3d dir = FlightView.motionDir();
            if (dir != null) jumpDir = dir;
            else if (jumpDir == null && client.player != null) jumpDir = client.player.getRotationVec(context.tickDelta());
            if (jumpDir != null) jumpCenter(context, jumpDir);
            else {
                JUMP[10] = 1.0f;
                JUMP[11] = 1.0f;
            }
            jumpX = JUMP_AT[0];
            jumpY = JUMP_AT[1];
            if (client.player != null && (!client.options.getPerspective().isFirstPerson() || Freecam.active())) {
                Vec3d at = getInterpolatedCenter(client.player, context.tickDelta()).subtract(context.camera().getPos());
                Vector4f v = new Vector4f((float) at.x, (float) at.y, (float) at.z, 1.0f);
                context.matrixStack().peek().getPositionMatrix().transform(v);
                float depth = -v.z;
                if (depth >= 0.5f) {
                    context.projectionMatrix().transform(v);
                    float x = 0.5f + 0.5f * v.x / v.w, y = 0.5f + 0.5f * v.y / v.w;
                    if (x >= -0.2f && x <= 1.2f && y >= -0.2f && y <= 1.2f) {
                        clearX = x;
                        clearY = y;
                        // m11 is 1 / tan(fov / 2): a radius at this depth over the screen's height.
                        clearR = 0.5f * JUMP_CLEAR * context.projectionMatrix().m11() / depth;
                    }
                }
            }
        } else {
            jumpDir = null;
            jumpSideSet = false;
            jumpFlipMs = -1L;
        }
        if (!boomActive && buildup <= 0.01f && fisheye <= 0.001f && radial <= 0.001f && !jumpOn
                && plasma <= 0.001f && Math.abs(gForce) <= 0.001f && echo <= 0.001f) {
            FlightGl.resetEcho();
            return;
        }
        float rippleTime = boomActive ? (secSinceBoom / 0.95f) : 2.0f;
        float intensity = boomOn ? (float) MathHelper.clamp(cfg.sonicBoomIntensity, 0.0, 5.0) : 0.0f;
        float timeSec = (client.world.getTime() + context.tickDelta()) * 0.05f;
        // A jump that has nothing to show leaves JUMP at zero (strength 0 in JumpB keeps the pass's jump off).
        if (!jumpOn) java.util.Arrays.fill(JUMP, 0.0f);
        FlightGl.renderSonicBoomPost(intensity, rippleTime, timeSec, boomActive ? 0.0f : buildup, fisheye,
                Math.max(0.0f, radial), 0.5f, 0.5f, jumpX, jumpY, clearX, clearY, clearR, JUMP, plasma, TINT, gForce,
                echo);
    }

    /** The jump's center for this frame (frame coordinates, y up), written by jumpCenter. */
    private static final float[] JUMP_AT = {0.5f, 0.5f};

    /**
     * Where the flight direction dir meets the screen, into JUMP_AT, with JUMP[10] the side the view looks (1 ahead,
     * -1 back, centering on the way behind) and JUMP[11] the jump's strength there, which dips for a moment when the
     * side flips. A direction is a point at infinity (w = 0), so the camera's translation drops out and the
     * projection's divide by -z gives its place; side on that runs off to infinity, so the center is held within
     * JUMP_REACH, where the lines stream across the screen almost in parallel. Side on it stays at full strength (user
     * report 2026-12-31: faded out there, the tunnel vanished in a side view with free look); the side flips only
     * SIDE_MARGIN past side on, and the dip covers the lines and the tunnel taking a new pattern round the new center.
     */
    private static void jumpCenter(WorldRenderContext context, Vec3d dir) {
        Vector4f d = new Vector4f((float) dir.x, (float) dir.y, (float) dir.z, 0.0f);
        context.matrixStack().peek().getPositionMatrix().transform(d);
        float len = (float) Math.sqrt(d.x * d.x + d.y * d.y + d.z * d.z);
        // The view looks down -Z: facing is the cosine between the flight and the view.
        float facing = len > 1e-6f ? -d.z / len : 1.0f;
        long now = System.currentTimeMillis();
        if (!jumpSideSet) {
            jumpSide = facing >= 0.0f ? 1.0f : -1.0f;
            jumpSideSet = true;
        } else if (jumpSide * facing < -SIDE_MARGIN) {
            jumpSide = -jumpSide;
            jumpFlipMs = now;
        }
        float side = jumpSide;
        d.mul(side);
        if (-d.z < 1e-4f * Math.max(len, 1e-6f)) d.z = -1e-4f * Math.max(len, 1e-6f);
        d.w = 0.0f;
        context.projectionMatrix().transform(d);
        float x = 0.5f + 0.5f * d.x / d.w, y = 0.5f + 0.5f * d.y / d.w;
        MinecraftClient client = MinecraftClient.getInstance();
        float aspect = (float) client.getWindow().getFramebufferWidth() / Math.max(1, client.getWindow().getFramebufferHeight());
        float dx = (x - 0.5f) * aspect, dy = y - 0.5f;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist > JUMP_REACH) {
            dx *= JUMP_REACH / dist;
            dy *= JUMP_REACH / dist;
        }
        JUMP_AT[0] = 0.5f + dx / aspect;
        JUMP_AT[1] = 0.5f + dy;
        JUMP[10] = side;
        JUMP[11] = jumpFlipMs < 0L ? 1.0f : 0.35f + 0.65f * (float) smoothstep(0.0, 0.3, (now - jumpFlipMs) / 1000.0);
    }

    private static List<FlightState.TrailPoint> buildInterpolatedTrail(
            FlightState.PlayerFlightState state,
            Vec3d interpCenter,
            long nowMs
    ) {
        List<FlightState.TrailPoint> result = new ArrayList<>(state.trail.size() + 1);
        Vec3d forward = state.flightDir;

        if (state.active) {
            Vec3d leftWing;
            Vec3d rightWing;
            if (state.isElytra && state.exactLeftWingtip != null && state.exactRightWingtip != null
                    && (nowMs - state.exactWingtipTimeMs) < 150L) {
                leftWing = state.exactLeftWingtip;
                rightWing = state.exactRightWingtip;
            } else {
                Vec3d right = FlightState.buildRightAxis(forward);
                Vec3d up = forward.crossProduct(right).normalize();
                double wingSpan = state.isElytra ? 1.18 : 0.48;
                Vec3d wingBase = interpCenter.add(forward.multiply(-0.48)).add(up.multiply(0.10));
                leftWing = wingBase.add(right.multiply(-wingSpan));
                rightWing = wingBase.add(right.multiply(wingSpan));
            }
            result.add(new FlightState.TrailPoint(
                    interpCenter, leftWing, rightWing,
                    state.speedFactor, state.superFade, state.isElytra, nowMs, state.smoothedSpeedBps
            ));
        }

        for (FlightState.TrailPoint tp : state.trail) {
            if (state.active && tp.center.subtract(interpCenter).dotProduct(forward) > -0.15) {
                continue;
            }
            result.add(tp);
        }
        return result;
    }

    /**
     * The plume's glowing head: a wide glow and a brighter core facing the camera. With trail_color both take the
     * speed's color without the heat of fresh trail (StarColor.head; user report 2026-12-30: the head stayed white
     * whatever the speed), the core a little whiter.
     */
    private static void emitCometHeadComa(
            FlightGl.Batch batch,
            Vec3d center, Quaternionf camRot,
            float speedF, float superF, boolean isRiptide, float surge, double speedBps, long nowMs
    ) {
        float s = MathHelper.clamp(isRiptide ? Math.max(speedF, 0.30f) : speedF, 0.0f, 1.4f);
        boolean colored = FlightConfig.get().trailColor;

        float outerRadius = MathHelper.lerp(Math.min(1.0f, s), 0.70f, 1.65f) + superF * 0.35f + surge * 0.30f;
        float outerAlpha = Math.min(0.85f, MathHelper.lerp(Math.min(1.0f, s), 0.14f, 0.48f) + superF * 0.16f + surge * 0.05f);
        if (colored) StarColor.head(speedBps, nowMs, 0.1f, 0.30f, 0.88f, 1.00f, C0);
        else setColor(C0, 0.30f, 0.88f, 1.00f);
        emitBillboardQuad(batch, center, camRot, outerRadius, C0[0], C0[1], C0[2], outerAlpha);

        float coreRadius = MathHelper.lerp(Math.min(1.0f, s), 0.38f, 0.92f) + superF * 0.18f + surge * 0.15f;
        float coreAlpha = Math.min(0.95f, MathHelper.lerp(Math.min(1.0f, s), 0.18f, 0.62f) + superF * 0.20f + surge * 0.05f);
        if (colored) StarColor.head(speedBps, nowMs, 0.45f, 0.85f, 0.98f, 1.00f, C0);
        else setColor(C0, 0.85f, 0.98f, 1.00f);
        emitBillboardQuad(batch, center, camRot, coreRadius, C0[0], C0[1], C0[2], coreAlpha);
    }

    /** Scratch colors of a segment's two ends, and of the head's light; render thread only. */
    private static final float[] C0 = new float[3], C1 = new float[3], TINT = new float[3];

    private static void setColor(float[] out, float r, float g, float b) {
        out[0] = r;
        out[1] = g;
        out[2] = b;
    }

    /**
     * A trail point's Mach color (StarColor: the given color turned to wind white below Mach 6) with whiten for hot
     * cores and vapor, seen at nowMs for the rainbow; the given color as it is with trail_color off.
     */
    private static void trailColor(FlightState.TrailPoint p, long nowMs, float whiten, float r, float g, float b,
                                   float[] out) {
        if (FlightConfig.get().trailColor) StarColor.rgb(p.speedBps, p.timeMs, nowMs, whiten, r, g, b, out);
        else setColor(out, r, g, b);
    }

    /**
     * Trail glow: a wide, faint additive band of the trail color around the plume and each contrail, like light
     * bleeding round a bright streak; strength is the trail_glow setting, and it widens and brightens with surge.
     */
    private static void emitTrailGlow(
            FlightGl.Batch batch, Vec3d camPos, List<FlightState.TrailPoint> pts, long nowMs,
            float surge, float strength, boolean plume, boolean contrails, boolean localFirstPerson, boolean isRiptide,
            boolean live
    ) {
        int n = pts.size();
        float grow = 1.0f + GLOW_GROW * surge;
        float bright = Math.min(1.5f, 1.0f + 0.15f * surge);
        // Under the lightning the glow drops to a seventh, so its white arcs stand out of the wide plume.
        strength *= 1.0f - 0.86f * StarColor.lightningLevel(pts.get(0).speedBps);
        for (int i = 0; i < n - 1; i++) {
            FlightState.TrailPoint a = pts.get(i);
            FlightState.TrailPoint b = pts.get(i + 1);
            float frac0 = (float) i / (n - 1);
            float frac1 = (float) (i + 1) / (n - 1);
            float age0 = MathHelper.clamp(1.0f - (nowMs - a.timeMs) / 1000.0f, 0.0f, 1.0f);
            float age1 = MathHelper.clamp(1.0f - (nowMs - b.timeMs) / 1000.0f, 0.0f, 1.0f);
            trailColor(a, nowMs, 0.1f, 0.45f, 0.80f, 1.00f, C0);
            trailColor(b, nowMs, 0.1f, 0.45f, 0.80f, 1.00f, C1);
            if (plume) {
                float s0 = isRiptide ? Math.max(a.speedFactor, 0.30f) : a.speedFactor;
                float s1 = isRiptide ? Math.max(b.speedFactor, 0.30f) : b.speedFactor;
                // Narrower than before (user report 2026-12-30: too wide): 0.30 + 0.75 s, was 0.45 + 1.10 s.
                float w0 = (0.30f + Math.min(1.25f, s0) * 0.75f) * grow * (1.0f + frac0 * 0.66f) * age0;
                float w1 = (0.30f + Math.min(1.25f, s1) * 0.75f) * grow * (1.0f + frac1 * 0.66f) * age1;
                float a0 = Math.min(0.8f, Math.min(1.0f, s0) * 0.30f * strength * bright * (float) Math.pow(1.0f - frac0, 1.3) * age0);
                float a1 = Math.min(0.8f, Math.min(1.0f, s1) * 0.30f * strength * bright * (float) Math.pow(1.0f - frac1, 1.3) * age1);
                if (a0 >= 0.004f || a1 >= 0.004f)
                    emitTrailRibbon(batch, camPos, live && i == 0, a.center, b.center, w0, w1, C0, a0, C1, a1, frac0, frac1);
            }
            if (contrails && (!localFirstPerson || i >= 2)) {
                float w0 = (0.10f + Math.min(1.2f, a.speedFactor) * 0.30f) * grow * (1.0f - frac0 * 0.5f) * age0;
                float w1 = (0.10f + Math.min(1.2f, b.speedFactor) * 0.30f) * grow * (1.0f - frac1 * 0.5f) * age1;
                float a0 = Math.min(0.8f, Math.min(1.0f, 0.18f + a.speedFactor * 0.82f) * 0.32f * strength * bright * (1.0f - frac0) * age0);
                float a1 = Math.min(0.8f, Math.min(1.0f, 0.18f + b.speedFactor * 0.82f) * 0.32f * strength * bright * (1.0f - frac1) * age1);
                if (a0 >= 0.004f || a1 >= 0.004f) {
                    emitRibbon(batch, camPos, a.leftWing, b.leftWing, w0, w1, C0[0], C0[1], C0[2], a0, C1[0], C1[1], C1[2], a1, frac0, frac1);
                    emitRibbon(batch, camPos, a.rightWing, b.rightWing, w0, w1, C0[0], C0[1], C0[2], a0, C1[0], C1[1], C1[2], a1, frac0, frac1);
                }
            }
        }
    }

    /** Lightning arcs per trail, samples along each, and the first sample's spacing in blocks. */
    private static final int BOLTS = 8, BOLT_SAMPLES = 54;
    private static final double BOLT_STEP = 0.8;
    /** Growth of the spacing per sample: about 300 blocks of trail in all, fine near the player, coarse far off. */
    private static final double BOLT_GROWTH = 1.06;
    /** Milliseconds one arc shape lasts before it jumps to a new one. */
    private static final long BOLT_FRAME_MS = 44L;
    /** Share of the frames an arc skips. */
    private static final float BOLT_SKIP = 0.28f;
    /** An arc's distance from the trail's axis and its core's half width at the first sample, in blocks. */
    private static final double BOLT_RADIUS = 0.28, BOLT_WIDTH = 0.014;
    /** Arc colors: the hot core and the blue glow round it. */
    private static final float[] BOLT_CORE = {0.92f, 0.97f, 1.00f}, BOLT_GLOW = {0.35f, 0.60f, 1.00f};

    /**
     * Blue lightning (top_trail, user request 2026-12-30): BOLTS jagged arcs along the trail from the player back,
     * each on its own side of the trail and pushed out to about the edge of the plume core, then sideways at random,
     * with now and then a short fork. The spacing grows with the distance (BOLT_GROWTH), so the arcs look the same at
     * any speed although trail points lie thousands of blocks apart then. Every BOLT_FRAME_MS each arc takes a new
     * shape and side and some frames skip an arc, so it crackles. Strength follows StarColor.lightningLevel of the
     * speed each stretch was laid at, and its age.
     * Size: the arcs keep BOLT_RADIUS from the axis, widening along the trail and with surge as the plume core does,
     * and a thin BOLT_WIDTH; the effect lab tuning (user, 2026-12-30) set them closer and thinner than the plume
     * core's half width they followed before (0.625 and 0.06 blocks), with more arcs that crackle faster.
     */
    private static void emitLightning(FlightGl.Batch batch, Vec3d camPos, List<FlightState.TrailPoint> pts, long nowMs,
                                      int seed, float surge) {
        float coreGrow = 1.0f + 0.25f * surge;
        float thick = 1.0f + 0.12f * surge;
        long frame = Math.floorDiv(nowMs, BOLT_FRAME_MS);
        for (int bolt = 0; bolt < BOLTS; bolt++) {
            long key = (long) seed * 31 + bolt;
            float on = StarColor.hash01(key, frame);
            if (on < BOLT_SKIP) continue;
            float flicker = 0.65f + 0.35f * on;
            double side = StarColor.hash01(key, frame + 7) * Math.PI * 2.0;
            Vec3d prev = pts.get(0).center;
            float prevAlpha = flicker * StarColor.lightningLevel(pts.get(0).speedBps);
            double step = BOLT_STEP;
            int seg = 0;
            double along = 0.0;
            for (int j = 1; j <= BOLT_SAMPLES; j++) {
                // Walk step blocks on along the trail from where the last sample was.
                double left = step;
                while (seg < pts.size() - 1) {
                    double len = pts.get(seg + 1).center.distanceTo(pts.get(seg).center);
                    if (along + left <= len) { along += left; left = 0; break; }
                    left -= len - along;
                    along = 0.0;
                    seg++;
                }
                if (seg >= pts.size() - 1) break;
                FlightState.TrailPoint a = pts.get(seg), b = pts.get(seg + 1);
                double len = b.center.distanceTo(a.center);
                if (len < 1e-6) break;
                double t = along / len;
                Vec3d dir = b.center.subtract(a.center).multiply(1.0 / len);
                Vec3d base = a.center.add(dir.multiply(along));
                double speed = MathHelper.lerp(t, a.speedBps, b.speedBps);
                long laid = (long) MathHelper.lerp(t, (double) a.timeMs, (double) b.timeMs);

                Vec3d right = FlightState.buildRightAxis(dir);
                Vec3d up = dir.crossProduct(right).normalize();
                // The arc's distance out, widening along the trail and with surge.
                double frac = (seg + t) / (pts.size() - 1);
                double radius = BOLT_RADIUS * (1.0 + frac * 0.45) * coreGrow
                        * (0.8 + 0.7 * StarColor.hash01(key + j * 31337L, frame));
                double angle = side + (StarColor.hash01(key + j * 7L, frame + 3) - 0.5) * 1.2;
                double amp = Math.max(step * 0.5, radius * 0.3);
                Vec3d point = base
                        .add(right.multiply(Math.cos(angle) * radius + (StarColor.hash01(key + j * 7919L, frame) * 2.0 - 1.0) * amp))
                        .add(up.multiply(Math.sin(angle) * radius + (StarColor.hash01(key - j * 104729L, frame) * 2.0 - 1.0) * amp));

                float age = MathHelper.clamp(1.0f - (nowMs - laid) / 900.0f, 0.0f, 1.0f);
                float tail = (float) Math.pow(1.0 - (double) j / BOLT_SAMPLES, 0.94);
                float alpha = flicker * StarColor.lightningLevel(speed) * age * tail;
                float core = (float) (BOLT_WIDTH * Math.sqrt(step / BOLT_STEP)) * thick;
                if (alpha > 0.004f || prevAlpha > 0.004f) {
                    emitRibbon(batch, camPos, prev, point, core * 2.8f, core * 2.8f,
                            BOLT_GLOW[0], BOLT_GLOW[1], BOLT_GLOW[2], prevAlpha * 0.6f,
                            BOLT_GLOW[0], BOLT_GLOW[1], BOLT_GLOW[2], alpha * 0.6f, 0.0f, 1.0f);
                    emitRibbon(batch, camPos, prev, point, core, core,
                            BOLT_CORE[0], BOLT_CORE[1], BOLT_CORE[2], prevAlpha,
                            BOLT_CORE[0], BOLT_CORE[1], BOLT_CORE[2], alpha, 0.0f, 1.0f);
                    // Now and then a short fork off to the side, thinner and fainter.
                    if (j > 1 && StarColor.hash01(key ^ (j * 0x2545F4914F6CDD1DL), frame) < 0.24f) {
                        Vec3d out = right.multiply(StarColor.hash01(key + j, frame + 1) * 2.0 - 1.0)
                                .add(up.multiply(StarColor.hash01(key - j, frame + 1) * 2.0 - 1.0));
                        Vec3d fork = out.lengthSquared() < 1e-6 ? right : out.normalize();
                        Vec3d forkDir = dir.multiply(-0.6).add(fork.multiply(0.8)).normalize();
                        double reach = Math.max(step * 0.58, radius * 0.38);
                        Vec3d from = point;
                        for (int k = 1; k <= 3; k++) {
                            Vec3d to = from.add(forkDir.multiply(reach))
                                    .add(fork.multiply((StarColor.hash01(key + j * 31L + k, frame) - 0.5) * reach * 0.8));
                            float fa = alpha * 0.6f * (1.0f - (k - 1) / 3.0f), fb = alpha * 0.6f * (1.0f - k / 3.0f);
                            emitRibbon(batch, camPos, from, to, core * 0.6f, core * 0.6f,
                                    BOLT_CORE[0], BOLT_CORE[1], BOLT_CORE[2], fa,
                                    BOLT_CORE[0], BOLT_CORE[1], BOLT_CORE[2], fb, 0.0f, 1.0f);
                            from = to;
                        }
                    }
                }
                prev = point;
                prevAlpha = alpha;
                step *= BOLT_GROWTH;
            }
        }
    }

    private static void emitCometOuterDustTail(
            FlightGl.Batch batch, Vec3d camPos,
            List<FlightState.TrailPoint> pts, long nowMs, float timeSec, boolean isRiptide, float surge, boolean live
    ) {
        int n = pts.size();
        float uScroll = timeSec * 1.4f;
        // Past Mach 1 the tail widens a little (DUST_GROW) and brightens with the log of the speed.
        float grow = 1.0f + DUST_GROW * surge;
        float bright = Math.min(1.6f, 1.0f + 0.12f * surge);

        for (int i = 0; i < n - 1; i++) {
            FlightState.TrailPoint a = pts.get(i);
            FlightState.TrailPoint b = pts.get(i + 1);

            float frac0 = (float) i / (n - 1);
            float frac1 = (float) (i + 1) / (n - 1);

            float age0 = MathHelper.clamp(1.0f - (nowMs - a.timeMs) / 1100.0f, 0.0f, 1.0f);
            float age1 = MathHelper.clamp(1.0f - (nowMs - b.timeMs) / 1100.0f, 0.0f, 1.0f);

            float s0 = isRiptide ? Math.max(a.speedFactor, 0.30f) : a.speedFactor;
            float s1 = isRiptide ? Math.max(b.speedFactor, 0.30f) : b.speedFactor;

            float fan0 = 1.0f + frac0 * 0.64f;
            float fan1 = 1.0f + frac1 * 0.64f;

            float w0 = (0.26f + Math.min(1.25f, s0) * 0.42f) * fan0 * (0.45f + 0.55f * age0) * grow;
            float w1 = (0.26f + Math.min(1.25f, s1) * 0.42f) * fan1 * (0.45f + 0.55f * age1) * grow;

            float alpha0 = Math.min(0.95f, Math.min(1.0f, s0) * 0.26f * bright * (float) Math.pow(1.0f - frac0, 1.25) * age0);
            float alpha1 = Math.min(0.95f, Math.min(1.0f, s1) * 0.26f * bright * (float) Math.pow(1.0f - frac1, 1.25) * age1);

            if (alpha0 < 0.005f && alpha1 < 0.005f) continue;

            trailColor(a, nowMs, 0.0f, MathHelper.lerp(frac0, 0.18f, 0.56f), MathHelper.lerp(frac0, 0.78f, 0.44f), 1.00f, C0);
            trailColor(b, nowMs, 0.0f, MathHelper.lerp(frac1, 0.18f, 0.56f), MathHelper.lerp(frac1, 0.78f, 0.44f), 1.00f, C1);

            emitTrailRibbon(batch, camPos, live && i == 0, a.center, b.center, w0, w1, C0, alpha0, C1, alpha1,
                    frac0 * 1.15f - uScroll, frac1 * 1.15f - uScroll);
        }
    }

    private static void emitCometCoreIonTail(
            FlightGl.Batch batch, Vec3d camPos,
            List<FlightState.TrailPoint> pts, long nowMs, float timeSec, boolean isRiptide, float surge, boolean live
    ) {
        int n = pts.size();
        float uScroll = timeSec * 2.2f;
        float grow = 1.0f + CORE_GROW * surge;
        float bright = Math.min(1.4f, 1.0f + 0.10f * surge);

        for (int i = 0; i < n - 1; i++) {
            FlightState.TrailPoint a = pts.get(i);
            FlightState.TrailPoint b = pts.get(i + 1);

            float frac0 = (float) i / (n - 1);
            float frac1 = (float) (i + 1) / (n - 1);

            float age0 = MathHelper.clamp(1.0f - (nowMs - a.timeMs) / 900.0f, 0.0f, 1.0f);
            float age1 = MathHelper.clamp(1.0f - (nowMs - b.timeMs) / 900.0f, 0.0f, 1.0f);

            float s0 = isRiptide ? Math.max(a.speedFactor, 0.30f) : a.speedFactor;
            float s1 = isRiptide ? Math.max(b.speedFactor, 0.30f) : b.speedFactor;

            float w0 = (0.10f + Math.min(1.25f, s0) * 0.16f) * (1.0f + frac0 * 0.66f) * age0 * grow;
            float w1 = (0.10f + Math.min(1.25f, s1) * 0.16f) * (1.0f + frac1 * 0.66f) * age1 * grow;

            float alpha0 = Math.min(0.95f, Math.min(1.0f, s0) * 1.16f * bright * (float) Math.pow(1.0f - frac0, 1.64) * age0);
            float alpha1 = Math.min(0.95f, Math.min(1.0f, s1) * 1.16f * bright * (float) Math.pow(1.0f - frac1, 1.64) * age1);

            if (alpha0 < 0.005f && alpha1 < 0.005f) continue;

            // The hot core: the trail color three quarters of the way to white (StarColor keeps its named colors
            // more saturated).
            trailColor(a, nowMs, 0.74f, MathHelper.lerp(frac0, 0.72f, 0.52f), MathHelper.lerp(frac0, 0.96f, 0.72f), 1.00f, C0);
            trailColor(b, nowMs, 0.74f, MathHelper.lerp(frac1, 0.72f, 0.52f), MathHelper.lerp(frac1, 0.96f, 0.72f), 1.00f, C1);

            emitTrailRibbon(batch, camPos, live && i == 0, a.center, b.center, w0, w1, C0, alpha0, C1, alpha1,
                    frac0 * 2.8f - uScroll, frac1 * 2.8f - uScroll);
        }
    }

    private static void emitWingtipContrails(
            FlightGl.Batch batch, Vec3d camPos,
            List<FlightState.TrailPoint> pts, long nowMs, boolean localFirstPerson, float surge
    ) {
        int n = pts.size();
        float bright = Math.min(1.3f, 1.0f + 0.12f * surge);
        int startIdx = localFirstPerson ? 2 : 0;
        for (int i = startIdx; i < n - 1; i++) {
            FlightState.TrailPoint a = pts.get(i);
            FlightState.TrailPoint b = pts.get(i + 1);

            float frac0 = (float) i / (n - 1);
            float frac1 = (float) (i + 1) / (n - 1);

            float ageFade0 = MathHelper.clamp(1.0f - (nowMs - a.timeMs) / 950.0f, 0.0f, 1.0f);
            float ageFade1 = MathHelper.clamp(1.0f - (nowMs - b.timeMs) / 950.0f, 0.0f, 1.0f);

            float alpha0 = Math.min(0.95f, Math.min(1.0f, 0.18f + a.speedFactor * 0.82f) * 0.24f * bright * (1.0f - frac0) * ageFade0);
            float alpha1 = Math.min(0.95f, Math.min(1.0f, 0.18f + b.speedFactor * 0.82f) * 0.24f * bright * (1.0f - frac1) * ageFade1);

            if (alpha0 < 0.005f && alpha1 < 0.005f) continue;

            // Contrails are vapor: the trail color a third of the way to white.
            trailColor(a, nowMs, 0.35f, MathHelper.lerp(frac0, 0.52f, 0.62f), MathHelper.lerp(frac0, 0.90f, 0.64f), 1.00f, C0);
            trailColor(b, nowMs, 0.35f, MathHelper.lerp(frac1, 0.52f, 0.62f), MathHelper.lerp(frac1, 0.90f, 0.64f), 1.00f, C1);

            emitRibbon(batch, camPos, a.leftWing, b.leftWing, CONTRAIL_WIDTH, CONTRAIL_WIDTH,
                    C0[0], C0[1], C0[2], alpha0, C1[0], C1[1], C1[2], alpha1, frac0, frac1);
            emitRibbon(batch, camPos, a.rightWing, b.rightWing, CONTRAIL_WIDTH, CONTRAIL_WIDTH,
                    C0[0], C0[1], C0[2], alpha0, C1[0], C1[1], C1[2], alpha1, frac0, frac1);
        }
    }

    /**
     * Mach diamonds: a chain of shock rings behind the flyer past Mach 1, one more for every whole Mach number (user
     * decision 2026-12-30): 5 up to Mach 3, 6 at Mach 4, up to MAX_DIAMONDS, drawn apart as the wake stretches with
     * speed and surge. Each ring stands just outside the trail's white core, with a small gap, worked out from the
     * same width the core uses near the head (RING_AT, RING_HALF; user requests 2026-12-31), with a thin near white
     * crest along it. Past about Mach 4 they keep DIAMOND_KNOT of their light and fade in and out over the first and
     * last three, so the chain has no hard ends, and with trail_color they take the speed's color from Mach 3 to 6.
     */
    private static void emitMachDiamonds(
            FlightGl.Batch batch,
            Vec3d center, Vec3d forward, Vec3d right, Vec3d up,
            float speedF, float superF, float time, float surge, float mach, double speedBps, long nowMs
    ) {
        Vec3d back = forward.multiply(-1.0);
        // The tuned brightness, 1.42 plus more with surge, is past the cap of 1.4 from the start, so it is the cap.
        float wakeStretch = MathHelper.clamp(1.0f + speedF * 0.26f + surge * 0.48f, 1.0f, 20.0f);
        // The plume core's half width near the head, as emitCometCoreIonTail draws it there; the rings stand round
        // it (RING_AT, RING_HALF), over the pale outer tail and well inside the glow.
        float s = Math.min(1.25f, speedF);
        double coreHalf = (0.10 + 0.16 * s) * (1.0 + CORE_GROW * surge);
        double ringRadius = RING_AT * coreHalf;
        double ringHalf = RING_HALF * coreHalf;
        // hyper: 0 up to about Mach 4, 1 from about Mach 13.
        float hyper = (float) smoothstep(1.4, 2.6, surge);
        float bright = 1.4f * (1.0f - (1.0f - DIAMOND_KNOT) * hyper);
        float tint = FlightConfig.get().trailColor ? (float) smoothstep(3.0, 6.0, mach) : 0.0f;
        if (tint > 0.0f) StarColor.head(speedBps, nowMs, 0.5f, 0.84f, 0.96f, 1.0f, TINT);
        Vec3d wakeStart = center.add(back.multiply(1.05 * DIAMOND_SPACING));

        int count = MathHelper.clamp(2 + (int) Math.floor(mach), 5, MAX_DIAMONDS);
        for (int i = 0; i < count; i++) {
            float frac = (float) i / (count - 1);
            float pulse = 1.0f + 0.04f * MathHelper.sin(time * 68.0f - i * 1.4f);

            double dist = (0.55 + i * 0.72) * DIAMOND_SPACING * wakeStretch * (0.98 + 0.02 * pulse);
            double radius = ringRadius * pulse, half = ringHalf * pulse;
            float ends = MathHelper.lerp(hyper, 1.0f, Math.min(1.0f, Math.min(i + 1, count - i) / 3.0f));
            float alpha = Math.min(1.0f, (0.82f - frac * 0.45f) * superF * bright) * ends;

            Vec3d diamondCenter = wakeStart.add(back.multiply(dist));

            float r = MathHelper.lerp(tint, MathHelper.lerp(frac, 0.84f, 0.56f), TINT[0]);
            float g = MathHelper.lerp(tint, MathHelper.lerp(frac, 0.96f, 0.64f), TINT[1]);
            float b = MathHelper.lerp(tint, 1.00f, TINT[2]);

            emitOpticalRing(batch, diamondCenter, right, up, (float) radius, (float) half, r, g, b, alpha);
            // The crest along the ring: near white, or halfway from the speed's color to white.
            emitOpticalRing(batch, diamondCenter.add(back.multiply(0.10)), right, up,
                    (float) radius, (float) (half * 0.45),
                    MathHelper.lerp(tint, 0.95f, 0.5f + 0.5f * TINT[0]),
                    MathHelper.lerp(tint, 0.98f, 0.5f + 0.5f * TINT[1]),
                    MathHelper.lerp(tint, 1.0f, 0.5f + 0.5f * TINT[2]), alpha * 0.60f);
        }
    }

    private static void emitTexturedVaporCone(
            FlightGl.Batch batch,
            Vec3d center, Vec3d forward, Vec3d right, Vec3d up,
            float mach, float fade, float time
    ) {
        // VAPOR_SIZE times the original mod's cone.
        float size = VAPOR_SIZE;
        Vec3d back = forward.multiply(-1.0);
        float clampedMach = Math.max(1.0f, mach);
        float coneSpread = MathHelper.clamp(1.12f / clampedMach, 0.88f, 1.08f);
        float pulse = 1.0f + 0.025f * MathHelper.sin(time * 32.0f);

        Vec3d apex = center.add(forward.multiply(0.55 * size));

        double[][] shells = {
                { 2.15, 0.14, 1.75 * coneSpread, 0.90 },
                { 2.55, 0.22, 2.20 * coneSpread, 0.62 },
                { 2.95, 0.30, 2.65 * coneSpread, 0.40 },
                { 3.40, 0.40, 3.10 * coneSpread, 0.22 }
        };

        for (double[] s : shells) {
            double len = s[0] * pulse * size * VAPOR_LENGTH;
            double r0 = s[1] * size;
            double r1 = s[2] * pulse * size;
            float alpha = Math.min(0.95f, (float) s[3] * VAPOR_ALPHA * fade);

            emitTexturedConeFrustum(batch, apex, back, right, up,
                    r0, r1, len,
                    0.92f, 0.96f, 1.00f, alpha, alpha,
                    0.0f, 1.0f);
        }
    }

    /**
     * The sonic boom's flash at its flyer (at), FLASH_MS long, on the ring's clock (slowed with boom_slowmo), all
     * facing the camera: a wide soft burst that swells, a bright inner glow, a white core that dies first and a long
     * thin streak across the view, as a lens flares at a sudden light (user report 2026-12-30: the flash was hard to
     * see; it was the burst and the core alone, at the boom's spot and 350 ms long).
     */
    private static void emitBoomFlash(FlightGl.Batch batch, Vec3d at, FlightState.ShockwaveRing ring,
                                      Quaternionf camRot, long nowMs) {
        float p = FlightState.ringAgeMs(ring, nowMs) / (float) FLASH_MS;
        if (p < 0.0f || p >= 1.0f) return;
        float fade = 1.0f - p, fade2 = fade * fade;
        float grow = (float) Math.sqrt(p);
        emitBillboardQuad(batch, at, camRot, 6.0f + 30.0f * grow, 0.78f, 0.90f, 1.0f, fade2);
        emitBillboardQuad(batch, at, camRot, 3.0f + 9.0f * grow, 0.90f, 0.97f, 1.0f, fade2);
        emitBillboardQuad(batch, at, camRot, 1.8f + 3.0f * p, 1.0f, 1.0f, 1.0f, fade2 * fade);
        emitBillboardRect(batch, at, camRot, 14.0f + 46.0f * grow, 0.7f + 0.5f * p, 0.80f, 0.92f, 1.0f, 0.9f * fade2);
    }

    /**
     * Rings shown at once, the share of its way where a ring is at the player, and how far before the bow shock's apex
     * it forms, in blocks.
     */
    private static final int GATES = 4;
    private static final float GATE_AT = 2.0f / GATES;
    private static final double GATE_BEFORE = 1.6;

    /**
     * The jump's rings (user requests 2026-12-31: formed close ahead of the player, a little before the bow shock, and
     * widening until it flies through the middle, fast while small and slower the larger they are): each stands across
     * the flight, opens from almost nothing, is at the player after half of its four steps, so on the clock's whole
     * steps, and drifts on behind, thinning, for the other half before it is gone (user request 2026-12-31: at least
     * twice the life; with HyperJump's slower ring clock rather than more rings at once, which read as a target).
     * Their size follows how much of the world the view shows at the player (focal is the projection's 1 / tan(half the
     * FOV)), so they stay clear of the wings yet inside the picture while the view closes in. surge sets how far ahead the bow shock stands (bowGrid).
     */
    private static void emitGateRings(FlightGl.Batch batch, Vec3d camPos, Vec3d center, Vec3d forward, float focal,
                                      float level, float clock, float surge, boolean firstPerson) {
        Vec3d right = FlightState.buildRightAxis(forward);
        Vec3d up = forward.crossProduct(right).normalize();
        double shown = camPos.distanceTo(center) / Math.max(0.05f, focal);
        float full = firstPerson ? 4.4f : (float) MathHelper.clamp(shown * 0.60, 3.2, 12.0);
        double from = BOW_STANDOFF + 0.2 * surge + GATE_BEFORE;
        float part = clock - (float) Math.floor(clock);
        for (int i = 0; i < GATES; i++) {
            float u = (i + part) / GATES, way = u / GATE_AT;
            Vec3d at = center.add(forward.multiply(from * (1.0 - Math.pow(way, 1.3))));
            float radius = full * (0.03f + 0.97f * (1.0f - (float) Math.pow(1.0f - u, 2.0)));
            float thin = 1.0f - 0.55f * u;
            float alpha = level * (float) (smoothstep(0.0, 0.05, u) * (1.0 - smoothstep(0.7, 1.0, u)));
            // Gone before it reaches the camera, where it would sweep across the whole screen.
            alpha *= (float) (firstPerson ? smoothstep(0.2, 1.5, at.distanceTo(camPos)) : smoothstep(1.0, 4.0, at.distanceTo(camPos)));
            if (alpha < 0.01f) continue;
            emitOpticalRing(batch, at, right, up, radius, radius * 0.15f * thin, 0.45f, 0.70f, 1.0f, alpha * 0.55f);
            emitOpticalRing(batch, at, right, up, radius, radius * 0.04f * thin, 0.92f, 0.98f, 1.0f, alpha);
        }
    }

    /**
     * The star a flyer shines as: a wide colored one with a smaller white one on it, and its four points drawn out far
     * past it, longer the faster the flight (user request 2026-12-31: at least twice as long, stretching with speed);
     * upright to the view, breathing slowly. The body grows as it lights up and with the distance, so it still reads
     * as a star from afar, but shrinks as the view closes in (focal, see emitGateRings), or it would white the
     * screen out. It stands a little before the flyer's body, so that does not cut it.
     */
    private static void emitStar(FlightGl.Batch batch, Vec3d camPos, Quaternionf camRot, float focal, Vec3d center,
                                 float level, double speedBps, long nowMs) {
        Vec3d toCam = camPos.subtract(center);
        double dist = toCam.length();
        if (dist < 0.5) return;
        Vec3d at = center.add(toCam.multiply(Math.min(1.2, dist * 0.25) / dist));
        float breath = 1.0f + 0.07f * (float) Math.sin((nowMs % 1600L) / 1600.0 * Math.PI * 2.0);
        double body = Math.max(5.0, dist * 0.26), lit = 0.45 + 0.55 * level;
        float half = (float) (Math.min(Math.max(1.5, dist / Math.max(0.05f, focal) * 0.33), body) * lit);
        // The points keep their length as the view closes in, so they reach across the screen then.
        float reach = (float) Math.min(dist * 2.5, body * lit * StarColor.starReach(speedBps) * breath);
        float slim = half * 0.55f;
        StarColor.star(speedBps, C0);
        emitBillboardRect(batch, at, camRot, slim, reach, C0[0], C0[1], C0[2], 0.85f * level);
        emitBillboardRect(batch, at, camRot, reach * 0.85f, slim, C0[0], C0[1], C0[2], 0.85f * level);
        emitBillboardRect(batch, at, camRot, half * 0.85f, half * 0.85f, C0[0], C0[1], C0[2], 0.45f * level);
        emitBillboardRect(batch, at, camRot, slim * 0.45f, reach * 0.55f, 1.0f, 1.0f, 1.0f, 0.70f * level);
        emitBillboardRect(batch, at, camRot, reach * 0.47f, slim * 0.45f, 1.0f, 1.0f, 1.0f, 0.70f * level);
    }

    private static void emitBillboardQuad(
            FlightGl.Batch batch,
            Vec3d center, Quaternionf camRot,
            float radius, float r, float g, float b, float a
    ) {
        emitBillboardRect(batch, center, camRot, radius, radius, r, g, b, a);
    }

    /** A camera-facing rectangle, rx half wide along the view's right and ry half high along its up. */
    private static void emitBillboardRect(
            FlightGl.Batch batch,
            Vec3d center, Quaternionf camRot,
            float rx, float ry, float r, float g, float b, float a
    ) {
        Vector3f camRight = new Vector3f(1, 0, 0).rotate(camRot).mul(rx);
        Vector3f camUp = new Vector3f(0, 1, 0).rotate(camRot).mul(ry);

        Vec3d p0 = new Vec3d(center.x - camRight.x - camUp.x, center.y - camRight.y - camUp.y, center.z - camRight.z - camUp.z);
        Vec3d p1 = new Vec3d(center.x + camRight.x - camUp.x, center.y + camRight.y - camUp.y, center.z + camRight.z - camUp.z);
        Vec3d p2 = new Vec3d(center.x + camRight.x + camUp.x, center.y + camRight.y + camUp.y, center.z + camRight.z + camUp.z);
        Vec3d p3 = new Vec3d(center.x - camRight.x + camUp.x, center.y - camRight.y + camUp.y, center.z - camRight.z + camUp.z);

        putV(batch, p0, r, g, b, a, 0.0f, 0.0f);
        putV(batch, p1, r, g, b, a, 1.0f, 0.0f);
        putV(batch, p2, r, g, b, a, 1.0f, 1.0f);

        putV(batch, p0, r, g, b, a, 0.0f, 0.0f);
        putV(batch, p2, r, g, b, a, 1.0f, 1.0f);
        putV(batch, p3, r, g, b, a, 0.0f, 1.0f);
    }

    /** A ribbon from p0 to p1 turned to face the camera, one color; package-private for SpeedLines. */
    static void emitCameraFacingRibbonSegment(
            FlightGl.Batch batch, Vec3d camPos,
            Vec3d p0, Vec3d p1,
            float halfW0, float halfW1,
            float r, float g, float b,
            float a0, float a1,
            float u0, float u1
    ) {
        emitRibbon(batch, camPos, p0, p1, halfW0, halfW1, r, g, b, a0, r, g, b, a1, u0, u1);
    }

    /** A camera-facing ribbon from p0 to p1 with a color and alpha at each end. */
    private static void emitRibbon(
            FlightGl.Batch batch, Vec3d camPos,
            Vec3d p0, Vec3d p1,
            float halfW0, float halfW1,
            float r0, float g0, float b0, float a0,
            float r1, float g1, float b1, float a1,
            float u0, float u1
    ) {
        Vec3d seg = p1.subtract(p0);
        if (seg.lengthSquared() < 1e-6) return;
        Vec3d dir = seg.normalize();

        Vec3d toCam0 = camPos.subtract(p0);
        Vec3d side0 = dir.crossProduct(toCam0);
        if (side0.lengthSquared() < 1e-6) side0 = FlightState.buildRightAxis(dir);
        else side0 = side0.normalize();

        Vec3d toCam1 = camPos.subtract(p1);
        Vec3d side1 = dir.crossProduct(toCam1);
        if (side1.lengthSquared() < 1e-6) side1 = side0;
        else side1 = side1.normalize();

        Vec3d v00 = p0.add(side0.multiply(-halfW0));
        Vec3d v01 = p0.add(side0.multiply(halfW0));
        Vec3d v10 = p1.add(side1.multiply(-halfW1));
        Vec3d v11 = p1.add(side1.multiply(halfW1));

        putV(batch, v00, r0, g0, b0, a0, u0, 0.0f);
        putV(batch, v01, r0, g0, b0, a0, u0, 1.0f);
        putV(batch, v11, r1, g1, b1, a1, u1, 1.0f);

        putV(batch, v00, r0, g0, b0, a0, u0, 0.0f);
        putV(batch, v11, r1, g1, b1, a1, u1, 1.0f);
        putV(batch, v10, r1, g1, b1, a1, u1, 0.0f);
    }

    /**
     * emitRibbon for a trail's stretches, with the colors as arrays. The first stretch from the live head (head)
     * starts at HEAD_TAPER of its width and widens over HEAD_SPAN half widths, at most HEAD_SPAN_MAX blocks, so its
     * end hides inside the round plume head instead of showing a flat cut wider than the head (user report 2026-12-30:
     * a step where the trail meets the player). A long stretch is split there, so the taper stays short when points
     * lie far apart.
     */
    private static void emitTrailRibbon(FlightGl.Batch batch, Vec3d camPos, boolean head, Vec3d p0, Vec3d p1,
                                        float w0, float w1, float[] c0, float a0, float[] c1, float a1,
                                        float u0, float u1) {
        if (!head) {
            emitRibbon(batch, camPos, p0, p1, w0, w1, c0[0], c0[1], c0[2], a0, c1[0], c1[1], c1[2], a1, u0, u1);
            return;
        }
        double len = p0.distanceTo(p1);
        double span = MathHelper.clamp(HEAD_SPAN * w0, 0.5, HEAD_SPAN_MAX);
        if (len <= span * 1.5) {
            emitRibbon(batch, camPos, p0, p1, w0 * HEAD_TAPER, w1, c0[0], c0[1], c0[2], a0, c1[0], c1[1], c1[2], a1, u0, u1);
            return;
        }
        float t = (float) (span / len);
        Vec3d mid = p0.add(p1.subtract(p0).multiply(t));
        float wm = MathHelper.lerp(t, w0, w1), am = MathHelper.lerp(t, a0, a1), um = MathHelper.lerp(t, u0, u1);
        float rm = MathHelper.lerp(t, c0[0], c1[0]), gm = MathHelper.lerp(t, c0[1], c1[1]), bm = MathHelper.lerp(t, c0[2], c1[2]);
        emitRibbon(batch, camPos, p0, mid, w0 * HEAD_TAPER, wm, c0[0], c0[1], c0[2], a0, rm, gm, bm, am, u0, um);
        emitRibbon(batch, camPos, mid, p1, wm, w1, rm, gm, bm, am, c1[0], c1[1], c1[2], a1, um, u1);
    }

    /**
     * The hypersonic plasma (plasma, user decision 2026-12-30): from Mach 6 the air at the nose is heated until it
     * glows, a sheath round the body and a hot point at the front, growing with surge as the plume head does,
     * flickering. It stays on the body (user report 2026-12-30: set ahead of it by up to two blocks, it came loose
     * from the plume as a ball of light with a gap behind). Orange, a hotter yellow-white at the point; with
     * trail_color the speed's color instead, as the plume head has (plasmaColor).
     */
    private static void emitPlasma(FlightGl.Batch batch, Vec3d center, Vec3d forward, Quaternionf camRot, float level,
                                   float surge, double speedBps, long nowMs, int seed) {
        float size = 1.0f + 0.30f * surge;
        float flick = 0.86f + 0.14f * (float) Math.sin(nowMs * 0.041 + seed * 0.37);
        boolean colored = FlightConfig.get().trailColor;
        plasmaColor(colored, speedBps, nowMs, 0.0f, 1.0f, 0.36f, 0.10f, TINT);
        emitBillboardQuad(batch, center.add(forward.multiply(0.25)), camRot, 1.9f * size,
                TINT[0], TINT[1], TINT[2], 0.50f * level * flick);
        plasmaColor(colored, speedBps, nowMs, 0.3f, 1.0f, 0.58f, 0.24f, TINT);
        emitBillboardQuad(batch, center.add(forward.multiply(0.55)), camRot, 1.05f * size,
                TINT[0], TINT[1], TINT[2], 0.62f * level * flick);
        plasmaColor(colored, speedBps, nowMs, 0.7f, 1.0f, 0.92f, 0.72f, TINT);
        emitBillboardQuad(batch, center.add(forward.multiply(0.8)), camRot, 0.5f * size,
                TINT[0], TINT[1], TINT[2], 0.85f * level);
    }

    /** A plasma color into out: (r, g, b) as given, or with colored the speed's head color whitened by whiten. */
    private static void plasmaColor(boolean colored, double speedBps, long nowMs, float whiten, float r, float g,
                                    float b, float[] out) {
        if (colored) StarColor.head(speedBps, nowMs, whiten, r, g, b, out);
        else setColor(out, r, g, b);
    }

    /**
     * The bow shock (mach_cone; user request 2026-12-30: a wide, blunt shock standing in front of the player like a
     * wind shield, for more impact; it was a Mach cone of asin(1 / Mach) trailing behind): a supersonic blunt body
     * pushes a detached shock ahead of its nose, round at the front and opening backward (bowGrid). It is clear air,
     * so it only bends the view through it (FS_REFRACT, up to BOW_BEND), most at its front, where the shock stands
     * square to the flight and is strongest, and where the camera looks along its surface, as a schlieren picture
     * shows a shock as lines; a shimmer everywhere else. So from behind the world ahead of the flyer wavers through a
     * dome, and from the side its outline shows. It fades out over its outer part, near the camera and with
     * distance. The bend points along the surface's normal as it shows on screen (view, the camera's rotation), with
     * some noise; streaks run from the nose to the rim. From Mach 6 its hot layer also glows (emitBowGlow).
     */
    private static void emitMachCone(FlightGl.Batch batch, Vec3d camPos, Matrix4f view, Vec3d center, Vec3d axis,
                                     double mach, float surge, float fade, float timeSec) {
        bowGrid(center, axis, mach, surge);
        float base = fade * (0.6f + 0.4f * Math.min(1.0f, surge / 3.0f));
        Vector3f n = new Vector3f();
        for (int k = 0; k <= CONE_ROWS; k++) {
            double out = BOW_OUT[k];
            double ring = (1.0 - 0.45 * out) * (1.0 - smoothstep(0.65, 1.0, out));
            for (int i = 0; i <= CONE_RADIAL_SEGMENTS; i++) {
                Vec3d p = CONE_P[k][i], normal = BOW_N[k][i];
                Vec3d toP = p.subtract(camPos);
                double dist = toP.length();
                double graze = dist < 1e-4 ? 0.0 : 1.0 - Math.abs(normal.dotProduct(toP) / dist);
                CONE_A[k][i] = MathHelper.clamp(base * (float) ((0.45 + 0.55 * graze * graze) * ring) * reach(dist),
                        0.0f, 1.0f);
                n.set((float) normal.x, (float) normal.y, (float) normal.z);
                view.transformDirection(n);
                float len = (float) Math.sqrt(n.x * n.x + n.y * n.y);
                CONE_X[k][i] = len < 1e-4f ? 0.5f : 0.5f + 0.5f * n.x / len;
                CONE_Y[k][i] = len < 1e-4f ? 0.5f : 0.5f + 0.5f * n.y / len;
            }
        }
        float scroll = timeSec * 0.15f;
        for (int k = 0; k < CONE_ROWS; k++) {
            for (int i = 0; i < CONE_RADIAL_SEGMENTS; i++) {
                if (Math.max(Math.max(CONE_A[k][i], CONE_A[k][i + 1]), Math.max(CONE_A[k + 1][i], CONE_A[k + 1][i + 1])) < 0.004f)
                    continue;
                float u0 = (float) i / CONE_RADIAL_SEGMENTS * 6.0f + scroll;
                float u1 = (float) (i + 1) / CONE_RADIAL_SEGMENTS * 6.0f + scroll;
                coneV(batch, k, i, u0);
                coneV(batch, k, i + 1, u1);
                coneV(batch, k + 1, i + 1, u1);
                coneV(batch, k, i, u0);
                coneV(batch, k + 1, i + 1, u1);
                coneV(batch, k + 1, i, u0);
            }
        }
    }

    /**
     * Fills CONE_P (positions), BOW_N (outward normals) and BOW_OUT (each row's share of the rim radius) with a bow
     * shock's grid: a hyperbola turned round the flight axis, x = m (sqrt(r^2 + c^2) - c) back from its apex at radius
     * r, so round with BOW_NOSE (plus a quarter block per unit of surge) at the nose and, far out, at its half angle:
     * BOW_WIDE just past Mach 1 to BOW_NARROW by Mach 30, on the log of the Mach number (an apex of 136 to 112
     * degrees). Its apex stands BOW_STANDOFF (plus a fifth of a block per unit of surge) ahead of the center, its rim
     * at BOW_RIM plus BOW_GROW per unit of surge, at most BOW_MAX. Rows lie closer near the nose, where it curves.
     */
    private static void bowGrid(Vec3d center, Vec3d axis, double mach, float surge) {
        double t = smoothstep(0.0, Math.log10(30.0), Math.log10(Math.max(1.0, mach)));
        double m = 1.0 / Math.tan(BOW_WIDE + (BOW_NARROW - BOW_WIDE) * t);
        double c = (BOW_NOSE + 0.25 * surge) * m;
        double rim = Math.min(BOW_MAX, BOW_RIM + BOW_GROW * surge);
        Vec3d apex = center.add(axis.multiply(BOW_STANDOFF + 0.2 * surge));
        Vec3d right = FlightState.buildRightAxis(axis);
        Vec3d up = axis.crossProduct(right).normalize();
        double[] cs = CONE[0], sn = CONE[1];
        for (int k = 0; k <= CONE_ROWS; k++) {
            double out = Math.pow((double) k / CONE_ROWS, 1.3);
            double r = rim * out;
            double q = Math.sqrt(r * r + c * c);
            Vec3d ringCenter = apex.subtract(axis.multiply(m * (q - c)));
            double slope = m * r / q;
            BOW_OUT[k] = out;
            for (int i = 0; i <= CONE_RADIAL_SEGMENTS; i++) {
                Vec3d radial = right.multiply(cs[i]).add(up.multiply(sn[i]));
                CONE_P[k][i] = ringCenter.add(radial.multiply(r));
                BOW_N[k][i] = radial.multiply(slope).add(axis).normalize();
            }
        }
    }

    /**
     * The bow shock's glow (mach_cone with plasma, user request 2026-12-30: more impact): from Mach 6 the air the
     * shock squeezes is hot enough to glow, as the plasma at the nose does, in its color (plasmaColor), at level
     * (FlightView.plasmaLevel). Brightest at the front, where the shock is strongest, and where the camera looks along
     * the surface, so its outline shines; at most BOW_GLOW, a veil over the view, fading out as the refraction does.
     */
    private static void emitBowGlow(FlightGl.Batch batch, Vec3d camPos, Vec3d center, Vec3d axis, double mach,
                                    float surge, float level, double speedBps, long nowMs) {
        bowGrid(center, axis, mach, surge);
        plasmaColor(FlightConfig.get().trailColor, speedBps, nowMs, 0.35f, 1.0f, 0.55f, 0.25f, TINT);
        for (int k = 0; k <= CONE_ROWS; k++) {
            double out = BOW_OUT[k];
            double ring = (1.0 - 0.6 * out) * (1.0 - smoothstep(0.65, 1.0, out));
            for (int i = 0; i <= CONE_RADIAL_SEGMENTS; i++) {
                Vec3d toP = CONE_P[k][i].subtract(camPos);
                double dist = toP.length();
                double graze = dist < 1e-4 ? 0.0 : 1.0 - Math.abs(BOW_N[k][i].dotProduct(toP) / dist);
                CONE_A[k][i] = MathHelper.clamp(BOW_GLOW * level * (float) ((0.35 + 0.65 * graze * graze) * ring)
                        * reach(dist), 0.0f, 1.0f);
            }
        }
        for (int k = 0; k < CONE_ROWS; k++) {
            for (int i = 0; i < CONE_RADIAL_SEGMENTS; i++) {
                if (Math.max(Math.max(CONE_A[k][i], CONE_A[k][i + 1]), Math.max(CONE_A[k + 1][i], CONE_A[k + 1][i + 1])) < 0.004f)
                    continue;
                glowV(batch, k, i);
                glowV(batch, k, i + 1);
                glowV(batch, k + 1, i + 1);
                glowV(batch, k, i);
                glowV(batch, k + 1, i + 1);
                glowV(batch, k + 1, i);
            }
        }
    }

    /** One bow shock glow vertex: the head texture's bright center, so only the vertex alpha shapes it. */
    private static void glowV(FlightGl.Batch batch, int k, int i) {
        putV(batch, CONE_P[k][i], TINT[0], TINT[1], TINT[2], CONE_A[k][i], 0.5f, 0.5f);
    }

    /** One Mach cone vertex from the scratch grid: the bend direction in red and green, the strength in alpha. */
    private static void coneV(FlightGl.Batch batch, int k, int i, float u) {
        putV(batch, CONE_P[k][i], CONE_X[k][i], CONE_Y[k][i], CONE_NOISE, CONE_A[k][i], u, 0.5f);
    }

    /**
     * Heat haze (heat_haze, user decision 2026-12-30): the hot exhaust bends the view in a shimmering strip along the
     * trail behind the player, wider farther back, strongest while the fireworks burn and at hypersonic speed (the
     * heated air), off the body at its start and fading out at its end. Measured in blocks along the trail, as trail
     * points lie thousands of blocks apart at speed; the noise flows back along it. A strip seen along its length is
     * edge on, as from the third person camera right behind, so two soft round puffs (emitHazeDisc) sit in it too.
     */
    private static void emitHeatHaze(FlightGl.Batch batch, Vec3d camPos, Quaternionf camRot,
                                     List<FlightState.TrailPoint> pts, float level, float surge, float speedF,
                                     float timeSec) {
        if (level <= 0.01f) return;
        double length = 5.0 + 1.2 * surge + 4.0 * Math.min(1.0f, speedF);
        float width = (0.25f + Math.min(1.25f, speedF) * 0.45f) * (1.0f + 0.3f * surge);
        double tile = width * 3.0;
        int n = pts.size();
        int seg = 0;
        double segStart = 0.0;
        Vec3d prev = null;
        float prevA = 0.0f, prevW = 0.0f, prevU = 0.0f;
        for (int h = 0; h < HAZE_AT.length; h++) {
            double share = HAZE_AT[h];
            double want = share * length;
            Vec3d p = null;
            while (seg < n - 1) {
                Vec3d a = pts.get(seg).center, b = pts.get(seg + 1).center;
                double len = a.distanceTo(b);
                if (want <= segStart + len) {
                    p = len < 1e-6 ? a : a.add(b.subtract(a).multiply((want - segStart) / len));
                    break;
                }
                segStart += len;
                seg++;
            }
            // The trail ends before the haze would.
            if (p == null) break;
            float a = level * (float) (smoothstep(0.0, 0.12, share) * Math.pow(1.0 - share, 1.3)) * reach(p.distanceTo(camPos));
            float w = width * (0.5f + 1.1f * (float) share);
            float u = (float) (want / tile) - timeSec * 1.6f;
            if (prev != null && (a > 0.004f || prevA > 0.004f))
                emitRibbon(batch, camPos, prev, p, prevW, w, 0.5f, 0.5f, 1.0f, prevA, 0.5f, 0.5f, 1.0f, a, prevU, u);
            // The puffs at 0.15 and 0.5 of the length.
            if (h == 2 && a > 0.004f) emitHazeDisc(batch, p, camRot, w * 1.6f, a * 0.8f, u);
            if (h == 4 && a > 0.004f) emitHazeDisc(batch, p, camRot, w * 2.0f, a * 0.7f, u * 0.5f);
            prev = p;
            prevA = a;
            prevW = w;
            prevU = u;
        }
    }

    /**
     * A soft round patch of heat haze facing the camera: a fan from its center at full strength out to nothing at
     * the rim, with the noise from the texture's middle band, where its edge fade is near 1, moved along by u.
     */
    private static void emitHazeDisc(FlightGl.Batch batch, Vec3d center, Quaternionf camRot, float radius,
                                     float strength, float u) {
        Vector3f camRight = new Vector3f(1, 0, 0).rotate(camRot).mul(radius);
        Vector3f camUp = new Vector3f(0, 1, 0).rotate(camRot).mul(radius);
        double[] cs = CONE[0], sn = CONE[1];
        Vec3d rim0 = center.add(camRight.x, camRight.y, camRight.z);
        for (int i = 0; i < CONE_RADIAL_SEGMENTS; i++) {
            double c1 = cs[i + 1], s1 = sn[i + 1];
            Vec3d rim1 = center.add(camRight.x * c1 + camUp.x * s1, camRight.y * c1 + camUp.y * s1,
                    camRight.z * c1 + camUp.z * s1);
            putV(batch, center, 0.5f, 0.5f, 1.0f, strength, u + 0.5f, 0.5f);
            putV(batch, rim0, 0.5f, 0.5f, 1.0f, 0.0f, u + 0.5f + 0.4f * (float) cs[i], 0.5f + 0.2f * (float) sn[i]);
            putV(batch, rim1, 0.5f, 0.5f, 1.0f, 0.0f, u + 0.5f + 0.4f * (float) c1, 0.5f + 0.2f * (float) s1);
            rim0 = rim1;
        }
    }

    /**
     * A refraction's strength at a distance from the camera: none right at it, where a bend would fill the view,
     * full from 8 blocks, and less from 40 on, where a bend of the same size on screen would cover too much of it.
     */
    private static float reach(double dist) {
        return (float) (smoothstep(2.5, 8.0, dist) * MathHelper.clamp(40.0 / dist, 0.3, 1.0));
    }

    /** 0 below e0, 1 above e1, eased in between. */
    private static double smoothstep(double e0, double e1, double x) {
        double t = MathHelper.clamp((x - e0) / (e1 - e0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static void emitOpticalRing(
            FlightGl.Batch batch,
            Vec3d center, Vec3d right, Vec3d up,
            float radius, float halfThickness,
            float r, float g, float b, float alpha
    ) {
        float rInner = Math.max(0.01f, radius - halfThickness);
        float rOuter = radius + halfThickness;
        double[] cos = RING[0], sin = RING[1];
        // Each segment starts where the last one ended, so only its far edge is new.
        Vec3d in0 = center.add(right.multiply(rInner)), out0 = center.add(right.multiply(rOuter));

        for (int i = 0; i < RING_SEGMENTS; i++) {
            float u0 = (float) i / RING_SEGMENTS;
            float u1 = (float) (i + 1) / RING_SEGMENTS;
            Vec3d dir1 = right.multiply(cos[i + 1]).add(up.multiply(sin[i + 1]));
            Vec3d in1 = center.add(dir1.multiply(rInner));
            Vec3d out1 = center.add(dir1.multiply(rOuter));

            putV(batch, in0, r, g, b, alpha, u0, 0.0f);
            putV(batch, in1, r, g, b, alpha, u1, 0.0f);
            putV(batch, out1, r, g, b, alpha, u1, 1.0f);

            putV(batch, in0, r, g, b, alpha, u0, 0.0f);
            putV(batch, out1, r, g, b, alpha, u1, 1.0f);
            putV(batch, out0, r, g, b, alpha, u0, 1.0f);
            in0 = in1;
            out0 = out1;
        }
    }

    private static void emitTexturedConeFrustum(
            FlightGl.Batch batch,
            Vec3d origin, Vec3d axis, Vec3d right, Vec3d up,
            double rStart, double rEnd, double length,
            float r, float g, float b,
            float aStart, float aEnd,
            float vStart, float vEnd
    ) {
        Vec3d endOrigin = origin.add(axis.multiply(length));
        double[] cos = CONE[0], sin = CONE[1];
        int segments = CONE_RADIAL_SEGMENTS;
        // Each segment starts where the last one ended, so only its far edge is new.
        Vec3d p00 = origin.add(right.multiply(rStart)), p10 = endOrigin.add(right.multiply(rEnd));

        for (int i = 0; i < segments; i++) {
            float u0 = (float) i / segments;
            float u1 = (float) (i + 1) / segments;
            Vec3d dir1 = right.multiply(cos[i + 1]).add(up.multiply(sin[i + 1]));
            Vec3d p01 = origin.add(dir1.multiply(rStart));
            Vec3d p11 = endOrigin.add(dir1.multiply(rEnd));

            putV(batch, p00, r, g, b, aStart, u0, vStart);
            putV(batch, p01, r, g, b, aStart, u1, vStart);
            putV(batch, p11, r, g, b, aEnd, u1, vEnd);

            putV(batch, p00, r, g, b, aStart, u0, vStart);
            putV(batch, p11, r, g, b, aEnd, u1, vEnd);
            putV(batch, p10, r, g, b, aEnd, u0, vEnd);
            p00 = p01;
            p10 = p11;
        }
    }

    private static Vec3d getInterpolatedCenter(PlayerEntity player, float tickDelta) {
        return new Vec3d(
                MathHelper.lerp(tickDelta, player.prevX, player.getX()),
                MathHelper.lerp(tickDelta, player.prevY, player.getY()) + player.getHeight() * 0.45,
                MathHelper.lerp(tickDelta, player.prevZ, player.getZ())
        );
    }

    /** Camera position of the frame being drawn; putV writes vertices relative to it. Render thread only. */
    private static Vec3d origin = Vec3d.ZERO;

    /** One vertex: the position taken from origin in double before the float cast, so it keeps its precision. */
    private static void putV(FlightGl.Batch batch, Vec3d p, float r, float g, float b, float a, float u, float v) {
        batch.vertex((float) (p.x - origin.x), (float) (p.y - origin.y), (float) (p.z - origin.z),
                r, g, b, MathHelper.clamp(a, 0.0f, 1.0f), u, v);
    }
}
