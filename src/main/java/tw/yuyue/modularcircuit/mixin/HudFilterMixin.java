package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.visual.ScreenFilters;

@Mixin(InGameHud.class)
abstract class HudFilterMixin {
    @Inject(method = "renderOverlay", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$overlay(DrawContext ctx, Identifier texture, float opacity, CallbackInfo ci) {
        if (ScreenFilters.hideOverlay(texture)) ci.cancel();
    }
}
