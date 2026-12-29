package tw.yuyue.origoblack.play;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.play.Act;
import tw.yuyue.origo.play.LocalServer;
import tw.yuyue.origo.play.Routine;
import tw.yuyue.origo.control.Control;
import tw.yuyue.origo.mixin.InteractionAccessor;
import tw.yuyue.origo.sequence.Sequences;
import tw.yuyue.origo.visual.Draw;
import static tw.yuyue.origo.api.Setting.*;

/**
 * Speed Mine, moved from Origo's 1.6.0 mining features (2.0 release). Stays within what a vanilla server accepts
 * (ServerPlayerInteractionManager.processBlockBreakingAction): START_DESTROY_BLOCK breaks at once only when the
 * server's break delta is 1 or more; STOP_DESTROY_BLOCK counts when delta x (server ticks since START + 1) reaches
 * 0.7. The 5 tick pause after each block exists on the client only.
 * Depends on: Origo's Act, Control, Mining (automating, beforeStep), Routine.TickMonitor (server TPS), Sequences, Draw;
 * HostPerks (singleplayer Haste).
 * Mixins: AttackHooksMixin (tool before START, early finish), MiningAnswerMixin (the server's answer to an early
 * finish), SwingMixin (arm swing under high Haste), Origo's InteractionAccessor.
 */
public final class Mining {
    private Mining() {}
    /** Vanilla server: a STOP_DESTROY_BLOCK counts once delta x (server ticks since START + 1) reaches this. */
    private static final float ACCEPT = 0.7F;
    /** Client ticks (30 s) early finish stays off after the server refused one, time for the TPS estimate to catch up. */
    private static final int REFUSED_PAUSE = 600;
    static SpeedMine speed;
    /** Where and when (System.nanoTime) the last survival break started, for Speed Mine's early finish. */
    private static BlockPos startPos;
    private static long startNanos;
    /** Blocks an early finish broke that the server has not answered yet, by position (see answered). */
    private static final Map<BlockPos, Block> unanswered = new HashMap<>();
    /** Client ticks left in the pause after a refused early finish. */
    private static int refusedPause;

    public static void register(FeatureRegistrar r) {
        r.register(new SpeedMine());
        tw.yuyue.origo.play.Mining.beforeStep = Mining::skipPause;
    }

    // ---- hooks from the mining mixins (client thread) -----------------------------------------------------

    /** AttackHooksMixin, attackBlock HEAD: Speed Mine switches to the best tool now so START already carries it. */
    public static void beforeAttack(BlockPos pos) {
        var s = speed;
        if (s != null) s.pickTool(pos);
    }

    /**
     * AttackHooksMixin, attackBlock RETURN (accepted is its result): notes the time when a survival break started at
     * pos from zero progress. When START went out for pos but the client still breaks another block (vanilla keeps
     * that state after an instant break), the server restarted its timer, so that block gets no early finish.
     */
    public static void afterAttack(BlockPos pos, boolean accepted) {
        var im = MinecraftClient.getInstance().interactionManager;
        if (!accepted || im == null || !im.isBreakingBlock()) return;
        var access = (InteractionAccessor) im;
        if (!pos.equals(access.origo$breakingPos())) startPos = null;
        else if (access.origo$progress() == 0) {
            startPos = pos.toImmutable();
            startNanos = System.nanoTime();
        }
    }

    /**
     * AttackHooksMixin, inside updateBlockBreakingProgress: the progress to add this tick for the block at pos.
     * With Speed Mine's boost it becomes 1, so vanilla finishes the block and sends STOP, as soon as a vanilla
     * server must accept it: the server ticks surely counted since START are the real time since START minus the
     * margin (ping jitter), divided by the tick length at the measured TPS. The very first update may finish at
     * once when delta alone reaches 0.7, because the server never counts fewer than 0 ticks. Never later than vanilla.
     * Vanilla pace while no TPS is measured yet (the first seconds in a world) and during the pause after a refusal.
     */
    public static float breakDelta(float delta, float progress, BlockPos pos) {
        var s = speed;
        if (s == null || !s.boost.get() || refusedPause > 0 || progress + delta >= 1 || !pos.equals(startPos)) return delta;
        double tps = Routine.TickMonitor.tps();
        if (tps <= 0) return delta;
        double sure = ((System.nanoTime() - startNanos) / 1e6 - s.margin.get()) * tps / 1000;
        int ticks = sure > 0 ? (int) sure : 0;
        // The server's own arithmetic: delta * (float) (ticks + 1) >= 0.7F with its delta at STOP time.
        if (delta * (ticks + 1) < ACCEPT) return delta;
        // Answers normally come within a ping; this many open ones means they stopped (world change, lost connection).
        if (unanswered.size() >= 64) unanswered.clear();
        unanswered.put(pos.toImmutable(), MinecraftClient.getInstance().world.getBlockState(pos).getBlock());
        return 1;
    }

    /**
     * MiningAnswerMixin, ClientWorld.processPendingUpdate: the server acknowledged the prediction at pos, and state is
     * what it reported there since, or the state from before the prediction when it reported nothing. For a block an
     * early finish broke, getting that block back means the server refused the finish and vanilla shows the block
     * again, so early finish pauses: the TPS estimate or the margin does not fit the server right now (lag spike,
     * sudden TPS drop, or a server that refuses for other reasons). Another state is an accepted break (air, or water
     * from ice).
     */
    public static void answered(BlockPos pos, BlockState state) {
        var block = unanswered.remove(pos);
        if (block != null && state.getBlock() == block) refusedPause = REFUSED_PAUSE;
    }

    /**
     * Speed Mine's break cooldown: shortens the client's pause after a finished block. ClientPlayerInteractionManager
     * sets blockBreakingCooldown to 5 ticks when a block finishes (breakBlock path in updateBlockBreakingProgress) and
     * counts it down once per updateBlockBreakingProgress call; a vanilla server has no matching rule (it only wants
     * 70% progress between START and STOP, ServerPlayerInteractionManager.processBlockBreakingAction), so the pause is
     * purely client side. The setting is in ms and the cap in ticks is rounded up, so 250 ms leaves vanilla's 5.
     * Creative keeps the pause, it spaces instant breaks.
     */
    private static void skipPause(ClientPlayerInteractionManager im) {
        var s = speed;
        var access = (InteractionAccessor) im;
        if (s == null || im.getCurrentGameMode().isCreative()) return;
        int cap = (s.breakCooldown.get() + 49) / 50;
        if (access.origo$cooldown() > cap) access.origo$setCooldown(cap);
    }

    // ---- 1.6.0 speed mine ---------------------------------------------------------------------------------

    /**
     * Any server: picks the fastest hotbar tool before each START, finishes each block as soon as a vanilla server
     * must accept it (breakDelta) and shortens the client's pause between blocks (break_cooldown_ms); a refused early finish pauses early
     * finishing for 30 s (answered). Singleplayer or a LAN world this client hosts: also real Haste on the integrated
     * server, requested only while mining because Haste also adds 10% attack speed per level; HostPerks' Haste
     * lapses within 2 s after the last request, which also bridges the gaps between blocks. From Haste V vanilla's
     * arm swing stops showing; SwingMixin keeps it animating.
     */
    static final class SpeedMine implements ToggleFeature, HudRenderer {
        /** The effect packet carries the amplifier as a signed byte: Haste 128 (amplifier 127) is the last that arrives intact. */
        private static final int MAX_HASTE = 128;
        private final Setting<Boolean> tool = bool("auto_tool", true), boost = bool("boost", true), progress = bool("progress", true);
        /** Pause between two blocks in ms: 0 none, 250 vanilla (5 ticks). Replaces the pause skip that boost used to include. */
        private final Setting<Integer> breakCooldown = millis("break_cooldown_ms", 0, 0, 250);
        private final Setting<Integer> haste = integer("haste", 10, 0, MAX_HASTE);
        private final Setting<Integer> margin = millis("margin", 50, 0, 1000).advanced();
        /** Slot before auto tool switched (-1 none) and the slot it switched to. */
        private int previous = -1, chosen = -1;
        /** The player changed slots during this mining session: auto tool stays out until mining stops. */
        private boolean manualSlot;
        public String id() { return "speed_mine"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(tool, boost, breakCooldown, haste, margin, progress); }
        public void onEnable() { speed = this; }

        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            var im = client.interactionManager;
            if (player == null || im == null) return;
            if (refusedPause > 0) refusedPause--;
            boolean mining = im.isBreakingBlock() || tw.yuyue.origo.play.Mining.automating() || client.options.attackKey.isPressed()
                    && client.crosshairTarget != null && client.crosshairTarget.getType() == HitResult.Type.BLOCK;
            // Level 0 asks for amplifier -1, which is no Haste.
            HostPerks.haste(LocalServer.available() && mining && !im.getCurrentGameMode().isCreative() ? haste.get() - 1 : -1);
            skipPause(im);
            noticeManualSlot(player);
            if (!mining) {
                restore();
                manualSlot = false;
            }
        }

        /** A slot change since auto tool switched comes from the player: auto tool stays out until mining stops. */
        private void noticeManualSlot(ClientPlayerEntity player) {
            if (chosen < 0 || player.getInventory().selectedSlot == chosen) return;
            manualSlot = true;
            previous = -1;
            chosen = -1;
            Control.release(id());
        }

        /**
         * attackBlock is about to send START for pos: switches to the hotbar tool that harvests the block fastest and
         * syncs the slot at once, because the server judges START (its instant break check) with the held item.
         */
        void pickTool(BlockPos pos) {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            var im = client.interactionManager;
            if (!tool.get() || player == null || client.world == null || im == null || im.getCurrentGameMode().isCreative()) return;
            noticeManualSlot(player); // hotbar keys and scrolling are handled before this tick's attack
            if (manualSlot) return;
            // attackBlock's own refusals (adventure mode, world border): no break follows, so keep the slot.
            if (player.isBlockBreakingRestricted(client.world, pos, im.getCurrentGameMode()) || !client.world.getWorldBorder().contains(pos)) return;
            var state = client.world.getBlockState(pos);
            if (state.isAir()) return;
            var hand = player.getMainHandStack();
            boolean bestHarvest = harvests(hand, state);
            float bestSpeed = toolSpeed(hand, state);
            int best = -1;
            for (int i = 0; i < 9; i++) {
                var s = player.getInventory().getStack(i);
                // Leave nearly broken tools alone.
                if (s.isDamageable() && s.getMaxDamage() - s.getDamage() < 3) continue;
                boolean h = harvests(s, state);
                float v = toolSpeed(s, state);
                if (h && !bestHarvest || h == bestHarvest && v > bestSpeed + .01f) { best = i; bestHarvest = h; bestSpeed = v; }
            }
            int slot = player.getInventory().selectedSlot;
            if (best < 0 || best == slot || !Control.claim(id(), Control.Input.SLOT)) return;
            if (previous < 0) previous = slot;
            Act.select(best);
            chosen = best;
            ((InteractionAccessor) im).origo$syncSlot();
        }

        /** Whether the item makes the block drop (PlayerEntity.canHarvest); a tool that does always beats one that does not. */
        private static boolean harvests(ItemStack stack, BlockState state) { return !state.isToolRequired() || stack.isSuitableFor(state); }

        /** The item's part of PlayerEntity.getBlockBreakingSpeed: mining speed plus Efficiency; effects apply to every item alike. */
        private static float toolSpeed(ItemStack stack, BlockState state) {
            float v = stack.getMiningSpeedMultiplier(state);
            int efficiency = EnchantmentHelper.getLevel(Enchantments.EFFICIENCY, stack);
            return v > 1 && efficiency > 0 ? v + efficiency * efficiency + 1 : v;
        }

        /** Puts back the slot from before auto tool, unless the player picked another one meanwhile, and frees the slot input. */
        private void restore() {
            var player = MinecraftClient.getInstance().player;
            if (previous >= 0 && player != null && player.getInventory().selectedSlot == chosen) Act.select(previous);
            previous = -1;
            chosen = -1;
            Control.release(id());
        }

        public void onDisable() {
            if (speed == this) speed = null;
            HostPerks.haste(-1);
            restore();
            manualSlot = false;
            unanswered.clear();
            refusedPause = 0;
        }

        public void renderHud(DrawContext ctx, float delta) {
            var client = MinecraftClient.getInstance();
            if (!progress.get() || client.interactionManager == null || client.options.hudHidden) return;
            var access = (InteractionAccessor) client.interactionManager;
            if (!access.origo$breaking()) return;
            String text = Math.round(access.origo$progress() * 100) + "%";
            ctx.drawText(client.textRenderer, text, ctx.getScaledWindowWidth() / 2 + 8, ctx.getScaledWindowHeight() / 2 - 4, 0xFFFF55, true);
        }
    }
}
