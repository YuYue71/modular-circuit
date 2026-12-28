package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.Keyboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.editor.ItemDataEditor;

/**
 * Typed characters for the item data editor's panel inside a container screen. Fabric's screen API has no
 * character event and the container screens do not pass characters to anything of ours, so they are taken here,
 * before the screen sees them, only while a field of that panel has the keyboard (ItemDataEditor.charTyped).
 * onChar already runs on the client thread (Keyboard.setup queues it there). Characters outside the basic
 * plane arrive as one code point; the panel gets them as their two chars, as vanilla does.
 */
@Mixin(Keyboard.class)
abstract class KeyboardCharMixin {
    @Inject(method = "onChar", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$itemPanel(long window, int codePoint, int modifiers, CallbackInfo ci) {
        boolean took = false;
        for (char c : Character.toChars(codePoint)) took |= ItemDataEditor.charTyped(c, modifiers);
        if (took) ci.cancel();
    }
}
