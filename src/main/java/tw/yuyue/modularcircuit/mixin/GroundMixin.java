package tw.yuyue.modularcircuit.mixin;

import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.modularcircuit.net.Hooks;

/**
 * Step height and the Hitboxes targeting margin for the local player. Entity is common, so the integrated
 * server's entities pass through here too; both hooks answer only in the client world.
 */
@Mixin(Entity.class)
abstract class GroundMixin {
    @Inject(method = "getStepHeight", at = @At("RETURN"), cancellable = true)
    private void modularCircuit$step(CallbackInfoReturnable<Float> cir) {
        var self = (Entity) (Object) this;
        if (!(self instanceof PlayerEntity) || !self.getWorld().isClient) return;
        double h = Hooks.clientStep.applyAsDouble(self);
        if (h > cir.getReturnValueF()) cir.setReturnValue((float) h);
    }

    @Inject(method = "getTargetingMargin", at = @At("RETURN"), cancellable = true)
    private void modularCircuit$margin(CallbackInfoReturnable<Float> cir) {
        var self = (Entity) (Object) this;
        if (!self.getWorld().isClient) return;
        double m = Hooks.clientHitbox.applyAsDouble(self);
        if (m > 0) cir.setReturnValue((float) (cir.getReturnValueF() + m));
    }
}
