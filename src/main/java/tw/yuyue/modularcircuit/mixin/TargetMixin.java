package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.render.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Freecam;
import tw.yuyue.modularcircuit.play.Protection;

@Mixin(GameRenderer.class)
abstract class TargetMixin {
    @Inject(method = "updateTargetedEntity", at = @At("TAIL"))
    private void modularCircuit$retarget(float tickDelta, CallbackInfo ci) { if (!Freecam.retarget(tickDelta)) Protection.retarget(tickDelta); }
}
