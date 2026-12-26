package tw.yuyue.modularcircuit.mixin;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Movement;

/**
 * Elytra Cruise hover: while a hover session runs (started when the local player glides with the hover on), replaces LivingEntity.travel for the local
 * player (gravity, drag, thrust) with a velocity set from the pressed inputs. PlayerEntity.travel reaches here through its
 * super call. Every other entity and every tick without a session falls through to vanilla after a static null check.
 * Depends on: Movement.hoverTravel.
 */
@Mixin(LivingEntity.class)
abstract class HoverMixin {
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$hover(Vec3d input, CallbackInfo ci) {
        if (Movement.hoverTravel((LivingEntity) (Object) this, input)) ci.cancel();
    }
}
