package tw.yuyue.origo.play;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.block.entity.LockableContainerBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.item.*;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.control.Control;
import tw.yuyue.origo.mixin.ClientAccessor;
import tw.yuyue.origo.mixin.InteractionAccessor;
import tw.yuyue.origo.sequence.ActionReceipt;
import tw.yuyue.origo.sequence.Sequences;
import tw.yuyue.origo.visual.Draw;
import static tw.yuyue.origo.api.Setting.*;

/**
 * 1.6.0 placing (2.0 release): Block sync and Air place; the mining features live in Mining.
 * Shared rules: nothing runs while a screen is open or a replay is active; automation claims the inputs it
 * writes through Control and gives way to manual input; nothing is placed into or mined out of a
 * redstone component or its neighbors. Every click stays within what a vanilla server accepts from a vanilla
 * client (see Act); nothing needs server support or permission.
 * Depends on: Act, Pace, Control, Mining (break events), ActionReceipt (block acknowledgements), Draw.
 * Mixins: BuildHooksMixin (break events), UseMixin (air place).
 */
public final class Building {
    private Building() {}
    static BlockSync sync;
    static AirPlace air;
    private static BlockPos breaking;
    private static BlockState breakingState;

    public static void register(FeatureRegistrar r) {
        r.register(new BlockSync());
        r.register(new AirPlace());
    }

    // ---- hooks from mixins -------------------------------------------------------------------------------

    /** Remembers the state of a block the player is about to break. */
    public static void beforeBreak(BlockPos pos) {
        var world = MinecraftClient.getInstance().world;
        if (world == null) return;
        breaking = pos.toImmutable();
        breakingState = world.getBlockState(pos);
    }

    /** The client predicted a break at pos. */
    public static void broken(BlockPos pos) {
        if (breaking == null || !breaking.equals(pos)) return;
        var state = breakingState;
        if (sync != null) sync.predict(pos, Blocks.AIR.getDefaultState());
        Mining.broken(pos, state);
    }

    public static boolean interceptUse() {
        var a = air;
        return a != null && a.use();
    }

    // ---- 1.6.0 block sync ---------------------------------------------------------------------------------

    /** Marks predicted block changes until the server acknowledges them, then flags mismatches. */
    static final class BlockSync implements ToggleFeature, WorldRenderer {
        private record Pending(BlockPos pos, BlockState expected, int sequence, long sentMs) {}
        /** Wait for the server's acknowledgement: a network round trip, so measured in real time, not ticks. */
        private final Setting<Integer> timeout = millis("timeout_ms", 2000, 500, 10000).ticks("timeout");
        private final Setting<Boolean> notify = bool("notify", true);
        private final List<Pending> pending = new ArrayList<>();
        /** Tick of the refusal or timeout per block; its outline stays a few seconds. */
        private final Map<BlockPos, Long> rejected = new HashMap<>(), unknown = new HashMap<>();
        private long clock;
        public String id() { return "block_sync"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(timeout, notify); }
        public void onEnable() { sync = this; }
        public void onDisable() { if (sync == this) sync = null; pending.clear(); rejected.clear(); unknown.clear(); }

        void predict(BlockPos pos, BlockState expected) {
            var world = MinecraftClient.getInstance().world;
            if (!(world instanceof ActionReceipt receipt)) return;
            pending.add(new Pending(pos.toImmutable(), expected, receipt.origo$sent(), Util.getMeasuringTimeMs()));
            if (pending.size() > 256) pending.remove(0);
        }

        public void tick() {
            clock++;
            var world = MinecraftClient.getInstance().world;
            if (!(world instanceof ActionReceipt receipt)) return;
            int acked = receipt.origo$acknowledged();
            long now = Util.getMeasuringTimeMs();
            for (var it = pending.iterator(); it.hasNext(); ) {
                var p = it.next();
                if (acked >= p.sequence) {
                    // Acknowledged: the client now shows the server's answer. A different block means it was refused.
                    if (world.getBlockState(p.pos).getBlock() != p.expected.getBlock()) rejected.put(p.pos, clock);
                    it.remove();
                } else if (now - p.sentMs > timeout.get()) {
                    unknown.put(p.pos, clock);
                    if (notify.get()) Act.tell("mc.ui.block_sync_unknown", p.pos.toShortString());
                    it.remove();
                }
            }
            rejected.values().removeIf(t -> clock - t > 60);
            unknown.values().removeIf(t -> clock - t > 100);
        }

        public void renderWorld(WorldRenderContext ctx) {
            var waiting = new ArrayList<Box>();
            for (var p : pending) waiting.add(new Box(p.pos).contract(.1));
            Draw.outlines(ctx, waiting, 0x9CABB7, true, id());
            Draw.outlines(ctx, rejected.keySet().stream().map(p -> new Box(p).expand(.02)).toList(), 0xFF6B6B, true, id());
            Draw.outlines(ctx, unknown.keySet().stream().map(p -> new Box(p).expand(.02)).toList(), 0xFFD25C, true, id());
        }
    }

    // ---- 1.6.0 air place ----------------------------------------------------------------------------------

    /**
     * A use-key press aimed at nothing places the held block in the air along the look direction. A vanilla server
     * accepts that from any client; Act.placeInAir lists the checks it passes.
     */
    static final class AirPlace implements ToggleFeature, WorldRenderer {
        private final Setting<Double> distance = decimal("distance", 3, 1, 5);
        public String id() { return "air_place"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(distance); }
        public void onEnable() { air = this; }
        public void onDisable() { if (air == this) air = null; }

        /**
         * The cell a press would fill, or null: on the look ray, empty, inside the build height, center in reach, and
         * the block may stand there (BlockItem.canPlace: canPlaceAt, and clear of every entity including the player's
         * own box). The outline therefore shows only cells that take the block.
         */
        private BlockPos target() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            var world = client.world;
            if (player == null || world == null || player.isSpectator() || client.crosshairTarget == null
                    || client.crosshairTarget.getType() != HitResult.Type.MISS) return null;
            if (!(player.getMainHandStack().getItem() instanceof BlockItem item)) return null;
            // Half a block diagonal short of reach, so the cell center the server measures stays in reach.
            Vec3d at = player.getEyePos().add(player.getRotationVec(1).multiply(Math.min(distance.get(), Act.reach() - .87)));
            var pos = BlockPos.ofFloored(at);
            var state = item.getBlock().getDefaultState();
            if (!Act.replaceable(pos) || world.isOutOfHeightLimit(pos) || !Act.inReach(Vec3d.ofCenter(pos))
                    || !state.canPlaceAt(world, pos) || !world.canPlace(state, pos, ShapeContext.of(player))) return null;
            return pos;
        }

        /** Places at the target. When it did, doItemUse is skipped, so its 4 tick repeat delay is set here instead. */
        boolean use() {
            var client = MinecraftClient.getInstance();
            if (client.interactionManager == null || client.interactionManager.isBreakingBlock()) return false;
            var pos = target();
            if (pos == null || !Act.placeInAir(pos, Hand.MAIN_HAND)) return false;
            ((ClientAccessor) client).origo$setUseCooldown(4);
            return true;
        }

        public void renderWorld(WorldRenderContext ctx) {
            var pos = target();
            if (pos != null) Draw.outlines(ctx, List.of(new Box(pos)), 0x7FC9B3, false, id());
        }
    }

    // ---- 1.6.0 scaffold -----------------------------------------------------------------------------------

    // ---- 2.0 fast use -------------------------------------------------------------------------------------

    // ---- 1.6.0 ghost hand ---------------------------------------------------------------------------------

    // ---- 1.6.0 reach --------------------------------------------------------------------------------------

}
