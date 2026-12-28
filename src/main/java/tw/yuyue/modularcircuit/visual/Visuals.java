package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

public final class Visuals {
    public static void register(FeatureRegistrar registrar) {
        var scan = new Scan();
        // Signal strength, power state, comparator readings and component delay were removed (user decision): the
        // block data editor shows a block's received power and delay read only (Readings.received, Readings.delay).
        registrar.register(new Compass());
        registrar.register(new Qc(scan));
        registrar.register(new PistonPreview());
        registrar.register(new EntityIds());
    }

    /** 1.4 and 1.5 views, registered after the older entries so existing menu order stays put. */
    public static void registerEnvironment(FeatureRegistrar registrar) {
        Environment.register(registrar);
        ScreenFilters.register(registrar);
        ItemViews.register(registrar);
        Predictions.register(registrar);
        registrar.register(new UpdateRangeView());
        registrar.register(new BiomeView());
        var legend = new OverlayLegend();
        registrar.register(legend);
        registrar.register(legend.solo);
        registrar.register(new OverlayStyle());
        registrar.register(new PerfMonitor());
    }

    public static boolean sharedRange(Feature f) { return f instanceof Nearby; }

    static BlockPos target() {
        var hit = MinecraftClient.getInstance().crosshairTarget;
        return hit instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK ? b.getBlockPos() : null;
    }

    abstract static class Overlay implements ToggleFeature, WorldRenderer {
        final Setting<Boolean> xray = bool("xray", switch (id()) {
            case "qc", "signal_path", "tick_priority", "block_highlight",
                    "compass", "entity_ids", "marker", "structure_scan", "explosion_preview", "motion_vectors", "biome_view" -> true;
            default -> false;
        });
        final Setting<Integer> opacity = integer("opacity", switch (id()) {
            case "compass" -> 60;
            case "qc" -> 45;
            case "motion_vectors" -> 60;
            default -> 95;
        }, 10, 100),
                background = integer("background", id().equals("motion_vectors") ? 20 : 47, 0, 100);
        final List<Setting<?>> options = new ArrayList<>();
        final FrameStyle style = FrameStyle.forOverlay(id());
        private List<Setting<?>> all;
        public String category() { return "visual"; }
        public boolean requiresWorld() { return true; }
        /** The feature's own options, then its frame and color settings. */
        public List<Setting<?>> settings() {
            if (style == null) return options;
            if (all == null || all.size() != options.size() + style.settings().size()) {
                var list = new ArrayList<Setting<?>>(options);
                list.addAll(style.settings());
                all = List.copyOf(list);
            }
            return all;
        }
        public void renderWorld(WorldRenderContext ctx) {
            if (MinecraftClient.getInstance().options.hudHidden) return;
            try (var painter = new Painter(ctx, OverlayStyle.xray(xray.get()), OverlayStyle.opacity(opacity.get()), OverlayStyle.background(background.get()))) { painter.layer=id(); draw(ctx, painter); }
        }
        abstract void draw(WorldRenderContext ctx, Painter p);
    }

    private static final class Compass extends Overlay {
        final Setting<String> style = choice("style", "auto", "auto", "zh", "en", "axis", "mixed");
        final Setting<Boolean> colors = bool("colors", true);
        Compass() { options.addAll(List.of(style, colors, opacity, xray, background)); }
        public String id() { return "compass"; }
        void draw(WorldRenderContext ctx, Painter p) {
            var pos = target();
            if (pos == null) return;
            for (Direction d : Direction.Type.HORIZONTAL) {
                String en = d.asString().substring(0, 1).toUpperCase(Locale.ROOT);
                String axis = (d.getDirection() == Direction.AxisDirection.POSITIVE ? "+" : "-")
                        + d.getAxis().asString().toUpperCase(Locale.ROOT);
                String local = I18n.translate("mc.side." + d.asString());
                String text = switch (style.get()) {
                    case "en" -> en;
                    case "zh" -> "東南西北".substring("ESWN".indexOf(en), "ESWN".indexOf(en) + 1);
                    case "axis" -> axis;
                    case "mixed" -> local + " " + axis;
                    default -> local;
                };
                int color = switch (d) {
                    case NORTH -> 0x68caff;
                    case EAST -> 0xff8475;
                    case SOUTH -> 0xffdc67;
                    default -> 0x7fffb1;
                };
                p.face(pos, d, text, colors.get() ? color : 0xffffff);
            }
        }
    }

    // Discover locations in bounded passes. Read live block states again at draw time.
    // QC is the one layer that scans, and it reads only pistons, dispensers and droppers.
    private static final class Scan {
        final Set<Nearby> active = new LinkedHashSet<>();
        Set<BlockPos> current = Set.of(), building = new LinkedHashSet<>();
        Iterator<BlockPos> cursor;
        BlockPos origin;
        int range;
        record Candidate(BlockPos pos,BlockState state,double distance) {}
        final List<Candidate> visible=new ArrayList<>();
        void prepare(WorldRenderContext ctx,BlockPos center) {
            visible.clear();
            for (var pos:current) {
                if (!VisualDisplay.visible(pos) || !ctx.world().isChunkLoaded(pos)
                        || !ctx.frustum().isVisible(new Box(pos).expand(.6))) continue;
                var state=ctx.world().getBlockState(pos);
                if (!state.isAir()) visible.add(new Candidate(pos,state,pos.getSquaredDistance(center)));
            }
        }

        void clear() {
            visible.clear();
            current = Set.of();
            building.clear();
            cursor = null;
        }

        void tick(ClientWorld world, BlockPos center) {
            int radius = 0;
            for (var layer : active) if (!layer.targetOnly()) radius = Math.max(radius, layer.scanRadius());
            if (radius == 0) { clear(); return; }
            if (cursor == null || range != radius || !origin.isWithinDistance(center, radius)) {
                if (range != radius || origin == null || !origin.isWithinDistance(center, radius)) clear();
                range = radius;
                origin = center;
                cursor = BlockPos.iterateOutwards(center, radius, radius, radius).iterator();
            }
            for (int i = 0; i < 8192 && cursor.hasNext(); i++) {
                var pos = cursor.next();
                if (pos.getSquaredDistance(origin) > range * range || !world.isChunkLoaded(pos)) continue;
                var s = world.getBlockState(pos);
                if (s.getBlock() instanceof PistonBlock || s.getBlock() instanceof DispenserBlock)
                    building.add(pos.toImmutable());
            }
            if (!cursor.hasNext()) {
                current = building;
                building = new LinkedHashSet<>();
                cursor = null;
            }
        }
    }

    private static final Direction[] SIDES = Direction.values();

    // The order of rendering depends on when the toggles were enabled.
    // Reserve rows from active features, independently of render order.
    private static Scan liveScan;
    /** Label rows the scanned layers take above a block, so other labels start below them: QC's one row. */
    static int targetRows(BlockState state) {
        if (liveScan==null) return 0;
        int row=0, end=0;
        for (var layer:liveScan.active) {
            int lines=layer instanceof Qc && !(state.getBlock() instanceof PistonBlock || state.getBlock() instanceof DispenserBlock) ? 0 : 1;
            if (lines>0) end=Math.max(end,row+lines);
            row+=Math.max(1,lines);
        }
        return end;
    }
    static double top(ClientWorld world,BlockPos pos,BlockState state) {
        var shape = state.getOutlineShape(world,pos);
        return (shape.isEmpty() ? 1 : shape.getMax(Direction.Axis.Y)) + 0.12;
    }
    private abstract static class Nearby extends Overlay {
        final Scan scan;
        final Setting<Boolean> pointed = bool("pointed", true);
        final Setting<Integer> radius = integer("radius", 16, 1, 32);
        boolean targetOnly() { return VisualDisplay.targetOnly(pointed.get()); }
        int scanRadius() { return VisualDisplay.scanRange(radius.get()); }
        Nearby(Scan scan, int line) {
            this.scan = scan;
            this.line = line;
        }
        final int line;
        void configure(Setting<?>... extra) {
            options.addAll(List.of(extra));
            options.addAll(List.of(pointed, radius, opacity, xray, background));
        }
        public void onEnable() { scan.active.add(this); liveScan=scan; }
        public void onDisable() {
            scan.active.remove(this);
            if (scan.active.isEmpty()) { scan.clear(); liveScan=null; }
        }
        public void tick() {
            var client = MinecraftClient.getInstance();
            if (scan.active.iterator().next() == this && client.world != null && client.player != null)
                scan.tick(client.world, client.player.getBlockPos());
        }
        void draw(WorldRenderContext ctx, Painter p) {
            BlockPos focus = target();
            var world = ctx.world();
            var player = MinecraftClient.getInstance().player;
            if (player == null) return;
            int row = 0;
            for (var layer : scan.active) if (layer.line < line && !layer.targetOnly()) row++;
            if (focus != null) {
                int focusedRow = 0;
                for (var layer : scan.active) if (layer.line < line) focusedRow++;
                show(world, focus, world.getBlockState(focus), p, focusedRow, true);
            }
            for (var pin:VisualDisplay.pinned()) if (!pin.equals(focus) && world.isChunkLoaded(pin)) {
                int slot=0;
                for (var other:scan.active) if (other.line<line) slot++;
                show(world,pin,world.getBlockState(pin),p,slot,true);
            }
            if (targetOnly()) return;
            int budget = 384;
            var center = player.getBlockPos();
            // Render dispatch and scan.active both follow enable order.
            for (var first:scan.active) if (!first.targetOnly()) {
                if (first==this) scan.prepare(ctx,center);
                break;
            }
            for (var candidate:scan.visible) {
                var pos=candidate.pos;
                if (pos.equals(focus) || VisualDisplay.pinned().contains(pos)
                        || candidate.distance>scanRadius()*scanRadius()) continue;
                var state=candidate.state;
                if (!state.isAir() && show(world, pos, state, p, row, false) && --budget == 0) break;
            }
        }
        double height(ClientWorld w, BlockPos pos, BlockState state) {
            return top(w,pos,state);
        }
        abstract boolean show(ClientWorld w, BlockPos pos, BlockState s, Painter p, int row, boolean focused);
    }

    private static String number(int n) { return n < 0 ? "?" : Integer.toString(n); }

    private static final class Qc extends Nearby {
        static final int ACTIVE = 0xd782ff, POSSIBLE = 0x9363bd;
        final Setting<Boolean> potential = bool("potential", true), sources = bool("sources", true),
                devices = bool("devices", true), arrows = bool("arrows", true), numbers = bool("numbers", true);
        Qc(Scan scan) { super(scan, 0); configure(potential, sources, devices, arrows, numbers); }
        public String id() { return "qc"; }

        boolean show(ClientWorld w, BlockPos pos, BlockState s, Painter p, int row, boolean focused) {
            if (!(s.getBlock() instanceof PistonBlock || s.getBlock() instanceof DispenserBlock)) return false;
            var above = pos.up();
            int power = 0, mask = 0;
            // Inspect the five neighbors of the virtual receiver above the mechanism.
            for (Direction side : SIDES) {
                if (side == Direction.DOWN) continue;
                var source = above.offset(side);
                int value = Readings.emitted(w, source, side);
                power = Readings.max(power, value);
                if (value > 0) mask |= 1 << side.ordinal();
                if (!w.isChunkLoaded(source)) continue;
                if (value > 0 && sources.get()) p.box(source, ACTIVE);
                else if (focused && potential.get()) p.box(source, value < 0 ? 0xaaaaaa : POSSIBLE);
            }
            if (devices.get() && (mask != 0 || focused && potential.get()))
                p.box(pos, mask == 0 ? POSSIBLE : ACTIVE);
            if (mask != 0 && arrows.get()) {
                for (Direction side : SIDES) if ((mask & 1 << side.ordinal()) != 0) p.arrow(above, side, ACTIVE);
                p.arrow(pos, Direction.UP, ACTIVE);
            }
            if (numbers.get() && (power != 0 || focused))
                p.label(pos, height(w, pos, s), row, "QC " + number(power), ACTIVE);
            return power != 0 || focused;
        }
    }
}
