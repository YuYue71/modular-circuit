package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.WireConnection;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import tw.yuyue.modularcircuit.analysis.UpdateRanges;
import tw.yuyue.modularcircuit.analysis.UpdateRanges.Pattern;
import tw.yuyue.modularcircuit.analysis.UpdateRanges.Side;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * "Update ranges" overlay: for the redstone component under the crosshair (or every component within a radius) it
 * draws which block positions receive a block update (NC), a shape update (PP) and which positions the component
 * reads (IN, quasi-connectivity included), plus the enclosing "update box". The per-component rules live in
 * analysis.UpdateRanges with their vanilla 1.20.4 sources; this class maps blocks to those rules, caches the result
 * and draws it. Experimental update_1_21 blocks present in 1.20.4: the crafter (receiver, flags 2 only); the
 * trial spawner does not touch redstone updates; there is no copper bulb in this version.
 * The counts label is one of the visual_mode overlay fields ("update_range"): it uses the shared label rows, the
 * overlay controls' on/off switch, row assignment and order.
 * Depends on: analysis.UpdateRanges, PistonPreview.Plan (moved blocks), Painter, VisualDisplay, Visuals (label
 * rows), FrameStyle, OverlayStyle. Render thread only.
 */
final class UpdateRangeView implements ToggleFeature, WorldRenderer {
    private static final int NC_COLOR = 0xff9a3c, PP_COLOR = 0x52caff, IN_COLOR = 0xcd8aff, BOX_COLOR = 0xffd64a;
    /** Half edge of the cube drawn per kind, so a cell holding several kinds shows nested cubes. */
    private static final double NC_HALF = .36, PP_HALF = .26, IN_HALF = .16;
    /** Drawing budget: every cell costs up to three outlines, so a crowded area keeps only the nearest cells. */
    private static final int CELL_CAP = 600;
    private static final long REFRESH_MS = 500;

    private final Setting<String> mode = choice("mode", "target", "target", "nearby");
    private final Setting<Integer> radius = integer("radius", 8, 2, 16), limit = integer("max_components", 24, 1, 64);
    private final Setting<Boolean> nc = bool("nc", true), pp = bool("pp", true), detect = bool("detect", true),
            cubes = bool("cubes", true), box = bool("box", true), summary = bool("summary", true),
            xray = bool("xray", true);
    private final Setting<Integer> opacity = integer("opacity", 85, 10, 100), background = integer("background", 47, 0, 100);
    private final FrameStyle style = FrameStyle.create("update_range");
    private final List<Setting<?>> settings;

    UpdateRangeView() {
        var list = new ArrayList<Setting<?>>(List.of(mode, radius, limit, nc, pp, detect, cubes, box, summary,
                opacity, xray, background));
        list.addAll(style.settings());
        settings = List.copyOf(list);
    }

    public String id() { return "update_range"; }
    public String category() { return "visual"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return settings; }

    private static String tr(String key, Object... args) {
        return I18n.translate("mc.feature.update_range." + key, args);
    }

    /** One component and its rule result (offsets from the component). */
    private record Entry(BlockPos origin, Pattern pattern) {}

    // Cache: recomputed when the key, the neighborhood signature or the refresh timer changes.
    private List<Entry> cached = List.of();
    private BlockPos cachedKey;
    private long cachedSig, cachedAt;
    private String cachedMode = "";
    private int cachedRadius;

    public void renderWorld(WorldRenderContext ctx) {
        var client = MinecraftClient.getInstance();
        if (client.options.hudHidden || client.player == null) return;
        var world = ctx.world();
        boolean target = mode.get().equals("target");
        BlockPos focus = target ? VisualDisplay.trackedTarget() : null;
        if (target && focus == null) return;
        refresh(client, world, target, focus);
        if (cached.isEmpty()) return;
        try (var p = new Painter(ctx, OverlayStyle.xray(xray.get()), OverlayStyle.opacity(opacity.get()),
                OverlayStyle.background(background.get()))) {
            p.layer = "update_range";
            draw(p, world, target ? focus : null);
        }
    }

    private void refresh(MinecraftClient client, ClientWorld world, boolean target, BlockPos focus) {
        long now = System.currentTimeMillis();
        boolean stale = now - cachedAt >= REFRESH_MS;
        if (target) {
            BlockPos key = resolve(world, focus);
            long sig = signature(world, key);
            if (!stale && key.equals(cachedKey) && sig == cachedSig && cachedMode.equals("target")) return;
            cachedKey = key.toImmutable();
            cachedSig = sig;
            cachedMode = "target";
            cached = build(world, key);
            cachedAt = now;
        } else {
            if (!stale && cachedMode.equals("nearby") && cachedRadius == radius.get()) return;
            cachedMode = "nearby";
            cachedRadius = radius.get();
            cachedKey = null;
            cached = scan(world, client.player.getBlockPos(), cachedRadius, limit.get());
            cachedAt = now;
        }
    }

    /** A piston head stands for its base. */
    private static BlockPos resolve(ClientWorld world, BlockPos pos) {
        var state = world.getBlockState(pos);
        if (state.isOf(Blocks.PISTON_HEAD)) return pos.offset(state.get(PistonHeadBlock.FACING).getOpposite());
        return pos;
    }

    /** Hash of the states within two blocks: enough to notice the changes the near rules depend on. */
    private static long signature(ClientWorld world, BlockPos pos) {
        long h = 1125899906842597L;
        var m = new BlockPos.Mutable();
        for (int x = -2; x <= 2; x++) for (int y = -2; y <= 2; y++) for (int z = -2; z <= 2; z++)
            h = 31 * h + System.identityHashCode(world.getBlockState(m.set(pos, x, y, z)));
        return h;
    }

    private List<Entry> build(ClientWorld world, BlockPos pos) {
        var state = world.getBlockState(pos);
        var pattern = pattern(world, pos, state);
        return pattern == null ? List.of() : List.of(new Entry(pos, pattern));
    }

    /** Components within the radius, nearest first, at most max of them. */
    private List<Entry> scan(ClientWorld world, BlockPos center, int r, int max) {
        var found = new ArrayList<BlockPos>();
        var m = new BlockPos.Mutable();
        for (int x = -r; x <= r; x++) for (int y = -r; y <= r; y++) for (int z = -r; z <= r; z++) {
            m.set(center, x, y, z);
            if (relevant(world.getBlockState(m))) found.add(m.toImmutable());
        }
        found.sort(Comparator.comparingDouble(b -> b.getSquaredDistance(center)));
        var out = new ArrayList<Entry>();
        for (var pos : found) {
            if (out.size() >= max) break;
            var pattern = pattern(world, pos, world.getBlockState(pos));
            if (pattern != null) out.add(new Entry(pos, pattern));
        }
        return out;
    }

    private void draw(Painter p, ClientWorld world, BlockPos focus) {
        boolean showNc = nc.get(), showPp = pp.get(), showIn = detect.get();
        int mask = (showNc ? UpdateRanges.NC : 0) | (showPp ? UpdateRanges.PP : 0) | (showIn ? UpdateRanges.IN : 0);
        if (mask == 0) return;
        var cells = new LinkedHashMap<BlockPos, Integer>();
        int ncCount = 0, ppCount = 0, inCount = 0;
        for (var e : cached) {
            if (cells.size() >= CELL_CAP) break;
            ncCount += e.pattern.count(UpdateRanges.NC);
            ppCount += e.pattern.count(UpdateRanges.PP);
            inCount += e.pattern.count(UpdateRanges.IN);
            for (var c : e.pattern.cells().entrySet()) {
                int kinds = c.getValue() & mask;
                if (kinds == 0) continue;
                long k = c.getKey();
                var pos = e.origin.add(UpdateRanges.x(k), UpdateRanges.y(k), UpdateRanges.z(k));
                cells.merge(pos, kinds, (a, b) -> a | b);
            }
        }
        if (cubes.get()) {
            for (var c : cells.entrySet()) {
                var pos = c.getKey();
                int kinds = c.getValue();
                if ((kinds & UpdateRanges.NC) != 0) p.outline(cube(pos, NC_HALF), NC_COLOR);
                if ((kinds & UpdateRanges.PP) != 0) p.outline(cube(pos, PP_HALF), PP_COLOR);
                if ((kinds & UpdateRanges.IN) != 0) p.outline(cube(pos, IN_HALF), IN_COLOR);
            }
        }
        for (var e : cached) {
            // The origin itself, so the component stays readable inside its own range.
            p.outline(new Box(e.origin).expand(.012), 0xffffff);
            if (!box.get()) continue;
            int[] send = e.pattern.bounds(mask & (UpdateRanges.NC | UpdateRanges.PP));
            if (send != null) p.outline(enclosing(e.origin, send), BOX_COLOR);
            int[] read = showIn ? e.pattern.bounds(UpdateRanges.IN) : null;
            if (read != null) p.outline(enclosing(e.origin, read), IN_COLOR);
        }
        if (focus != null && summary.get()) {
            // The counts join the shared per-block labels (visual_mode field "update_range"): they sit on the aimed
            // block itself, above the rows the other overlays reserved there, and follow its summary and layout settings.
            var state = world.getBlockState(focus);
            p.label(focus, Visuals.top(world, focus, state), Visuals.targetRows(state),
                    tr("counts", ncCount, ppCount, inCount), BOX_COLOR, true);
        }
    }

    private static Box cube(BlockPos pos, double half) {
        return new Box(pos.getX() + .5 - half, pos.getY() + .5 - half, pos.getZ() + .5 - half,
                pos.getX() + .5 + half, pos.getY() + .5 + half, pos.getZ() + .5 + half);
    }

    /** The update box: whole blocks of the offset bounds, edges a hair outside so they show on solid surfaces. */
    private static Box enclosing(BlockPos o, int[] b) {
        return new Box(o.getX() + b[0], o.getY() + b[1], o.getZ() + b[2],
                o.getX() + b[3] + 1, o.getY() + b[4] + 1, o.getZ() + b[5] + 1).expand(.02);
    }

    // ---- block to rule mapping ------------------------------------------------------------------

    private static Side side(Direction d) { return Side.values()[d.ordinal()]; }

    private static boolean relevant(BlockState s) {
        Block b = s.getBlock();
        return b instanceof RedstoneWireBlock || b instanceof RedstoneTorchBlock || b instanceof AbstractRedstoneGateBlock
                || b instanceof ObserverBlock || b instanceof LeverBlock || b instanceof ButtonBlock
                || b instanceof AbstractPressurePlateBlock || b instanceof TripwireHookBlock || b instanceof TripwireBlock
                || b instanceof DaylightDetectorBlock || b instanceof TargetBlock || s.isOf(Blocks.REDSTONE_BLOCK)
                || b instanceof NoteBlock || b instanceof BellBlock || b instanceof TntBlock || b instanceof CrafterBlock
                || b instanceof RedstoneLampBlock || b instanceof HopperBlock || b instanceof TrapdoorBlock
                || b instanceof FenceGateBlock || b instanceof BigDripleafBlock || b instanceof DoorBlock
                || b instanceof DispenserBlock || b instanceof LecternBlock || b instanceof TrappedChestBlock
                || b instanceof SculkSensorBlock || b instanceof LightningRodBlock || b instanceof JukeboxBlock
                || b instanceof CommandBlock || b instanceof AbstractRailBlock || b instanceof PistonBlock;
    }

    /** The rule result for one block, with comparator updates added where vanilla sends them; null if none applies. */
    static Pattern pattern(ClientWorld world, BlockPos pos, BlockState s) {
        Pattern p = raw(world, pos, s);
        if (p == null) return null;
        if (p.comparators() || p.notifies() && s.hasComparatorOutput())
            UpdateRanges.comparatorUpdates(p, probe(world, pos));
        return p;
    }

    private static Pattern raw(ClientWorld world, BlockPos pos, BlockState s) {
        Block b = s.getBlock();
        var probe = probe(world, pos);
        if (b instanceof RedstoneWireBlock) {
            int connected = 0;
            for (var d : Direction.Type.HORIZONTAL)
                if (s.get(RedstoneWireBlock.DIRECTION_TO_WIRE_CONNECTION_PROPERTY.get(d)) != WireConnection.NONE)
                    connected |= 1 << side(d).ordinal();
            return UpdateRanges.wire(connected, probe);
        }
        if (b instanceof WallRedstoneTorchBlock)
            return UpdateRanges.torch(side(s.get(WallRedstoneTorchBlock.FACING).getOpposite()));
        if (b instanceof RedstoneTorchBlock) return UpdateRanges.torch(Side.DOWN);
        if (b instanceof RepeaterBlock) return UpdateRanges.repeater(side(s.get(RepeaterBlock.FACING)));
        if (b instanceof ComparatorBlock) return UpdateRanges.comparator(side(s.get(ComparatorBlock.FACING)), probe);
        if (b instanceof ObserverBlock) return UpdateRanges.observer(side(s.get(ObserverBlock.FACING)));
        if (b instanceof LeverBlock || b instanceof ButtonBlock) return UpdateRanges.attachedSwitch(attached(s));
        if (b instanceof AbstractPressurePlateBlock) return UpdateRanges.pressurePlate();
        if (b instanceof TripwireHookBlock) {
            Direction f = s.get(TripwireHookBlock.FACING);
            var wires = new ArrayList<Integer>();
            int partner = partner(world, pos, f, wires);
            return UpdateRanges.tripwireHook(side(f), partner, wires.stream().mapToInt(i -> i).toArray());
        }
        if (b instanceof TripwireBlock) return UpdateRanges.tripwire(tripwireHooks(world, pos));
        if (b instanceof DaylightDetectorBlock || b instanceof TargetBlock || b instanceof NoteBlock
                || b instanceof BellBlock || b instanceof TntBlock) return UpdateRanges.plain(true);
        if (s.isOf(Blocks.REDSTONE_BLOCK)) return UpdateRanges.plain(false);
        if (b instanceof CrafterBlock || b instanceof RedstoneLampBlock || b instanceof HopperBlock
                || b instanceof TrapdoorBlock || b instanceof FenceGateBlock || b instanceof BigDripleafBlock)
            return UpdateRanges.quiet();
        if (b instanceof DoorBlock)
            return UpdateRanges.door(s.get(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? Side.UP : Side.DOWN);
        if (b instanceof DispenserBlock) return UpdateRanges.dispenser();
        if (b instanceof LecternBlock) return UpdateRanges.lectern();
        if (b instanceof TrappedChestBlock) {
            Side other = s.get(ChestBlock.CHEST_TYPE) == ChestType.SINGLE ? null : side(ChestBlock.getFacing(s));
            return UpdateRanges.trappedChest(other);
        }
        if (b instanceof CalibratedSculkSensorBlock)
            return UpdateRanges.sculkSensor(side(s.get(CalibratedSculkSensorBlock.FACING).getOpposite()));
        if (b instanceof SculkSensorBlock) return UpdateRanges.sculkSensor(null);
        if (b instanceof LightningRodBlock) return UpdateRanges.lightningRod(side(s.get(LightningRodBlock.FACING)));
        if (b instanceof JukeboxBlock) return UpdateRanges.jukebox();
        if (b instanceof CommandBlock) return UpdateRanges.commandBlock();
        if (b instanceof AbstractRailBlock rail) return rail(world, pos, s, rail);
        if (b instanceof PistonBlock) return piston(world, pos, s);
        return null;
    }

    /** Side toward the block a lever or button is attached to: the opposite of WallMountedBlock.getDirection. */
    private static Side attached(BlockState s) {
        return switch (s.get(WallMountedBlock.FACE)) {
            case FLOOR -> Side.DOWN;
            case CEILING -> Side.UP;
            default -> side(s.get(WallMountedBlock.FACING).getOpposite());
        };
    }

    /** TripwireHookBlock.update: distance to the hook facing back within 41 blocks (0 for none), and wire distances. */
    private static int partner(ClientWorld world, BlockPos pos, Direction f, List<Integer> wires) {
        for (int k = 1; k < 42; k++) {
            var s = world.getBlockState(pos.offset(f, k));
            if (s.isOf(Blocks.TRIPWIRE_HOOK)) return s.get(TripwireHookBlock.FACING) == f.getOpposite() ? k : 0;
            if (s.isOf(Blocks.TRIPWIRE)) wires.add(k);
        }
        return 0;
    }

    /** TripwireBlock.update: the hooks reached by walking south and west through tripwire. */
    private static List<UpdateRanges.Hook> tripwireHooks(ClientWorld world, BlockPos pos) {
        var out = new ArrayList<UpdateRanges.Hook>();
        for (var d : new Direction[] {Direction.SOUTH, Direction.WEST}) {
            for (int i = 1; i < 42; i++) {
                var at = pos.offset(d, i);
                var s = world.getBlockState(at);
                if (s.isOf(Blocks.TRIPWIRE_HOOK)) {
                    if (s.get(TripwireHookBlock.FACING) == d.getOpposite())
                        out.add(new UpdateRanges.Hook(at.getX() - pos.getX(), at.getY() - pos.getY(),
                                at.getZ() - pos.getZ(), side(d.getOpposite()), partner(world, at, d.getOpposite(), new ArrayList<>())));
                    break;
                }
                if (!s.isOf(Blocks.TRIPWIRE)) break;
            }
        }
        return out;
    }

    private static Pattern rail(ClientWorld world, BlockPos pos, BlockState s, AbstractRailBlock rail) {
        String shape = s.get(rail.getShapeProperty()).asString();
        if (s.getBlock() instanceof DetectorRailBlock) return UpdateRanges.detectorRail(shape);
        if (s.getBlock() instanceof PoweredRailBlock) {
            boolean ascending = shape.startsWith("ascending");
            var p = UpdateRanges.poweredRail(ascending);
            // PoweredRailBlock.isPoweredByOtherRails: up to 8 rails of the same kind along the track are read.
            for (int[] end : UpdateRanges.railEnds(shape)) {
                if (ascending) { p.add(UpdateRanges.IN, end[0], end[1], end[2]); continue; }
                for (int k = 1; k <= 8; k++) {
                    int x = end[0] * k, z = end[2] * k;
                    if (!world.getBlockState(pos.add(x, 0, z)).isOf(s.getBlock())) break;
                    p.add(UpdateRanges.IN, x, 0, z);
                }
            }
            return p;
        }
        return UpdateRanges.rail();
    }

    private static Pattern piston(ClientWorld world, BlockPos pos, BlockState s) {
        Side facing = side(s.get(PistonBlock.FACING));
        boolean sticky = s.isOf(Blocks.STICKY_PISTON);
        var plan = new PistonPreview.Plan(world, pos, s);
        plan.calculate(sticky);
        if (plan.problem != null) {
            // The move is blocked: nothing changes, only the power reads remain.
            var p = new Pattern();
            return p.around(UpdateRanges.IN, 0, 0, 0, facing).around(UpdateRanges.IN, 0, 1, 0, Side.DOWN);
        }
        var moved = new ArrayList<int[]>();
        for (var b : plan.blocks) moved.add(new int[] {b.getX() - pos.getX(), b.getY() - pos.getY(), b.getZ() - pos.getZ()});
        var broken = new ArrayList<int[]>();
        for (var b : plan.destroy) broken.add(new int[] {b.getX() - pos.getX(), b.getY() - pos.getY(), b.getZ() - pos.getZ()});
        boolean pull = !plan.extend && sticky && !moved.isEmpty();
        return UpdateRanges.piston(facing, plan.extend, pull, moved, broken);
    }

    /** World queries for the rules, by offset from the component. */
    private static UpdateRanges.Probe probe(ClientWorld world, BlockPos origin) {
        return new UpdateRanges.Probe() {
            private BlockState at(int x, int y, int z) { return world.getBlockState(origin.add(x, y, z)); }
            public boolean wire(int x, int y, int z) { return at(x, y, z).isOf(Blocks.REDSTONE_WIRE); }
            public boolean solid(int x, int y, int z) {
                var q = origin.add(x, y, z);
                return world.getBlockState(q).isSolidBlock(world, q);
            }
            public boolean comparator(int x, int y, int z) { return at(x, y, z).isOf(Blocks.COMPARATOR); }
            public boolean measurable(int x, int y, int z) { return at(x, y, z).hasComparatorOutput(); }
        };
    }
}
