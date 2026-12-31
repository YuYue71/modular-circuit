package tw.yuyue.origo.flight;

import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.core.Tuning;
import tw.yuyue.origo.play.Act;
import static tw.yuyue.origo.api.Setting.*;

/**
 * 4.1.0 Elytra experience (user decision: one feature in the general tab, built from the Riptide MACH mod by its
 * author's consent, no notice kept): flight effects, camera, cockpit HUD and sounds for elytra and riptide flight,
 * full 360 degree barrel roll steering, and the stacking firework boost.
 *
 * Parts, each in its own class of this package:
 * - FlightState: per-player flight state from what every client sees (speed, Mach, trail, sonic boom).
 * - FlightFx, FlightGl, FlightTextures, SpeedLines: comet plume, wingtip contrails, Mach diamonds, shockwaves, vapor
 *   cone and the speed lines, drawn with a raw OpenGL program at WorldRenderEvents.END, after Iris composites its
 *   frame; the sonic boom screen distortion, the speed fisheye and the speed radial blur are one full-screen pass on
 *   the finished frame.
 * - FlightView: model and camera bank roll, manual roll, speed FOV, the firework push kick, and the fisheye, radial
 *   blur and speed line amounts.
 * - HyperJump: the hyperspace jump near jump_mach (charge, starlines, gate rings, flash, tunnel, exit), which
 *   replaced the space collapse on 2026-12-31 (user request); FlightGl draws it and FlightSound plays it.
 * - BarrelRoll: mouse and A/D steer roll and pitch of a gliding player around its own axes (loops, inverted
 *   flight); it only turns the player's look, as the mouse does, so flight physics stay vanilla.
 * - FlightCamera: third person distance that grows with speed, free look around the player.
 * - FlightHud, with HudLayout and HudPen: the flight HUD, two square panels standing in depth at the lower left and
 *   right, with faint lines on the horizon in first person (user decisions 2026-12-31).
 * - FlightSound: the flight sounds that replace the vanilla elytra wind.
 * - FireworkBoost: the one part that changes speed (user decision: kept in Origo, balanced by firework cost). Its
 *   gains, speed bonus rate, hold, fade and multiplayer speed limit (server_cap) are balance values
 *   (Setting.balance()): shown and applied only with an add-on that unlocks tuning (OrigoBlack), defaults otherwise
 *   (user decision 2026-12-30, the user tunes them there first). Its load limit (load_limit), hyperspeed cruise
 *   (cruise, cruise_mach), sneak brake (sneak_brake) and the player's own speed limit (speed_cap, cap_speed; user
 *   decision 2026-12-30: players pick their own limit) never add speed, so they are ordinary settings.
 * - PitchLock: holds the look's pitch at a set angle while gliding, by its key (child feature) or from a speed.
 * The riptide options to keep the body from spinning and to hide the water swirl were dropped on 2026-12-30 (user
 * decision: trident matters, not this feature's); riptide flight still gets the effects, with vanilla's pose.
 *
 * Settings are copied to FlightConfig every tick. Keys are child features, unbound by default as all of Origo's.
 * Risk: the END listener and the mixins run outside the feature manager's dispatch, so each one checks live first:
 * it is null while the feature is off, suspended by the master switch, or yielding to an installed Riptide MACH.
 * Freecam wins: while its view is detached the roll, free look and steering stay out of the way.
 * Depends on: Act, Freecam (FlightView, BarrelRoll). Mixins: FlightCameraMixin, FlightRenderMixin,
 * FlightBankMixin, FlightWingMixin, ElytraModelAccessor, FlightScrollMixin, FireworkBoostMixin, FireworkUseMixin,
 * FireworkGlideMixin, CruiseMoveMixin, CruiseServerMixin, LookMixin, SoundFilterMixin.
 */
public final class ElytraExperience implements ToggleFeature, HudRenderer {
    /** The enabled instance, or null. Read by the mixins every frame, so keep the checks cheap. */
    private static ElytraExperience live;
    private static boolean listening;

    // General
    private final Setting<Boolean> barrelRoll = bool("barrel_roll", true);
    private final Setting<String> mouseX = choice("mouse_x", "turn", "turn", "roll");
    private final Setting<Boolean> bankRoll = bool("bank_roll", true);
    private final Setting<Boolean> fireworkBoost = bool("firework_boost", true);
    // The gain of a firework: a base for flight duration 1, times (1 + ratio) per level more (user request
    // 2026-12-31; it was a gain each for durations 1, 2 and 3, boost_small, boost_medium and boost_large, which
    // FeatureManager.migrateFireworkGain turns into these). Defaults (user request 2026-12-31, a drawn curve for
    // servers: slow start, then faster than vanilla, up to 300 blocks per second): 1.33 and 73% give 1.33, 2.3 and 4,
    // so duration 3 is 3 times duration 1, as it takes 3 times the gunpowder; with boost_percent 2.44 a duration 3
    // firework adds about a tenth of the speed, and 17 of them (38 s) reach 300 blocks per second.
    // Defaults from here on that differ from 4.1.0 are the user's own settings of 2026-12-31 (user request: their
    // settings as the release defaults), except server_cap, kept at Mach 1 (user decision the same day: unlimited
    // would run into the server's movement check). A config saved by 4.1.0 holds every value, so it keeps the old
    // ones until the player resets the feature.
    private final Setting<Double> boostBase = decimal("boost_base", 1.33, 0, 200).balance();
    private final Setting<Double> boostRatio = decimal("boost_ratio", 73, 0, 1000).balance();
    private final Setting<Double> boostPercent = decimal("boost_percent", 2.44, 0, 10).balance();
    private final Setting<Double> boostHold = decimal("boost_hold", 2.4, 0, 30).balance();
    private final Setting<Double> boostFade = decimal("boost_fade", 4.6, 0, 30).balance();
    // Off by default (user decision 2026-12-31). Risk: without it a fast flight in singleplayer where the cruise
    // cannot run (the Nether, or below cruise_mach) leaves the integrated server far behind; the usage text says so.
    private final Setting<Boolean> loadLimit = bool("load_limit", false);
    private final Setting<Boolean> cruise = bool("cruise", true);
    private final Setting<Double> cruiseMach = decimal("cruise_mach", 2, 1.5, 50);
    private final Setting<Boolean> sneakBrake = bool("sneak_brake", true);
    // Pitch lock (user decision 2026-12-30): the angle as F3 shows it, and the auto lock from a Mach number.
    private final Setting<Double> pitchLockAngle = decimal("pitch_lock_angle", 0, -90, 90).step(0.1);
    private final Setting<Boolean> pitchLockAuto = bool("pitch_lock_auto", false);
    private final Setting<Double> pitchLockMach = decimal("pitch_lock_mach", 6, 0.1, 30_000);
    private final Setting<Boolean> speedCap = bool("speed_cap", false);
    private final Setting<Double> capSpeed = decimal("cap_speed", 3_000_000, 30, 30_000_000);
    private final Setting<Double> serverCap = decimal("server_cap", 1, 0, 1000).balance();
    private final Setting<Boolean> elytraEffects = bool("elytra_effects", true);
    private final Setting<Boolean> sound = bool("sound", true);
    private final Setting<Boolean> observerSound = bool("observer_sound", true);
    private final Setting<Boolean> hud = bool("hud", true);
    private final Setting<Boolean> dynamicCamera = bool("dynamic_camera", true);
    // Appearance
    private final Setting<Boolean> plume = bool("plume", true).in("appearance");
    private final Setting<Boolean> contrails = bool("contrails", true).in("appearance");
    private final Setting<Boolean> trailColor = bool("trail_color", true).in("appearance");
    // The trail from Mach 8228 (user request 2026-12-30): the rainbow as before, or the blue lightning.
    private final Setting<String> topTrail = choice("top_trail", "lightning", "rainbow", "lightning").in("appearance");
    private final Setting<Double> trailGlow = decimal("trail_glow", 0.18, 0, 2).in("appearance");
    private final Setting<Boolean> starGlow = bool("star_glow", true).in("appearance");
    private final Setting<Boolean> heatHaze = bool("heat_haze", true).in("appearance");
    private final Setting<Boolean> vaporCone = bool("vapor_cone", true).in("appearance");
    private final Setting<Boolean> machDiamonds = bool("mach_diamonds", true).in("appearance");
    private final Setting<Boolean> machCone = bool("mach_cone", true).in("appearance");
    private final Setting<Boolean> plasma = bool("plasma", true).in("appearance");
    private final Setting<Boolean> sonicBoom = bool("sonic_boom", true).in("appearance");
    private final Setting<Boolean> boomScreen = bool("boom_screen", true).in("appearance");
    private final Setting<Boolean> boomSlowmo = bool("boom_slowmo", true).in("appearance");
    private final Setting<Double> boomIntensity = decimal("boom_intensity", 2.55, 0, 5).in("appearance");
    private final Setting<Double> speedFov = decimal("speed_fov", 3.26, 0, 5).in("appearance");
    private final Setting<Boolean> fisheye = bool("fisheye", true).in("appearance");
    private final Setting<Double> fisheyeStrength = decimal("fisheye_strength", 3.24, 0, 5).in("appearance");
    private final Setting<Double> radialBlur = decimal("radial_blur", 0.88, 0, 2).in("appearance");
    // The hyperspace jump (user request 2026-12-31) in place of the space collapse: space_collapse and collapse_range
    // are gone, and the values a config saved for them stay in the file unread (FeatureManager keeps unknown keys).
    private final Setting<Boolean> hyperJump = bool("hyper_jump", true).in("appearance");
    private final Setting<Double> jumpStrength = decimal("jump_strength", 1, 0, 2).in("appearance");
    private final Setting<Double> jumpMach = decimal("jump_mach", 8000, 100, 30_000).in("appearance");
    private final Setting<Double> speedLines = decimal("speed_lines", 1.68, 0, 2).in("appearance");
    private final Setting<Boolean> gVision = bool("g_vision", true).in("appearance");
    private final Setting<Double> boostKick = decimal("boost_kick", 0.05, 0, 2).in("appearance");
    private final Setting<Double> hudScale = decimal("hud_scale", 1, .6, 1.5).in("appearance");
    private final Setting<Double> hudOpacity = decimal("hud_opacity", .9, .25, 1).in("appearance");
    private final Setting<Boolean> hudHorizon = bool("hud_horizon", true).in("appearance");
    private final Setting<Boolean> hudLadder = bool("hud_ladder", true).in("appearance");
    private final Setting<Boolean> hudEdge = bool("hud_edge", true).in("appearance");
    private final Setting<Double> hudMotion = decimal("hud_motion", 1, 0, 2).in("appearance");
    private final Setting<Boolean> hudKmh = bool("hud_kmh", true).in("appearance");
    private final Setting<Boolean> hudMach = bool("hud_mach", true).in("appearance");
    private final Setting<Boolean> hudBps = bool("hud_bps", true).in("appearance");
    private final Setting<Boolean> hudAltitude = bool("hud_altitude", true).in("appearance");
    // Advanced
    private final Setting<Double> machSpeed = decimal("mach_speed", 314, 50, 2000).advanced();
    private final Setting<Double> cameraDistance = decimal("camera_distance", 8, 3, 24).advanced();
    private final Setting<Double> cameraExtra = decimal("camera_extra", 9, 0, 20).advanced();
    private final Setting<Double> cameraMax = decimal("camera_max", 64, 4, 64).advanced();
    private final Setting<Integer> rollSpeed = integer("roll_speed", 135, 30, 360).advanced();
    private final Setting<Boolean> autoLevel = bool("auto_level", true).advanced();
    private final Setting<Double> rollSensitivity = decimal("roll_sensitivity", 1, .2, 3).advanced();
    private final Setting<Double> pitchSensitivity = decimal("pitch_sensitivity", 1, .2, 3).advanced();
    private final Setting<Double> turnSensitivity = decimal("turn_sensitivity", 1, .2, 3).advanced();

    /** A key held down for the flight: free look, manual roll, camera distance. */
    static final class Key implements HoldFeature {
        private final String id;
        volatile boolean down;
        Key(String id) { this.id = id; }
        public String id() { return id; }
        public String category() { return "visual"; }
        public boolean listed() { return false; }
        public String parentId() { return "elytra_experience"; }
        public boolean requiresWorld() { return true; }
        public void onEnable() { down = true; }
        public void onDisable() { down = false; }
    }

    /**
     * The pitch lock's switch and key (PitchLock): a toggle, so its trigger mode can toggle, hold, invert or double
     * press it, and its switch in the screen keeps it on for good.
     */
    static final class Switch implements ToggleFeature {
        private final String id;
        volatile boolean on;
        Switch(String id) { this.id = id; }
        public String id() { return id; }
        public String category() { return "visual"; }
        public boolean listed() { return false; }
        public String parentId() { return "elytra_experience"; }
        public boolean requiresWorld() { return true; }
        public void onEnable() { on = true; }
        public void onDisable() { on = false; }
    }

    /** A key pressed once: level the wings, put the camera back. */
    private record Press(String id, Runnable run) implements ActionFeature {
        public String category() { return "visual"; }
        public boolean listed() { return false; }
        public String parentId() { return "elytra_experience"; }
        public boolean requiresWorld() { return true; }
        public void execute() { if (live != null) run.run(); }
    }

    final Key freeLook = new Key("elytra_experience_free_look");
    final Key rollLeft = new Key("elytra_experience_roll_left");
    final Key rollRight = new Key("elytra_experience_roll_right");
    final Key cameraFar = new Key("elytra_experience_camera_far");
    final Key cameraNear = new Key("elytra_experience_camera_near");
    final Switch pitchLock = new Switch("elytra_experience_pitch_lock");
    private final Press level = new Press("elytra_experience_level", FlightView::levelWings);
    private final Press cameraReset = new Press("elytra_experience_camera_reset", FlightCamera::resetDistance);

    public static void register(FeatureRegistrar r) {
        var f = new ElytraExperience();
        r.register(f);
        for (Feature child : List.<Feature>of(f.freeLook, f.rollLeft, f.rollRight, f.level, f.cameraFar, f.cameraNear,
                f.cameraReset, f.pitchLock)) r.register(child);
        if (!listening) {
            listening = true;
            SpeedGrant.register();
            // END, not Origo's LAST dispatch: with an Iris shader pack the frame is only composited by then.
            // While the hyperspace jump shows, the screen pass goes first and the flight effects over it, so the trails
            // and their lightning show over the tunnel (user report 2026-12-31: hidden, the lightning trail from Mach
            // 8228 never showed); they then miss the pass's own bends, which the jump keeps small.
            WorldRenderEvents.END.register(ctx -> {
                if (live == null) return;
                if (HyperJump.visible()) {
                    FlightFx.renderPost(ctx);
                    FlightFx.render(ctx);
                } else {
                    FlightFx.render(ctx);
                    FlightFx.renderPost(ctx);
                }
                FlightHud.capture(ctx);
            });
        }
    }

    public String id() { return "elytra_experience"; }
    public String category() { return "visual"; }
    public boolean requiresWorld() { return true; }
    /** Every setting in screen order; settings() leaves the balance values out while tuning is locked. */
    private final List<Setting<?>> all = List.of(barrelRoll, mouseX, bankRoll, fireworkBoost, boostBase, boostRatio,
            boostPercent, boostHold, boostFade, loadLimit, cruise, cruiseMach, sneakBrake, pitchLockAngle,
            pitchLockAuto, pitchLockMach, speedCap, capSpeed, serverCap, elytraEffects, sound, observerSound, hud,
            dynamicCamera, plume, contrails, trailColor, topTrail, trailGlow, starGlow, heatHaze,
            vaporCone, machDiamonds, machCone, plasma, sonicBoom, boomScreen, boomSlowmo, boomIntensity, speedFov,
            fisheye, fisheyeStrength, radialBlur, hyperJump, jumpStrength, jumpMach, speedLines, gVision,
            boostKick,
            hudScale, hudOpacity, hudMotion, hudHorizon, hudLadder, hudEdge, hudKmh, hudMach, hudBps, hudAltitude, machSpeed,
            cameraDistance, cameraExtra, cameraMax, rollSpeed, autoLevel, rollSensitivity, pitchSensitivity, turnSensitivity);
    /** The list settings() answers, made again only when the unlock comes (once, at start before loading). */
    private List<Setting<?>> shown;
    private boolean shownUnlocked;

    public List<Setting<?>> settings() {
        boolean unlocked = Tuning.unlocked();
        if (shown == null || shownUnlocked != unlocked) {
            shown = Tuning.visible(all);
            shownUnlocked = unlocked;
        }
        return shown;
    }

    /** Whether the feature is running; the mixins' first check. */
    public static boolean on() { return live != null; }
    static ElytraExperience instance() { return live; }

    public void onEnable() {
        // The original mod draws the same effects with the same hooks; both at once would double everything.
        if (FabricLoader.getInstance().isModLoaded("riptidemach")) {
            Act.tell("mc.ui.elytra_experience_yield");
            return;
        }
        refresh();
        live = this;
    }

    public void onDisable() {
        if (live == this) live = null;
        FireworkBoost.reset();
        FlightSound.stopAll(MinecraftClient.getInstance());
        FlightState.clear();
        HyperJump.reset();
        BarrelRoll.reset();
        FlightView.reset();
        FlightCamera.reset();
        FlightHud.reset();
    }

    public void tick() {
        if (live != this) return;
        var client = MinecraftClient.getInstance();
        refresh();
        FireworkBoost.tick(client);
        FlightView.tick(client);
        FlightState.onClientTick(client);
        HyperJump.tick(client);
        FlightSound.onClientTick(client);
        FlightCamera.onClientTick(client, cameraFar.down, cameraNear.down);
    }

    public void renderHud(DrawContext context, float tickDelta) {
        if (live == this) FlightHud.render(context, tickDelta);
    }

    /** Copies the settings into FlightConfig for the flight code. */
    private void refresh() {
        var c = FlightConfig.get();
        c.enableBarrelRollFlight = barrelRoll.get();
        c.enableBankingRoll = bankRoll.get();
        c.fireworkBoost = fireworkBoost.get();
        // Balance values left out of settings() were never loaded, so they hold their defaults here.
        c.boostBase = boostBase.get();
        c.boostRatio = boostRatio.get();
        c.boostPercent = boostPercent.get();
        c.boostHoldSeconds = boostHold.get();
        c.boostFadeSeconds = boostFade.get();
        c.loadLimit = loadLimit.get();
        c.cruise = cruise.get();
        c.cruiseMach = cruiseMach.get();
        c.sneakBrake = sneakBrake.get();
        c.pitchLockAngle = pitchLockAngle.get();
        c.pitchLockAuto = pitchLockAuto.get();
        c.pitchLockMach = pitchLockMach.get();
        c.speedCap = speedCap.get();
        c.capSpeedBps = capSpeed.get();
        c.serverCapMach = serverCap.get();
        c.enableElytraEffects = elytraEffects.get();
        c.enableSonicBoomSound = sound.get();
        c.observerSound = observerSound.get();
        c.heatHaze = heatHaze.get();
        c.machCone = machCone.get();
        c.plasma = plasma.get();
        c.boomSlowmo = boomSlowmo.get();
        c.gVision = gVision.get();
        c.enableFlightHud = hud.get();
        c.enableDynamicFlightCamera = dynamicCamera.get();
        c.enableJetPlume = plume.get();
        c.enableWingtipContrails = contrails.get();
        c.trailColor = trailColor.get();
        c.lightningTrail = topTrail.get().equals("lightning");
        c.trailGlow = trailGlow.get();
        c.starGlow = starGlow.get();
        c.enableVaporCone = vaporCone.get();
        c.enableMachDiamonds = machDiamonds.get();
        c.enableShockwave = sonicBoom.get();
        c.enableSonicBoomDistortion = boomScreen.get();
        c.sonicBoomIntensity = boomIntensity.get();
        c.speedFovStrength = speedFov.get();
        c.fisheye = fisheye.get();
        c.fisheyeStrength = fisheyeStrength.get();
        c.radialBlur = radialBlur.get();
        c.hyperJump = hyperJump.get();
        c.jumpStrength = jumpStrength.get();
        c.jumpMach = jumpMach.get();
        c.speedLines = speedLines.get();
        c.boostKick = boostKick.get();
        c.hudScale = hudScale.get();
        c.hudOpacity = hudOpacity.get();
        c.hudShowHorizon = hudHorizon.get();
        c.hudShowLadder = hudLadder.get();
        c.hudShowEdge = hudEdge.get();
        c.hudMotion = hudMotion.get();
        c.hudShowKmh = hudKmh.get();
        c.hudShowMach = hudMach.get();
        c.hudShowBps = hudBps.get();
        c.hudShowAltitude = hudAltitude.get();
        c.machSpeedBlocksPerSec = machSpeed.get();
        c.thirdPersonBaseDistance = cameraDistance.get();
        c.dynamicCameraExtraDistance = cameraExtra.get();
        c.maxCameraDistance = cameraMax.get();
        c.manualRollSpeed = rollSpeed.get();
        c.rollAutoLevel = autoLevel.get();
        c.mouseRolls = mouseX.get().equals("roll");
        c.dabrRollSensitivity = rollSensitivity.get();
        c.dabrPitchSensitivity = pitchSensitivity.get();
        c.dabrYawSensitivity = turnSensitivity.get();
    }

    // ---- hooks for the mixins (client thread) ----------------------------------------------------

    /** Whether the free look key is held. */
    static boolean freeLookHeld() { var f = live; return f != null && f.freeLook.down; }
    /** Whether the pitch lock's switch or key has it on (PitchLock decides whether it holds). */
    static boolean pitchLockOn() { var f = live; return f != null && f.pitchLock.on; }

    /** LookMixin: whether the pitch lock holds the look now, so the mouse may only turn it left and right. */
    public static boolean pitchLocked() { return live != null && PitchLock.holding(); }
    /** -1, 0 or 1 from the manual roll keys. */
    static int manualRollInput() {
        var f = live;
        if (f == null) return 0;
        return (f.rollRight.down ? 1 : 0) - (f.rollLeft.down ? 1 : 0);
    }

    /**
     * LookMixin, before the rotation lock: true when the mouse turn went to the free look camera. Camera only, so
     * a rotation lock does not stop it.
     */
    public static boolean freeLook(double dx, double dy) { return live != null && FlightCamera.handleFreeLookMouseDelta(dx, dy); }

    /** LookMixin, after the rotation lock: true when the mouse turn went to barrel roll steering. */
    public static boolean steer(double dx, double dy) {
        var player = MinecraftClient.getInstance().player;
        return live != null && player != null && BarrelRoll.handleMouseInput(player, dx, dy);
    }

    /** FlightScrollMixin: true when the scroll changed the camera distance (free look held in third person). */
    public static boolean scroll(double vertical) { return live != null && FlightCamera.handleScroll(vertical); }

    /** SoundFilterMixin: the vanilla elytra wind is muted while the flight sounds replace it. */
    public static boolean muteVanillaWind(net.minecraft.client.sound.SoundInstance sound) {
        var cfg = FlightConfig.get();
        // Only while the flight sounds play for elytra flight, or a glide would go silent.
        return live != null && cfg.enableSonicBoomSound && cfg.enableElytraEffects
                && sound instanceof net.minecraft.client.sound.ElytraSoundInstance;
    }
}
