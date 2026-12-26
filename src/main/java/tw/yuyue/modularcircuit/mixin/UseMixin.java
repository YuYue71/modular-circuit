package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Building;

/** Lets Air Place take a use-key press aimed at nothing. */
@Mixin(MinecraftClient.class)
abstract class UseMixin {
    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$use(CallbackInfo ci) { if (Building.interceptUse()) ci.cancel(); }
}
