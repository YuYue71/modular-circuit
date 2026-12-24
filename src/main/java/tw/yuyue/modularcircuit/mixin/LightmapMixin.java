package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.render.LightmapTextureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import tw.yuyue.modularcircuit.visual.ScreenFilters;

@Mixin(LightmapTextureManager.class)
abstract class LightmapMixin {
    // ordinal 0 is darkness effect scale, ordinal 1 is gamma
    @ModifyExpressionValue(method = "update", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/option/SimpleOption;getValue()Ljava/lang/Object;", ordinal = 1))
    private Object modularCircuit$gamma(Object original) { return ScreenFilters.gamma(original); }
}
