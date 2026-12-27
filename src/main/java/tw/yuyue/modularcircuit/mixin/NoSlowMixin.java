package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Unhindered;

/**
 * No slowdown on Entity: the slowMovement call of cobwebs, sweet berry bushes and powder snow, and the jump factor of
 * honey. Hot path for every entity: Unhindered answers vanilla after a null check and an identity test.
 */
@Mixin(Entity.class)
abstract class NoSlowMixin {
    @Inject(method = "slowMovement", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$slow(BlockState state, Vec3d multiplier, CallbackInfo ci) {
        if (Unhindered.skipSlow((Entity) (Object) this, state)) ci.cancel();
    }

    @ModifyReturnValue(method = "getJumpVelocityMultiplier", at = @At("RETURN"))
    private float modularCircuit$jump(float vanilla) { return Unhindered.jump((Entity) (Object) this, vanilla); }
}
