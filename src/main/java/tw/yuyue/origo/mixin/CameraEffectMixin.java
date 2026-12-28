package tw.yuyue.origo.mixin;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.visual.ScreenFilters;

@Mixin(GameRenderer.class)
abstract class CameraEffectMixin {
    @Inject(method = "showFloatingItem", at = @At("HEAD"), cancellable = true)
    private void origo$totem(ItemStack stack, CallbackInfo ci) { if (ScreenFilters.hideTotem()) ci.cancel(); }
    @Inject(method = "renderNausea", at = @At("HEAD"), cancellable = true)
    private void origo$nausea(DrawContext ctx, float distortion, CallbackInfo ci) { if (ScreenFilters.hideNausea()) ci.cancel(); }
    @Inject(method = "tiltViewWhenHurt", at = @At("HEAD"), cancellable = true)
    private void origo$hurt(MatrixStack matrices, float tickDelta, CallbackInfo ci) { if (ScreenFilters.hideHurtTilt()) ci.cancel(); }
}
