package tw.yuyue.origo.flight;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.dimension.DimensionType;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import tw.yuyue.origo.play.Freecam;

/**
 * Flight HUD of the Elytra experience (user requests 2026-12-31: more immersive, then two square panels standing in
 * depth at the lower left and right, then instruments along the other edges). HudLayout draws it; this class feeds it:
 * the flight's numbers, the frame's view (capture, at the end of the world's rendering, so the horizon lines sit where
 * the world was drawn), and the motion:
 * - The start as a flight begins, and folding away after it, once the speed has faded.
 * - The sway: the HUD lags behind the view's turning on a soft spring, sinks a little under acceleration, shakes in the
 *   transonic buffeting, and jolts and splits its colors for a moment at the sonic boom and the jump's flash.
 *   hud_motion scales all of it, 0 for a steady HUD.
 * - The accent color: a glowing mint below Mach 1, blending into the trail's color at the speed (StarColor) by Mach 6.
 *
 * How: drawn in Origo's HUD dispatch, so the master switch, F1 and the overlay hide key hide it with the rest. The
 * strokes go to the screen as one batch of colored quads.
 * The instruments at the edges keep clear of what the game shows there: boss bars (counted by BossBarMixin), effect
 * icons and the scoreboard.
 * Depends on: HudLayout, HudPen, FlightState, FlightView, FlightCamera's view, FireworkBoost, HyperJump, StarColor,
 * FlightConfig, Freecam. Render thread only.
 */
public final class FlightHud {
    private FlightHud() {}

    /** Seconds for the HUD to come up and to fold away. */
    private static final float BOOT_S = 0.95f, FOLD_S = 0.35f;
    /** The sway: units for each radian per second the view turns, the most it goes, and the spring's rate and damping. */
    private static final float SWAY = 5.5f, SWAY_MAX = 11.0f, SPRING = 130.0f, DAMPING = 15.0f;
    /** Seconds the jolt and the color split last at the boom and the flash. */
    private static final float JOLT_S = 0.4f;
    private static final int CALM = 0x7DFFE3;

    private static final HudPen PEN = new HudPen();
    private static final HudLayout.Data DATA = new HudLayout.Data();

    /** The last frame's view rotation, and how fast the view turned in this one: where its old middle went, a second. */
    private static final Matrix3f lastView = new Matrix3f();
    private static boolean hasLastView;
    private static float turnX, turnY;
    private static long capturedNs = -1L, lastNs = -1L;

    private static float boot, swayX, swayY, speedX, speedY;
    /** Seconds since the speed graph's last sample; the state's name last shown and since when. */
    private static float sampled;
    private static String lastState = "";
    private static long stateNs;
    private static double shownBps, shownClimb;
    /** The speed's growth in percent a second, eased, and the blocks flown since the flight began. */
    private static float gain;
    private static double trip;
    /** Boss bars on the screen, and what the scales were last made for: the jump's Mach and the dimension. */
    private static int bossBars;
    private static double scaledJump = -1.0;
    private static DimensionType scaledWorld;
    private static final float[] accent = {-1.0f, 0.0f, 0.0f};
    private static final float[] target = new float[3];

    /** Forgets the motion: the feature's onDisable. */
    static void reset() {
        boot = swayX = swayY = speedX = speedY = turnX = turnY = sampled = 0.0f;
        DATA.pastCount = 0;
        shownBps = shownClimb = trip = 0.0;
        gain = 0.0f;
        accent[0] = -1.0f;
        hasLastView = false;
        capturedNs = lastNs = -1L;
        scaledWorld = null;
    }

    /** BossBarMixin, each time the game comes to draw its boss bars: how many there are. */
    public static void bossBars(int count) { bossBars = count; }

    /** At the end of the world's rendering: keeps the frame's view and where the player stands in it. */
    static void capture(WorldRenderContext ctx) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        if (player == null || !FlightConfig.get().enableFlightHud) return;
        long now = System.nanoTime();
        Matrix4f model = ctx.matrixStack().peek().getPositionMatrix();
        DATA.view.set(ctx.projectionMatrix()).mul(model);
        // The projection carries the hurt tilt and the view bobbing, so its scale is its whole second row's length.
        Matrix4f p = ctx.projectionMatrix();
        DATA.focal = (float) Math.sqrt(p.m01() * p.m01() + p.m11() * p.m11() + p.m21() * p.m21());
        DATA.cameraYaw = ctx.camera().getYaw();
        DATA.bend = FlightView.fisheye();
        Vec3d camera = ctx.camera().getPos();
        float t = ctx.tickDelta();
        DATA.px = (float) (MathHelper.lerp(t, player.prevX, player.getX()) - camera.x);
        DATA.py = (float) (MathHelper.lerp(t, player.prevY, player.getY()) + player.getHeight() * 0.45 - camera.y);
        DATA.pz = (float) (MathHelper.lerp(t, player.prevZ, player.getZ()) - camera.z);
        // How the view turned since the last frame, as where its old middle lies in the new one: right for any roll and
        // over the top of a loop, where yaw and pitch jump.
        Matrix3f view = new Matrix3f(model);
        float dt = capturedNs < 0L ? 0.0f : (now - capturedNs) / 1e9f;
        turnX = turnY = 0.0f;
        if (hasLastView && dt > 0.0005f && dt < 0.25f) {
            Vector3f old = lastView.transpose().transform(new Vector3f(0.0f, 0.0f, -1.0f));
            view.transform(old);
            // More than about 40 degrees in one frame is a cut (another perspective), not a turn.
            if (old.z < -0.76f) {
                turnX = old.x / dt;
                turnY = -old.y / dt;
            }
        }
        lastView.set(view);
        hasLastView = true;
        capturedNs = now;
    }

    public static void render(DrawContext context, float tickDelta) {
        FlightConfig cfg = FlightConfig.get();
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        long now = System.nanoTime();
        float dt = lastNs < 0L ? 0.0f : MathHelper.clamp((now - lastNs) / 1e9f, 0.0f, 0.1f);
        lastNs = now;
        if (!cfg.enableFlightHud || player == null || client.world == null) {
            boot = 0.0f;
            return;
        }
        FlightState.PlayerFlightState state = FlightState.getState(player.getUuid());
        boolean on = state != null && (state.active || state.speedFactor >= 0.04f);
        if (on && boot <= 0.0f) {
            // A new flight starts from its own numbers rather than sweeping from the last one's.
            shownBps = state.smoothedSpeedBps;
            shownClimb = trip = 0.0;
            gain = 0.0f;
            swayX = swayY = speedX = speedY = sampled = 0.0f;
            DATA.pastCount = 0;
        }
        boot = MathHelper.clamp(boot + (on ? dt / BOOT_S : -dt / FOLD_S), 0.0f, 1.0f);
        // No world drawn lately (a screen that covers it, just joined): nothing to place the HUD in.
        if (boot <= 0.0f || state == null || client.options.hudHidden || now - capturedNs > 500_000_000L) return;

        HudLayout.Data d = DATA;
        d.sw = client.getWindow().getScaledWidth();
        d.sh = client.getWindow().getScaledHeight();
        float size = Math.min(d.sh / 360.0f, d.sw / 600.0f) * (float) MathHelper.clamp(cfg.hudScale, 0.6, 1.5);
        // However large it is set, it stays on the screen.
        d.size = Math.min(size, Math.min(d.sw / 560.0f, d.sh / 306.0f));
        d.time = (System.currentTimeMillis() % 1_000_000L) / 1000.0f;
        d.boot = boot;
        numbers(d, cfg, client, player, state, tickDelta, dt);
        float shake = motion(d, state, (float) MathHelper.clamp(cfg.hudMotion, 0.0, 2.0), dt);
        color(d, cfg, dt);

        PEN.begin(1.0f / (float) client.getWindow().getScaleFactor());
        PEN.alpha = (float) MathHelper.clamp(cfg.hudOpacity, 0.25, 1.0) * Math.min(1.0f, boot * 4.0f);
        PEN.split = shake;
        PEN.scramble = (int) (d.time * 22.0f);
        if (boot < 1.0f) PEN.reveal = HudLayout.smooth(0.35f, 1.0f, boot);
        if (client.options.getPerspective().isFirstPerson() && !Freecam.active()) HudLayout.firstPerson(PEN, d);
        else HudLayout.thirdPerson(PEN, d);
        upload(context);
    }

    /** The flight's own numbers, eased between ticks so the tapes glide. */
    private static void numbers(HudLayout.Data d, FlightConfig cfg, MinecraftClient client, ClientPlayerEntity player,
            FlightState.PlayerFlightState state, float tickDelta, float dt) {
        float ease = 1.0f - (float) Math.exp(-14.0f * dt);
        double before = shownBps;
        shownBps += (state.smoothedSpeedBps - shownBps) * ease;
        shownClimb += (player.getVelocity().y * 20.0 - shownClimb) * ease;
        // A number gone wrong once must not stay in the easing for good.
        if (!Double.isFinite(shownBps)) shownBps = 0.0;
        if (!Double.isFinite(shownClimb)) shownClimb = 0.0;
        if (dt > 0.0f) {
            // Counted from 20 blocks a second, so the first moments of a flight do not read as thousands of percent.
            double grown = Math.log(Math.max(20.0, shownBps) / Math.max(20.0, before)) / dt * 100.0;
            gain += (float) ((MathHelper.clamp(grown, -999.0, 999.0) - gain) * (1.0 - Math.exp(-5.0 * dt)));
            if (!Float.isFinite(gain)) gain = 0.0f;
            if (state.active) trip += shownBps * dt;
        }
        d.gain = gain;
        d.trip = trip;
        d.bps = shownBps;
        d.kmh = shownBps * 3.6;
        d.mach = shownBps / Math.max(10.0, cfg.machSpeedBlocksPerSec);
        d.climb = shownClimb;
        remember(d, dt);
        d.altitude = MathHelper.lerp(tickDelta, player.prevY, player.getY());
        d.heading = MathHelper.lerpAngleDegrees(tickDelta, player.prevYaw, player.getYaw()) + 180.0f;
        d.heading -= 360.0f * (float) Math.floor(d.heading / 360.0f);
        d.roll = FlightView.getSmoothedBankRoll();
        d.pitch = -MathHelper.lerp(tickDelta, player.prevPitch, player.getPitch());
        d.ground = ground(client, player, d.altitude);
        Vec3d dir = FlightView.motionDir();
        d.dirX = dir == null ? 0.0f : (float) dir.x;
        d.dirY = dir == null ? 0.0f : (float) dir.y;
        d.dirZ = dir == null ? 0.0f : (float) dir.z;
        d.showKmh = cfg.hudShowKmh;
        d.showMach = cfg.hudShowMach;
        d.showBps = cfg.hudShowBps;
        d.showAltitude = cfg.hudShowAltitude;
        d.showHorizon = cfg.hudShowHorizon;
        d.showLadder = cfg.hudShowLadder;
        d.showEdge = cfg.hudShowEdge;
        if (d.showEdge) edges(d, cfg, client, player);

        // BRAKE while sneak brakes, CRUISE during the hyperspeed cruise, LOAD while the load limit holds the boost back,
        // BOOST while the speed climbs or a rocket pushes, HOLD while the speed holds, GLIDE otherwise.
        d.hold = FireworkBoost.holdLevel();
        d.multiple = shownBps / 20.0 / FireworkBoost.VANILLA;
        if (FireworkBoost.sneakBraking()) state(d, "BRAKE", 0xF87171);
        else if (FireworkBoost.cruising()) state(d, "CRUISE", 0x22D3EE);
        else if (FireworkBoost.lagging()) state(d, "LOAD", 0xFB923C);
        else if (FlightView.fireworkBoosting()) state(d, "BOOST", 0x4ADE80);
        else if (d.hold >= 1.0f) state(d, "HOLD", 0xFACC15);
        else state(d, "GLIDE", 0xA9BACB);
        if (!d.state.equals(lastState)) {
            lastState = d.state;
            stateNs = System.nanoTime();
        }
        d.stateAge = (System.nanoTime() - stateNs) / 1e9f;
        d.pitchLocked = PitchLock.holding();
        d.boom = FlightState.getLocalSecondsSinceBoom();
        d.hyper = HyperJump.sinceFlash();
        d.charge = HyperJump.charge();
        d.jumpMach = Math.round(cfg.jumpMach);
    }

    /** What the instruments at the edges show, and the room the game's own displays take from them. */
    private static void edges(HudLayout.Data d, FlightConfig cfg, MinecraftClient client, ClientPlayerEntity player) {
        double jump = cfg.hyperJump && cfg.jumpStrength > 0.001 ? cfg.jumpMach : 0.0;
        if (jump != scaledJump) {
            HudLayout.speedStages(d.speeds, jump);
            scaledJump = jump;
        }
        var world = client.world;
        if (world.getDimension() != scaledWorld) {
            scaledWorld = world.getDimension();
            HudLayout.Scale s = d.heights;
            s.clear();
            s.add(world.getBottomY(), "BASE", false);
            // Only a world like the overworld has a sea; the others answer its level all the same. No clouds is NaN.
            if (world.getDimension().natural()) s.add(world.getSeaLevel(), "SEA", false);
            s.add(world.getDimensionEffects().getCloudsHeight(), "CLOUD", false);
            s.add(world.getTopY(), "LIMIT", false);
            s.add(1_000.0, "1K", true);
            s.add(10_000.0, "10K", true);
        }
        ItemStack chest = player.getEquippedStack(EquipmentSlot.CHEST);
        // Elytra stop gliding with one durability left, so that counts as empty.
        d.wings = !chest.isOf(Items.ELYTRA) ? Float.NaN : !chest.isDamageable() ? 1.0f
                : MathHelper.clamp((chest.getMaxDamage() - 1 - chest.getDamage()) / (float) (chest.getMaxDamage() - 1), 0.0f, 1.0f);
        d.rockets = player.getInventory().count(Items.FIREWORK_ROCKET);
        if (player.getAbilities().creativeMode) {
            // Creative wears and uses nothing up, so nothing runs low.
            d.wings = Float.NaN;
            d.rockets = Integer.MAX_VALUE;
        }

        // Vanilla's places: a boss bar takes 19 pixels, effect icons 26 a row, harmful ones on a second row.
        d.topMiddle = bossBars * 19.0f;
        d.topRight = 0.0f;
        for (var effect : player.getStatusEffects()) if (effect.shouldShowIcon())
            d.topRight = Math.max(d.topRight, effect.getEffectType().isBeneficial() ? 26.0f : 52.0f);
        d.sidebar = world.getScoreboard().getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR) != null;
    }

    /** Moves the speed graph on: its newest point follows the speed now, and every SAMPLE_S it becomes a kept one. */
    private static void remember(HudLayout.Data d, float dt) {
        float[] past = d.past;
        int last = past.length - 1;
        sampled += dt;
        if (d.pastCount == 0 || sampled >= HudLayout.SAMPLE_S) {
            sampled = d.pastCount == 0 ? 0.0f : sampled % HudLayout.SAMPLE_S;
            System.arraycopy(past, 1, past, 0, last);
            d.pastCount = Math.min(past.length, d.pastCount + 1);
        }
        past[last] = (float) Math.log1p(Math.max(0.0, d.bps) / 10.0);
        d.pastNext = sampled / HudLayout.SAMPLE_S;
    }

    private static void state(HudLayout.Data d, String name, int color) {
        d.state = name;
        d.stateColor = color;
    }

    /**
     * Blocks over the ground from the client's own heightmap, or NaN: under a roof, in a dimension with a ceiling, where
     * the chunk is not loaded, or over the void.
     */
    private static double ground(MinecraftClient client, ClientPlayerEntity player, double altitude) {
        var world = client.world;
        if (world.getDimension().hasCeiling()) return Double.NaN;
        int x = player.getBlockX(), z = player.getBlockZ();
        var chunk = world.getChunkManager().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (chunk == null) return Double.NaN;
        int top = chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING, x & 15, z & 15) + 1;
        return top > world.getBottomY() && altitude >= top - 0.6 ? Math.max(0.0, altitude - top) : Double.NaN;
    }

    /** Moves the sway's spring and adds the shakes; returns the color split in GUI pixels. */
    private static float motion(HudLayout.Data d, FlightState.PlayerFlightState state, float strength, float dt) {
        float goalX = MathHelper.clamp(turnX * SWAY, -SWAY_MAX, SWAY_MAX);
        float goalY = MathHelper.clamp(turnY * SWAY, -SWAY_MAX, SWAY_MAX) + 2.5f * FlightView.accelLevel(state);
        // In small steps, so a slow frame cannot make the spring overshoot.
        for (float left = dt; left > 0.0f; left -= 0.008f) {
            float h = Math.min(0.008f, left);
            speedX += ((goalX - swayX) * SPRING - speedX * DAMPING) * h;
            speedY += ((goalY - swayY) * SPRING - speedY * DAMPING) * h;
            swayX += speedX * h;
            swayY += speedY * h;
        }
        if (!Float.isFinite(swayX + swayY + speedX + speedY)) swayX = swayY = speedX = speedY = 0.0f;
        float jolt = Math.max(jolt(d.boom), 1.4f * jolt(d.hyper));
        float shake = 1.1f * FlightState.getLocalTransonicBuildup() + 5.0f * jolt + 0.8f * d.charge * d.charge;
        // Two uneven frequencies on each axis read as rattling, not as swinging.
        d.swayX = strength * (swayX + shake * (float) (Math.sin(d.time * 71.0) * 0.6 + Math.sin(d.time * 113.0) * 0.4));
        d.swayY = strength * (swayY + shake * (float) (Math.sin(d.time * 83.0) * 0.6 + Math.sin(d.time * 127.0) * 0.4));
        return Math.min(1.0f, strength) * 1.8f * jolt;
    }

    /** 1 at a moment falling to 0 over JOLT_S; 0 for a moment that is not (below 0). */
    private static float jolt(float since) {
        if (since < 0.0f || since >= JOLT_S) return 0.0f;
        float t = 1.0f - since / JOLT_S;
        return t * t;
    }

    /** Eases the accent toward the speed's color, so the lightning trail's flicker does not reach the HUD. */
    private static void color(HudLayout.Data d, FlightConfig cfg, float dt) {
        target[0] = (CALM >> 16 & 255) / 255.0f;
        target[1] = (CALM >> 8 & 255) / 255.0f;
        target[2] = (CALM & 255) / 255.0f;
        if (d.hyper < 0.0f && cfg.trailColor && d.mach > 1.0) {
            float r = target[0], g = target[1], b = target[2];
            StarColor.head(d.bps, System.currentTimeMillis(), 0.0f, r, g, b, target);
            float t = (float) Math.min(1.0, Math.log(d.mach) / Math.log(6.0));
            target[0] = MathHelper.lerp(t, r, target[0]);
            target[1] = MathHelper.lerp(t, g, target[1]);
            target[2] = MathHelper.lerp(t, b, target[2]);
            // Lifted until thin lines read: a deep red or blue would sink into the landscape.
            float light = 0.30f * target[0] + 0.59f * target[1] + 0.11f * target[2];
            float lift = light < 0.62f ? (0.62f - light) / (1.0f - light) : 0.0f;
            for (int i = 0; i < 3; i++) target[i] = MathHelper.lerp(lift, target[i], 1.0f);
        }
        float ease = accent[0] < 0.0f ? 1.0f : 1.0f - (float) Math.exp(-4.0f * dt);
        int rgb = 0;
        for (int i = 0; i < 3; i++) {
            accent[i] = MathHelper.clamp(accent[i] + (target[i] - accent[i]) * ease, 0.0f, 1.0f);
            rgb = rgb << 8 | Math.round(accent[i] * 255.0f);
        }
        d.accent = rgb;
    }

    /** Sends the pen's layers to the screen in order, as one batch over what the HUD drew so far. */
    private static void upload(DrawContext context) {
        // Queued text of other overlays goes first, or it would come out over ours in one frame and under it in another.
        context.draw();
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        var tessellator = Tessellator.getInstance();
        var buffer = tessellator.getBuffer();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        // Turned and mirrored strokes face either way.
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        buffer.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        for (HudPen.Layer l : PEN.layers) for (int i = 0; i < l.count; i++)
            buffer.vertex(m, l.xy[i * 2], l.xy[i * 2 + 1], 0.0f).color(l.argb[i]).next();
        BufferRenderer.drawWithGlobalProgram(buffer.end());
        RenderSystem.enableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }
}
