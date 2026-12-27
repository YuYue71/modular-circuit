package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Safety;
import tw.yuyue.modularcircuit.play.Unhindered;

/**
 * Server teleports and corrections. HEAD: the fall guard starts its count over before the handler sends its answer
 * packet, and a running blink stops. TAIL: the correction feeds the setback backoff of client-side movement. The handler first runs on the
 * network thread, where NetworkThreadUtils.forceMainThread reschedules it, so both act on the client thread only.
 */
@Mixin(ClientPlayNetworkHandler.class)
abstract class SetbackMixin {
    @Inject(method = "onPlayerPositionLook", at = @At("HEAD"))
    private void modularCircuit$teleport(PlayerPositionLookS2CPacket packet, CallbackInfo ci) {
        if (!MinecraftClient.getInstance().isOnThread()) return;
        Safety.teleported();
        Unhindered.teleported();
    }

    @Inject(method = "onPlayerPositionLook", at = @At("TAIL"))
    private void modularCircuit$setback(PlayerPositionLookS2CPacket packet, CallbackInfo ci) {
        if (MinecraftClient.getInstance().isOnThread()) Safety.setback();
    }
}
