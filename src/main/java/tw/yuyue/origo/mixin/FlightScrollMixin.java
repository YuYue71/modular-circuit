package tw.yuyue.origo.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.flight.ElytraExperience;

/**
 * Elytra experience: scrolling while the free look key is held in flight moves the third person camera instead of
 * the hotbar. Only then is the scroll taken; otherwise vanilla and other mods see it as usual.
 * Depends on: ElytraExperience.
 */
@Mixin(Mouse.class)
abstract class FlightScrollMixin {
    @Inject(method = "onMouseScroll", at = @At("HEAD"), cancellable = true)
    private void origo$flightZoom(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (window == MinecraftClient.getInstance().getWindow().getHandle() && ElytraExperience.scroll(vertical)) ci.cancel();
    }
}
