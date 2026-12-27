package tw.yuyue.modularcircuit.play;

import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.visual.Draw;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * 2.3 Freecam: the view leaves the body and flies on its own while the body stays where it is.
 *
 * How: the player stays the camera entity, so the game keeps treating the body as the player (its input, physics,
 * the chunks the server sends, what the server sees). Only the Camera is moved after vanilla has placed it
 * (FreecamCameraMixin at Camera.update TAIL), and its thirdPerson flag is raised so the world renderer draws the body.
 * Mouse look turns the free view instead of the body (LookMixin). Two controls:
 * - camera: the movement keys fly the view (jump up, sneak down, sprint doubles) and the body's input is zeroed
 *   (MovementInputMixin), so the body stands still.
 * - body: the keys walk the body as usual and the body turns with the view, so forward walks where the view looks;
 *   the view stays put.
 * The setting picks the control a freecam starts with; the Switch control key flips it until freecam ends.
 *
 * Clicks pick their target by the Clicks setting: view (the free view's crosshair), body (the body's own crosshair,
 * vanilla's target, so the body acts on what it faces however far the view is), off (no clicks), or auto, the
 * default: body in body control, view in camera control (2.3 testing: remote body control needs remote clicks).
 * View: the crosshair target is cast again from the free view (TargetMixin, after vanilla), but a vanilla 1.20.4
 * server measures every click from the body's eyes: a block click or break is dropped when the block center is more
 * than 6 blocks away (MAX_BREAK_SQUARED_DISTANCE), an entity click when its box is 6 or more away
 * (ServerPlayNetworkHandler.onPlayerInteractEntity). So a target counts only within the body's own reach: the client
 * block reach (Act.reach, 4.5 in survival) capped by the server's 6, and for entities vanilla's 3 blocks (6 in
 * creative). A target out of reach is outlined grey, and attack and use on it are dropped before anything is sent.
 * With face target the body turns to what is clicked and sends that look first, so the server sees a player looking
 * at its target and places blocks facing the way such a player would; clicking at nothing turns it to the view.
 * Body: vanilla's target stands (and Protection.retarget still runs on it); it is outlined white so it shows from afar.
 *
 * Risk: chunk culling is turned off while active, since the view may sit inside blocks, where culling would hide
 * the world; it is restored on disable. The body stays in the world and can be hurt while the view is elsewhere.
 * A new player object (respawn, dimension change) starts the view again at the new body.
 * Depends on: Act (reach), Control (manual look), Draw. Client thread only. Mixins: FreecamCameraMixin,
 * FreecamRenderMixin, FreecamClickMixin, LookMixin, MovementInputMixin, TargetMixin.
 */
public final class Freecam implements ToggleFeature, WorldRenderer {
    /** The enabled instance, or null. Read by the mixins every frame, so keep the checks cheap. */
    private static Freecam live;

    /** Longest search along the view for a target; anything farther is far out of any body reach anyway. */
    private static final double RAY = 48;
    /** Entity reach of a vanilla client: 3 blocks in survival, 6 in creative (server limit is under 6). */
    private static final double ENTITY_REACH_SQ = 9, ENTITY_REACH_CREATIVE_SQ = 35.9;

    private final Setting<Double> speed = decimal("speed", 1, .1, 5);
    private final Setting<String> control = choice("control", "camera", "camera", "body");
    private final Setting<String> clicks = choice("clicks", "auto", "auto", "view", "body", "off");
    private final Setting<Boolean> face = bool("face_target", true);

    /** Flips the control for the rest of this freecam. */
    final ActionFeature flip = new ActionFeature() {
        public String id() { return "freecam_control"; }
        public String category() { return "visual"; }
        public boolean listed() { return false; }
        public String parentId() { return "freecam"; }
        public boolean requiresWorld() { return true; }
        public void execute() {
            if (live == null) return;
            live.flipped = !live.flipped;
            // Into body control the body takes the view's direction at once, so forward walks where the view looks.
            if (live.body() && active()) { live.owner.setYaw(live.yaw); live.owner.setPitch(live.pitch); }
            live.announce();
        }
    };

    private Vec3d pos, prev;
    private float yaw, pitch;
    private ClientPlayerEntity owner;
    private boolean flipped, culling;
    /** Box of the target the view points at but the body cannot reach, drawn grey; null when none. */
    private Box grey;
    /** Block last turned to while mining, so a held attack turns once per block. */
    private BlockPos faced;

    public static void register(FeatureRegistrar r) {
        var freecam = new Freecam();
        r.register(freecam);
        r.register(freecam.flip);
    }

    public String id() { return "freecam"; }
    public String category() { return "visual"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(speed, control, clicks, face); }

    public void onEnable() {
        var client = MinecraftClient.getInstance();
        culling = client.chunkCullingEnabled;
        client.chunkCullingEnabled = false;
        flipped = false;
        live = this;
        if (client.player != null) start(client.player);
        announce();
    }

    public void onDisable() {
        if (live == this) live = null;
        MinecraftClient.getInstance().chunkCullingEnabled = culling;
        pos = prev = null;
        owner = null;
        grey = null;
        faced = null;
    }

    /** Puts the view at the body's eyes, looking the body's way. */
    private void start(ClientPlayerEntity player) {
        owner = player;
        pos = prev = player.getEyePos();
        yaw = player.getYaw();
        pitch = player.getPitch();
        grey = null;
    }

    private boolean body() { return control.get().equals("body") != flipped; }

    /** The Clicks setting with auto resolved: "view", "body" or "off". */
    private String clickMode() {
        String c = clicks.get();
        return c.equals("auto") ? (body() ? "body" : "view") : c;
    }

    private void announce() {
        if (MinecraftClient.getInstance().player != null) Act.tell(body() ? "mc.ui.freecam_body" : "mc.ui.freecam_camera");
    }

    /** Whether the view is detached right now: enabled, placed, and still on the same body. */
    public static boolean active() {
        var f = live;
        return f != null && f.pos != null && f.owner == MinecraftClient.getInstance().player;
    }

    /** Moves the view one tick; END_CLIENT_TICK through the feature manager. */
    public void tick() {
        var client = MinecraftClient.getInstance();
        var player = client.player;
        if (live != this || player == null) return;
        if (player != owner || pos == null) start(player);
        prev = pos;
        if (body() || client.currentScreen != null) return;
        var o = client.options;
        int forward = (o.forwardKey.isPressed() ? 1 : 0) - (o.backKey.isPressed() ? 1 : 0);
        int side = (o.leftKey.isPressed() ? 1 : 0) - (o.rightKey.isPressed() ? 1 : 0);
        int up = (o.jumpKey.isPressed() ? 1 : 0) - (o.sneakKey.isPressed() ? 1 : 0);
        if (forward == 0 && side == 0 && up == 0) return;
        // Same axes as Entity.movementInputToVelocity: left is positive sideways.
        double s = Math.sin(yaw * MathHelper.RADIANS_PER_DEGREE), c = Math.cos(yaw * MathHelper.RADIANS_PER_DEGREE);
        double x = side * c - forward * s, z = forward * c + side * s;
        double flat = Math.sqrt(x * x + z * z);
        if (flat > 1) { x /= flat; z /= flat; }
        double v = speed.get() * (o.sprintKey.isPressed() ? 2 : 1);
        pos = pos.add(x * v, up * v, z * v);
    }

    // ---- view (FreecamCameraMixin, LookMixin) ---------------------------------------------------------------

    /** The view position at this frame, or null when freecam is not active. */
    public static Vec3d view(float tickDelta) {
        if (!active()) return null;
        var f = live;
        return f.prev.lerp(f.pos, tickDelta);
    }

    public static float yaw() { return live == null ? 0 : live.yaw; }
    public static float pitch() { return live == null ? 0 : live.pitch; }

    /**
     * Turns the view by a mouse movement, with Entity.changeLookDirection's scale and pitch clamp. In body control the
     * body takes the same rotation, so its walking follows the view. True when the move was used, so vanilla must not
     * turn the body itself.
     */
    public static boolean look(double dx, double dy) {
        if (!active()) return false;
        var f = live;
        float dYaw = (float) dx * .15f, dPitch = (float) dy * .15f;
        f.yaw += dYaw;
        f.pitch = MathHelper.clamp(f.pitch + dPitch, -90, 90);
        if (f.body()) {
            var player = f.owner;
            Control.lookedManually();
            player.setYaw(f.yaw);
            player.setPitch(f.pitch);
            player.prevYaw += dYaw;
            player.prevPitch = MathHelper.clamp(player.prevPitch + dPitch, -90, 90);
        }
        return true;
    }

    /** Zeroes the body's movement input in camera control; called from KeyboardInput.tick before macros drive it. */
    public static void input(Input input) {
        if (!active() || live.body()) return;
        input.pressingForward = input.pressingBack = input.pressingLeft = input.pressingRight = false;
        input.movementForward = input.movementSideways = 0;
        input.jumping = input.sneaking = false;
    }

    // ---- clicks (TargetMixin, FreecamClickMixin) -----------------------------------------------------------

    /**
     * View clicks: replaces the crosshair target with the one along the free view, kept only within the body's reach.
     * True when freecam handled the target, so the other retargeting (Protection.retarget) is skipped: it works on the
     * body's own look ray, which is not what the player sees. Body clicks keep vanilla's target (false, so Protection
     * still runs); off clears it.
     */
    public static boolean retarget(float tickDelta) {
        if (!active()) return false;
        var f = live;
        var client = MinecraftClient.getInstance();
        var player = f.owner;
        var world = client.world;
        f.grey = null;
        String mode = f.clickMode();
        if (mode.equals("body")) return false;
        Vec3d start = view(tickDelta), dir = Vec3d.fromPolar(f.pitch, f.yaw);
        Vec3d eye = player.getCameraPosVec(tickDelta);
        double range = Math.min(RAY, start.distanceTo(eye) + 7);
        Vec3d end = start.add(dir.multiply(range));
        HitResult miss = BlockHitResult.createMissed(end, Direction.getFacing(dir.x, dir.y, dir.z), BlockPos.ofFloored(end));
        client.crosshairTarget = miss;
        client.targetedEntity = null;
        if (world == null || mode.equals("off")) return true;

        HitResult hit = world.raycast(new RaycastContext(start, end, RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE, player));
        double far = hit.getType() == HitResult.Type.MISS ? range * range : hit.getPos().squaredDistanceTo(start);
        Vec3d stop = start.add(dir.multiply(Math.sqrt(far)));
        EntityHitResult entity = ProjectileUtil.raycast(player, start, stop, new Box(start, stop).expand(1),
                e -> !e.isSpectator() && e.canHit(), far);
        if (entity != null) {
            Entity target = entity.getEntity();
            double limit = player.getAbilities().creativeMode ? ENTITY_REACH_CREATIVE_SQ : ENTITY_REACH_SQ;
            if (target.getBoundingBox().squaredMagnitude(eye) <= limit) {
                client.crosshairTarget = entity;
                client.targetedEntity = target;
            } else f.grey = target.getBoundingBox();
            return true;
        }
        if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos at = block.getBlockPos();
            double reach = Act.reach();
            if (eye.squaredDistanceTo(block.getPos()) <= reach * reach
                    && eye.squaredDistanceTo(Vec3d.ofCenter(at)) <= Act.SERVER_REACH_SQ) client.crosshairTarget = block;
            else f.grey = box(block, world);
        }
        return true;
    }

    /**
     * Before an attack or a use: true when it must be dropped (clicks off, or a view target out of the body's reach).
     * Otherwise, with view clicks, turns the body to the target when face target is on; body clicks go as vanilla.
     */
    public static boolean dropClick() {
        if (!active()) return false;
        var f = live;
        String mode = f.clickMode();
        if (mode.equals("off") || (mode.equals("view") && f.grey != null)) return true;
        if (mode.equals("view")) f.faceTarget();
        return false;
    }

    /** While mining is held with view clicks: turns the body once to each new block being broken. */
    public static void mining(boolean breaking) {
        if (!breaking || !active()) return;
        var f = live;
        if (!f.clickMode().equals("view")) return;
        if (MinecraftClient.getInstance().crosshairTarget instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK
                && !b.getBlockPos().equals(f.faced)) {
            f.faced = b.getBlockPos();
            f.faceTarget();
        }
    }

    /**
     * Turns the body to the crosshair target, or to the view when nothing is targeted, and sends the look at once:
     * the click packet goes out before this tick's movement packet, and the server uses the rotation it last got.
     */
    private void faceTarget() {
        if (!face.get()) return;
        var player = owner;
        var hit = MinecraftClient.getInstance().crosshairTarget;
        float y = yaw, p = pitch;
        if (hit != null && hit.getType() != HitResult.Type.MISS) {
            Vec3d d = hit.getPos().subtract(player.getEyePos());
            y = (float) (MathHelper.atan2(d.z, d.x) * MathHelper.DEGREES_PER_RADIAN) - 90;
            p = (float) -(MathHelper.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * MathHelper.DEGREES_PER_RADIAN);
        }
        // Keep the yaw continuous with the body's, so its model does not spin round.
        float current = player.getYaw();
        y = current + MathHelper.wrapDegrees(y - current);
        if (Math.abs(y - current) < .5f && Math.abs(p - player.getPitch()) < .5f) return;
        player.setYaw(y);
        player.setPitch(p);
        player.networkHandler.sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(y, p, player.isOnGround()));
    }

    /** Outline box of a crosshair target: the entity's box or the block's outline shape; null for a miss. */
    private static Box box(HitResult hit, net.minecraft.world.World world) {
        if (hit instanceof EntityHitResult e) return e.getEntity().getBoundingBox();
        if (world == null || !(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) return null;
        BlockPos at = b.getBlockPos();
        var shape = world.getBlockState(at).getOutlineShape(world, at);
        return shape.isEmpty() ? new Box(at) : shape.getBoundingBox().offset(at);
    }

    /** Grey outline on the view's target the body cannot reach; white on the body's own target with body clicks. */
    public void renderWorld(WorldRenderContext ctx) {
        if (!active()) return;
        var box = grey;
        if (box != null) Draw.outlines(ctx, List.of(box.expand(.002)), 0x8C8C8C, false, id());
        if (!clickMode().equals("body")) return;
        // Read at render time, after vanilla and Protection.retarget have settled this frame's target.
        var client = MinecraftClient.getInstance();
        box = box(client.crosshairTarget, client.world);
        if (box != null) Draw.outlines(ctx, List.of(box.expand(.002)), 0xF0F0F0, false, id());
    }
}
