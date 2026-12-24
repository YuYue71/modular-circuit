package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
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
            if (kind == null) { stack = player.getOffHandStack(); kind = kind(stack, state); }
            if (kind == null) return;
            float delta = ctx.tickDelta();
            double yaw = MathHelper.lerp(delta, player.prevYaw, player.getYaw());
            double pitch = MathHelper.lerp(delta, player.prevPitch, player.getPitch()) + kind.pitchOffset();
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
            Vec3d prev = null;
            for (double[] q : path.points()) {
                var point = new Vec3d(q[0], q[1], q[2]);
                if (prev != null) p.line(prev, point, 0xFFD24D);
                prev = point;
            }
            if (path.hit() != null) p.outline(Box.of(new Vec3d(path.hit()[0], path.hit()[1], path.hit()[2]), .3, .3, .3), 0xFF4D4D);
        }
    }

    // ---- gravity blocks ---------------------------------------------------------------------

    record Fall(BlockPos from, BlockPos to) {}

    static final class Gravity extends Environment.Area<Fall> {
        private final Setting<Integer> range = integer("radius", 32, 2, 32);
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

    static final class Explosions extends Visuals.Overlay {
        private final Setting<Boolean> lit = bool("lit_tnt", true), possible = bool("possible", true);
        private final Setting<Integer> cap = integer("limit", 3000, 100, 20000);
        private record Source(Vec3d center, float power) {}
        private Source current;
        private Blast.Result result;
        private int age;
        Explosions() { options.addAll(List.of(lit, possible, cap, opacity, xray, background)); }
        public String id() { return "explosion_preview"; }
        public void onDisable() { current = null; result = null; }

        Source source(MinecraftClient client) {
            var world = client.world;
            var hit = client.crosshairTarget;
            if (hit instanceof EntityHitResult e) {
                var target = e.getEntity();
                if (target instanceof EndCrystalEntity) return new Source(target.getPos(), 6);
                if (target instanceof CreeperEntity c) return new Source(c.getPos(), c.shouldRenderOverlay() ? 6 : 3);
                if (target instanceof TntMinecartEntity) return new Source(target.getPos(), 4);
                if (target instanceof TntEntity) return new Source(target.getPos(), 4);
            }
            if (hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK) {
                var pos = b.getBlockPos();
                var state = world.getBlockState(pos);
                if (state.isOf(Blocks.TNT)) return new Source(Vec3d.ofBottomCenter(pos), 4);
                if (state.isOf(Blocks.RESPAWN_ANCHOR) && state.get(RespawnAnchorBlock.CHARGES) > 0 && !RespawnAnchorBlock.isNether(world))
                    return new Source(Vec3d.ofCenter(pos), 5);
                if (state.getBlock() instanceof BedBlock && !world.getDimension().bedWorks()) return new Source(Vec3d.ofCenter(pos), 5);
            }
            if (lit.get()) {
                TntEntity next = null;
                for (var tnt : world.getEntitiesByClass(TntEntity.class, client.player.getBoundingBox().expand(24), x -> true))
                    if (next == null || tnt.getFuse() < next.getFuse()) next = tnt;
                if (next != null) return new Source(next.getPos(), 4);
            }
            return null;
        }

        public void tick() {
            var client = MinecraftClient.getInstance();
            if (client.world == null || client.player == null) return;
            var s = source(client);
            age++;
            if (s == null) { current = null; result = null; return; }
            if (current != null && s.center.squaredDistanceTo(current.center) < .01 && s.power == current.power && age < 40) return;
            current = s;
            age = 0;
            var world = client.world;
            var probe = new BlockPos.Mutable();
            result = Blast.compute(s.center.x, s.center.y, s.center.z, s.power, (x, y, z) -> {
                probe.set(x, y, z);
                var state = world.getBlockState(probe);
                var fluid = world.getFluidState(probe);
                if (state.isAir() && fluid.isEmpty()) return -1;
                return Math.max(state.getBlock().getBlastResistance(), fluid.getBlastResistance());
            }, cap.get());
        }

        void draw(WorldRenderContext ctx, Painter p) {
            if (current == null || result == null) return;
            double radius = current.power * 2;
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
            for (long k : result.certain()) p.outline(new Box(new BlockPos(Blast.x(k), Blast.y(k), Blast.z(k))).contract(.04), 0xFF4D4D);
            if (possible.get())
                for (long k : result.possible()) p.outline(new Box(new BlockPos(Blast.x(k), Blast.y(k), Blast.z(k))).contract(.08), 0xFFD24D);
            p.entityLabel(c.add(0, 1.2, 0), 0, result.certain().size() + " / " + (result.certain().size() + result.possible().size()), 0xFFFFFF);
        }
    }

    // ---- motion vectors ---------------------------------------------------------------------

    static final class Motion extends Visuals.Overlay implements HudRenderer {
        private final Setting<Integer> range = integer("radius", 64, 4, 64);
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
