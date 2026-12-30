package tw.yuyue.origo.mixin;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.flight.FireworkBoost;

/**
 * Elytra experience firework boost, the glide step: in LivingEntity.travel's elytra branch the velocity after
 * vanilla's drag goes through FireworkBoost.glide (speed hold, climb, cap) before the move. The branch opens with
 * limitFallDistance(), the only call of it in travel, and its first setVelocity after that is the drag line
 * (setVelocity(v.multiply(0.99, 0.98, 0.99)) in 1.20.4), so the slice pins the target without an ordinal into the
 * whole method. Common code: the integrated server's simulation of the host's player runs it too.
 * At the head of travel, the host's player parked by the hyperspeed cruise (FireworkBoost.parked) skips the whole
 * step with no speed and no fall distance: the server's handler puts a player back at its last packet's spot every
 * tick anyway, but a speed left to grow would build a fall distance that hurts on landing after the cruise.
 * Depends on: FireworkBoost.
 */
@Mixin(LivingEntity.class)
abstract class FireworkGlideMixin {
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void origo$park(Vec3d input, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!FireworkBoost.parked(self)) return;
        self.setVelocity(Vec3d.ZERO);
        self.fallDistance = 0;
        ci.cancel();
    }

    @ModifyArg(method = "travel",
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/entity/LivingEntity;limitFallDistance()V")),
            at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/LivingEntity;setVelocity(Lnet/minecraft/util/math/Vec3d;)V",
                    ordinal = 0))
    private Vec3d origo$glide(Vec3d dragged) {
        return FireworkBoost.glide((LivingEntity) (Object) this, dragged);
    }
}
