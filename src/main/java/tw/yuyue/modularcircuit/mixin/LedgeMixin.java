package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.modularcircuit.play.Ground;

/** Safe Walk: the local player stops at ledges as if sneaking, without slowing down. */
@Mixin(PlayerEntity.class)
abstract class LedgeMixin {
    @Inject(method = "clipAtLedge", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$ledge(CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof ClientPlayerEntity && Ground.clipAtLedge()) cir.setReturnValue(true);
    }
}
