package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.modularcircuit.play.Building;
import tw.yuyue.modularcircuit.play.Combat;

/** Block break events and reach for the 2.0 building features; the attack hook feeds Criticals. */
@Mixin(ClientPlayerInteractionManager.class)
abstract class BuildHooksMixin {
    @Inject(method = "breakBlock", at = @At("HEAD"))
    private void modularCircuit$before(BlockPos pos, CallbackInfoReturnable<Boolean> cir) { Building.beforeBreak(pos); }

    @Inject(method = "breakBlock", at = @At("RETURN"))
    private void modularCircuit$after(BlockPos pos, CallbackInfoReturnable<Boolean> cir) { if (cir.getReturnValueZ()) Building.broken(pos); }

    @Inject(method = "getReachDistance", at = @At("RETURN"), cancellable = true)
    private void modularCircuit$reach(CallbackInfoReturnable<Float> cir) {
        float r = Building.reach(cir.getReturnValueF());
        if (r != cir.getReturnValueF()) cir.setReturnValue(r);
    }

    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void modularCircuit$attack(net.minecraft.entity.player.PlayerEntity player, net.minecraft.entity.Entity target, CallbackInfo ci) {
        Combat.beforeAttack(target);
    }
}
