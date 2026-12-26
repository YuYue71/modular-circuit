package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.WorldTimeUpdateS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Routine;

/** Tick Monitor: servers send the world time once a second, so the spacing between packets estimates TPS. */
@Mixin(ClientPlayNetworkHandler.class)
abstract class TimeUpdateMixin {
    @Inject(method = "onWorldTimeUpdate", at = @At("TAIL"))
    private void modularCircuit$time(WorldTimeUpdateS2CPacket packet, CallbackInfo ci) {
        Routine.timeUpdate(packet.getTime());
    }
}
