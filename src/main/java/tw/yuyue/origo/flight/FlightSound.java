package tw.yuyue.origo.flight;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.sound.MovingSoundInstance;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Flight sounds of the Elytra experience, in place of the vanilla elytra wind (muted by SoundFilterMixin while on):
 * looping layers on the local player, a wind rush and a jet hum that rise with speed (the hum louder while a
 * firework or riptide pushes), a roar above Mach 1 and the shriek (TEAR and TEAR_HIGH, a self-made flute-like edge
 * tone, see flight/tear.ogg), plus a one-shot transonic cue near Mach 0.84 and the boom on
 * crossing Mach 1 (with a low thunder under it). Other players' booms play at their position from FlightState.
 * By speed (user request 2026-12-30): near silent at a take-off glide, a little like vanilla's wind, then louder on
 * the way to Mach 1 (on a power of the speed, so it starts slowly), and past it ever sharper: the pitch climbs with
 * the log of the speed to the game's top pitch, 2, at HIGH_MACH, while the volume keeps rising a little.
 * The switch (user request 2026-12-30: in the later speeds a sound should fade in and climb while the wind gives
 * way): the shriek whispers from Mach 0.8, then from SWITCH_FROM to SWITCH_FULL it takes over, up to full volume,
 * while the hum and the roar fall to a low bed under it and the wind to a faint, gusting rumble of turbulence
 * (WIND_FLOOR; user request 2026-12-30: not gone altogether). Its pitch climbs evenly on the log of the Mach number
 * from SWITCH_FROM, TEAR_OCTAVES octaves by TEAR_MACH (shriekPitch; user request 2026-12-30: sharper still the
 * faster). The game's pitch stops at 2, so past it the octave-up tear_high.ogg takes over (TEAR_HIGH): in one go,
 * over the layers' own fade of about 0.3 s, with a gap (HIGH_ON, HIGH_OFF), as two loops of one pitch played
 * together would beat against each other wherever the flight held that speed.
 * With boom_slowmo the layers hush for the slow motion right after the local boom, so the crack stands alone.
 * The hyperspace jump (HyperJump, user request 2026-12-31: the sound to hit as hard as the look), all self-made
 * (flight/jump*.ogg, flight/hyperspace.ogg): a hum loop that climbs with the charge (JUMP_CHARGE), the jump itself as
 * one shot cut to HyperJump's timeline (JUMP: the inrush, a pulse for each gate ring, a hush, the burst at the flash
 * and its tail), under the flash vanilla's warden boom and thunder pitched low, a roaring loop while in hyperspace
 * (HYPERSPACE) and a shot for the exit (JUMP_EXIT); the other layers duck meanwhile (HyperJump.duck).
 * Onlookers (observer_sound, user decision 2026-12-30), for other players as sound travels at mach_speed: a boom
 * arrives after its distance at that speed, as the double crack of an N-wave; a supersonic flyer is silent until its
 * Mach cone sweeps over the listener, which brings its boom; and the nearest flyers get a wind loop whose pitch the
 * Doppler shift raises while they come and drops as they go (FlybySound). Far booms play a few blocks away in their
 * direction, louder the nearer the source, since the game's own fall-off ends at 16 blocks.
 *
 * How: client-only sound events of the origo namespace (assets/origo/sounds.json), played as MovingSoundInstance
 * that fade their own volume and pitch toward the targets each tick; a layer ends itself once the flight is over and
 * its volume is down. All of them use the players category, so its volume slider rules them.
 * Risk, why the local layers and the local boom sit at the listener (relative, no fall-off): the game moves the
 * listener every frame (MinecraftClient.render) but a sound's position only every tick, and a mono sound fades out
 * over 16 blocks. At speed the listener runs ahead of a sound set at the player by up to a tick of flight, 294
 * blocks at Mach 18, so the mono wind and shriek were silent most of the time (user report 2026-12-30: no shriek)
 * and the boom left behind at its spot was cut off within about 70 ms; the stereo jet and roar are never placed.
 * Depends on: FlightState, FlightView, FlightConfig, HyperJump. Client thread only.
 */
public final class FlightSound {

    public static final SoundEvent WIND_LOOP = SoundEvent.of(new Identifier("origo", "flight_wind"));
    public static final SoundEvent JET_CRUISE = SoundEvent.of(new Identifier("origo", "flight_jet"));
    public static final SoundEvent SUPERSONIC_ROAR = SoundEvent.of(new Identifier("origo", "flight_supersonic"));
    public static final SoundEvent SONIC_CROSSING = SoundEvent.of(new Identifier("origo", "flight_transonic"));
    public static final SoundEvent SONIC_BOOM = SoundEvent.of(new Identifier("origo", "flight_sonic_boom"));
    public static final SoundEvent TEAR = SoundEvent.of(new Identifier("origo", "flight_tear"));
    public static final SoundEvent TEAR_HIGH = SoundEvent.of(new Identifier("origo", "flight_tear_high"));
    public static final SoundEvent JUMP = SoundEvent.of(new Identifier("origo", "flight_jump"));
    public static final SoundEvent JUMP_CHARGE = SoundEvent.of(new Identifier("origo", "flight_jump_charge"));
    public static final SoundEvent HYPERSPACE = SoundEvent.of(new Identifier("origo", "flight_hyperspace"));
    public static final SoundEvent JUMP_EXIT = SoundEvent.of(new Identifier("origo", "flight_jump_exit"));

    private static FlightLoopSound windSound;
    private static FlightLoopSound jetSound;
    private static FlightLoopSound superSound;
    private static FlightLoopSound tearSound, tearHighSound;
    private static FlightLoopSound chargeSound, hyperSound;
    /** The jump's one shot while it may still be stopped (a jump cancelled before its flash). */
    private static SoundInstance jumpShot;
    /** Whether the shriek plays on its octave-up loop (TEAR_HIGH), with the gap HIGH_ON to HIGH_OFF. */
    private static boolean shriekHigh;

    private static boolean playedCrossingCue = false;

    /** A boom on its way to the listener: when it arrives, where from, how loud and at what pitch. */
    private record Pending(long dueMs, Vec3d from, float volume, float pitch) {}
    private static final List<Pending> PENDING = new ArrayList<>();
    /** Per other player: whether the listener was in its Mach cone last tick, and when its last boom arrived. */
    private static final Map<UUID, Boolean> IN_CONE = new HashMap<>();
    private static final Map<UUID, Long> LAST_HEARD = new HashMap<>();
    private static final Map<UUID, FlybySound> FLYBYS = new HashMap<>();
    /** Blocks a boom carries, blocks within which flyers get a flyby loop, and how many loops at most. */
    private static final double BOOM_RANGE = 640.0, FLYBY_RANGE = 80.0;
    private static final int MAX_FLYBYS = 6;
    /** One player's booms closer than this are one boom (its Mach 1 boom and its cone passing). */
    private static final long BOOM_GAP_MS = 2000L;
    /** The N-wave's second crack: its delay and its share of the first one's volume. */
    private static final long DOUBLE_MS = 120L;
    private static final float DOUBLE_VOL = 0.7f;
    /** Blocks per second of a take-off glide, where the wind is all but silent, and the Mach number of the top pitch. */
    private static final double TAKEOFF_BPS = 15.0, HIGH_MACH = 30_000.0;
    /** Mach numbers where the shriek starts to take over, where it has, and where its pitch tops out. */
    private static final double SWITCH_FROM = 3.0, SWITCH_FULL = 30.0, TEAR_MACH = 3_000.0;
    /**
     * The shriek's pitch against tear.ogg (988 Hz) up to SWITCH_FROM, and the octaves it climbs by TEAR_MACH: about
     * 690 Hz, then 1.2 kHz at Mach 30, 1.8 kHz at Mach 150 and 3.9 kHz from Mach 3000.
     */
    private static final float TEAR_LOW = 0.7f, TEAR_OCTAVES = 2.5f;
    /** That pitch at which the shriek moves up to TEAR_HIGH, and below which it moves back. */
    private static final float HIGH_ON = 2.0f, HIGH_OFF = 1.88f;
    /** Share of its volume the wind keeps once the shriek has taken over, before its gusts. */
    private static final float WIND_FLOOR = 0.3f;
    /** Mach number where the shriek's faint whisper starts. */
    private static final double TEAR_FROM = 0.8;

    public static void onClientTick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        FlightConfig cfg = FlightConfig.get();

        if (player == null || client.world == null || !cfg.enableSonicBoomSound) {
            stopAll(client);
            playedCrossingCue = false;
            return;
        }
        if (cfg.observerSound) {
            long now = System.currentTimeMillis();
            playPending(client, now);
            sweepCones(client, now);
            updateFlybys(client);
        } else {
            stopObservers(client);
        }

        FlightState.PlayerFlightState state = FlightState.getState(player.getUuid());
        boolean flying = state != null && state.active;

        if (!flying) {
            playedCrossingCue = false;
            return;
        }

        // Ensure looping flight audio layers are active
        if (windSound == null || windSound.isDone()) {
            windSound = new FlightLoopSound(WIND_LOOP, player, LoopLayer.WIND);
            client.getSoundManager().play(windSound);
        }
        if (jetSound == null || jetSound.isDone()) {
            jetSound = new FlightLoopSound(JET_CRUISE, player, LoopLayer.JET);
            client.getSoundManager().play(jetSound);
        }
        if (superSound == null || superSound.isDone()) {
            superSound = new FlightLoopSound(SUPERSONIC_ROAR, player, LoopLayer.SUPERSONIC);
            client.getSoundManager().play(superSound);
        }
        if (tearSound == null || tearSound.isDone()) {
            tearSound = new FlightLoopSound(TEAR, player, LoopLayer.TEAR);
            client.getSoundManager().play(tearSound);
        }
        if (tearHighSound == null || tearHighSound.isDone()) {
            tearHighSound = new FlightLoopSound(TEAR_HIGH, player, LoopLayer.TEAR_HIGH);
            client.getSoundManager().play(tearHighSound);
        }
        if (cfg.hyperJump && (chargeSound == null || chargeSound.isDone())) {
            chargeSound = new FlightLoopSound(JUMP_CHARGE, player, LoopLayer.CHARGE);
            client.getSoundManager().play(chargeSound);
        }
        if (cfg.hyperJump && (hyperSound == null || hyperSound.isDone())) {
            hyperSound = new FlightLoopSound(HYPERSPACE, player, LoopLayer.HYPER);
            client.getSoundManager().play(hyperSound);
        }
        float shriek = shriekPitch(state.smoothedSpeedBps / Math.max(10.0, cfg.machSpeedBlocksPerSec));
        if (shriek >= HIGH_ON) shriekHigh = true;
        else if (shriek < HIGH_OFF) shriekHigh = false;

        // Play transonic airframe stress cue when surging from 0.82 to 0.99 Mach
        if (state.lastMach >= 0.84 && state.lastMach < 1.0) {
            if (!playedCrossingCue) {
                playedCrossingCue = true;
                client.world.playSound(
                        player.getX(), player.getY(), player.getZ(),
                        SONIC_CROSSING, SoundCategory.PLAYERS,
                        0.75f, 1.0f, false
                );
            }
        } else if (state.lastMach < 0.72) {
            playedCrossingCue = false;
        }
    }

    public static void playSonicBoom(ClientPlayerEntity player) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || !FlightConfig.get().enableSonicBoomSound) {
            return;
        }
        // The crack and a low thunder under it, at the listener (see the class notes: left at the boom's spot, the
        // player outran them within a few ticks); full gain, as the old volume of 1.35 was past the cap of 1.
        client.getSoundManager().play(atListener(SONIC_BOOM, 1.0f, 1.0f));
        client.getSoundManager().play(atListener(net.minecraft.sound.SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER,
                0.70f, 0.58f));
    }

    /** HyperJump, at the jump: its one shot, which holds the whole run up to the flash and the burst's tail. */
    static void playJump(MinecraftClient client) {
        if (client.world == null || !FlightConfig.get().enableSonicBoomSound) return;
        jumpShot = atListener(JUMP, 1.0f, 1.0f);
        client.getSoundManager().play(jumpShot);
    }

    /** HyperJump, at the flash: vanilla's warden boom and thunder pitched low under the jump's own burst. */
    static void playJumpBang(MinecraftClient client) {
        jumpShot = null;
        if (client.world == null || !FlightConfig.get().enableSonicBoomSound) return;
        client.getSoundManager().play(atListener(net.minecraft.sound.SoundEvents.ENTITY_WARDEN_SONIC_BOOM, 1.0f, 0.55f));
        client.getSoundManager().play(atListener(net.minecraft.sound.SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER,
                0.8f, 0.5f));
    }

    /** HyperJump, at the exit from hyperspace: the drop back. */
    static void playJumpExit(MinecraftClient client) {
        if (client.world == null || !FlightConfig.get().enableSonicBoomSound) return;
        client.getSoundManager().play(atListener(JUMP_EXIT, 1.0f, 1.0f));
    }

    /** HyperJump, a jump cancelled before its flash: its one shot stops, so the burst inside it never plays. */
    static void stopJump(MinecraftClient client) {
        if (jumpShot != null) client.getSoundManager().stop(jumpShot);
        jumpShot = null;
    }

    /** A one-shot at the listener with no fall-off, in the players category. */
    private static PositionedSoundInstance atListener(SoundEvent event, float volume, float pitch) {
        return new PositionedSoundInstance(event.getId(), SoundCategory.PLAYERS, volume, pitch,
                SoundInstance.createRandom(), false, 0, SoundInstance.AttenuationType.NONE, 0.0, 0.0, 0.0, true);
    }

    /** The shriek's pitch against tear.ogg's own at a Mach number (see TEAR_LOW); past 2 it is TEAR_HIGH's times 2. */
    private static float shriekPitch(double mach) {
        double t = MathHelper.clamp(Math.log10(Math.max(1e-6, mach) / SWITCH_FROM) / Math.log10(TEAR_MACH / SWITCH_FROM),
                0.0, 1.0);
        return (float) (TEAR_LOW * Math.pow(2.0, TEAR_OCTAVES * t));
    }

    /** The turbulence's slow, uneven swell, 0.4 to 1: three sines at unrelated rates. */
    private static float gust() {
        double t = System.currentTimeMillis() / 1000.0;
        double g = Math.sin(t * 2.0 * Math.PI * 0.7) + 0.6 * Math.sin(t * 2.0 * Math.PI * 1.6 + 1.3)
                + 0.4 * Math.sin(t * 2.0 * Math.PI * 2.9 + 2.1);
        return (float) (0.7 + 0.15 * g);
    }

    /** t clamped to 0..1 and eased (smoothstep). */
    private static float ease(double t) {
        float x = (float) MathHelper.clamp(t, 0.0, 1.0);
        return x * x * (3.0f - 2.0f * x);
    }

    /**
     * FlightState, when another player passes Mach 1 at pos: the boom reaches the listener after the distance at the
     * speed of sound (mach_speed), so a far one comes seconds late.
     */
    static void hearBoom(MinecraftClient client, Vec3d pos, UUID id) {
        if (client.player == null) return;
        double d = client.player.getEyePos().distanceTo(pos);
        if (d > BOOM_RANGE) return;
        long due = System.currentTimeMillis()
                + (long) (d / Math.max(10.0, FlightConfig.get().machSpeedBlocksPerSec) * 1000.0);
        queueBoom(due, pos, d);
        LAST_HEARD.put(id, due);
    }

    /** A double boom from from, dist blocks off, due at the given time. */
    private static void queueBoom(long due, Vec3d from, double dist) {
        float vol = (float) (1.3 * MathHelper.clamp(1.0 - dist / BOOM_RANGE, 0.25, 1.0));
        PENDING.add(new Pending(due, from, vol, 1.0f));
        PENDING.add(new Pending(due + DOUBLE_MS, from, vol * DOUBLE_VOL, 0.92f));
    }

    private static void playPending(MinecraftClient client, long now) {
        if (PENDING.isEmpty()) return;
        Vec3d ear = client.player.getEyePos();
        Iterator<Pending> it = PENDING.iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            if (p.dueMs() > now) continue;
            it.remove();
            // From its direction but a few blocks off, so a far boom is still heard at its own volume.
            Vec3d to = p.from().subtract(ear);
            double d = to.length();
            Vec3d at = d < 1e-3 ? ear : ear.add(to.multiply(Math.min(d, 6.0) / d));
            client.world.playSound(at.x, at.y, at.z, SONIC_BOOM, SoundCategory.PLAYERS, p.volume(), p.pitch(), false);
        }
    }

    /**
     * Each tick: a supersonic player's boom when the listener comes into its Mach cone (half angle asin(1 / Mach),
     * behind it), heard from the point of its path abeam; not on the tick a player first shows up already past.
     */
    private static void sweepCones(MinecraftClient client, long now) {
        Vec3d ear = client.player.getEyePos();
        for (PlayerEntity other : client.world.getPlayers()) {
            if (other == client.player) continue;
            UUID id = other.getUuid();
            FlightState.PlayerFlightState s = FlightState.getState(id);
            boolean inside = false;
            Vec3d abeam = null;
            double radial = 0.0;
            if (s != null && s.active && s.lastMach >= 1.05) {
                Vec3d center = other.getPos().add(0.0, other.getHeight() * 0.45, 0.0);
                Vec3d rel = ear.subtract(center);
                double behind = -rel.dotProduct(s.flightDir);
                if (behind > 0.0) {
                    radial = rel.add(s.flightDir.multiply(behind)).length();
                    // tan(asin(1 / M)) = 1 / sqrt(M^2 - 1)
                    inside = radial * Math.sqrt(s.lastMach * s.lastMach - 1.0) <= behind
                            && Math.hypot(behind, radial) < BOOM_RANGE;
                    abeam = center.subtract(s.flightDir.multiply(behind));
                }
            }
            Boolean was = IN_CONE.put(id, inside);
            if (inside && was != null && !was) {
                Long last = LAST_HEARD.get(id);
                if (last == null || Math.abs(now - last) > BOOM_GAP_MS) {
                    queueBoom(now, abeam, radial);
                    LAST_HEARD.put(id, now);
                }
            }
        }
        IN_CONE.keySet().removeIf(id -> client.world.getPlayerByUuid(id) == null);
        LAST_HEARD.keySet().removeIf(id -> client.world.getPlayerByUuid(id) == null);
    }

    /** Starts a flyby loop for the nearest flying players without one, at most MAX_FLYBYS in all. */
    private static void updateFlybys(MinecraftClient client) {
        FLYBYS.values().removeIf(FlybySound::isDone);
        if (FLYBYS.size() >= MAX_FLYBYS) return;
        Vec3d ear = client.player.getEyePos();
        List<PlayerEntity> near = new ArrayList<>();
        for (PlayerEntity other : client.world.getPlayers()) {
            if (other == client.player || FLYBYS.containsKey(other.getUuid())) continue;
            FlightState.PlayerFlightState s = FlightState.getState(other.getUuid());
            if (s == null || !s.active || s.smoothedSpeedBps < 25.0) continue;
            if (other.getEyePos().squaredDistanceTo(ear) > FLYBY_RANGE * FLYBY_RANGE) continue;
            near.add(other);
        }
        near.sort(Comparator.comparingDouble(p -> p.getEyePos().squaredDistanceTo(ear)));
        for (PlayerEntity other : near) {
            if (FLYBYS.size() >= MAX_FLYBYS) break;
            FlybySound sound = new FlybySound(other);
            FLYBYS.put(other.getUuid(), sound);
            client.getSoundManager().play(sound);
        }
    }

    private static void stopObservers(MinecraftClient client) {
        for (FlybySound sound : FLYBYS.values()) client.getSoundManager().stop(sound);
        FLYBYS.clear();
        PENDING.clear();
        IN_CONE.clear();
        LAST_HEARD.clear();
    }

    static void stopAll(MinecraftClient client) {
        stopObservers(client);
        if (windSound != null) {
            client.getSoundManager().stop(windSound);
            windSound = null;
        }
        if (jetSound != null) {
            client.getSoundManager().stop(jetSound);
            jetSound = null;
        }
        if (superSound != null) {
            client.getSoundManager().stop(superSound);
            superSound = null;
        }
        if (tearSound != null) {
            client.getSoundManager().stop(tearSound);
            tearSound = null;
        }
        if (tearHighSound != null) {
            client.getSoundManager().stop(tearHighSound);
            tearHighSound = null;
        }
        if (chargeSound != null) {
            client.getSoundManager().stop(chargeSound);
            chargeSound = null;
        }
        if (hyperSound != null) {
            client.getSoundManager().stop(hyperSound);
            hyperSound = null;
        }
        stopJump(client);
    }

    private enum LoopLayer {
        WIND, JET, SUPERSONIC, TEAR, TEAR_HIGH, CHARGE, HYPER
    }

    private static final class FlightLoopSound extends MovingSoundInstance {
        private final ClientPlayerEntity player;
        private final LoopLayer layer;

        FlightLoopSound(SoundEvent event, ClientPlayerEntity player, LoopLayer layer) {
            super(event, SoundCategory.PLAYERS, SoundInstance.createRandom());
            this.player = player;
            this.layer = layer;
            this.repeat = true;
            this.repeatDelay = 0;
            this.volume = 0.01f;
            this.pitch = 1.0f;
            // At the listener with no fall-off (see the class notes); x, y and z stay 0.
            this.relative = true;
            this.attenuationType = SoundInstance.AttenuationType.NONE;
        }

        @Override
        public void tick() {
            MinecraftClient client = MinecraftClient.getInstance();
            FlightConfig cfg = FlightConfig.get();
            if (player.isRemoved() || !cfg.enableSonicBoomSound) {
                setDone();
                return;
            }

            FlightState.PlayerFlightState state = FlightState.getState(player.getUuid());
            if (state == null || (!state.active && this.volume < 0.02f)) {
                setDone();
                return;
            }

            float superF = state.superFade;
            boolean boosting = FlightView.fireworkBoosting() || state.isRiptide;
            double mach1 = Math.max(10.0, cfg.machSpeedBlocksPerSec);
            double speed = Math.max(0.0, state.smoothedSpeedBps);
            // low: 0 at a take-off glide to 1 at Mach 1; high: 0 at Mach 1 to 1 at HIGH_MACH on the log of the speed.
            float low = (float) MathHelper.clamp((speed - TAKEOFF_BPS) / (mach1 - TAKEOFF_BPS), 0.0, 1.0);
            float rise = (float) Math.pow(low, 1.6);
            float high = (float) MathHelper.clamp(Math.log10(Math.max(1.0, speed / mach1)) / Math.log10(HIGH_MACH), 0.0, 1.0);
            // On the log of the Mach number: sw, the switch, 0 to SWITCH_FROM and 1 from SWITCH_FULL, eased; pre, the
            // shriek's whisper, 0 at TEAR_FROM to 1 at SWITCH_FROM; shriek, its pitch; its volume eases off a little
            // toward the top, where the ear is most sensitive.
            double mach = Math.max(1e-6, speed / mach1);
            float sw = ease(Math.log10(mach / SWITCH_FROM) / Math.log10(SWITCH_FULL / SWITCH_FROM));
            float pre = (float) MathHelper.clamp(Math.log10(mach / TEAR_FROM) / Math.log10(SWITCH_FROM / TEAR_FROM),
                    0.0, 1.0);
            float shriek = shriekPitch(mach);
            float shriekVol = MathHelper.lerp(sw, 0.22f * pre, 0.9f)
                    * (1.0f - 0.15f * MathHelper.clamp((shriek - 2.0f) / 2.0f, 0.0f, 1.0f));

            float targetVol;
            float targetPitch;

            if (!state.active) {
                targetVol = 0.0f;
                targetPitch = 0.85f;
            } else {
                switch (layer) {
                    case WIND -> {
                        // The air rushing past: a breath at take-off, full by Mach 1, then sharper and still louder;
                        // through the switch it sinks to WIND_FLOOR and a lower pitch, gusting, the turbulence under
                        // the shriek.
                        float full = Math.min(0.96f, 0.06f + rise * 0.60f + high * 0.30f);
                        targetVol = full * MathHelper.lerp(sw, 1.0f, WIND_FLOOR * gust());
                        targetPitch = MathHelper.lerp(sw, Math.min(2.0f, 0.80f + low * 0.20f + high * 1.0f),
                                0.85f + 0.25f * high);
                    }
                    case JET -> {
                        // The firework or riptide's hum, which only comes up with the speed, then climbs in pitch.
                        float boostGain = boosting ? 0.25f * low : 0.0f;
                        targetVol = Math.min(0.80f, 0.02f + rise * 0.40f + boostGain + high * 0.15f)
                                * (1.0f - 0.65f * sw);
                        targetPitch = Math.min(2.0f, 0.82f + low * 0.30f + high * 0.80f + (boosting ? 0.08f : 0.0f));
                    }
                    case SUPERSONIC -> {
                        // The roar of the shock wake past Mach 1, louder and sharper the faster.
                        targetVol = superF * 0.62f * (1.0f - 0.75f * sw);
                        targetPitch = Math.min(1.8f, 0.90f + high * 0.90f);
                    }
                    case TEAR -> {
                        // The shriek: a faint whistle from TEAR_FROM, taking over through the switch, then ever higher,
                        // until it hands over to TEAR_HIGH.
                        targetVol = shriekHigh ? 0.0f : shriekVol;
                        targetPitch = Math.min(2.0f, shriek);
                    }
                    case TEAR_HIGH -> {
                        // The shriek an octave up, on from where TEAR stops at pitch 2.
                        targetVol = shriekHigh ? shriekVol : 0.0f;
                        targetPitch = MathHelper.clamp(shriek * 0.5f, 0.5f, 2.0f);
                    }
                    case CHARGE -> {
                        // The hyperspace jump's hum, climbing with the charge (HyperJump).
                        targetVol = HyperJump.chargeVolume();
                        targetPitch = MathHelper.clamp(HyperJump.chargePitch(), 0.5f, 2.0f);
                    }
                    case HYPER -> {
                        // The roar of hyperspace, while the tunnel shows (HyperJump).
                        targetVol = HyperJump.hyperVolume();
                        targetPitch = 1.0f;
                    }
                    default -> {
                        targetVol = 0.0f;
                        targetPitch = 1.0f;
                    }
                }
            }

            // The slow motion's hush right after the local boom: down within two ticks, then back at the usual pace.
            float sinceBoom = FlightState.getLocalSecondsSinceBoom();
            boolean hush = cfg.boomSlowmo && sinceBoom >= 0.0f && sinceBoom < FlightState.SLOW_S + 0.05f;
            if (hush) targetVol *= 0.15f;
            // The jump's own layers follow its timeline closely (the hum stops right before the flash); the others
            // make way for it.
            boolean jumpLayer = layer == LoopLayer.CHARGE || layer == LoopLayer.HYPER;
            if (!jumpLayer) targetVol *= HyperJump.duck();
            this.volume += (targetVol - this.volume) * (hush || jumpLayer ? 0.8f : 0.22f);
            this.pitch += (targetPitch - this.pitch) * 0.20f;
            if (this.volume < 0.004f) this.volume = 0.004f;
        }
    }

    /**
     * Another player's flyby (observer_sound): the wind loop at that player, louder and carrying farther with its
     * speed (a volume over 1 widens the game's 16 block fall-off), its pitch shifted by the Doppler factor
     * c / (c - v toward the listener), and silent while the listener is still ahead of a supersonic flyer's cone.
     */
    private static final class FlybySound extends MovingSoundInstance {
        private final PlayerEntity source;

        FlybySound(PlayerEntity source) {
            super(WIND_LOOP, SoundCategory.PLAYERS, SoundInstance.createRandom());
            this.source = source;
            this.repeat = true;
            this.repeatDelay = 0;
            this.volume = 0.01f;
            this.pitch = 1.0f;
            this.relative = false;
            this.x = source.getX();
            this.y = source.getY();
            this.z = source.getZ();
        }

        @Override
        public void tick() {
            MinecraftClient client = MinecraftClient.getInstance();
            FlightConfig cfg = FlightConfig.get();
            FlightState.PlayerFlightState s = FlightState.getState(source.getUuid());
            ClientPlayerEntity me = client.player;
            if (me == null || source.isRemoved() || !cfg.enableSonicBoomSound || !cfg.observerSound || s == null) {
                setDone();
                return;
            }
            this.x = source.getX();
            this.y = source.getY() + source.getHeight() * 0.45;
            this.z = source.getZ();
            Vec3d rel = me.getEyePos().subtract(this.x, this.y, this.z);
            double dist = rel.length();
            double c = Math.max(10.0, cfg.machSpeedBlocksPerSec);
            double speed = s.active ? Math.max(0.0, s.smoothedSpeedBps) : 0.0;
            double mach = speed / c;
            float targetVol = 0.0f;
            float targetPitch = this.pitch;
            if (s.active && dist <= FLYBY_RANGE * 1.2) {
                boolean heard = true;
                if (mach >= 1.0) {
                    double behind = -s.flightDir.dotProduct(rel);
                    double radial = rel.add(s.flightDir.multiply(behind)).length();
                    heard = behind > 0.0 && radial * Math.sqrt(mach * mach - 1.0) <= behind;
                }
                double toward = dist < 1e-3 ? 0.0 : s.flightDir.dotProduct(rel) / dist * speed;
                // Clamped where it would pass 4 times, as it nears the speed of sound coming straight on.
                double doppler = c / Math.max(c * 0.25, c - toward);
                float low = (float) MathHelper.clamp(mach, 0.0, 1.0);
                targetVol = heard ? 1.0f + 2.5f * low : 0.0f;
                targetPitch = (float) MathHelper.clamp((0.85 + 0.25 * low) * doppler, 0.5, 2.0);
            }
            this.volume += (targetVol - this.volume) * 0.35f;
            this.pitch += (targetPitch - this.pitch) * 0.5f;
            if (targetVol == 0.0f && this.volume < 0.02f && (!s.active || dist > FLYBY_RANGE * 1.2)) {
                setDone();
                return;
            }
            if (this.volume < 0.004f) this.volume = 0.004f;
        }
    }
}
