package tw.yuyue.origo.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.hud.InGameOverlayRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.visual.ScreenFilters;

@Mixin(InGameOverlayRenderer.class)
abstract class OverlayFilterMixin {
    @Inject(method = "renderFireOverlay", at = @At("HEAD"), cancellable = true)
    private static void origo$fire(MinecraftClient client, MatrixStack matrices, CallbackInfo ci) {
        if (ScreenFilters.hideFire()) ci.cancel();
    }
    @Inject(method = "renderUnderwaterOverlay", at = @At("HEAD"), cancellable = true)
    private static void origo$water(MinecraftClient client, MatrixStack matrices, CallbackInfo ci) {
        if (ScreenFilters.hideUnderwater()) ci.cancel();
    }
}
