package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.calculator.ContainerCalculator;

@Mixin(HandledScreen.class)
abstract class ContainerPreviewMixin {
    @Shadow @Final protected ScreenHandler handler;
    @Shadow @Final protected Text playerInventoryTitle;
    @Shadow protected int playerInventoryTitleX;
    @Shadow protected int playerInventoryTitleY;
    @Shadow protected int backgroundWidth;

    // Use the inventory heading's spare space, before drawing the cursor and tooltips.
    @Inject(method="drawForeground", at=@At("TAIL"))
    private void modularCircuit$preview(DrawContext draw, int mouseX, int mouseY, CallbackInfo ci) {
        if (!ContainerCalculator.previewEnabled()) return;
        int power=ContainerCalculator.previewPower(handler);
        if (power<0) return;
        var font=MinecraftClient.getInstance().textRenderer;
        int right=backgroundWidth-8, available=right-playerInventoryTitleX-font.getWidth(playerInventoryTitle)-4;
        Text label=Text.translatable("mc.feature.container_calculator.preview_label",power);
        if (font.getWidth(label)>available) label=Text.literal("C "+power);
        int width=font.getWidth(label);
        if (width<=available) draw.drawText(font,label,right-width,playerInventoryTitleY,0xFF800E12,false);
    }
}
