package tw.yuyue.origo.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.RotationAxis;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.flight.ElytraExperience;
import tw.yuyue.origo.flight.FlightView;

/**
 * Elytra experience bank: the local player's model rolls with FlightView's bank. At the end of
 * PlayerEntityRenderer.setupTransforms a gliding body already lies along its flight, so its Y axis is the flight
 * axis and a Y turn rolls it, with vanilla's own sign (positive: right wing down). Depends on: FlightView.
 */
@Mixin(PlayerEntityRenderer.class)
abstract class FlightBankMixin {
    @Inject(method = "setupTransforms(Lnet/minecraft/client/network/AbstractClientPlayerEntity;Lnet/minecraft/client/util/math/MatrixStack;FFF)V",
            at = @At("TAIL"))
    private void origo$bank(AbstractClientPlayerEntity player, MatrixStack matrices, float animationProgress, float bodyYaw,
            float tickDelta, CallbackInfo ci) {
        if (!ElytraExperience.on() || player != MinecraftClient.getInstance().player) return;
        if (!player.isFallFlying() && !player.isUsingRiptide()) return;
        float roll = FlightView.getSmoothedBankRoll();
        if (Math.abs(roll) > 0.05f) matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(roll));
    }
}
