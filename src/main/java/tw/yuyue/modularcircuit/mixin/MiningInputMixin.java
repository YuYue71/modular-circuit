package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Mining;

/**
 * Vein Miner and Regrow Mine break blocks with the attack key released (2.0). Vanilla handleBlockBreaking calls
 * cancelBlockBreaking every tick while attack is up, which sent ABORT and reset the progress of every automated
 * break, so in survival no block ever finished; and doItemUse does nothing while a break is in progress.
 * The first hook spares only a break automation owns while attack is up; the second ends that break when the
 * player uses an item. Manual mining (attack held) and play without automation stay vanilla.
 * Depends on: Mining (holdsBreak, beforeUse).
 */
@Mixin(MinecraftClient.class)
abstract class MiningInputMixin {
    @WrapWithCondition(method = "handleBlockBreaking", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerInteractionManager;cancelBlockBreaking()V"))
    private boolean modularCircuit$abort(ClientPlayerInteractionManager manager) {
        return !Mining.holdsBreak();
    }

    @Inject(method = "doItemUse", at = @At("HEAD"))
    private void modularCircuit$use(CallbackInfo ci) {
        Mining.beforeUse();
    }
}
