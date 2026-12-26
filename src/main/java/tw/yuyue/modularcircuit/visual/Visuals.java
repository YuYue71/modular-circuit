package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.block.entity.PistonBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.analysis.SignalAnalysis;
import static tw.yuyue.modularcircuit.api.Setting.*;

public final class Visuals {
    public static void register(FeatureRegistrar registrar) {
        var scan = new Scan();
        registrar.register(new Compass());
        registrar.register(new Timing(scan));
        registrar.register(new Signal(scan));
        registrar.register(new Power(scan));
        registrar.register(new Qc(scan));
        registrar.register(new ComparatorInfo(scan));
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
            case "signal", "qc", "comparator", "signal_path", "tick_priority", "block_highlight",
                    "compass", "entity_ids", "marker", "structure_scan", "explosion_preview", "motion_vectors" -> true;
            default -> false;
        });
        final Setting<Integer> opacity = integer("opacity", switch (id()) {
            case "compass" -> 60;
            case "signal", "delay", "comparator" -> 70;
            case "power", "qc" -> 45;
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
                if (s.isAir()) continue;
                if (s.emitsRedstonePower()) {
                    building.add(pos.toImmutable());
                    for (var side : SIDES) building.add(pos.offset(side).toImmutable());
                } else if (s.hasComparatorOutput() || Readings.inferred(s) || !Readings.delay(s, "gt").isEmpty()) {
                    building.add(pos.toImmutable());
                }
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
    static boolean hasOutput(ClientWorld world,BlockPos pos,int level) {
        if (liveScan==null || level<0) return false;
        var state=world.getBlockState(pos);
        for (var layer:liveScan.active) {
            if (!VisualDisplay.includes(pos,layer.id())) continue;
            if (layer instanceof ComparatorInfo info && info.output.get() && state.isOf(Blocks.COMPARATOR)) return true;
            if (layer instanceof Signal signal && signal.output.get() && (level!=0 || signal.zero.get())
                    && Readings.signal(world,pos,state)==level) return true;
        }
        return false;
    }

    static int targetRows(BlockState state) {
        if (liveScan==null) return 0;
        int row=0, end=0;
        for (int i=0;i<=4;i++) {
            for (var layer:liveScan.active) {
                if (layer.line!=i) continue;
                int lines=1;
                if (layer instanceof Timing t && t.stages.get() && state.getBlock() instanceof PistonBlock)
                    lines=2;
                if (layer instanceof ComparatorInfo info) {
                    lines=state.isOf(Blocks.COMPARATOR) ? ((info.rear.get() || info.sides.get()?1:0)
                            +(info.mode.get() || info.output.get()?1:0)+(info.formula.get()?1:0)) : 0;
                }
                if (layer instanceof Qc && !(state.getBlock() instanceof PistonBlock || state.getBlock() instanceof DispenserBlock))
                    lines=0;
                if (layer instanceof Power power && (!power.numbers.get() || state.getBlock() instanceof AbstractRedstoneGateBlock
                        || state.isOf(Blocks.REDSTONE_WIRE))) lines=0;
                if (lines>0) end=Math.max(end,row+lines);
                row+=Math.max(1,lines);
            }
        }
        return end;
    }
    static double top(ClientWorld world,BlockPos pos,BlockState state) {
        var shape = state.getOutlineShape(world,pos);
        return (shape.isEmpty() ? 1 : shape.getMax(Direction.Axis.Y)) + 0.12;
    }
    private abstract static class Nearby extends Overlay {
        final Scan scan;
        final Setting<Boolean> pointed = bool("pointed", !id().equals("power"));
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
            boolean extraStage = scan.active.stream().anyMatch(layer -> layer.line < line
                    && layer instanceof Timing t && t.stages.get());
            if (focus != null) {
                int focusedRow = 0;
                for (var layer : scan.active) if (layer.line < line) focusedRow++;
                var state = world.getBlockState(focus);
                if (extraStage && state.getBlock() instanceof PistonBlock) focusedRow++;
                show(world, focus, state, p, focusedRow, true);
            }
            for (var pin:VisualDisplay.pinned()) if (!pin.equals(focus) && world.isChunkLoaded(pin)) {
                int slot=0;
                for (var other:scan.active) if (other.line<line) slot++;
                var state=world.getBlockState(pin);
                if (extraStage && state.getBlock() instanceof PistonBlock) slot++;
                show(world,pin,state,p,slot,true);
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
                int offset = extraStage && state.getBlock() instanceof PistonBlock ? 1 : 0;
                if (!state.isAir() && show(world, pos, state, p, row + offset, false) && --budget == 0) break;
            }
        }
        double height(ClientWorld w, BlockPos pos, BlockState state) {
            return top(w,pos,state);
        }
        abstract boolean show(ClientWorld w, BlockPos pos, BlockState s, Painter p, int row, boolean focused);
    }

    private static final class Timing extends Nearby {
        final Setting<String> units = choice("units", "both", "both", "gt", "rt");
        final Setting<Boolean> zero = bool("zero", true);
        final Setting<Boolean> stages = bool("piston_stages", true);
        Timing(Scan scan) { super(scan, 1); configure(units, stages, zero); }
        public String id() { return "delay"; }
        boolean show(ClientWorld w, BlockPos pos, BlockState s, Painter p, int row, boolean focused) {
            if (!zero.get() && s.isOf(Blocks.REDSTONE_WIRE)) return false;
            String text = Readings.delay(s, units.get());
            if (text.isEmpty()) return false;
            boolean base = s.getBlock() instanceof PistonBlock;
            boolean moving = s.isOf(Blocks.MOVING_PISTON);
            if (moving && w.getBlockEntity(pos) instanceof PistonBlockEntity piston) {
                if (!piston.isSource() || piston.isExtending()) return false;
                text = Readings.pistonTime(false, units.get());
            } else if (base && s.get(PistonBlock.EXTENDED)) {
                var head = pos.offset(s.get(PistonBlock.FACING));
                if (w.getBlockEntity(head) instanceof PistonBlockEntity piston
                        && piston.isSource() && piston.isExtending())
                    text = Readings.pistonTime(true, units.get());
            }
            double y = moving ? 1.12 : height(w, pos, s);
            p.label(pos, y, row, text, 0x8cdeff, focused && (base || moving));
            if ((base || moving) && stages.get() && !VisualDisplay.smartTarget(pos))
                p.label(pos, y, row + 1, Readings.pistonStages(units.get()), 0xc0eeff, focused);
            return true;
        }
    }

    private static final class Signal extends Nearby {
        final Setting<String> format = choice("format", "decimal", "decimal", "hex", "binary");
        final Setting<Boolean> input = bool("input", false), output = bool("output", true),
            analog = bool("analog", false), zero = bool("zero", true), gradient = bool("gradient", false);
        final Setting<String> extended = color("extended", "#62F5DE");
        Signal(Scan scan) { super(scan, 0); configure(format, output, input, analog, zero, gradient, extended); }
        public String id() { return "signal"; }
        String value(int n, String prefix) {
            if (n == -2 || n == 0 && !zero.get()) return "";
            if (n < 0) return prefix + "?";
            return prefix + switch (format.get()) {
                case "hex" -> "0x" + Integer.toHexString(n).toUpperCase(Locale.ROOT);
                case "binary" -> n > 15 ? Integer.toBinaryString(n) : Integer.toBinaryString(n | 16).substring(1);
                default -> Integer.toString(n);
            };
        }
        boolean show(ClientWorld w, BlockPos pos, BlockState s, Painter p, int row, boolean focused) {
            var reading = s.isOf(Blocks.COMPARATOR) ? SignalAnalysis.comparator(w, pos) : null;
            boolean shared = reading!=null && VisualDisplay.includes(pos,"comparator") && scan.active.stream().anyMatch(layer ->
                    layer instanceof ComparatorInfo info && info.output.get() && (focused ||
                    !info.targetOnly() && pos.isWithinDistance(MinecraftClient.getInstance().player.getBlockPos(),info.scanRadius()+.01))
                    && VisualDisplay.detail(pos));
            int n = shared ? -2 : reading != null ? reading.output() : Readings.signal(w, pos, s);
            int a = analog.get() ? Readings.analog(w, pos, s) : -2;
            if (n == -2 && a == -2 && !(shared && input.get())) return false;
            boolean consumer = Readings.inferred(s);
            int in = input.get() && !consumer ? (reading == null ? Readings.input(w, pos) : reading.rear()) : -2;
            if (shared && scan.active.stream().anyMatch(layer -> layer instanceof ComparatorInfo info && info.rear.get())) in=-2;
            String prefix = consumer ? (n < 0 ? "I " : "~I ") : input.get() ? "O " : "";
            if (reading != null && reading.estimated() && n >= 0) prefix += "~";
            String source = a >= 0 && SignalAnalysis.estimatedLectern(w, pos) ? "C ~" : "C ";
            String text = (value(in, "I ") + " " + (output.get() || consumer && input.get()
                    ? value(n, prefix) : "") + " " + value(a, source)).trim();
            if (text.isEmpty()) return false;
            int level = output.get() && n != -2 ? n : in != -2 ? in : a;
            boolean high = in > 15 || a > 15 || n > 15 && (output.get() || consumer && input.get());
            int color = high ? Integer.parseInt(extended.get().substring(1,7),16) : !gradient.get() ? 0xffffff : level < 0 ? 0xd0baff : level == 0 ? 0xaaaaaa
                    : 0xff5040 + ((15 - level) * 10 << 8);
            p.label(pos, height(w, pos, s), row, text, color);
            return true;
        }
    }

    private static final class Power extends Nearby {
        static final int STRONG = 0xff4d48, WEAK = 0xffd945, DEVICE = 0x62ff95;
        final Setting<Boolean> arrows = bool("arrows", true), numbers = bool("numbers", true),
            strong = bool("strong", true), weak = bool("weak", true),
            devices = bool("devices", true);
        Power(Scan scan) { super(scan, 2); configure(arrows, numbers, strong, weak, devices); }
        public String id() { return "power"; }

        boolean show(ClientWorld w, BlockPos pos, BlockState s, Painter p, int row, boolean focused) {
            boolean piston = s.getBlock() instanceof PistonBlock;
            boolean device = Readings.inferred(s);
            if (!device && !s.isSolidBlock(w, pos)) return false;
            int direct = 0, sources = 0;
            boolean hard = false;
            for (Direction side : SIDES) {
                var source = pos.offset(side);
                if (!piston || side != s.get(PistonBlock.FACING)) {
                    // A conducting block can drive a mechanism, but cannot energize another solid block.
                    var neighbor = w.getBlockState(source);
                    int level = device ? Readings.emitted(w, source, side)
                            : Readings.weak(w, source, side);
                    direct = Readings.max(direct, level);
                    if (level > 0) {
                        sources |= 1 << side.ordinal();
                        if (!neighbor.isOf(Blocks.REDSTONE_WIRE) && Readings.strong(w, source, side) > 0)
                            hard = true;
                    }
                }
            }
            int color = device ? DEVICE : hard ? STRONG : WEAK;
            boolean visible = direct != 0 && (device ? devices.get() : hard ? strong.get() : weak.get());
            if (visible) {
                p.box(pos, direct < 0 && sources == 0 ? 0xaaaaaa : color);
                if (arrows.get()) arrows(p, pos, sources, color);
            }
            if (numbers.get() && visible)
                p.label(pos, height(w, pos, s), row, "P " + number(direct), color);
            return visible;
        }

        static void arrows(Painter p, BlockPos pos, int mask, int color) {
            for (Direction side : SIDES) if ((mask & 1 << side.ordinal()) != 0) p.arrow(pos, side, color);
        }
    }

    private static String number(int n) { return n < 0 ? "?" : Integer.toString(n); }

    private static final class Qc extends Nearby {
        static final int ACTIVE = 0xd782ff, POSSIBLE = 0x9363bd;
        final Setting<Boolean> potential = bool("potential", true), sources = bool("sources", true),
                devices = bool("devices", true), arrows = bool("arrows", true), numbers = bool("numbers", true);
        Qc(Scan scan) { super(scan, 3); configure(potential, sources, devices, arrows, numbers); }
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
                Power.arrows(p, above, mask, ACTIVE);
                p.arrow(pos, Direction.UP, ACTIVE);
            }
            if (numbers.get() && (power != 0 || focused))
                p.label(pos, height(w, pos, s), row, "QC " + number(power), ACTIVE);
            return power != 0 || focused;
        }
    }

    private static final class ComparatorInfo extends Nearby {
        final Setting<Boolean> rear = bool("rear", true), sides = bool("sides", true),
                output = bool("output", true), mode = bool("mode", true), formula = bool("formula", false),
                estimates = bool("estimates", false);
        ComparatorInfo(Scan scan) { super(scan, 4); configure(rear, sides, output, mode, formula, estimates); }
        public String id() { return "comparator"; }

        boolean show(ClientWorld w, BlockPos pos, BlockState s, Painter p, int row, boolean focused) {
            if (!s.isOf(Blocks.COMPARATOR)) return false;
            var data = SignalAnalysis.comparator(w, pos);
            var inputs = new StringJoiner(" ");
            if (rear.get()) inputs.add("A:" + number(data.rear()));
            if (sides.get()) inputs.add("L:" + number(data.left())).add("R:" + number(data.right()));
            double y = height(w, pos, s);
            if (inputs.length() > 0) p.label(pos, y, row++, inputs.toString(), 0x88eaff);
            var result = new StringJoiner(" ");
            if (mode.get()) result.add(I18n.translate(data.subtract() ? "mc.cmp.subtract" : "mc.cmp.compare"));
            if (output.get()) {
                String prefix = estimates.get() && data.estimated() && data.output() >= 0 ? "~" : "";
                result.add("O:" + prefix + number(data.output()));
            }
            if (result.length() > 0) p.label(pos, y, row++, result.toString(), 0xffdf78);
            if (formula.get() && !VisualDisplay.smartTarget(pos)) p.label(pos, y, row, data.subtract()
                    ? "max(A-max(L,R),0)" : "A>=max(L,R)?A:0", 0xaaffaa);
            return true;
        }
    }
}
