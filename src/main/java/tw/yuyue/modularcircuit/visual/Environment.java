package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EntityType;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.VibrationParticleEffect;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.BlockStateRaycastContext;
import net.minecraft.world.LightType;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

/** 1.4.0 light, vibration and fluid analysis, plus the 1.4.1 tunnel and hole scan. */
public final class Environment {
    private Environment() {}

    static void register(FeatureRegistrar r) {
        r.register(new Light());
        r.register(new Sculk());
        r.register(new Fluids());
        r.register(new Structures());
    }

    /** Budgeted cube walk around the player. The last finished pass stays visible while the next one runs. */
    abstract static class Area<T> extends Visuals.Overlay {
        List<T> shown = List.of();
        private ArrayList<T> building = new ArrayList<>();
        private BlockPos center;
        private int index = -1, radius, height, age;
        /** WorldChanges clock when the current or last pass started. */
        private long passStamp;
        final BlockPos.Mutable cursor = new BlockPos.Mutable();

        abstract int radius();
        int vertical() { return radius(); }
        int budget() { return 6000; }
        int refresh() { return 20; }
        int cap() { return 4096; }
        abstract void visit(ClientWorld world, BlockPos.Mutable pos, List<T> out);

        public void onDisable() { shown = List.of(); building = new ArrayList<>(); center = null; index = -1; }

        public void tick() {
            var client = MinecraftClient.getInstance();
            if (client.world == null || client.player == null) return;
            var player = client.player.getBlockPos();
            age++;
            if (index < 0) {
                // 2.0: re-scan when the player moved, the settings changed or a block inside the box changed,
                // at most once per refresh() ticks; a slow fallback covers anything the change log missed.
                boolean moved = center == null || center.getManhattanDistance(player) > Math.max(2, radius / 2)
                        || radius != radius() || height != vertical();
                boolean changed = !moved && age >= refresh() && WorldChanges.touched(passStamp, center, radius + 1, height + 1);
                if (moved || changed || age >= refresh() * 15) {
                    passStamp = WorldChanges.now();
                    center = player.toImmutable();
                    radius = radius();
                    height = vertical();
                    index = 0;
                    age = 0;
                    building = new ArrayList<>();
                }
                else return;
            }
            int side = radius * 2 + 1, total = side * side * (height * 2 + 1);
            var chunks = client.world.getChunkManager();
            for (int n = 0; n < budget() && index < total; n++, index++) {
                int dx = index % side - radius, dz = index / side % side - radius, dy = index / side / side - height;
                cursor.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                if (client.world.isOutOfHeightLimit(cursor) || !chunks.isChunkLoaded(cursor.getX() >> 4, cursor.getZ() >> 4)) continue;
                if (building.size() < cap()) visit(client.world, cursor, building);
            }
            if (index >= total) { shown = building; index = -1; }
        }
    }

    // ---- light ---------------------------------------------------------------------------------

    record Spot(BlockPos pos, int block, int sky) {}

    /** Light level texts 0 to 15, so drawing a level number builds no string each frame (2.2). */
    private static final String[] LEVELS = new String[16];
    static { for (int i = 0; i < 16; i++) LEVELS[i] = Integer.toString(i); }

    static final class Light extends Area<Spot> {
        private final Setting<Integer> range = integer("radius", 16, 4, 32);
        private final Setting<Boolean> numbers = bool("numbers", true), safe = bool("show_safe", true);
        Light() { options.addAll(List.of(range, numbers, safe, opacity, xray, background)); }
        public String id() { return "light_overlay"; }
        int radius() { return range.get(); }
        void visit(ClientWorld w, BlockPos.Mutable p, List<Spot> out) {
            var state = w.getBlockState(p);
            if (!state.getCollisionShape(w, p).isEmpty() || !w.getFluidState(p).isEmpty()) return;
            var below = p.down();
            var floor = w.getBlockState(below);
            if (!floor.isSideSolidFullSquare(w, below, Direction.UP) || !floor.allowsSpawning(w, below, EntityType.ZOMBIE)) return;
            int block = w.getLightLevel(LightType.BLOCK, p), sky = w.getLightLevel(LightType.SKY, p);
            if (block == 0 || safe.get() || numbers.get()) out.add(new Spot(p.toImmutable(), block, sky));
        }
        void draw(WorldRenderContext ctx, Painter p) {
            for (var s : shown) {
                int rgb = s.block > 0 ? 0x5BD46B : s.sky == 0 ? 0xFF4D4D : 0xFFD24D;
                double y = s.pos.getY() + .02, x = s.pos.getX() + .5, z = s.pos.getZ() + .5;
                if (s.block == 0 || safe.get()) {
                    // A small square in the middle of the floor, with the level inside it (numbers only, 2.2).
                    double h = 7 / 32.0; // 7/16 of a block wide
                    double x0 = x - h, x1 = x + h, z0 = z - h, z1 = z + h;
                    p.line(x0, y, z0, x1, y, z0, rgb, 1.5, false); p.line(x1, y, z0, x1, y, z1, rgb, 1.5, false);
                    p.line(x1, y, z1, x0, y, z1, rgb, 1.5, false); p.line(x0, y, z1, x0, y, z0, rgb, 1.5, false);
                }
                if (numbers.get()) p.flat(new Vec3d(x, y + .005, z), LEVELS[s.block], rgb, .3f);
            }
        }
    }

    // ---- vibrations ----------------------------------------------------------------------------

    record Path(Vec3d from, Vec3d to, long until) {}
    record Sensor(BlockPos pos, int range) {}
    private static final ArrayDeque<Path> PATHS = new ArrayDeque<>();
    static Sculk sculk;

    /** Called for every client particle. Vibration particles carry both ends of the signal. */
    public static void particle(ParticleEffect effect, double x, double y, double z) {
        if (sculk == null || !(effect instanceof VibrationParticleEffect v)) return;
        var world = MinecraftClient.getInstance().world;
        if (world == null) return;
        v.getVibration().getPos(world).ifPresent(to -> {
            if (PATHS.size() >= 128) PATHS.removeFirst();
            PATHS.addLast(new Path(new Vec3d(x, y, z), to, world.getTime() + Math.max(20, v.getArrivalInTicks() + 40)));
        });
    }

    static final class Sculk extends Area<Sensor> {
        private final Setting<Integer> range = integer("radius", 24, 8, 32);
        private final Setting<Boolean> paths = bool("paths", true), occlusion = bool("occlusion", true);
        Sculk() { options.addAll(List.of(range, paths, occlusion, opacity, xray, background)); }
        public String id() { return "sculk_view"; }
        int radius() { return range.get(); }
        int budget() { return 12000; }
        int refresh() { return 40; }
        public void onEnable() { sculk = this; }
        public void onDisable() { super.onDisable(); if (sculk == this) sculk = null; PATHS.clear(); }
        void visit(ClientWorld w, BlockPos.Mutable p, List<Sensor> out) {
            var block = w.getBlockState(p).getBlock();
            if (block instanceof CalibratedSculkSensorBlock) out.add(new Sensor(p.toImmutable(), 16));
            else if (block instanceof SculkSensorBlock) out.add(new Sensor(p.toImmutable(), 8));
        }
        static boolean occluded(ClientWorld w, Vec3d from, Vec3d to) {
            var hit = w.raycast(new BlockStateRaycastContext(from, to, s -> s.isIn(BlockTags.OCCLUDES_VIBRATION_SIGNALS)));
            return hit.getType() != HitResult.Type.MISS;
        }
        void draw(WorldRenderContext ctx, Painter p) {
            var client = MinecraftClient.getInstance();
            if (client.world == null || client.player == null) return;
            var eye = client.player.getPos().add(0, .1, 0);
            for (var s : shown) {
                var c = Vec3d.ofCenter(s.pos);
                boolean inside = c.squaredDistanceTo(eye) <= s.range * s.range;
                boolean blocked = inside && occlusion.get() && occluded(client.world, eye, c);
                int rgb = !inside ? 0x7A8A99 : blocked ? 0xB07CFF : 0x5BD46B;
                var prev = c.add(s.range, 0, 0);
                int steps = 48;
                for (int i = 1; i <= steps; i++) {
                    double a = i * 2 * Math.PI / steps;
                    var next = c.add(Math.cos(a) * s.range, 0, Math.sin(a) * s.range);
                    p.line(prev, next, rgb);
                    prev = next;
                }
                p.tag(Vec3d.ofCenter(s.pos).add(0, .75, 0), s.range + (blocked ? " #" : ""), rgb);
            }
            if (!paths.get()) return;
            long now = client.world.getTime();
            PATHS.removeIf(x -> x.until < now);
            for (var path : PATHS) {
                p.line(path.from, path.to, 0x45E0FF);
                p.outline(Box.of(path.from, .25, .25, .25), 0x45E0FF);
            }
        }
    }

    // ---- fluids --------------------------------------------------------------------------------

    record Flow(BlockPos pos, Vec3d velocity, int level, int bubble, double top) {}

    static final class Fluids extends Area<Flow> {
        private final Setting<Integer> range = integer("radius", 8, 2, 16);
        private final Setting<Boolean> arrows = bool("arrows", true), levels = bool("levels", true),
                bubbles = bool("bubbles", true);
        Fluids() { options.addAll(List.of(range, arrows, levels, bubbles, opacity, xray, background)); }
        public String id() { return "fluid_view"; }
        int radius() { return range.get(); }
        int refresh() { return 10; }
        void visit(ClientWorld w, BlockPos.Mutable p, List<Flow> out) {
            var state = w.getBlockState(p);
            if (state.isOf(Blocks.BUBBLE_COLUMN)) {
                out.add(new Flow(p.toImmutable(), Vec3d.ZERO, 0, state.get(BubbleColumnBlock.DRAG) ? -1 : 1, p.getY() + 1));
                return;
            }
            var fluid = w.getFluidState(p);
            if (fluid.isEmpty()) return;
            var v = fluid.getVelocity(w, p);
            if (v.lengthSquared() < 1e-6 && !levels.get()) return;
            // Arrows sit just above the surface so the liquid cannot hide them.
            out.add(new Flow(p.toImmutable(), v, fluid.isStill() ? 8 : fluid.getLevel(), 0, p.getY() + fluid.getHeight(w, p) + .03));
        }
        void draw(WorldRenderContext ctx, Painter p) {
            for (var f : shown) {
                var c = Vec3d.ofCenter(f.pos);
                if (f.bubble != 0) {
                    if (!bubbles.get()) continue;
                    int rgb = f.bubble > 0 ? 0x45E0FF : 0xFF6B6B;
                    p.line(c.add(0, -.35 * f.bubble, 0), c.add(0, .35 * f.bubble, 0), rgb, 3);
                    p.line(c.add(0, .35 * f.bubble, 0), c.add(.15, .15 * f.bubble, 0), rgb, 3);
                    p.line(c.add(0, .35 * f.bubble, 0), c.add(-.15, .15 * f.bubble, 0), rgb, 3);
                    continue;
                }
                var surface = new Vec3d(c.x, f.top, c.z);
                var flow = new Vec3d(f.velocity.x, 0, f.velocity.z);
                if (arrows.get() && flow.lengthSquared() > 1e-6) {
                    p.flatArrow(surface, flow, 0x6FB6FF);
                } else if (arrows.get() && f.velocity.y < -1e-6) {
                    // Falling liquid: a downward arrow ending on the surface.
                    p.line(surface.add(0, .45, 0), surface, 0x6FB6FF, 3);
                    p.line(surface, surface.add(.15, .18, 0), 0x6FB6FF, 3);
                    p.line(surface, surface.add(-.15, .18, 0), 0x6FB6FF, 3);
                }
                if (levels.get()) p.flat(surface.add(.3, .005, .3), Integer.toString(f.level), 0xC8E4FF, .25f);
            }
        }
    }

    // ---- tunnels and holes ---------------------------------------------------------------------

    record Cell(BlockPos pos, int kind, int rgb) {}

    static final class Structures extends Area<Cell> {
        private final Setting<Integer> range = integer("radius", 48, 4, 128), height = integer("height", 16, 2, 64),
                length = integer("min_length", 32, 2, 256);
        private final Setting<Boolean> tunnels = bool("tunnels", true), holes = bool("holes", true);
        private List<Cell> merged = List.of();
        Structures() { options.addAll(List.of(range, height, length, tunnels, holes, opacity, xray, background)); }
        public String id() { return "structure_scan"; }
        int radius() { return range.get(); }
        int vertical() { return height.get(); }
        int budget() { return 24000; }
        int cap() { return 16384; }
        int refresh() { return 40; }
        static boolean solid(ClientWorld w, BlockPos p) { return w.getBlockState(p).isSolidBlock(w, p); }
        static boolean open(ClientWorld w, BlockPos p) { return w.getBlockState(p).getCollisionShape(w, p).isEmpty(); }
        void visit(ClientWorld w, BlockPos.Mutable p, List<Cell> out) {
            if (!open(w, p) || !open(w, p.up()) || !solid(w, p.down())) return;
            if (holes.get()) {
                int bedrock = 0, resistant = 0, other = 0;
                for (var d : Direction.Type.HORIZONTAL) {
                    var n = p.offset(d);
                    var s = w.getBlockState(n);
                    if (s.isOf(Blocks.BEDROCK)) bedrock++;
                    else if (s.getBlock().getBlastResistance() >= 1200) resistant++;
                    else if (solid(w, n)) other++;
                }
                if (bedrock + resistant + other == 4) {
                    int rgb = bedrock == 4 ? 0x5BD46B : other == 0 ? 0xFFD24D : 0xFF6B6B;
                    out.add(new Cell(p.toImmutable(), 0, rgb));
                    return;
                }
            }
            if (!tunnels.get() || !solid(w, p.up(2))) return;
            boolean x = solid(w, p.north()) && solid(w, p.south()) && solid(w, p.up().north()) && solid(w, p.up().south());
            boolean z = solid(w, p.east()) && solid(w, p.west()) && solid(w, p.up().east()) && solid(w, p.up().west());
            if (x != z) out.add(new Cell(p.toImmutable(), x ? 1 : 2, 0x45E0FF));
        }
        public void tick() {
            var before = shown;
            super.tick();
            if (shown != before) merged = runs(shown, length.get());
        }
        /** Keep tunnel cells only when a straight run reaches the minimum length. */
        static List<Cell> runs(List<Cell> cells, int min) {
            var tunnel = new HashMap<BlockPos, Cell>();
            var out = new ArrayList<Cell>();
            for (var c : cells) if (c.kind == 0) out.add(c); else tunnel.put(c.pos, c);
            for (var c : tunnel.values()) {
                var axis = c.kind == 1 ? Direction.EAST : Direction.SOUTH;
                if (tunnel.containsKey(c.pos.offset(axis.getOpposite()))) continue;
                int n = 0;
                var cur = c.pos;
                while (tunnel.containsKey(cur) && tunnel.get(cur).kind == c.kind) { n++; cur = cur.offset(axis); }
                if (n < min) continue;
                cur = c.pos;
                for (int i = 0; i < n; i++, cur = cur.offset(axis)) out.add(tunnel.get(cur));
            }
            return out;
        }
        void draw(WorldRenderContext ctx, Painter p) {
            for (var c : merged)
                p.outline(new Box(c.pos).stretch(0, c.kind == 0 ? 0 : 1, 0).contract(c.kind == 0 ? .1 : .02), c.rgb);
        }
    }
}
