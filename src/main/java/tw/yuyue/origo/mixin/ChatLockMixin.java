package tw.yuyue.origo.mixin;

import net.minecraft.client.gui.screen.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.origo.Origo;

/**
 * Takes the cheat restriction's hidden command out of the chat line before vanilla handles it (user decision: the
 * command stays out of sight). Depends on: ChatScreen.sendMessage, the one path for a line typed in chat; Origo.
 * At its head the line has not yet reached the chat history (up arrow), Fabric's client commands or the server, so a
 * line Origo takes leaves no trace there; returning true lets the chat screen close as after any sent line.
 */
@Mixin(ChatScreen.class)
abstract class ChatLockMixin {
    @Inject(method = "sendMessage", at = @At("HEAD"), cancellable = true)
    private void origo$lock(String line, boolean addToHistory, CallbackInfoReturnable<Boolean> info) {
        if (Origo.lockCommand(line)) info.setReturnValue(true);
    }
}
