package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Unhindered;

/**
 * No slowdown and Fluid freedom on PlayerEntity, the outermost override of each method for players: the soul sand and
 * honey walking factor, the swim pose and the push of flowing water. The fluid physics themselves are switched in
 * LivingEntity.travel (FluidFreeMixin), not here: shouldSwimInFluids also gates every jump. Other players and the
 * integrated server's copy of the player keep vanilla (Unhindered checks for the local client player).
 */
@Mixin(PlayerEntity.class)
abstract class NoSlowPlayerMixin {
    @ModifyReturnValue(method = "getVelocityMultiplier", at = @At("RETURN"))
    private float modularCircuit$velocity(float vanilla) { return Unhindered.velocity((Entity) (Object) this, vanilla); }

    @ModifyReturnValue(method = "isPushedByFluids", at = @At("RETURN"))
    private boolean modularCircuit$pushed(boolean vanilla) { return Unhindered.pushed((Entity) (Object) this, vanilla); }

    @Inject(method = "updateSwimming", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$swimming(CallbackInfo ci) {
        var self = (PlayerEntity) (Object) this;
        if (!Unhindered.noSwimming(self)) return;
        self.setSwimming(false);
        ci.cancel();
    }
}
