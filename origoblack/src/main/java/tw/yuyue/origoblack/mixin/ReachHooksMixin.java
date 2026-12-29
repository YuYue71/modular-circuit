package tw.yuyue.origoblack.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.origoblack.play.Building;
import tw.yuyue.origoblack.play.Combat;

/** Reach for the placing features, and the attack hook that feeds Criticals. */
@Mixin(ClientPlayerInteractionManager.class)
abstract class ReachHooksMixin {
    @Inject(method = "getReachDistance", at = @At("RETURN"), cancellable = true)
    private void origoblack$reach(CallbackInfoReturnable<Float> cir) {
        float r = Building.reach(cir.getReturnValueF());
        if (r != cir.getReturnValueF()) cir.setReturnValue(r);
    }

    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void origoblack$attack(net.minecraft.entity.player.PlayerEntity player, net.minecraft.entity.Entity target, CallbackInfo ci) {
        Combat.beforeAttack(target);
    }
}
