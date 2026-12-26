package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Routine;

/**
 * Auto Reconnect and Connection Diagnostics: records why the connection ended when vanilla builds the disconnect
 * screen. The three-argument constructor delegates to this one, so every disconnect screen passes here once, before
 * a mod can swap the screen during its init (TweakMyClient does).
 * Depends on: play.Routine.
 */
@Mixin(DisconnectedScreen.class)
abstract class DisconnectScreenMixin {
    @Inject(method = "<init>(Lnet/minecraft/client/gui/screen/Screen;Lnet/minecraft/text/Text;Lnet/minecraft/text/Text;Lnet/minecraft/text/Text;)V", at = @At("RETURN"))
    private void modularCircuit$built(Screen parent, Text title, Text reason, Text buttonLabel, CallbackInfo ci) {
        Routine.disconnectScreen(reason);
    }
}
