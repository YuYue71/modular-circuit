package tw.yuyue.origo.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.network.SequencedPacketCreator;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * The client's block breaking state for the 2.0 mining features: progress and target (read-only), the client-side
 * pause after each finished block (Speed Mine clears it) and the hotbar slot sync (Speed Mine's auto tool, and the
 * combat auras sending the original slot back at once).
 */
@Mixin(ClientPlayerInteractionManager.class)
public interface InteractionAccessor {
    @Accessor("currentBreakingProgress") float origo$progress();
    @Accessor("currentBreakingPos") BlockPos origo$breakingPos();
    @Accessor("breakingBlock") boolean origo$breaking();
    /** Ticks updateBlockBreakingProgress still waits after a finished block (vanilla sets 5); the server has no such wait. */
    @Accessor("blockBreakingCooldown") int origo$cooldown();
    @Accessor("blockBreakingCooldown") void origo$setCooldown(int ticks);
    /**
     * Sends the selected hotbar slot to the server now; attackBlock does not do this before it sends START, and
     * vanilla otherwise sends a changed slot only with the next interaction or tick.
     */
    @Invoker("syncSelectedSlot") void origo$syncSlot();
    /**
     * Runs vanilla's own sequenced send (sendSequencedPacket): opens the next block-update sequence in the world
     * and sends the packet the creator builds for it. Direct packet features use it so the server can
     * acknowledge them like a normal click.
     */
    @Invoker("sendSequencedPacket") void origo$sendSequenced(ClientWorld world, SequencedPacketCreator creator);
}
