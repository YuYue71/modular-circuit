package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.entity.LivingEntity;
import net.minecraft.fluid.Fluid;
import net.minecraft.registry.tag.TagKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Unhindered;

/**
 * Fluid freedom on LivingEntity: land physics in water and lava for the local player, with land jumps.
 *
 * LivingEntity.shouldSwimInFluids is asked in two places: travel, where it picks the water or lava physics, and
 * tickMovement, where it gates every jump (on land too). So only travel's calls are answered false here; the jump gate
 * keeps vanilla. In a fluid that gate then calls swimUpward, the slow swim up, which is replaced by a land jump from
 * the ground (the bottom of the water) and nothing in the middle of the fluid, as on land.
 * Hot path for every living entity: Unhindered answers vanilla after a null check and an identity test.
 */
@Mixin(LivingEntity.class)
abstract class FluidFreeMixin {
    @Shadow private int jumpingCooldown;

    @Shadow protected abstract void jump();

    @WrapOperation(method = "travel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/LivingEntity;shouldSwimInFluids()Z"))
    private boolean modularCircuit$fluidPhysics(LivingEntity self, Operation<Boolean> original) {
        return Unhindered.swims(self, original.call(self));
    }

    @Inject(method = "swimUpward", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$fluidJump(TagKey<Fluid> fluid, CallbackInfo ci) {
        var self = (LivingEntity) (Object) this;
        if (!Unhindered.noSwimming(self)) return;
        // Same cooldown as tickMovement's own land jump, so a held jump key hops as it does on land.
        if (self.isOnGround() && jumpingCooldown == 0) {
            jump();
            jumpingCooldown = 10;
        }
        ci.cancel();
    }
}
