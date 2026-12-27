package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Unhindered;

/**
 * Blink: vanilla's movement packets wait while a blink walks the server to where the client already stands. The
 * client is at the end of the blink at once, so vanilla would send that end before the server may accept it.
 * Risk: the whole method is skipped for those few ticks, sprint and sneak changes included; vanilla sends them, and
 * the current position, on the first tick after (its last-sent fields still hold the pre-blink state).
 * Depends on: Unhindered.holdPackets.
 */
@Mixin(ClientPlayerEntity.class)
abstract class BlinkPacketMixin {
    @Inject(method = "sendMovementPackets", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$holdForBlink(CallbackInfo ci) {
        if (Unhindered.holdPackets()) ci.cancel();
    }
}
