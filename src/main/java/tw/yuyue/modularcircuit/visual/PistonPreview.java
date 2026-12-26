package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.block.piston.PistonBehavior;
import net.minecraft.block.piston.PistonHandler;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

final class PistonPreview implements ToggleFeature, WorldRenderer {
    private static final int LIMIT = PistonHandler.MAX_MOVABLE_BLOCKS;
    private static final int GREEN = 0x65ff98, BLUE = 0x52caff, RED = 0xff5149;
    private static final int YELLOW = 0xffd64a, PURPLE = 0xcd8aff;
    private final Setting<Boolean> moved = bool("moved", true), linked = bool("linked", true),
            destinations = bool("destinations", true), broken = bool("broken", true),
            blocked = bool("blocked", true), summary = bool("summary", true), xray = bool("xray", true);
    private final Setting<Integer> opacity = integer("opacity", 60, 10, 100),
                background = integer("background", 47, 0, 100);
    private final FrameStyle style = FrameStyle.create("piston_preview");
    private final List<Setting<?>> settings = withStyle(List.of(moved, linked, destinations, broken,
            blocked, summary, opacity, xray, background));
    private List<Setting<?>> withStyle(List<Setting<?>> own) {
        var list = new java.util.ArrayList<Setting<?>>(own);
        list.addAll(style.settings());
        return List.copyOf(list);
    }

    public String id() { return "piston_preview"; }
    public String category() { return "visual"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return settings; }

    private static String tr(String key, Object... args) {
        return I18n.translate("mc.feature.piston_preview." + key, args);
    }

    public void renderWorld(WorldRenderContext ctx) {
        var client = MinecraftClient.getInstance();
        BlockPos base=VisualDisplay.trackedTarget();
        if (client.options.hudHidden || base==null) return;
        var world = ctx.world();
        BlockPos anchor = base;
        BlockState state = world.getBlockState(base);
        if (state.isOf(Blocks.PISTON_HEAD)) {
            base = base.offset(state.get(PistonHeadBlock.FACING).getOpposite());
            state = world.getBlockState(base);
        }
        if (!(state.getBlock() instanceof PistonBlock)) return;
        var plan = new Plan(world, base, state);
        plan.calculate(state.isOf(Blocks.STICKY_PISTON));
        try (var p = new Painter(ctx, OverlayStyle.xray(xray.get()), OverlayStyle.opacity(opacity.get()), OverlayStyle.background(background.get()))) {
            p.layer="piston_preview";
            String label = tr(plan.extend ? "extend" : "retract");
            if (plan.problem != null) {
                if (blocked.get()) p.box(plan.obstacle, RED);
                if (summary.get()) p.label(anchor, 1.14, 5, label + " " + plan.problem, RED);
                return;
            }
            for (var pos : plan.blocks) {
                boolean attached = !plan.axial.contains(pos);
                if (attached ? linked.get() : moved.get()) {
                    int color = attached ? BLUE : GREEN;
                    p.box(pos, color);
                    p.arrow(pos, plan.motion.getOpposite(), color);
                }
                var end = pos.offset(plan.motion);
                if (destinations.get() && !plan.blocks.contains(end)
                        && !(broken.get() && plan.destroy.contains(end))) p.box(end, PURPLE);
            }
            if (destinations.get() && plan.extend && !plan.blocks.contains(plan.head)
                    && !(broken.get() && plan.destroy.contains(plan.head))) p.box(plan.head, PURPLE);
            if (broken.get()) for (var pos : plan.destroy) p.box(pos, YELLOW);
            label += " " + plan.blocks.size() + "/" + LIMIT;
            if (!plan.destroy.isEmpty()) label += " " + tr("destroy", plan.destroy.size());
            if (summary.get()) p.label(anchor, 1.14, 5, label, plan.destroy.isEmpty() ? GREEN : YELLOW);
        }
    }

    static final class Plan {
        final ClientWorld world;
        final BlockPos base, head;
        final Direction facing, motion;
        final boolean extend;
        final Set<BlockPos> blocks = new LinkedHashSet<>(), destroy = new LinkedHashSet<>(),
                axial = new HashSet<>();
        String problem;
        BlockPos obstacle;

        Plan(ClientWorld world, BlockPos base, BlockState state) {
            this.world = world;
            this.base = base;
            facing = state.get(PistonBlock.FACING);
            head = base.offset(facing);
            extend = !state.get(PistonBlock.EXTENDED);
            motion = extend ? facing : facing.getOpposite();
        }

        void calculate(boolean sticky) {
            if (!world.isChunkLoaded(head)) { fail(head, "unknown"); return; }
            if (world.getBlockState(head).isOf(Blocks.MOVING_PISTON)) { fail(head, "moving"); return; }
            if (!extend && !sticky) return;
            var first = extend ? head : head.offset(facing);
            if (!world.isChunkLoaded(first)) { fail(first, "unknown"); return; }
            var state = world.getBlockState(first);
            if (extend) {
                var handler = new PistonHandler(world, base, facing, true);
                if (handler.calculatePush()) {
                    blocks.addAll(handler.getMovedBlocks());
                    destroy.addAll(handler.getBrokenBlocks());
                    for (var pos : blocks) {
                        if (!world.isChunkLoaded(pos.offset(motion))) { fail(pos.offset(motion), "unknown"); return; }
                        if (sticky(world.getBlockState(pos))) {
                            for (var side : Direction.values()) if (!world.isChunkLoaded(pos.offset(side))) {
                                fail(pos.offset(side), "unknown");
                                return;
                            }
                        }
                    }
                    for (var pos = first; blocks.contains(pos); pos = pos.offset(facing)) axial.add(pos);
                    return;
                }
            } else {
                if (state.isAir()) return;
                if (state.isOf(Blocks.MOVING_PISTON)) { fail(first, "moving"); return; }
                if (state.getPistonBehavior() != PistonBehavior.NORMAL && !(state.getBlock() instanceof PistonBlock)) {
                    fail(first, "cannot_pull");
                    return;
                }
            }
            // Vanilla removes the head before calculating a pull. Treat it as air without
            // mutating the client world. Failed extensions use the same walk for diagnostics.
            axial.add(first);
            visit(first, facing, true);
            if (extend && problem == null) fail(first, "obstacle");
        }

        private static boolean sticky(BlockState s) {
            return s.isOf(Blocks.SLIME_BLOCK) || s.isOf(Blocks.HONEY_BLOCK);
        }

        private void visit(BlockPos pos, Direction from, boolean required) {
            if (problem != null || blocks.contains(pos) || (!extend && pos.equals(head))) return;
            if (!world.isChunkLoaded(pos)) { fail(pos, "unknown"); return; }
            BlockState s = world.getBlockState(pos);
            if (s.isAir()) return;
            if (pos.equals(base) || !PistonBlock.isMovable(s, world, pos, motion, required && from == motion, from)) {
                if (required) fail(pos, extend ? "obstacle" : "cannot_pull");
                return;
            }
            if (s.getPistonBehavior() == PistonBehavior.DESTROY) { destroy.add(pos); return; }
            if (blocks.size() >= LIMIT) { fail(pos, "limit"); return; }
            blocks.add(pos);
            visit(pos.offset(motion), motion, true);
            if (!sticky(s)) return;
            for (var side : Direction.values()) {
                if (side == motion) continue;
                var neighbor = pos.offset(side);
                var next = world.getBlockState(neighbor);
                if (sticky(next) && !s.isOf(next.getBlock())) continue;
                visit(neighbor, side, false);
            }
        }

        private void fail(BlockPos pos, String reason) {
            obstacle = pos;
            if (!world.getWorldBorder().contains(pos) || world.isOutOfHeightLimit(pos.offset(motion)))
                reason = "boundary";
            problem = tr(reason, reason.equals("limit") ? LIMIT : world.getBlockState(pos).getBlock().getName().getString());
        }
    }
}
