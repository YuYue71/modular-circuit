package tw.yuyue.origo.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.RotationAxis;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.origo.flight.FlightView;

/**
 * Elytra experience view: the per-frame update at the start of renderWorld (roll, steering, FOV, fisheye), the
 * camera roll put into the view matrix just before vanilla's pitch and yaw (so it rolls around the view axis and
 * the frustum culls with it), and the speed FOV added to the world FOV (not the hand's, changingFov false).
 * The FOV stays within 30 to 150 degrees. Depends on: FlightView.
 */
@Mixin(GameRenderer.class)
abstract class FlightRenderMixin {
    @Inject(method = "renderWorld", at = @At("HEAD"))
    private void origo$flightFrame(float tickDelta, long limitTime, MatrixStack matrices, CallbackInfo ci) {
        FlightView.updateFrame(MinecraftClient.getInstance());
    }

    @Inject(method = "renderWorld", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/Camera;getPitch()F"))
    private void origo$flightRoll(float tickDelta, long limitTime, MatrixStack matrices, CallbackInfo ci) {
        float roll = FlightView.getCameraRollDeg(MinecraftClient.getInstance());
        // Banking right (positive roll) tilts the horizon counterclockwise on screen: a positive Z turn of the view
        // space. The negative turn before 2026-12-30 showed every roll mirrored, so A/D and the bank looked reversed.
        if (Math.abs(roll) > 0.02f) matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(roll));
    }

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void origo$flightFov(Camera camera, float tickDelta, boolean changingFov, CallbackInfoReturnable<Double> cir) {
        if (!changingFov) return;
        float offset = FlightView.getDynamicFovOffset();
        double before = cir.getReturnValue();
        double fov = Math.abs(offset) > 0.02f ? Math.max(30.0, Math.min(150.0, before + offset)) : before;
        fov = FlightView.jumpZoom(fov);
        if (fov != before) cir.setReturnValue(fov);
    }
}
