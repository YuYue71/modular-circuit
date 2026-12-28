package tw.yuyue.origo.mixin;

import net.minecraft.text.TextVisitFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import tw.yuyue.origo.visual.ScreenFilters;

@Mixin(TextVisitFactory.class)
abstract class TextProtectMixin {
    @ModifyVariable(method = "visitFormatted(Ljava/lang/String;ILnet/minecraft/text/Style;Lnet/minecraft/text/Style;Lnet/minecraft/text/CharacterVisitor;)Z",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static String origo$protect(String text) { return ScreenFilters.protect(text); }
}
