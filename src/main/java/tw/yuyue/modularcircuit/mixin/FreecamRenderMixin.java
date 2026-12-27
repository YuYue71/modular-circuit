package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Freecam;

/** Freecam: no first-person hand on the free view, and no view bobbing from the body's walk. */
@Mixin(GameRenderer.class)
abstract class FreecamRenderMixin {
    @Inject(method = "renderHand", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$hand(MatrixStack matrices, Camera camera, float tickDelta, CallbackInfo ci) {
        if (Freecam.active()) ci.cancel();
    }

    @Inject(method = "bobView", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$bob(MatrixStack matrices, float tickDelta, CallbackInfo ci) {
        if (Freecam.active()) ci.cancel();
    }
}
