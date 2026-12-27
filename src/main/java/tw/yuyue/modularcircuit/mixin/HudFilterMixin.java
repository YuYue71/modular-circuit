package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.visual.ScreenFilters;

/** HUD hooks for ScreenFilters: hidden pumpkin and powder snow overlays, and the gamma override's white wash. */
@Mixin(InGameHud.class)
abstract class HudFilterMixin {
    // The first getLastFrameDuration call in render is where the two vignette branches (fancy graphics or not) meet,
    // so the wash lands on the world after the vignette, which would otherwise darken its corners, and under the
    // spyglass, pumpkin, portal and hotbar. A later vanilla change to that order would move the wash, not break it.
    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/MinecraftClient;getLastFrameDuration()F", ordinal = 0))
    private void modularCircuit$wash(DrawContext ctx, float tickDelta, CallbackInfo ci) { ScreenFilters.wash(ctx); }

    @Inject(method = "renderOverlay", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$overlay(DrawContext ctx, Identifier texture, float opacity, CallbackInfo ci) {
        if (ScreenFilters.hideOverlay(texture)) ci.cancel();
    }
}
