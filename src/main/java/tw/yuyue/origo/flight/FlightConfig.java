package tw.yuyue.origo.flight;

/**
 * The Elytra experience settings as plain fields, copied from the feature's Setting objects once per client tick
 * (ElytraExperience.refresh), so the flight code and the mixins read them every frame without lookups.
 *
 * Only the client thread reads this. The integrated server thread reads FireworkBoost's own volatile fields instead.
 * Depends on: nothing; ElytraExperience fills it.
 */
public final class FlightConfig {
    private static final FlightConfig INSTANCE = new FlightConfig();

    private FlightConfig() {}

    public static FlightConfig get() { return INSTANCE; }

    // Effects
    /** Speed that counts as Mach 1, in blocks per second. */
    public double machSpeedBlocksPerSec = 314.0;
    /** Whether elytra flight gets the effects too; riptide always does. */
    public boolean enableElytraEffects = true;
    public boolean enableWingtipContrails = true;
    public boolean enableJetPlume = true;
    /** Trails in star colors by speed (StarColor); off keeps the plume's own blue. */
    public boolean trailColor = true;
    /** The top trail from the last StarColor stop (top_trail): true for the blue lightning, false for the rainbow. */
    public boolean lightningTrail = true;
    /** Strength 0 (off) to 2 of the glow around the trails. */
    public double trailGlow = 0.18;
    /** The four pointed star a flyer shines as from the speed where its trail turns white (star_glow). */
    public boolean starGlow = true;
    public boolean enableVaporCone = true;
    public boolean enableMachDiamonds = true;
    /** The sonic boom's shockwave rings in the world (sonic_boom). */
    public boolean enableShockwave = true;
    /** The sonic boom's screen distortion: shake, ripple, fringe, flash and view punch (boom_screen). */
    public boolean enableSonicBoomDistortion = true;
    /** Flight sounds; also mutes the vanilla elytra wind, which they replace. */
    public boolean enableSonicBoomSound = true;
    public double sonicBoomIntensity = 2.55;
    /**
     * The speed and impact effects of 2026-12-30 (user decision): the supersonic Mach cone and the heat haze behind
     * the plume (both refraction, FlightFx), the hypersonic plasma glow (FlightFx, FlightGl), the G-force vision in
     * hard turns (FlightView, FlightGl), the sonic boom's slow motion (FlightState, FlightGl) and the onlooker sounds:
     * Doppler flybys and booms heard late, as they travel (FlightSound).
     */
    public boolean machCone = true, heatHaze = true, plasma = true, gVision = true, boomSlowmo = true,
            observerSound = true;

    // Camera
    public double thirdPersonBaseDistance = 8.0;
    public boolean enableDynamicFlightCamera = true;
    public double dynamicCameraExtraDistance = 9.0;
    public double maxCameraDistance = 64.0;
    public double speedFovStrength = 3.26;
    public boolean fisheye = true;
    public double fisheyeStrength = 3.24;
    /** Strength 0 (off) to 2 of the speed radial blur, the speed lines and the firework push kick. */
    public double radialBlur = 0.88, speedLines = 1.68, boostKick = 0.05;

    // Roll and steering
    public boolean enableBankingRoll = true;
    public double manualRollSpeed = 135.0;
    public boolean rollAutoLevel = true;
    public boolean enableBarrelRollFlight = true;
    /** Mouse X rolls (aircraft mode) instead of turning. */
    public boolean mouseRolls = false;
    public double dabrRollSensitivity = 1.0;
    public double dabrPitchSensitivity = 1.0;
    public double dabrYawSensitivity = 1.0;

    // Firework boost
    public boolean fireworkBoost = true;
    /**
     * Speed in blocks per second a firework of flight duration 1 adds, at any speed, and the percent each level more
     * multiplies it by: level L adds boostBase x (1 + boostRatio / 100)^(L - 1).
     */
    public double boostBase = 1.33, boostRatio = 73.0;
    /** Percent of the speed each firework adds on top of its gain. */
    public double boostPercent = 2.44;
    /** Seconds the speed holds after the last firework, and seconds the drag then takes to come back. */
    public double boostHoldSeconds = 2.4, boostFadeSeconds = 4.6;
    /** Stop the firework boost and brake while the map ahead has not loaded (FireworkBoost's load limit). */
    public boolean loadLimit = false;
    /** Hyperspeed cruise in a world of one's own, and the Mach number it starts from (FireworkBoost). */
    public boolean cruise = true;
    public double cruiseMach = 2.0;
    /** Holding sneak while gliding brakes (FireworkBoost). */
    public boolean sneakBrake = true;
    /** Pitch lock (PitchLock): the angle as F3 shows it, and the auto lock from a Mach number. */
    public double pitchLockAngle = 0.0;
    public boolean pitchLockAuto = false;
    public double pitchLockMach = 6.0;
    /** The player's own speed limit and its blocks per second (FireworkBoost). */
    public boolean speedCap = false;
    public double capSpeedBps = 3_000_000.0;
    /** The limit in someone else's world, in times Mach 1 at a fixed 314 blocks per second, 0 for none. */
    public double serverCapMach = 1.0;
    /** The hyperspace jump (HyperJump), its strength 0 (off) to 2, and the Mach number it jumps at. */
    public boolean hyperJump = true;
    public double jumpStrength = 1.0, jumpMach = 8000.0;

    // HUD
    public boolean enableFlightHud = true;
    public boolean hudShowHorizon = true;
    public boolean hudShowBps = true;
    public boolean hudShowKmh = true;
    public boolean hudShowMach = true;
    public boolean hudShowAltitude = true;
    /** The center attitude lines, and the HUD's sway and shake (0 steady, 1 normal, up to 2). */
    public boolean hudShowLadder = true;
    /** The instruments and the frame along the screen's other edges. */
    public boolean hudShowEdge = true;
    public double hudMotion = 1.0;
    public double hudScale = 1.0;
    public double hudOpacity = 0.90;
}
