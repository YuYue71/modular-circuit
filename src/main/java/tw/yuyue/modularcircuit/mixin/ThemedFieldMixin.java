package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import tw.yuyue.modularcircuit.gui.theme.Theme;
import tw.yuyue.modularcircuit.gui.theme.Themed;

/** Draws vanilla text field backgrounds in the theme, only while a Themed screen is open.
 * WrapOperation instead of Redirect, so another mod changing the same draw call keeps working. */
@Mixin(TextFieldWidget.class)
abstract class ThemedFieldMixin {
    @WrapOperation(method = "renderWidget", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/DrawContext;drawGuiTexture(Lnet/minecraft/util/Identifier;IIII)V"))
    private void modularCircuit$field(DrawContext ctx, Identifier texture, int x, int y, int w, int h, Operation<Void> original) {
        if (!(MinecraftClient.getInstance().currentScreen instanceof Themed)) { original.call(ctx, texture, x, y, w, h); return; }
        var self = (TextFieldWidget) (Object) this;
        Theme.round(ctx, x, y, w, h, Theme.BG);
        Theme.outline(ctx, x, y, w, h, self.isFocused() ? Theme.ACCENT : Theme.EDGE);
    }
}
