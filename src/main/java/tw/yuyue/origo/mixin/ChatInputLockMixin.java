package tw.yuyue.origo.mixin;

import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.suggestion.Suggestions;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.gui.screen.ChatInputSuggestor;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.command.CommandSource;
import net.minecraft.text.OrderedText;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.core.CheatLock;

/**
 * Keeps the chat box quiet while the cheat restriction's hidden command is typed (user request: a command that works
 * must not show an error). The command is not registered, to stay out of sight, so vanilla parses it against the
 * command tree, draws it red and lists "Incorrect argument" under the box, although ChatLockMixin runs it on Enter.
 * Depends on: ChatInputSuggestor.refresh (runs on every edit of the chat box) and showCommandSuggestions (runs when
 * the suggestions a refresh asked for arrive); CheatLock.isCommand.
 * Once the first two words match the command's fingerprint, refresh leaves nothing behind: no parse (the text is drawn
 * plain), no messages, no suggestion window and an empty suggestion list (TAB offers nothing). Until then vanilla works
 * as for any unknown word, so typing part of it reveals nothing. Every other line is untouched.
 */
@Mixin(ChatInputSuggestor.class)
abstract class ChatInputLockMixin {
    @Shadow @Final TextFieldWidget textField;
    @Shadow @Final private List<OrderedText> messages;
    @Shadow private ParseResults<CommandSource> parse;
    @Shadow private CompletableFuture<Suggestions> pendingSuggestions;

    @Shadow public abstract void clearWindow();

    @Inject(method = "refresh", at = @At("HEAD"), cancellable = true)
    private void origo$quietLock(CallbackInfo info) {
        if (!CheatLock.isCommand(textField.getText())) return;
        textField.setSuggestion(null);
        clearWindow();
        messages.clear();
        parse = null;
        // Already complete and empty: TAB (show) finds nothing, and a late callback below sees a finished request.
        pendingSuggestions = Suggestions.empty();
        info.cancel();
    }

    /**
     * Risk: a request from an earlier keystroke (server suggestions come back over the network) can still finish
     * after the refresh above and call this with the parse cleared, which vanilla would dereference; while the text is
     * the command there is nothing to show anyway.
     */
    @Inject(method = "showCommandSuggestions", at = @At("HEAD"), cancellable = true)
    private void origo$lateLock(CallbackInfo info) {
        if (CheatLock.isCommand(textField.getText())) info.cancel();
    }
}
