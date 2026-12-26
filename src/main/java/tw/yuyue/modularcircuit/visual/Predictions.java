package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.block.enums.BedPart;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.*;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.entity.projectile.*;
import net.minecraft.entity.projectile.thrown.ThrownEntity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.entity.vehicle.TntMinecartEntity;
import net.minecraft.item.*;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;
import tw.yuyue.modularcircuit.analysis.Ballistics;
import tw.yuyue.modularcircuit.analysis.Blast;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

/** 1.5.0 trajectories, falling block landings, explosion previews and motion vectors. Estimates only. */
public final class Predictions {
    private Predictions() {}

    static void register(FeatureRegistrar r) {
        r.register(new Trajectories());
        r.register(new Gravity());
        r.register(new Explosions());
        r.register(new Motion());
    }

    // ---- trajectories -----------------------------------------------------------------------

    static final class Trajectories extends Visuals.Overlay {
        private final Setting<Boolean> predict = bool("predict", true), actual = bool("actual", true);
        private final Setting<Integer> steps = integer("steps", 200, 20, 600);
        private final Map<Integer, ArrayDeque<Vec3d>> flights = new HashMap<>();
        Trajectories() { options.addAll(List.of(predict, actual, steps, opacity, xray, background)); }
        public String id() { return "trajectories"; }
        public void onDisable() { flights.clear(); }

        public void tick() {
            var client = MinecraftClient.getInstance();
            if (client.world == null || client.player == null || !actual.get()) { flights.clear(); return; }
            var seen = new HashSet<Integer>();
            for (var e : client.world.getEntities()) {
                if (!(e instanceof PersistentProjectileEntity || e instanceof ThrownEntity || e instanceof TridentEntity)) continue;
                if (e.squaredDistanceTo(client.player) > 128 * 128) continue;
                seen.add(e.getId());
                var trail = flights.computeIfAbsent(e.getId(), k -> new ArrayDeque<>());
                if (trail.isEmpty() || trail.getLast().squaredDistanceTo(e.getPos()) > 1e-4) trail.addLast(e.getPos());
                if (trail.size() > 400) trail.removeFirst();
            }
            flights.keySet().retainAll(seen);
        }

        Ballistics.Kind kind(ItemStack stack, ClientPlayerLike p) {
            Item item = stack.getItem();
            if (item instanceof BowItem) {
                if (!p.using) return null;
                double pull = Ballistics.pull(p.useTime);
                return pull < .1 ? null : new Ballistics.Kind(3.0 * pull, .05, .99, .6, 0);
            }
            if (item instanceof CrossbowItem) return CrossbowItem.isCharged(stack) ? Ballistics.CROSSBOW : null;
            if (item instanceof TridentItem) return p.using ? Ballistics.TRIDENT : null;
            if (item instanceof EnderPearlItem || item instanceof SnowballItem || item instanceof EggItem) return Ballistics.THROWN;
            if (item instanceof SplashPotionItem || item instanceof LingeringPotionItem) return Ballistics.POTION;
            if (item instanceof ExperienceBottleItem) return Ballistics.EXPERIENCE;
            return null;
        }
        record ClientPlayerLike(boolean using, int useTime) {}

        /**
         * Roughly where the held item shows in first person: half a block ahead of the camera, 0.3 to the side of
         * the hand that holds it and 0.22 down. Boundary: an estimate for drawing only; the item itself is drawn with
         * the hand's own projection, so it cannot be matched exactly.
         */
        private static Vec3d hand(Vec3d camera, PlayerEntity player, Hand hand, float pitch, float yaw) {
            Vec3d forward = Vec3d.fromPolar(pitch, yaw);
            double r = Math.toRadians(yaw);
            Vec3d right = new Vec3d(-Math.cos(r), 0, -Math.sin(r));
            Vec3d up = right.crossProduct(forward);
            Arm arm = hand == Hand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
            double side = arm == Arm.RIGHT ? .3 : -.3;
            return camera.add(forward.multiply(.5)).add(right.multiply(side)).add(up.multiply(-.22));
        }

        void draw(WorldRenderContext ctx, Painter p) {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            var world = client.world;
            if (player == null || world == null) return;
            for (var trail : flights.values()) {
                Vec3d prev = null;
                for (var point : trail) { if (prev != null) p.line(prev, point, 0x45E0FF); prev = point; }
            }
            if (!predict.get()) return;
            var stack = player.getMainHandStack();
            var state = new ClientPlayerLike(player.isUsingItem(), player.getItemUseTime());
            var kind = kind(stack, state);
            Hand hand = Hand.MAIN_HAND;
            if (kind == null) { stack = player.getOffHandStack(); kind = kind(stack, state); hand = Hand.OFF_HAND; }
            if (kind == null) return;
            float delta = ctx.tickDelta();
            double yaw = MathHelper.lerp(delta, player.prevYaw, player.getYaw());
            double view = MathHelper.lerp(delta, player.prevPitch, player.getPitch());
            double pitch = view + kind.pitchOffset();
            var eye = player.getLerpedPos(delta).add(0, player.getStandingEyeHeight() - .1, 0);
            double[] v = Ballistics.launch(yaw, pitch, kind.speed());
            var pv = player.getVelocity();
            v[0] += pv.x; v[2] += pv.z;
            if (!player.isOnGround()) v[1] += pv.y;
            var path = Ballistics.simulate(new double[]{eye.x, eye.y, eye.z}, v, kind, new Ballistics.World() {
                public double[] hit(double x0, double y0, double z0, double x1, double y1, double z1) {
                    var a = new Vec3d(x0, y0, z0); var b = new Vec3d(x1, y1, z1);
                    var block = world.raycast(new RaycastContext(a, b, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player));
                    var end = block.getType() == HitResult.Type.MISS ? b : block.getPos();
                    var entity = ProjectileUtil.getEntityCollision(world, player, a, end, new Box(a, end).expand(.3),
                            e -> e != player && !e.isSpectator() && e.canHit());
                    if (entity != null) return new double[]{entity.getPos().x, entity.getPos().y, entity.getPos().z};
                    return block.getType() == HitResult.Type.MISS ? null : new double[]{end.x, end.y, end.z};
                }
                public boolean water(double x, double y, double z) {
                    return !world.getFluidState(BlockPos.ofFloored(x, y, z)).isEmpty();
                }
            }, steps.get());
            // First person: the line starts at the held item and eases into the path (LeadLine); the hit marker stays exact.
            Vec3d lead = null;
            if (client.options.getPerspective().isFirstPerson() && client.getCameraEntity() == player)
                lead = hand(ctx.camera().getPos(), player, hand, (float) view, (float) yaw).subtract(eye);
            Vec3d prev = null;
            for (var point : LeadLine.drawn(path.points(), lead)) {
                if (prev != null) p.line(prev, point, 0xFFD24D);
                prev = point;
            }
            if (path.hit() != null) p.outline(Box.of(new Vec3d(path.hit()[0], path.hit()[1], path.hit()[2]), .3, .3, .3), 0xFF4D4D);
        }
    }

    // ---- gravity blocks ---------------------------------------------------------------------

    record Fall(BlockPos from, BlockPos to) {}

    static final class Gravity extends Environment.Area<Fall> {
        private final Setting<Integer> range = integer("radius", 32, 2, 64);
        private final Setting<Boolean> entities = bool("falling_entities", true);
        Gravity() { options.addAll(List.of(range, entities, opacity, xray, background)); }
        public String id() { return "gravity_preview"; }
        int radius() { return range.get(); }
        int refresh() { return 10; }
        static BlockPos landing(ClientWorld w, BlockPos start) {
            var p = start.mutableCopy();
            int floor = w.getBottomY();
            while (p.getY() > floor && FallingBlock.canFallThrough(w.getBlockState(p.down()))) p.move(Direction.DOWN);
            return p.toImmutable();
        }
        void visit(ClientWorld w, BlockPos.Mutable p, List<Fall> out) {
            if (!(w.getBlockState(p).getBlock() instanceof FallingBlock) || !FallingBlock.canFallThrough(w.getBlockState(p.down()))) return;
            out.add(new Fall(p.toImmutable(), landing(w, p.toImmutable())));
        }
        void draw(WorldRenderContext ctx, Painter p) {
            for (var f : shown) {
                p.line(Vec3d.ofCenter(f.from), Vec3d.ofCenter(f.to), 0xFFD24D);
                p.outline(new Box(f.to).contract(.03), 0xFFD24D);
            }
            if (!entities.get() || ctx.world() == null) return;
            var client = MinecraftClient.getInstance();
            for (var e : ctx.world().getEntitiesByClass(FallingBlockEntity.class, client.player.getBoundingBox().expand(range.get() * 2), x -> true)) {
                var to = landing(ctx.world(), e.getBlockPos());
                p.line(e.getPos(), Vec3d.ofBottomCenter(to), 0xFF9F43);
                p.outline(new Box(to).contract(.03), 0xFF9F43);
            }
        }
    }

    // ---- explosions -------------------------------------------------------------------------

    /**
     * Previews which blocks an explosion removes, mirroring Explosion.collectBlocksAndDamageEntities (see
     * analysis/Blast). Sources and their vanilla centers and powers:
     * TntEntity.explode (center getBodyY(0.0625), power 4), TntBlock.primeTnt (entity spawns at the block's
     * bottom center and the block becomes air), CreeperEntity.explode (getX/Y/Z, ExplosionRadius * 1 or 2 if
     * charged), EndCrystalEntity.damage (power 6), TntMinecartEntity.explode (4 + random * 1.5 * min(5, speed),
     * and while primed rails and blocks under rails resist 0 and survive), BedBlock.onUse and
     * RespawnAnchorBlock.explode (power 5 at the block center; the used block, and a bed's other half, is
     * removed first; a wet anchor makes its own cell resist like water).
     * Limits the client cannot see: the mobGriefing game rule (a creeper keeps blocks when it is off), a
     * creeper's ExplosionRadius NBT (default 3), unloaded chunks (read as air) and later block changes.
     */
    static final class Explosions extends Visuals.Overlay {
        private final Setting<Boolean> lit = bool("lit_tnt", true), possible = bool("possible", true);
        private final Setting<Integer> cap = integer("limit", 3000, 100, 20000);
        /** cleared: Blast keys of blocks that vanish before the rays; wet: cleared[0] resists like water. */
        private record Source(Vec3d center, float low, float high, long[] cleared, boolean wet, boolean rails,
                              String note, String noteArg) {}
        private Source current;
        private long[] certainKeys = new long[0], possibleKeys = new long[0];
        private boolean truncated;
        private int age;
        Explosions() { options.addAll(List.of(lit, possible, cap, opacity, xray, background)); }
        public String id() { return "explosion_preview"; }
        public void onDisable() { current = null; certainKeys = possibleKeys = new long[0]; }

        private static final long[] NONE = new long[0];

        private static Source tnt(Entity e) {
            return new Source(new Vec3d(e.getX(), e.getBodyY(0.0625), e.getZ()), 4, 4, NONE, false, false, null, null);
        }

        private static Source minecart(TntMinecartEntity m) {
            // The client may not receive minecart velocity, so also use the last tick's movement.
            double dx = m.getX() - m.prevX, dz = m.getZ() - m.prevZ;
            double speed = Math.sqrt(Math.max(m.getVelocity().horizontalLengthSquared(), dx * dx + dz * dz));
            float high = (float) (4.0 + 1.5 * Math.min(5.0, speed));
            return new Source(m.getPos(), 4, high, NONE, false, m.isPrimed(), "mc.ui.explosion_cart", String.format(Locale.ROOT, "%.1f", high));
        }

        /** RespawnAnchorBlock.hasStillWater. */
        private static boolean stillWater(ClientWorld w, BlockPos pos) {
            var f = w.getFluidState(pos);
            if (!f.isIn(FluidTags.WATER)) return false;
            if (f.isStill()) return true;
            return f.getLevel() >= 2 && !w.getFluidState(pos.down()).isIn(FluidTags.WATER);
        }

        Source source(MinecraftClient client) {
            var world = client.world;
            var hit = client.crosshairTarget;
            if (hit instanceof EntityHitResult e) {
                var target = e.getEntity();
                if (target instanceof EndCrystalEntity) return new Source(target.getPos(), 6, 6, NONE, false, false, null, null);
                if (target instanceof CreeperEntity c) {
                    float power = 3 * (c.shouldRenderOverlay() ? 2 : 1);
                    return new Source(c.getPos(), power, power, NONE, false, false, "mc.ui.explosion_creeper", null);
                }
                if (target instanceof TntMinecartEntity m) return minecart(m);
                if (target instanceof TntEntity) return tnt(target);
            }
            if (hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK) {
                var pos = b.getBlockPos();
                var state = world.getBlockState(pos);
                if (state.isOf(Blocks.TNT)) {
                    var center = new Vec3d(pos.getX() + .5, pos.getY() + (double) EntityType.TNT.getHeight() * 0.0625, pos.getZ() + .5);
                    return new Source(center, 4, 4, new long[]{Blast.key(pos.getX(), pos.getY(), pos.getZ())}, false, false, null, null);
                }
                if (state.isOf(Blocks.RESPAWN_ANCHOR) && state.get(RespawnAnchorBlock.CHARGES) > 0 && !RespawnAnchorBlock.isNether(world)) {
                    boolean wet = world.getFluidState(pos.up()).isIn(FluidTags.WATER);
                    for (var side : Direction.Type.HORIZONTAL) wet |= stillWater(world, pos.offset(side));
                    return new Source(Vec3d.ofCenter(pos), 5, 5, new long[]{Blast.key(pos.getX(), pos.getY(), pos.getZ())}, wet, false, null, null);
                }
                if (state.getBlock() instanceof BedBlock && !world.getDimension().bedWorks()) {
                    // BedBlock.onUse works from the head half and removes both halves before exploding.
                    var head = state.get(BedBlock.PART) == BedPart.HEAD ? pos : pos.offset(state.get(BedBlock.FACING));
                    var headState = world.getBlockState(head);
                    if (headState.getBlock() instanceof BedBlock) {
                        var foot = head.offset(headState.get(BedBlock.FACING).getOpposite());
                        boolean both = world.getBlockState(foot).getBlock() instanceof BedBlock;
                        long h = Blast.key(head.getX(), head.getY(), head.getZ());
                        long[] gone = both ? new long[]{h, Blast.key(foot.getX(), foot.getY(), foot.getZ())} : new long[]{h};
                        return new Source(head.toCenterPos(), 5, 5, gone, false, false, null, null);
                    }
                }
            }
            if (lit.get()) {
                TntEntity next = null;
                for (var tnt : world.getEntitiesByClass(TntEntity.class, client.player.getBoundingBox().expand(24), x -> true))
                    if (next == null || tnt.getFuse() < next.getFuse()) next = tnt;
                if (next != null) return tnt(next);
            }
            return null;
        }

        /** The world as the explosion rays see it, with the source's own overrides. */
        private static final class View implements Blast.Resistance {
            private final ClientWorld world;
            private final Source source;
            private final BlockPos.Mutable probe = new BlockPos.Mutable(), above = new BlockPos.Mutable();
            View(ClientWorld world, Source source) { this.world = world; this.source = source; }

            /** TntMinecartEntity rail rule: a primed cart ignores rails and blocks carrying rails. */
            private boolean railSpared(BlockState state) {
                return source.rails && (state.isIn(BlockTags.RAILS) || world.getBlockState(above.set(probe).move(Direction.UP)).isIn(BlockTags.RAILS));
            }

            public float at(int x, int y, int z) {
                long k = Blast.key(x, y, z);
                for (int i = 0; i < source.cleared.length; i++)
                    if (source.cleared[i] == k) return i == 0 && source.wet ? Blocks.WATER.getBlastResistance() : -1;
                probe.set(x, y, z);
                var state = world.getBlockState(probe);
                var fluid = world.getFluidState(probe);
                if (state.isAir() && fluid.isEmpty()) return -1;
                return railSpared(state) ? 0 : Math.max(state.getBlock().getBlastResistance(), fluid.getBlastResistance());
            }

            public boolean inLimit(int x, int y, int z) { return world.isInBuildLimit(probe.set(x, y, z)); }

            public boolean destroys(int x, int y, int z, float strength) {
                probe.set(x, y, z);
                return !railSpared(world.getBlockState(probe));
            }
        }

        private static long[] cut(Set<Long> keys, int max) {
            var out = new long[Math.min(max, keys.size())];
            int i = 0;
            for (long k : keys) { if (i == out.length) break; out[i++] = k; }
            return out;
        }

        public void tick() {
            var client = MinecraftClient.getInstance();
            if (client.world == null || client.player == null) return;
            var s = source(client);
            age++;
            if (s == null) { onDisable(); return; }
            if (current != null && s.center.squaredDistanceTo(current.center) < .01 && s.low == current.low && s.high == current.high
                    && s.rails == current.rails && age < 40) return;
            current = s;
            age = 0;
            var result = Blast.compute(s.center.x, s.center.y, s.center.z, s.low, s.high, new View(client.world, s), cap.get());
            certainKeys = cut(result.certain(), cap.get());
            possibleKeys = cut(result.possible(), cap.get() - certainKeys.length);
            truncated = result.truncated() || certainKeys.length < result.certain().size() || possibleKeys.length < result.possible().size();
        }

        void draw(WorldRenderContext ctx, Painter p) {
            if (current == null) return;
            double radius = current.high * 2;
            var c = current.center;
            for (int axis = 0; axis < 3; axis++) {
                Vec3d prev = null;
                for (int i = 0; i <= 48; i++) {
                    double a = i * 2 * Math.PI / 48, u = Math.cos(a) * radius, v = Math.sin(a) * radius;
                    var next = axis == 0 ? c.add(u, 0, v) : axis == 1 ? c.add(u, v, 0) : c.add(0, u, v);
                    if (prev != null) p.line(prev, next, 0xFF9F43);
                    prev = next;
                }
            }
            // Each block that would be destroyed gets a frame inset inside it: red for certain, yellow for possible.
            boolean maybe = possible.get();
            p.insetMarks(certainKeys, certainKeys.length, 0xFF4D4D);
            if (maybe) p.insetMarks(possibleKeys, possibleKeys.length, 0xFFD24D);
            int total = certainKeys.length + (maybe ? possibleKeys.length : 0);
            p.entityLabel(c.add(0, 1.2, 0), 0, certainKeys.length + " / " + total + (truncated ? "+" : ""), 0xFFFFFF);
            if (current.note != null) p.entityLabel(c.add(0, 1.2, 0), 1, I18n.translate(current.note, current.noteArg), 0xFFD24D);
        }
    }

    // ---- motion vectors ---------------------------------------------------------------------

    static final class Motion extends Visuals.Overlay implements HudRenderer {
        private final Setting<Integer> range = integer("radius", 64, 4, 128);
        private final Setting<Boolean> living = bool("living", true), speed = bool("speed", true), self = bool("self", true);
        private final Setting<String> place = choice("self_position", "hotbar_right", "hotbar_right", "bottom_right", "bottom_left", "top_left", "top_right", "crosshair");
        private final Setting<Integer> size = integer("self_scale", 75, 50, 150), fade = integer("self_opacity", 70, 20, 100);
        private Vec3d last, step = Vec3d.ZERO;
        Motion() { options.addAll(List.of(self, place, size, fade, range, living, speed, opacity, xray, background)); }
        public String id() { return "motion_vectors"; }
        public void onDisable() { last = null; step = Vec3d.ZERO; }
        public void tick() {
            var player = MinecraftClient.getInstance().player;
            if (player == null) { last = null; return; }
            var pos = player.getRootVehicle().getPos();
            step = last == null ? Vec3d.ZERO : pos.subtract(last);
            last = pos;
        }
        public void renderHud(net.minecraft.client.gui.DrawContext ctx, float delta) {
            var client = MinecraftClient.getInstance();
            if (!self.get() || client.player == null || client.options.hudHidden) return;
            double h = Math.sqrt(step.x * step.x + step.z * step.z);
            var text = net.minecraft.text.Text.translatable("mc.ui.self_speed",
                    String.format(Locale.ROOT, "%.2f", step.length()), String.format(Locale.ROOT, "%.1f", step.length() * 20),
                    String.format(Locale.ROOT, "%.2f", h), String.format(Locale.ROOT, "%+.2f", step.y));
            float k = size.get() / 100f;
            int w = client.textRenderer.getWidth(text);
            int sw = (int) (ctx.getScaledWindowWidth() / k), sh = (int) (ctx.getScaledWindowHeight() / k);
            // Bottom corners sit above the hotbar row, clear of the crosshair and the action bar.
            int x = switch (place.get()) {
                case "bottom_left", "top_left" -> 4;
                case "crosshair" -> (sw - w) / 2;
                default -> sw - w - 4;
            };
            int y = switch (place.get()) {
                case "top_left", "top_right" -> (int) (24 / k);
                case "crosshair" -> sh / 2 + (int) (14 / k);
                default -> sh - (int) (34 / k) - 9;
            };
            int alpha = Math.max(5, fade.get() * 255 / 100);
            if (place.get().equals("hotbar_right")) {
                // Beside the hotbar, past the attack indicator or a right-side off-hand slot.
                int ww = ctx.getScaledWindowWidth(), wh = ctx.getScaledWindowHeight();
                boolean left = client.player.getMainArm() == net.minecraft.util.Arm.LEFT;
                int gap = 6;
                if (!left && client.options.getAttackIndicator().getValue() == net.minecraft.client.option.AttackIndicator.HOTBAR) gap += 22;
                if (left && !client.player.getOffHandStack().isEmpty()) gap += 29;
                float px = Math.min(ww / 2f + 91 + gap, ww - w * k - 2);
                x = (int) (px / k);
                y = (int) ((wh - 2) / k) - 9;
            }
            ctx.getMatrices().push();
            ctx.getMatrices().scale(k, k, 1);
            ctx.drawTextWithShadow(client.textRenderer, text, x, y, alpha << 24 | 0x9BFF6B);
            ctx.getMatrices().pop();
        }
        static boolean mechanical(Entity e) {
            return e instanceof ItemEntity || e instanceof AbstractMinecartEntity || e instanceof BoatEntity
                    || e instanceof FallingBlockEntity || e instanceof TntEntity || e instanceof ProjectileEntity
                    || e instanceof ExperienceOrbEntity;
        }
        void draw(WorldRenderContext ctx, Painter p) {
            var client = MinecraftClient.getInstance();
            if (ctx.world() == null || client.player == null) return;
            int shown = 0;
            for (var e : ctx.world().getOtherEntities(client.player, client.player.getBoundingBox().expand(range.get()))) {
                if (!mechanical(e) && !(living.get() && e instanceof LivingEntity)) continue;
                var v = e.getPos().subtract(e.prevX, e.prevY, e.prevZ);
                if (v.lengthSquared() < 1e-6) continue;
                var from = e.getLerpedPos(ctx.tickDelta()).add(0, e.getHeight() / 2, 0);
                var tip = from.add(v.multiply(5));
                p.line(from, tip, 0x9BFF6B);
                p.outline(Box.of(tip, .12, .12, .12), 0x9BFF6B);
                if (speed.get()) p.entityLabel(tip.add(0, .25, 0), 0, String.format(Locale.ROOT, "~%.2f b/t", v.length()), 0x9BFF6B);
                if (++shown >= 256) break;
            }
        }
    }
}
