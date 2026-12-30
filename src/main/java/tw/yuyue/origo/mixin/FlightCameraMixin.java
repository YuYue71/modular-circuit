package tw.yuyue.origo.mixin;

import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.flight.FlightCamera;

/**
 * Elytra experience third person camera: just before vanilla pulls the camera back (Camera.clipToSpace, third person
 * only), the free look offsets turn it and the flight distance replaces vanilla's 4, so walls still clip it.
 * FreecamCameraMixin runs later, at TAIL, and wins while Freecam has the view; FlightCamera also steps aside then.
 * Depends on: FlightCamera.
 */
@Mixin(Camera.class)
abstract class FlightCameraMixin {
    @Shadow private float yaw;
    @Shadow private float pitch;
    @Shadow protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/Camera;clipToSpace(D)D"))
    private void origo$flightOrbit(BlockView area, Entity focused, boolean third, boolean inverse, float tickDelta,
            CallbackInfo ci) {
        if (third && FlightCamera.hasFreeLookOffset())
            setRotation(yaw + FlightCamera.getFreeLookYawOffset(),
                    MathHelper.clamp(pitch + FlightCamera.getFreeLookPitchOffset(), -89.0f, 89.0f));
    }

    @ModifyArg(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/Camera;clipToSpace(D)D"),
            index = 0)
    private double origo$flightDistance(double distance) {
        return FlightCamera.computeCameraDistance(distance);
    }
}
