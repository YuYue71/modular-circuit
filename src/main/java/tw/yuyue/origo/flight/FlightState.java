package tw.yuyue.origo.flight;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Flight state of every player the client sees, for the Elytra experience's effects, camera, HUD and sounds.
 *
 * How: once per client tick each player gliding (when elytra effects are on) or riptiding gets a smoothed speed in
 * blocks per second (the larger of its velocity and its last move, since a remote player's velocity is often 0 on
 * the client), a flight direction, its Mach number against the mach_speed setting, and fades for the speed, the
 * supersonic look and the vapor cone. A trail of up to 48 points over 1.1 s feeds the plume and the wingtip
 * contrails; the elytra wingtips come from the model when FlightWingMixin caught them in the last 150 ms.
 * The sonic boom comes once, when the speed passes Mach 1 (user decision 2026-12-30: as in reality, where the
 * shock cone then simply trails the body; it was every whole Mach number before): four shockwave rings, the first
 * with a flash, the local screen distortion and the boom sound. The rings (shockwave setting) and the screen
 * distortion (boom_screen) switch apart (user decision 2026-12-30). Falling BOOM_REARM below Mach 1 re-arms it, so
 * flying along the line does not repeat it. The vapor cone shows only in the transonic range, as in reality
 * (user decision 2026-12-30): from Mach VAPOR_FROM, full from VAPOR_FULL to VAPOR_HOLD, gone by VAPOR_GONE; it forms
 * fast and evaporates over about half a second. Mach 0.82 to 1 builds up the local transonic buffeting. surge
 * measures the speed past Mach 1 on a log scale and accel the speeding up, so the effects keep growing with speed
 * instead of stopping at Mach 1 (user decision 2026-12-30). Sparks and mist are vanilla particles.
 * Slow motion (boom_slowmo, user decision 2026-12-30): the local boom's clock (getLocalBoomClock) runs at SLOW_RATE
 * for its first SLOW_S seconds, and the local boom's rings and flash age on it (ringAgeMs), so the moment seems to
 * stall before it bursts out; only these effects slow, never the game. Other players' booms go to FlightSound,
 * which with observer_sound lets them arrive as late as sound would.
 * Read only: nothing here changes a player.
 * Depends on: FlightConfig, FlightSound. Client thread only.
 */
public final class FlightState {

    public static final class TrailPoint {
        public final Vec3d center;
        public final Vec3d leftWing;
        public final Vec3d rightWing;
        public final float speedFactor;
        public final float superFactor;
        public final boolean elytra;
        public final long timeMs;
        /** Speed in blocks per second when the point was laid, for its star color. */
        public final double speedBps;

        public TrailPoint(Vec3d center, Vec3d leftWing, Vec3d rightWing, float speedFactor, float superFactor, boolean elytra, long timeMs,
                double speedBps) {
            this.speedBps = speedBps;
            this.center = center;
            this.leftWing = leftWing;
            this.rightWing = rightWing;
            this.speedFactor = speedFactor;
            this.superFactor = superFactor;
            this.elytra = elytra;
            this.timeMs = timeMs;
        }
    }

    public static final class PlayerFlightState {
        public boolean active;
        public boolean isRiptide;
        public boolean isElytra;
        public boolean wasSupersonic;
        public double smoothedSpeedBps;
        public double lastMach;
        /** Smooth 0..1+ ramp of speed intensity (0 at slow speed, 1 at Mach 1). */
        public float speedFactor;
        public Vec3d flightDir = new Vec3d(0, 0, 1);
        public long lastBoomTimeMs = -1L;
        /** Whether this run of speed boomed at Mach 1 already. */
        public boolean boomed;
        /** Growth past Mach 1, log1p(Mach - 1): 0 up to Mach 1, about 1.1 at Mach 3 and 3 at Mach 20; smoothed. */
        public float surge;
        /** Speeding up in blocks per second each second, smoothed; 0 when steady or slowing. */
        public float accel;
        /** Smoothed speed of the last tick, for accel. */
        public double prevSpeedBps;
        /** 0..1 vapor cone opacity, from the transonic range. */
        public float vaporFade;
        /** 0..1 sustained supersonic effect fade (Mach diamonds + bow shock). */
        public float superFade;
        /** Smooth curved history of world positions for ribbons & wingtip contrails. */
        public final Deque<TrailPoint> trail = new ArrayDeque<>();
        /** Exact pixel-accurate world-space wingtips captured from ElytraFeatureRenderer. */
        public Vec3d exactLeftWingtip;
        public Vec3d exactRightWingtip;
        public long exactWingtipTimeMs = -1L;
    }

    public static final class ShockwaveRing {
        public final Vec3d origin;
        public final Vec3d axis;
        public final long startTimeMs;
        public final float durationSec;
        public final float maxRadius;
        /** Whether the boom's flash of light starts at this ring's origin (FlightFx). */
        public final boolean flash;
        /** Whether it is the local player's boom, which ages on the slow motion clock (ringAgeMs). */
        public final boolean local;
        /** The flyer whose boom it is; the flash follows that flyer (FlightFx). */
        public final UUID owner;

        public ShockwaveRing(Vec3d origin, Vec3d axis, long startTimeMs, float durationSec, float maxRadius,
                             boolean flash, boolean local, UUID owner) {
            this.origin = origin;
            this.axis = axis;
            this.startTimeMs = startTimeMs;
            this.durationSec = durationSec;
            this.maxRadius = maxRadius;
            this.flash = flash;
            this.local = local;
            this.owner = owner;
        }
    }

    private static final int MAX_TRAIL_POINTS = 48;
    private static final long MAX_TRAIL_AGE_MS = 1100L;

    private static final Map<UUID, PlayerFlightState> STATES = new ConcurrentHashMap<>();
    private static final List<ShockwaveRing> SHOCKWAVES = new ArrayList<>();

    private static long localBoomStartMs = -1L;
    /** How far below Mach 1 the speed must fall to boom again. */
    private static final double BOOM_REARM = 0.15;
    /** Mach numbers of the vapor cone: where it starts, where it is full, where it starts to go and where it is gone. */
    private static final double VAPOR_FROM = 0.88, VAPOR_FULL = 0.97, VAPOR_HOLD = 1.03, VAPOR_GONE = 1.15;
    private static float localTransonicBuildup = 0.0f;
    /** The slow motion: its length in real seconds and the clock's rate meanwhile. */
    static final float SLOW_S = 0.25f, SLOW_RATE = 0.3f;

    /** Forgets every state and effect; the feature's onDisable. */
    public static void clear() {
        STATES.clear();
        SHOCKWAVES.clear();
        localBoomStartMs = -1L;
        localTransonicBuildup = 0.0f;
    }

    public static PlayerFlightState getState(UUID uuid) {
        return STATES.get(uuid);
    }

    public static float getLocalTransonicBuildup() {
        return localTransonicBuildup;
    }

    public static void recordExactWingtips(UUID uuid, Vec3d leftWorld, Vec3d rightWorld) {
        PlayerFlightState state = STATES.computeIfAbsent(uuid, k -> new PlayerFlightState());
        state.exactLeftWingtip = leftWorld;
        state.exactRightWingtip = rightWorld;
        state.exactWingtipTimeMs = System.currentTimeMillis();
    }

    public static List<ShockwaveRing> getShockwaves() {
        return SHOCKWAVES;
    }

    /**
     * Seconds of the local boom's own clock, -1 before any: real seconds, or with boom_slowmo slowed to SLOW_RATE
     * for the first SLOW_S, so its screen ripple and view punch take the slow motion too.
     */
    public static float getLocalBoomClock() {
        float t = getLocalSecondsSinceBoom();
        return t < 0.0f ? t : slow(t);
    }

    private static float slow(float t) {
        if (!FlightConfig.get().boomSlowmo) return t;
        return t < SLOW_S ? t * SLOW_RATE : t - SLOW_S * (1.0f - SLOW_RATE);
    }

    /** Milliseconds a ring has run at nowMs, negative before its start; the local boom's on the slow clock. */
    public static long ringAgeMs(ShockwaveRing ring, long nowMs) {
        if (!ring.local || localBoomStartMs < 0L || nowMs < localBoomStartMs) return nowMs - ring.startTimeMs;
        return localBoomStartMs + (long) (slow((nowMs - localBoomStartMs) / 1000.0f) * 1000.0f) - ring.startTimeMs;
    }

    public static float getLocalSecondsSinceBoom() {
        if (localBoomStartMs < 0L) {
            return -1.0f;
        }
        return (System.currentTimeMillis() - localBoomStartMs) / 1000.0f;
    }

    public static void onClientTick(MinecraftClient client) {
        ClientWorld world = client.world;
        if (world == null) {
            STATES.clear();
            SHOCKWAVES.clear();
            localBoomStartMs = -1L;
            localTransonicBuildup = 0.0f;
            return;
        }

        FlightConfig cfg = FlightConfig.get();
        double machThresholdBps = Math.max(10.0, cfg.machSpeedBlocksPerSec);
        long now = System.currentTimeMillis();
        float nextBuildup = 0.0f;

        Iterator<ShockwaveRing> ringIt = SHOCKWAVES.iterator();
        while (ringIt.hasNext()) {
            ShockwaveRing ring = ringIt.next();
            if (ringAgeMs(ring, now) / 1000.0f >= ring.durationSec) {
                ringIt.remove();
            }
        }

        for (PlayerEntity player : world.getPlayers()) {
            UUID id = player.getUuid();
            PlayerFlightState state = STATES.computeIfAbsent(id, k -> new PlayerFlightState());

            boolean riptiding = player.isUsingRiptide();
            boolean elytra = cfg.enableElytraEffects && player.isFallFlying();
            boolean active = riptiding || elytra;

            Vec3d vel = player.getVelocity();
            Vec3d posDelta = new Vec3d(
                    player.getX() - player.prevX,
                    player.getY() - player.prevY,
                    player.getZ() - player.prevZ
            );

            Vec3d effectiveVel = posDelta.lengthSquared() > vel.lengthSquared() ? posDelta : vel;
            double rawSpeedBps = effectiveVel.length() * 20.0;

            state.isRiptide = riptiding;
            state.isElytra = elytra;

            // Prune expired trail points regardless of active state so tails fade cleanly after landing
            while (!state.trail.isEmpty() && (now - state.trail.peekLast().timeMs) > MAX_TRAIL_AGE_MS) {
                state.trail.removeLast();
            }

            if (active) {
                if (!state.active) {
                    state.smoothedSpeedBps = rawSpeedBps;
                } else {
                    state.smoothedSpeedBps = state.smoothedSpeedBps * 0.35 + rawSpeedBps * 0.65;
                }

                if (rawSpeedBps > 1.5) {
                    Vec3d targetDir = effectiveVel.normalize();
                    state.flightDir = state.flightDir.multiply(0.28).add(targetDir.multiply(0.72)).normalize();
                } else {
                    state.flightDir = player.getRotationVec(1.0f).normalize();
                }

                double mach = state.smoothedSpeedBps / machThresholdBps;
                state.lastMach = mach;

                // Progressive speed factor: starts very light at ~14 b/s, grows smoothly toward Mach 1 (314 b/s)
                // Using a gentle curve so low/medium speeds stay slim and elegant, then thicken dramatically near/above Mach 1
                double normalized = MathHelper.clamp((state.smoothedSpeedBps - 14.0) / Math.max(20.0, machThresholdBps - 14.0), 0.0, 1.8);
                float targetSpeedFactor = (float) Math.pow(Math.min(1.0, normalized), 0.85)
                        + (float) Math.max(0.0, (normalized - 1.0) * 0.35);
                if (riptiding) {
                    // Ensure Riptide always has at least a slim delicate stream right on launch
                    targetSpeedFactor = Math.max(targetSpeedFactor, 0.22f);
                }
                state.speedFactor += (targetSpeedFactor - state.speedFactor) * 0.35f;

                boolean supersonic = mach >= 1.0;

                if (player == client.player && !supersonic && mach > 0.82) {
                    nextBuildup = (float) MathHelper.clamp((mach - 0.82) / 0.18, 0.0, 1.0);
                }

                // Sustained supersonic effects (Mach diamonds + bow shock + ionized violet-blue glow)
                float targetSuper = (float) MathHelper.clamp((mach - 0.99) / 0.14, 0.0, 1.0);
                state.superFade += (targetSuper - state.superFade) * 0.40f;

                // Growth past Mach 1 and the speeding up, for effects that keep growing with speed.
                float targetSurge = (float) Math.log1p(Math.max(0.0, mach - 1.0));
                state.surge += (targetSurge - state.surge) * 0.35f;
                // The first tick of a flight has no last speed yet; without this it would read as a huge jump.
                if (!state.active) state.prevSpeedBps = state.smoothedSpeedBps;
                float rise = (float) Math.max(0.0, (state.smoothedSpeedBps - state.prevSpeedBps) * 20.0);
                state.accel += (rise - state.accel) * 0.25f;
                state.prevSpeedBps = state.smoothedSpeedBps;

                // The sonic boom, once on passing Mach 1; falling BOOM_REARM below it re-arms it.
                if (state.boomed && mach < 1.0 - BOOM_REARM) state.boomed = false;
                if (mach >= 1.0 && !state.boomed && (now - state.lastBoomTimeMs) > 750L) {
                    state.boomed = true;
                    state.lastBoomTimeMs = now;
                    Vec3d boomPos = player.getPos().add(0.0, player.getHeight() * 0.45, 0.0);

                    if (cfg.enableShockwave) {
                        // Staggered rings, the first with the flash, and a wide slow one outside them all for the
                        // scale of the moment (user request 2026-12-30: more impact).
                        Vec3d axis = state.flightDir;
                        boolean local = player == client.player;
                        SHOCKWAVES.add(new ShockwaveRing(boomPos, axis, now, 0.85f, 32.0f, true, local, id));
                        SHOCKWAVES.add(new ShockwaveRing(boomPos.add(axis.multiply(-1.2)), axis, now + 60L, 0.72f, 22.5f, false, local, id));
                        SHOCKWAVES.add(new ShockwaveRing(boomPos.add(axis.multiply(0.8)), axis, now, 0.45f, 10.0f, false, local, id));
                        SHOCKWAVES.add(new ShockwaveRing(boomPos.add(axis.multiply(-2.5)), axis, now + 120L, 1.4f, 64.0f, false, local, id));
                    }
                    // The local boom's clock drives the HUD banner and, when boom_screen is on, the screen distortion.
                    if (player == client.player) localBoomStartMs = now;

                    if (cfg.enableSonicBoomSound) {
                        if (player == client.player) {
                            FlightSound.playSonicBoom(client.player);
                        } else if (cfg.observerSound) {
                            FlightSound.hearBoom(client, boomPos, id);
                        } else {
                            world.playSound(
                                    boomPos.x, boomPos.y, boomPos.z,
                                    FlightSound.SONIC_BOOM,
                                    SoundCategory.PLAYERS,
                                    1.2f, 1.0f, false
                            );
                        }
                    }
                }

                // Vapor cone: the transonic window; it forms within a few ticks and evaporates over about half a
                // second, so a fast pass through Mach 1 still shows it briefly.
                float vapor = (float) (smooth(VAPOR_FROM, VAPOR_FULL, mach) * (1.0 - smooth(VAPOR_HOLD, VAPOR_GONE, mach)));
                state.vaporFade += (vapor - state.vaporFade) * (vapor > state.vaporFade ? 0.6f : 0.12f);

                // Record smooth trail sample for curved body wake & Elytra wingtip contrails
                if (state.speedFactor > 0.06f) {
                    Vec3d forward = state.flightDir;
                    Vec3d right = buildRightAxis(forward);
                    Vec3d up = forward.crossProduct(right).normalize();
                    Vec3d bodyCenter = player.getPos().add(0.0, player.getHeight() * 0.45, 0.0);

                    // Use exact captured Elytra bone wingtips when available (fresh within 150ms), else fallback
                    Vec3d leftWing;
                    Vec3d rightWing;
                    if (elytra && state.exactLeftWingtip != null && state.exactRightWingtip != null
                            && (now - state.exactWingtipTimeMs) < 150L) {
                        leftWing = state.exactLeftWingtip;
                        rightWing = state.exactRightWingtip;
                    } else {
                        double wingSpan = elytra ? 1.18 : 0.48;
                        Vec3d wingBase = bodyCenter.add(forward.multiply(-0.48)).add(up.multiply(0.10));
                        leftWing = wingBase.add(right.multiply(-wingSpan));
                        rightWing = wingBase.add(right.multiply(wingSpan));
                    }

                    state.trail.addFirst(new TrailPoint(bodyCenter.add(forward.multiply(-0.55)), leftWing, rightWing, state.speedFactor, state.superFade, elytra, now,
                            state.smoothedSpeedBps));
                    while (state.trail.size() > MAX_TRAIL_POINTS) {
                        state.trail.removeLast();
                    }
                }

                // Subtle fine-grained air sparks (scaled with speed so slow flight stays clean)
                if (cfg.enableJetPlume && state.speedFactor > 0.25f) {
                    spawnSubtleSparks(world, player, state);
                }

                state.wasSupersonic = supersonic;
            } else {
                state.boomed = false;
                state.surge *= 0.65f;
                state.accel = 0.0f;
                state.prevSpeedBps = 0.0;
                state.smoothedSpeedBps *= 0.60;
                state.lastMach = 0.0;
                state.speedFactor *= 0.65f;
                state.wasSupersonic = false;
                state.vaporFade *= 0.60f;
                state.superFade *= 0.65f;
                if (state.speedFactor < 0.01f) state.speedFactor = 0.0f;
                if (state.vaporFade < 0.01f) state.vaporFade = 0.0f;
                if (state.superFade < 0.01f) state.superFade = 0.0f;
            }

            state.active = active;
        }

        localTransonicBuildup += (nextBuildup - localTransonicBuildup) * 0.35f;
        if (localTransonicBuildup < 0.005f) localTransonicBuildup = 0.0f;

        STATES.keySet().removeIf(uuid -> world.getPlayerByUuid(uuid) == null);
    }

    /** 0 below edge0, 1 above edge1, eased in between. */
    private static double smooth(double edge0, double edge1, double x) {
        double t = MathHelper.clamp((x - edge0) / (edge1 - edge0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static void spawnSubtleSparks(ClientWorld world, PlayerEntity player, PlayerFlightState state) {
        Vec3d forward = state.flightDir;
        Vec3d back = forward.multiply(-1.0);
        Vec3d right = buildRightAxis(forward);
        Vec3d up = forward.crossProduct(right).normalize();
        Vec3d center = player.getPos().add(0.0, player.getHeight() * 0.45, 0.0);

        if (world.random.nextFloat() < Math.min(0.95f, 0.25f + state.speedFactor * 0.85f)) {
            int sparkCount = state.superFade > 0.3f ? 2 : 1;
            for (int i = 0; i < sparkCount; i++) {
                double angle = world.random.nextDouble() * Math.PI * 2.0;
                double radius = 0.25 + world.random.nextDouble() * (0.45 + state.speedFactor * 0.65);
                Vec3d p = center
                        .add(right.multiply(Math.cos(angle) * radius))
                        .add(up.multiply(Math.sin(angle) * radius))
                        .add(back.multiply(0.4 + world.random.nextDouble() * 1.4));
                world.addParticle(
                        ParticleTypes.END_ROD,
                        p.x, p.y, p.z,
                        back.x * 0.08, back.y * 0.08, back.z * 0.08
                );
            }
        }

        if (state.vaporFade > 0.18f) {
            double angle = world.random.nextDouble() * Math.PI * 2.0;
            double r = 0.85 + world.random.nextDouble() * 0.55;
            Vec3d mistPos = center.add(back.multiply(0.75))
                    .add(right.multiply(Math.cos(angle) * r))
                    .add(up.multiply(Math.sin(angle) * r));
            world.addParticle(
                    ParticleTypes.CLOUD,
                    mistPos.x, mistPos.y, mistPos.z,
                    back.x * 0.10, back.y * 0.10, back.z * 0.10
            );
        }
    }

    public static Vec3d buildRightAxis(Vec3d forward) {
        Vec3d worldUp = Math.abs(forward.y) > 0.92 ? new Vec3d(1, 0, 0) : new Vec3d(0, 1, 0);
        return forward.crossProduct(worldUp).normalize();
    }
}
