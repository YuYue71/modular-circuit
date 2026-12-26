package tw.yuyue.modularcircuit.play;

import java.util.List;
import net.minecraft.block.BlockState;
import net.minecraft.block.EntityShapeContext;
import net.minecraft.block.ShapeContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.fluid.FluidState;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * High Jump and Water Walk (2.0): two ways of crossing terrain that only the local client player's physics change.
 *
 * High Jump sets the initial jump velocity so the apex reaches a chosen height. Vanilla jump (LivingEntity.jump) sets
 * the vertical velocity to getJumpVelocity() = 0.42 x block jump factor + Jump Boost bonus; LivingEntity.travel then
 * moves the entity by that velocity and afterwards applies v = (v - 0.08) x 0.98 (gravity and air drag), so the
 * apex is the sum of the positive velocities of that sequence (1.2522 blocks for 0.42).
 * Server limits (ServerPlayNetworkHandler.onPlayerMove, tick), which cap the height at MAX_HEIGHT:
 * - moved too quickly: a packet is refused when its squared distance from the last tick position exceeds 100 per
 *   packet gathered that tick. The fastest jump (25 blocks, 2.3 blocks per tick up) stays at about 5 squared blocks
 *   and the fall at 3.92 blocks per tick at 15.
 * - floating kick: the server sets "floating" for every move packet that leaves the player on air
 *   (isEntityOnAir: only air within 0.55 blocks below) without its own ground collision, and kicks after more than
 *   80 floating ticks (allow-flight or Flight off). onPlayerMove computes the vertical rule from m = 0, so a fall
 *   counts like a climb: the whole time in the air is bounded, not only the ascent. 25 blocks stay in the air for
 *   about 51 ticks, which leaves a margin for the 0.55 blocks near the ground that do not count.
 * Landing damage comes from the fall distance of the apex (Entity.handleFall, LivingEntity.computeFallDamage): jumps
 * above ARM blocks arm Safety.untilLanding, the same protection the other movement features use.
 *
 * Water Walk gives the local player a collision floor at the fluid surface. Vanilla's own mechanism (FluidBlock.
 * getCollisionShape with LivingEntity.canWalkOnFluid, what Striders use) only offers a 0.9 block high shape for a
 * source block, which is above the surface of the 8/9 high fluid: standing on its top leaves the player's box inside
 * the fluid, Entity.updateWaterState then sees it touching the water and the shape vanished again, so the player
 * sank. Instead AbstractBlockState.getCollisionShape (FluidFloorMixin) adds a cuboid whose top is exactly the fluid
 * surface (FluidState.getHeight(world, pos), 1 under a same fluid) when the player's feet are above that top. The
 * player then stands at the surface, Entity.updateMovementInFluid compares the fluid top with box.minY + 0.001 and
 * finds the player outside, so it travels like on ground. Applies only to ShapeContext of the local client player
 * (identity checked first: this is a hot path, also reached by the integrated server thread, which passes other
 * entities) and never while it sneaks, rides, spectates or touches a fluid, so swimming, sinking and climbing out
 * stay vanilla; a swimmer that rises out of the fluid stands up on the floor.
 * Which fluids: water source blocks (also waterlogged ones) by default, lava sources with the lava option, and with
 * the all liquids option any fluid state: flowing, waterlogged and modded fluids too.
 * What a vanilla server accepts: the server never moves the player by physics, it replays the client's position
 * through player.move and refuses only a result that differs by more than 0.25 blocks (moved wrongly) or sits in
 * collision. Fluids have no server collision, so standing above one passes; isEntityOnAir sees the fluid block, so the
 * floating timer stays off. The one danger is the landing: the packet's onGround flag makes the server treat the
 * surface as ground and apply the full fall damage (Entity.fall), so a fall onto a walkable fluid arms
 * Safety.untilLanding with the same rule. Limits: a player that touches the fluid for a tick swims as in vanilla,
 * anti-cheat plugins flag it, and lava burns when sneaking or disabling the feature over it.
 *
 * Depends on: Safety (fall protection), Setting. Mixins: TraverseMixin (jump), FluidFloorMixin (collision). Client thread only; the
 * mixin hooks answer vanilla for every entity but the local client player.
 */
public final class Traverse {
    private Traverse() {}

    /**
     * Largest target height (2.0: 255, was 25). Singleplayer takes any of it; a remote vanilla server starts refusing
     * above about 10 blocks per tick (moved too quickly, first reached by a 255 block jump at 10.2) and kicks for
     * floating after 80 ticks in the air, which a jump above about 25 blocks exceeds without allow-flight.
     */
    public static final double MAX_HEIGHT = 255;
    /** Vanilla jump velocity without block or potion modifiers. */
    private static final float BASE = 0.42f;
    /** Apex height above which a jump arms the landing protection: fall damage starts above 3 blocks. */
    private static final double ARM = 2.5;
    /** Blocks scanned below a falling Water Walk player for a walkable surface. */
    private static final int SCAN = 64;

    static HighJump jump;
    static WaterWalk water;

    public static void register(FeatureRegistrar r) {
        r.register(new HighJump());
        r.register(new WaterWalk());
    }

    /** Apex height in blocks of a jump that starts with vertical velocity v0 (blocks per tick), from level ground. */
    static double apex(double v0) {
        double y = 0, v = v0;
        for (int i = 0; i < 1000 && v > 0; i++) {
            y += v;
            v = (v - 0.08) * 0.98;
        }
        return y;
    }

    /** Ticks a jump with velocity v0 spends in the air before it is back at its starting height. */
    static int airTicks(double v0) {
        double y = 0, v = v0;
        int t = 0;
        do {
            y += v;
            v = (v - 0.08) * 0.98;
            t++;
        } while (y > 0 && t < 1000);
        return t;
    }

    /** Initial velocity whose apex is the given height (bisection: the apex grows with the velocity). */
    static double velocityFor(double height) {
        double lo = 0, hi = 20;
        for (int i = 0; i < 60; i++) {
            double mid = (lo + hi) / 2;
            if (apex(mid) < height) lo = mid;
            else hi = mid;
        }
        return hi;
    }

    /**
     * Jump velocity for the local player (TraverseMixin, LivingEntity.getJumpVelocity). Vanilla stays for anything but
     * a plain jump from the ground, for a block that changes the jump (honey) and when it is already higher
     * (Jump Boost), so the setting only ever raises a jump. The sprint boost is added after this by LivingEntity.jump.
     */
    public static float jumpVelocity(LivingEntity self, float vanilla) {
        var h = jump;
        if (h == null || !self.getWorld().isClient) return vanilla;
        var player = MinecraftClient.getInstance().player;
        if (self != player || !plainJump(player)) return vanilla;
        if (Math.abs(vanilla - player.getJumpBoostVelocityModifier() - BASE) > 1e-4) return vanilla;
        float v = (float) velocityFor(Math.min(h.height.get(), MAX_HEIGHT));
        if (v <= vanilla) return vanilla;
        // Risk: the landing comes from a height vanilla never reaches; the server counts it as a real fall.
        if (apex(v) > ARM) Safety.untilLanding();
        return v;
    }

    private static boolean plainJump(ClientPlayerEntity p) {
        return p.isOnGround() && !p.hasVehicle() && !p.isFallFlying() && !p.isUsingRiptide() && !p.isSwimming()
                && !p.isClimbing() && !p.isTouchingWater() && !p.isInLava() && !p.getAbilities().flying
                && !p.hasStatusEffect(StatusEffects.LEVITATION);
    }

    /** Highest point of the floor the fluid gives, in blocks above the block's bottom (a fluid height of 0 gives none). */
    static double floorTop(float fluidHeight) { return Math.min(1, Math.max(0, fluidHeight)); }

    /** Whether feet at feetY stand on or above a floor whose top is blockY + top (same tolerance as ShapeContext.isAbove). */
    static boolean above(double feetY, int blockY, double top) { return feetY > blockY + top - 1.0E-5F; }

    /**
     * Whether a fluid state counts as ground for the options: still water always, still lava with lava, any fluid
     * state (flowing, waterlogged, modded) with all.
     */
    static boolean accepts(boolean still, boolean water, boolean lava, boolean lavaOption, boolean all) {
        return all || still && (water || lava && lavaOption);
    }

    private static boolean accepts(FluidState fluid, WaterWalk w) {
        return accepts(fluid.isStill(), fluid.isIn(FluidTags.WATER), fluid.isIn(FluidTags.LAVA), w.lava.get(), w.all.get());
    }

    /**
     * The collision shape of a block for the local player with the fluid floor added (FluidFloorMixin,
     * AbstractBlockState.getCollisionShape with a context). Vanilla's answer stays for every other entity, so the cost
     * for them is one static null check and one identity test.
     */
    public static VoxelShape fluidFloor(VoxelShape vanilla, BlockState state, BlockView world, BlockPos pos, ShapeContext context) {
        var w = water;
        if (w == null || !(context instanceof EntityShapeContext c) || !(c.getEntity() instanceof ClientPlayerEntity player)
                || player != MinecraftClient.getInstance().player) return vanilla;
        FluidState fluid = state.getFluidState();
        if (fluid.isEmpty() || !accepts(fluid, w)) return vanilla;
        if (player.hasVehicle() || player.isSpectator() || player.isSneaking() || player.isTouchingWater()
                || player.isInLava()) return vanilla;
        double top = floorTop(fluid.getHeight(world, pos));
        if (top <= 0 || !above(player.getY(), pos.getY(), top)) return vanilla;
        var floor = VoxelShapes.cuboid(0, 0, 0, 1, top, 1);
        return vanilla.isEmpty() ? floor : VoxelShapes.union(vanilla, floor);
    }

    /**
     * Whether a walkable surface is the first thing below the player in one of five columns of its box. Passable
     * blocks (air, grass) are skipped; anything else, including flowing fluid, ends the scan.
     */
    private static boolean landsOnSurface(ClientPlayerEntity player, WaterWalk w) {
        Box box = player.getBoundingBox();
        double[] xs = {player.getX(), box.minX, box.maxX, box.minX, box.maxX};
        double[] zs = {player.getZ(), box.minZ, box.minZ, box.maxZ, box.maxZ};
        var world = player.getWorld();
        var pos = new BlockPos.Mutable();
        int top = MathHelper.floor(box.minY), bottom = Math.max(world.getBottomY(), top - SCAN);
        for (int c = 0; c < xs.length; c++) {
            for (int y = top; y >= bottom; y--) {
                var state = world.getBlockState(pos.set(MathHelper.floor(xs[c]), y, MathHelper.floor(zs[c])));
                if (state.isAir()) continue;
                var fluid = state.getFluidState();
                if (!fluid.isEmpty() && accepts(fluid, w)) return true;
                if (!fluid.isEmpty() || !state.getCollisionShape(world, pos).isEmpty()) break;
            }
        }
        return false;
    }

    static final class HighJump implements ToggleFeature {
        final Setting<Double> height = decimal("height", 3.0, 1.3, MAX_HEIGHT);
        public String id() { return "high_jump"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(height); }
        public void onEnable() { jump = this; }
        public void onDisable() { if (jump == this) jump = null; }
    }

    static final class WaterWalk implements ToggleFeature {
        final Setting<Boolean> lava = bool("lava", false);
        /** 2.0: every fluid state is ground: flowing, waterlogged and modded fluids too. */
        final Setting<Boolean> all = bool("all_liquids", false);
        public String id() { return "water_walk"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(lava, all); }
        public void onEnable() { water = this; }
        public void onDisable() { if (water == this) water = null; }

        /** Arms the landing protection while the player falls towards a surface it would stand on. */
        public void tick() {
            var player = MinecraftClient.getInstance().player;
            if (player == null || player.isOnGround() || player.hasVehicle() || player.getAbilities().flying
                    || player.isFallFlying() || player.isTouchingWater() || player.isInLava() || player.isSneaking()
                    || player.getVelocity().y >= 0) return;
            if (landsOnSurface(player, this)) Safety.untilLanding();
        }
    }
}
