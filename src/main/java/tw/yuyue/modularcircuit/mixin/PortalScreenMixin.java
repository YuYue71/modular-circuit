package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import tw.yuyue.modularcircuit.play.Routine;

/**
 * Portals: vanilla closes any non-pausing screen while the player stands in a nether portal. Reporting the
 * screen as pausing to that one check keeps chat and mod screens open; container screens keep vanilla
 * behavior because the server closes them on the dimension change anyway.
 * Risk: Tweakeroo redirects the same call for its own portal tweak. ModifyExpressionValue only adjusts the
 * result, so both mods apply instead of one being skipped.
 */
@Mixin(ClientPlayerEntity.class)
abstract class PortalScreenMixin {
    @ModifyExpressionValue(method = "updateNausea", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screen/Screen;shouldPause()Z"))
    private boolean modularCircuit$keep(boolean pauses) {
        if (pauses || !Routine.keepScreens()) return pauses;
        return !(MinecraftClient.getInstance().currentScreen instanceof HandledScreen<?>);
    }
}
