package tw.yuyue.origo.mixin;

import net.minecraft.client.render.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.play.Freecam;
import tw.yuyue.origo.play.Protection;

@Mixin(GameRenderer.class)
abstract class TargetMixin {
    @Inject(method = "updateTargetedEntity", at = @At("TAIL"))
    private void origo$retarget(float tickDelta, CallbackInfo ci) { if (!Freecam.retarget(tickDelta)) Protection.retarget(tickDelta); }
}
