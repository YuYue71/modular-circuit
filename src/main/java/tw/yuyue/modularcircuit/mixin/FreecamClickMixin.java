package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.modularcircuit.play.Freecam;

/**
 * Freecam: drops an attack or a use aimed at a target the body cannot reach (nothing is sent), and turns the body
 * to what is clicked or mined first.
 */
@Mixin(MinecraftClient.class)
abstract class FreecamClickMixin {
    @Inject(method = "doAttack", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$attack(CallbackInfoReturnable<Boolean> cir) {
        if (Freecam.dropClick()) cir.setReturnValue(false);
    }

    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$use(CallbackInfo ci) {
        if (Freecam.dropClick()) ci.cancel();
    }

    @Inject(method = "handleBlockBreaking", at = @At("HEAD"))
    private void modularCircuit$mine(boolean breaking, CallbackInfo ci) { Freecam.mining(breaking); }
}
