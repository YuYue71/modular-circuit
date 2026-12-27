package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Freecam;
import tw.yuyue.modularcircuit.play.Protection;

@Mixin(Entity.class)
abstract class LookMixin {
    @Inject(method = "changeLookDirection", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$look(double dx, double dy, CallbackInfo ci) {
        // Freecam turns its own view first; rotation lock only applies to the body's own look.
        if ((Object) this == MinecraftClient.getInstance().player && (Freecam.look(dx, dy) || Protection.blockLook(dx, dy))) ci.cancel();
    }
}
