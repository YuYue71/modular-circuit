package tw.yuyue.origo.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.play.Freecam;
import tw.yuyue.origo.play.Protection;

@Mixin(Entity.class)
abstract class LookMixin {
    @Inject(method = "changeLookDirection", at = @At("HEAD"), cancellable = true)
    private void origo$look(double dx, double dy, CallbackInfo ci) {
        // Freecam turns its own view first; rotation lock only applies to the body's own look.
        if ((Object) this == MinecraftClient.getInstance().player && (Freecam.look(dx, dy) || Protection.blockLook(dx, dy))) ci.cancel();
    }
}
