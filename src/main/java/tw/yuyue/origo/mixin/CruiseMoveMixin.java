package tw.yuyue.origo.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import tw.yuyue.origo.flight.FireworkBoost;

/**
 * Elytra experience hyperspeed cruise, the local player's move: in Entity.move the collision step
 * (adjustMovementForCollisions) is replaced by FireworkBoost.cruiseStep while the cruise flies, which keeps only the
 * world border and the height limits; at millions of blocks a second the step would walk every block of the swept
 * box. Runs for every entity's move, so the check up front is one static flag; every other move collides as usual.
 * Depends on: FireworkBoost.
 */
@Mixin(Entity.class)
abstract class CruiseMoveMixin {
    @WrapOperation(method = "move", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/Entity;adjustMovementForCollisions(Lnet/minecraft/util/math/Vec3d;)Lnet/minecraft/util/math/Vec3d;"))
    private Vec3d origo$cruise(Entity self, Vec3d movement, Operation<Vec3d> original) {
        Vec3d step = FireworkBoost.cruiseStep(self, movement);
        return step != null ? step : original.call(self, movement);
    }
}
