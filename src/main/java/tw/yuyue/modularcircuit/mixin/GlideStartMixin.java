package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Safety;

/**
 * Elytra start during a guarded fall. The server accepts START_FALL_FLYING only while the last movement packet said
 * the player is airborne (PlayerEntity.checkFallFlying), so right after a fall guard landing it would refuse the
 * glide; one packet with the true airborne state goes out first. The only packet tickMovement sends is that command.
 * Depends on: Safety.spoofed.
 */
@Mixin(ClientPlayerEntity.class)
abstract class GlideStartMixin {
    @Inject(method = "tickMovement", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayNetworkHandler;sendPacket(Lnet/minecraft/network/packet/Packet;)V"))
    private void modularCircuit$glideStart(CallbackInfo ci) {
        if (Safety.spoofed()) ((ClientPlayerEntity) (Object) this).networkHandler.sendPacket(new PlayerMoveC2SPacket.OnGroundOnly(false));
    }
}
